package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.util.CableRouter;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Client-side cache of routed cable polylines.
 *
 * <p>Routes are expensive (corridor obstacle scan + rope solver), so they are computed lazily on
 * the client tick with a small time budget instead of being rebuilt for every link every second on
 * the render thread. Rendering always gets the last valid path (or a cheap straight fallback for a
 * brand-new link) and never stalls the frame. Routes are refreshed periodically to pick up newly
 * placed blocks, and immediately when the synced link set changes.</p>
 */
public final class CablePathCache {
    private CablePathCache() {}

    private static final int REFRESH_TICKS = 100;
    private static final long TICK_BUDGET_NANOS = 3_000_000L;
    private static final double SECTION_LENGTH = 12.0;
    private static final double SECTION_INFLATE = 0.10;

    /** A frustum-cullable slice of the polyline covering path points {@code from..to} inclusive. */
    public record Section(int from, int to, AABB bounds) {}

    public record RoutedCable(List<Vec3> path, List<Section> sections) {
        static final RoutedCable EMPTY = new RoutedCable(List.of(), List.of());
    }

    private record Entry(Level level, long revision, long tick, RoutedCable route) {}

    private record Pending(Level level, ClientNetwork.LinkView link, long revision) {}

    private static final Map<ClientNetwork.LinkView, Entry> CACHE = new HashMap<>();
    private static final Set<Pending> PENDING = new HashSet<>();

    public static List<Vec3> get(Level level, ClientNetwork.LinkView link) {
        return getRouted(level, link).path();
    }

    public static RoutedCable getRouted(Level level, ClientNetwork.LinkView link) {
        long now = level.getGameTime();
        long revision = ClientNetwork.revision();
        Entry entry = CACHE.get(link);
        if (entry == null || entry.level() != level || entry.revision() != revision) {
            RoutedCable fallback = new RoutedCable(directPath(level, link), List.of());
            CACHE.put(link, new Entry(level, revision, now, fallback));
            schedule(level, link, revision);
            return fallback;
        }
        if (now - entry.tick() >= REFRESH_TICKS) {
            schedule(level, link, revision);
        }
        return entry.route();
    }

    private static void schedule(Level level, ClientNetwork.LinkView link, long revision) {
        PENDING.add(new Pending(level, link, revision));
    }

    /** Processes a bounded slice of pending route computations once per client tick. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            CACHE.clear();
            PENDING.clear();
            return;
        }
        // Drop cache entries for links that no longer exist.
        if (!CACHE.isEmpty()) {
            Set<ClientNetwork.LinkView> live = new HashSet<>(ClientNetwork.links());
            CACHE.keySet().removeIf(k -> !live.contains(k));
        }
        if (PENDING.isEmpty()) return;
        long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
        Iterator<Pending> it = PENDING.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            it.remove();
            if (p.level() != level) continue;
            long revision = ClientNetwork.revision();
            if (!ClientNetwork.links().contains(p.link())) continue;
            List<Vec3> path = compute(level, p.link());
            long now = level.getGameTime();
            Entry old = CACHE.get(p.link());
            if (path.isEmpty() && old != null && !old.route().path().isEmpty()) {
                // World chunks along the route may be temporarily unloaded: keep showing the old
                // route and retry later instead of making the cable disappear.
                CACHE.put(p.link(), new Entry(level, revision, now - REFRESH_TICKS + 20, old.route()));
            } else {
                CACHE.put(p.link(), new Entry(level, revision, now, route(path)));
            }
            if (System.nanoTime() >= deadline) break;
        }
    }

    private static RoutedCable route(List<Vec3> path) {
        if (path == null || path.size() < 2) return RoutedCable.EMPTY;
        return new RoutedCable(path, buildSections(path));
    }

    private static List<Section> buildSections(List<Vec3> path) {
        if (path.size() < 2) return List.of();
        List<Section> out = new ArrayList<>();
        int from = 0;
        double length = 0.0;
        for (int i = 1; i < path.size(); i++) {
            length += path.get(i - 1).distanceTo(path.get(i));
            boolean last = i == path.size() - 1;
            if (last || length >= SECTION_LENGTH) {
                double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
                double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
                for (int j = from; j <= i; j++) {
                    Vec3 p = path.get(j);
                    minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
                    minY = Math.min(minY, p.y); maxY = Math.max(maxY, p.y);
                    minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
                }
                AABB bounds = new AABB(
                        minX - SECTION_INFLATE, minY - SECTION_INFLATE, minZ - SECTION_INFLATE,
                        maxX + SECTION_INFLATE, maxY + SECTION_INFLATE, maxZ + SECTION_INFLATE);
                out.add(new Section(from, i, bounds));
                from = i;
                length = 0.0;
            }
        }
        return List.copyOf(out);
    }

    private static List<Vec3> directPath(Level level, ClientNetwork.LinkView link) {
        List<Vec3> points = new ArrayList<>();
        Vec3 a = CableRenderer.anchor(level, link.a());
        Vec3 b = CableRenderer.anchor(level, link.b());
        if (a == null || b == null) return List.of();
        points.add(a);
        for (BlockPos wp : link.via()) {
            if (wp == null || !level.isLoaded(wp)) continue;
            BlockState holderState = level.getBlockState(wp);
            if (!(holderState.getBlock() instanceof CableHolderBlock)) continue;
            points.add(CableHolderBlock.anchor(wp, holderState));
        }
        points.add(b);
        return points;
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
            return directPath(level, link);
        }
    }
}
