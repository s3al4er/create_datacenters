package com.createdatacenters.client;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.CableHolderBlock;
import com.createdatacenters.content.network.FillableHolderBlock;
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
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Client-side cache of routed cable polylines.
 *
 * <p>Obstacle snapshots (anchor/block reads from the world) are prepared on the client thread with a
 * tiny per-tick time budget, but the expensive A* route + rope physics solver runs on a dedicated
 * background worker thread. The render thread only ever reads the last completed path (or a cheap
 * straight fallback for a brand-new link), so cable recomputation no longer freezes the main thread
 * on weak CPUs.</p>
 */
public final class CablePathCache {
    private CablePathCache() {}

    private static final int REFRESH_TICKS = 100;
    private static final long SNAPSHOT_BUDGET_NANOS = 2_000_000L;
    private static final double SECTION_LENGTH = 12.0;
    private static final double SECTION_INFLATE = 0.10;

    /** A frustum-cullable slice of the polyline covering path points {@code from..to} inclusive. */
    public record Section(int from, int to, AABB bounds) {}

    public record RoutedCable(List<Vec3> path, List<Section> sections) {
        static final RoutedCable EMPTY = new RoutedCable(List.of(), List.of());
    }

    private record Entry(Level level, long revision, long tick, RoutedCable route) {}

    private record Pending(Level level, ClientNetwork.LinkView link, long revision) {}

    private static final class RouteJob {
        final Level level;
        final ClientNetwork.LinkView link;
        final long revision;
        final List<Vec3> points;
        final List<Vec3> startNormals;
        final List<Vec3> endNormals;
        final List<List<AABB>> segmentObstacles;
        volatile boolean cancelled;
        volatile Future<?> future;

        RouteJob(Level level, ClientNetwork.LinkView link, long revision,
                 List<Vec3> points, List<Vec3> startNormals, List<Vec3> endNormals,
                 List<List<AABB>> segmentObstacles) {
            this.level = level;
            this.link = link;
            this.revision = revision;
            this.points = points;
            this.startNormals = startNormals;
            this.endNormals = endNormals;
            this.segmentObstacles = segmentObstacles;
        }
    }

    private record Completed(RouteJob job, RoutedCable route) {}

    private static final Map<ClientNetwork.LinkView, Entry> CACHE = new HashMap<>();
    private static final Set<Pending> PENDING = new HashSet<>();
    private static final Map<ClientNetwork.LinkView, RouteJob> IN_FLIGHT = new HashMap<>();
    private static final ConcurrentLinkedQueue<Completed> COMPLETED = new ConcurrentLinkedQueue<>();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "create-datacenters-cable-router");
        t.setDaemon(true);
        return t;
    });
    private static Level lastLevel;
    private static long lastRevision = -1;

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

    /**
     * Main-thread client tick: drains finished background routes, cancels obsolete jobs and starts
     * lightweight snapshots (world block reads) for pending links within a small time budget.
     */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            cancelInFlight();
            CACHE.clear();
            PENDING.clear();
            COMPLETED.clear();
            lastLevel = null;
            lastRevision = ClientNetwork.revision();
            return;
        }
        if (level != lastLevel) {
            cancelInFlight();
            CACHE.clear();
            PENDING.clear();
            COMPLETED.clear();
            lastLevel = level;
            lastRevision = ClientNetwork.revision();
            return;
        }
        long revision = ClientNetwork.revision();
        if (revision != lastRevision) {
            cancelInFlight();
            lastRevision = revision;
        }

        Set<ClientNetwork.LinkView> live = new HashSet<>(ClientNetwork.links());
        if (!CACHE.isEmpty()) CACHE.keySet().removeIf(k -> !live.contains(k));

        drainCompleted(level, live, revision);
        if (PENDING.isEmpty()) return;

        long deadline = System.nanoTime() + SNAPSHOT_BUDGET_NANOS;
        Iterator<Pending> it = PENDING.iterator();
        while (it.hasNext()) {
            Pending p = it.next();
            it.remove();
            if (p.level() != level || p.revision() != revision) continue;
            if (!live.contains(p.link())) continue;
            RouteJob existing = IN_FLIGHT.get(p.link());
            if (existing != null && !existing.cancelled && existing.revision == revision) continue;
            RouteJob job;
            try {
                job = prepare(level, p.link(), revision);
            } catch (RuntimeException ex) {
                CreateDatacenters.LOGGER.warn("Cable snapshot failed for {} <-> {}: {}", p.link().a(), p.link().b(), ex.toString());
                CACHE.put(p.link(), new Entry(level, revision, level.getGameTime(), route(directPath(level, p.link()))));
                continue;
            }
            if (job == null) {
                CACHE.put(p.link(), new Entry(level, revision, level.getGameTime(), RoutedCable.EMPTY));
                continue;
            }
            submit(job);
            if (System.nanoTime() >= deadline) break;
        }
    }

    private static void drainCompleted(Level level, Set<ClientNetwork.LinkView> live, long revision) {
        Completed c;
        while ((c = COMPLETED.poll()) != null) {
            RouteJob job = c.job;
            if (IN_FLIGHT.get(job.link) == job) IN_FLIGHT.remove(job.link);
            if (job.level != level || job.revision != revision || !live.contains(job.link)) continue;
            long now = level.getGameTime();
            Entry old = CACHE.get(job.link);
            RoutedCable routed = c.route;
            if (routed == null || routed.path().isEmpty()) {
                if (old != null && !old.route().path().isEmpty()) {
                    CACHE.put(job.link, new Entry(level, revision, now - REFRESH_TICKS + 20, old.route()));
                } else {
                    CACHE.put(job.link, new Entry(level, revision, now, RoutedCable.EMPTY));
                }
            } else {
                CACHE.put(job.link, new Entry(level, revision, now, routed));
            }
        }
    }

    private static void submit(RouteJob job) {
        IN_FLIGHT.put(job.link, job);
        job.future = WORKER.submit(() -> {
            try {
                if (job.cancelled) return;
                RoutedCable routed = computePrepared(job);
                if (routed != null && !job.cancelled) COMPLETED.add(new Completed(job, routed));
                else if (job.cancelled) COMPLETED.add(new Completed(job, null));
            } catch (CancellationException ignored) {
                COMPLETED.add(new Completed(job, null));
            } catch (Throwable t) {
                if (!job.cancelled) {
                    CreateDatacenters.LOGGER.warn("Cable route failed for {} <-> {}: {}", job.link.a(), job.link.b(), t.toString());
                }
                COMPLETED.add(new Completed(job, null));
            } finally {
                Thread.interrupted(); // clear cancellation interrupt before taking the next job
            }
        });
    }

    private static void cancelInFlight() {
        for (RouteJob job : IN_FLIGHT.values()) {
            job.cancelled = true;
            Future<?> f = job.future;
            if (f != null) f.cancel(true);
        }
        IN_FLIGHT.clear();
    }

    private static RouteJob prepare(Level level, ClientNetwork.LinkView link, long revision) {
        Vec3 a = CableRenderer.anchor(level, link.a());
        Vec3 b = CableRenderer.anchor(level, link.b());
        if (a == null || b == null) return null;
        Vec3 na = CableRenderer.anchorNormal(level, link.a());
        Vec3 nb = CableRenderer.anchorNormal(level, link.b());
        if (na == null) na = new Vec3(0, 0, -1);
        if (nb == null) nb = new Vec3(0, 0, -1);
        List<Vec3> points = new ArrayList<>();
        List<Vec3> normals = new ArrayList<>();
        List<Boolean> centerWaypoints = new ArrayList<>();
        points.add(a);
        normals.add(na);
        centerWaypoints.add(false);
        for (BlockPos wp : link.via()) {
            if (wp == null || !level.isLoaded(wp)) continue;
            BlockState holderState = level.getBlockState(wp);
            if (!CableHolderBlock.isHolder(holderState)) continue;
            points.add(CableHolderBlock.anchor(wp, holderState));
            normals.add(CableHolderBlock.normal(holderState));
            centerWaypoints.add(holderState.getBlock() instanceof FillableHolderBlock);
        }
        points.add(b);
        normals.add(nb);
        centerWaypoints.add(false);
        List<Vec3> startNormals = new ArrayList<>(Math.max(1, points.size() - 1));
        List<Vec3> endNormals = new ArrayList<>(Math.max(1, points.size() - 1));
        for (int i = 0; i + 1 < points.size(); i++) {
            Vec3 sn = normals.get(i);
            Vec3 en = normals.get(i + 1);
            if (centerWaypoints.get(i)) {
                Vec3 d = points.get(i + 1).subtract(points.get(i));
                if (d.lengthSqr() > 1e-8) sn = d.normalize();
            }
            if (centerWaypoints.get(i + 1)) {
                Vec3 d = points.get(i).subtract(points.get(i + 1));
                if (d.lengthSqr() > 1e-8) en = d.normalize();
            }
            startNormals.add(sn);
            endNormals.add(en);
        }
        List<List<AABB>> obstacles = new ArrayList<>(Math.max(1, points.size() - 1));
        for (int i = 0; i + 1 < points.size(); i++) {
            obstacles.add(CableObstacles.collect(level, points.get(i), points.get(i + 1)));
        }
        return new RouteJob(level, link, revision, points, startNormals, endNormals, obstacles);
    }

    private static RoutedCable computePrepared(RouteJob job) {
        if (Thread.currentThread().isInterrupted() || job.cancelled) return null;
        List<Vec3> full = new ArrayList<>();
        for (int i = 0; i + 1 < job.points.size(); i++) {
            if (Thread.currentThread().isInterrupted() || job.cancelled) return null;
            List<Vec3> segment = CableRouter.route(
                    job.points.get(i), job.startNormals.get(i),
                    job.points.get(i + 1), job.endNormals.get(i),
                    job.segmentObstacles.get(i));
            if (segment.isEmpty()) continue;
            if (full.isEmpty()) full.addAll(segment);
            else full.addAll(segment.subList(1, segment.size()));
        }
        if (Thread.currentThread().isInterrupted() || job.cancelled) return null;
        return route(full);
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
            if (!CableHolderBlock.isHolder(holderState)) continue;
            points.add(CableHolderBlock.anchor(wp, holderState));
        }
        points.add(b);
        return points;
    }
}
