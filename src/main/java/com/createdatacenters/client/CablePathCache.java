package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.util.CableRouter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-side cache of routed cable polylines. Routes are expensive enough (obstacle scan + rope solver)
 * that they are computed once per link and refreshed twice a second so newly placed blocks start
 * blocking cables without rebuilding every frame.
 */
public final class CablePathCache {
    private CablePathCache() {}

    private static final int REFRESH_TICKS = 20;

    private record Entry(Level level, long revision, long tick, List<Vec3> path) {}

    private static final Map<ClientNetwork.LinkView, Entry> CACHE = new HashMap<>();

    public static List<Vec3> get(Level level, ClientNetwork.LinkView link) {
        long now = level.getGameTime();
        long revision = ClientNetwork.revision();
        Entry entry = CACHE.get(link);
        if (entry != null && entry.level() == level && entry.revision() == revision
                && entry.tick() <= now && now - entry.tick() < REFRESH_TICKS) {
            return entry.path();
        }
        List<Vec3> path = compute(level, link);
        CACHE.put(link, new Entry(level, revision, now, path));
        return path;
    }

    private static List<Vec3> compute(Level level, ClientNetwork.LinkView link) {
        Vec3 a = CableRenderer.anchor(level, link.a());
        Vec3 b = CableRenderer.anchor(level, link.b());
        if (a == null || b == null) return List.of();
        Vec3 na = CableRenderer.anchorNormal(level, link.a());
        Vec3 nb = CableRenderer.anchorNormal(level, link.b());
        if (na == null) na = new Vec3(0, 0, -1);
        if (nb == null) nb = new Vec3(0, 0, -1);
        try {
            List<Vec3> points = new ArrayList<>();
            List<Vec3> normals = new ArrayList<>();
            points.add(a);
            normals.add(na);
            for (BlockPos wp : link.via()) {
                if (wp == null || !level.isLoaded(wp)) continue;
                BlockState holderState = level.getBlockState(wp);
                if (!(holderState.getBlock() instanceof CableHolderBlock)) continue;
                points.add(CableHolderBlock.anchor(wp, holderState));
                normals.add(CableHolderBlock.normal(holderState));
            }
            points.add(b);
            normals.add(nb);
            if (points.size() == 2) {
                List<AABB> obstacles = CableObstacles.collect(level, a, b);
                return CableRouter.route(a, na, b, nb, obstacles);
            }
            List<Vec3> full = new ArrayList<>();
            for (int i = 0; i + 1 < points.size(); i++) {
                Vec3 p0 = points.get(i);
                Vec3 p1 = points.get(i + 1);
                Vec3 n0 = normals.get(i);
                Vec3 n1 = normals.get(i + 1);
                List<AABB> obstacles = CableObstacles.collect(level, p0, p1);
                List<Vec3> segment = CableRouter.route(p0, n0, p1, n1, obstacles);
                if (segment.isEmpty()) continue;
                if (full.isEmpty()) full.addAll(segment);
                else full.addAll(segment.subList(1, segment.size()));
            }
            return full;
        } catch (RuntimeException ex) {
            CreateDatacenters.LOGGER.warn("Cable route failed for {} <-> {}: {}", link.a(), link.b(), ex.toString());
            return List.of(a, b);
        }
    }
}
