package com.createdatacenters.util;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.CancellationException;

/**
 * Collision-aware cable routing shared by the cable renderer (and usable on either side).
 *
 * The route starts with a short straight stub leaving each port along its outward normal, then a
 * route between the two stubs:
 *  - if the straight segment is free, it is used directly;
 *  - otherwise an A* grid search (0.25 block cells, entire free cells only) finds a way around the
 *    obstacle boxes and the result is string-pulled back to a few waypoints.
 * Finally the cable is simulated as a rope: particles connected by distance constraints, pulled down
 * by gravity and pushed out of every obstacle AABB. The rope's rest length is derived from the sagging
 * curve that was previously drawn directly, so free-hanging cables keep the same sag, while cables
 * that meet an obstacle wrap around / drape over it instead of passing through it.
 */
public final class CableRouter {
    private CableRouter() {}

    /** Visual tube radius in blocks (used by the renderer). */
    public static final double TUBE_RADIUS = 0.022;
    /** How far cable particles are kept from solid surfaces, in blocks. */
    public static final double COLLISION_MARGIN = 0.018;
    /** Extra clearance used while planning the guide route, in blocks. */
    private static final double GUIDE_MARGIN = 0.028;
    /** Straight connector length coming out of a port, in blocks. */
    private static final double STUB_CLEARANCE = 0.10;
    /** Target particle spacing for the rope solver, in blocks. */
    private static final double TARGET_SPACING = 0.05;
    private static final int MIN_PARTICLES = 8;
    private static final int MAX_PARTICLES = 420;
    private static final int SOLVER_ITERATIONS = 64;
    private static final double GRAVITY_STEP = 0.0065;
    private static final double GRID_CELL = 0.25;
    private static final double GRID_MARGIN = 4.0;
    private static final int MAX_GRID_CELLS = 120_000;
    private static final int MAX_GRID_EXPANSIONS = 60_000;

    /**
     * Computes a cable polyline in world coordinates from {@code start} (leaving along {@code startNormal})
     * to {@code end} (entering along {@code -endNormal}).
     *
     * @param rawObstacles solid AABBs in world coordinates (not inflated)
     */
    public static List<Vec3> route(Vec3 start, Vec3 startNormal, Vec3 end, Vec3 endNormal, List<AABB> rawObstacles) {
        checkCancelled();
        Vec3 nA = normalizeOr(startNormal, new Vec3(0, 0, -1));
        Vec3 nB = normalizeOr(endNormal, new Vec3(0, 0, -1));

        List<AABB> guideObstacles = new ArrayList<>(rawObstacles.size());
        List<AABB> collisionObstacles = new ArrayList<>(rawObstacles.size());
        for (AABB box : rawObstacles) {
            if (box == null) continue;
            guideObstacles.add(box.inflate(GUIDE_MARGIN));
            collisionObstacles.add(box.inflate(COLLISION_MARGIN));
        }

        Vec3 a1 = findStubEnd(start, nA, guideObstacles);
        Vec3 b1 = findStubEnd(end, nB, guideObstacles);
        if (a1 == null) a1 = start.add(nA.scale(STUB_CLEARANCE + GUIDE_MARGIN));
        if (b1 == null) b1 = end.add(nB.scale(STUB_CLEARANCE + GUIDE_MARGIN));

        List<Vec3> route;
        if (segmentBlocked(a1, b1, guideObstacles)) {
            route = gridRoute(a1, b1, guideObstacles);
            if (route == null) route = List.of(a1, b1);
        } else {
            route = List.of(a1, b1);
        }

        double routeLength = polylineLength(route);
        double sagLength = sagCurveLength(a1, b1);
        // Ports on the same device / a short hop keep the original slack-based sag; a detour around
        // obstacles is given just enough length to wrap around them plus a tiny bit of slack.
        double ropeLength = routeLength > sagLength + 0.01 ? routeLength + 0.04 : sagLength;
        if (ropeLength < 0.05) ropeLength = 0.05;

        int n = (int) Math.ceil(ropeLength / TARGET_SPACING);
        n = Math.max(MIN_PARTICLES, Math.min(MAX_PARTICLES, n));
        double[] xs = new double[n + 1];
        double[] ys = new double[n + 1];
        double[] zs = new double[n + 1];
        if (route.size() == 2) {
            sampleSagCurve(a1, b1, n, xs, ys, zs);
        } else {
            samplePolyline(route, n, xs, ys, zs);
        }
        // Pin the exact stub endpoints.
        xs[0] = a1.x;
        ys[0] = a1.y;
        zs[0] = a1.z;
        xs[n] = b1.x;
        ys[n] = b1.y;
        zs[n] = b1.z;

        if (!collisionObstacles.isEmpty()) {
            PointIndex index = new PointIndex(collisionObstacles, 1.0);
            double rest = ropeLength / n;
            double[] mid = new double[3];
            int iterations = n > 240 ? 40 : (n > 120 ? 52 : SOLVER_ITERATIONS);
            for (int iter = 0; iter < iterations; iter++) {
                if ((iter & 3) == 0) checkCancelled();
                for (int i = 1; i < n; i++) ys[i] -= GRAVITY_STEP;
                for (int i = 0; i < n; i++) solveDistance(xs, ys, zs, i, n, rest);
                for (int i = n - 1; i >= 0; i--) solveDistance(xs, ys, zs, i, n, rest);
                resolveSegmentMidpoints(xs, ys, zs, n, index, mid);
                for (int i = 1; i < n; i++) index.pushOut(xs, ys, zs, i);
                for (int i = 1; i < n; i++) index.pushOut(xs, ys, zs, i);
            }
            // Relax tiny solver jaggies while preserving collision clearance.
            for (int pass = 0; pass < 2; pass++) {
                checkCancelled();
                smooth(xs, ys, zs, n);
                for (int i = 0; i < n; i++) solveDistance(xs, ys, zs, i, n, rest);
                for (int i = n - 1; i >= 0; i--) solveDistance(xs, ys, zs, i, n, rest);
                resolveSegmentMidpoints(xs, ys, zs, n, index, mid);
                for (int i = 1; i < n; i++) index.pushOut(xs, ys, zs, i);
                for (int i = 1; i < n; i++) index.pushOut(xs, ys, zs, i);
            }
        }

        List<Vec3> points = new ArrayList<>(n + 3);
        points.add(start);
        for (int i = 0; i <= n; i++) {
            Vec3 p = new Vec3(xs[i], ys[i], zs[i]);
            if (points.isEmpty() || points.get(points.size() - 1).distanceToSqr(p) > 1e-10) {
                points.add(p);
            }
        }
        if (points.get(points.size() - 1).distanceToSqr(end) > 1e-10) {
            points.add(end);
        } else {
            points.set(points.size() - 1, end);
        }
        return points;
    }

    // --- port stubs ---------------------------------------------------------------------------

    /**
     * Finds the end of the straight connector leaving the port along {@code dir}. The port anchor sits on
     * its surface, so the first few hundredths of a block are inside the inflated box of the port block;
     * the stub end must lie in free space with a bit of clearance before the rope solver takes over.
     */
    private static Vec3 findStubEnd(Vec3 anchor, Vec3 dir, List<AABB> obstacles) {
        Vec3 p = findFreeAlong(anchor, dir, obstacles);
        if (p != null) return p;
        // The port is walled in right in front of its normal: try to slip out along a perpendicular.
        Vec3 side = new Vec3(-dir.z, 0, dir.x);
        if (side.lengthSqr() < 1e-6) side = new Vec3(1, 0, 0);
        side = side.normalize();
        Vec3[] alts = {
                new Vec3(0, 1, 0),
                dir.add(new Vec3(0, 1, 0)).normalize(),
                side,
                side.scale(-1),
                new Vec3(0, -1, 0)
        };
        for (Vec3 alt : alts) {
            Vec3 candidate = dir.scale(0.6).add(alt.scale(0.4)).normalize();
            p = findFreeAlong(anchor, candidate, obstacles);
            if (p != null) return p;
        }
        return anchor.add(dir.scale(STUB_CLEARANCE));
    }

    private static Vec3 findFreeAlong(Vec3 anchor, Vec3 dir, List<AABB> obstacles) {
        double step = 0.01;
        double start = -1;
        double end = -1;
        for (double d = 0.005; d <= 1.25; d += step) {
            Vec3 p = anchor.add(dir.scale(d));
            if (pointBlocked(p, obstacles)) {
                if (start >= 0) {
                    end = d;
                    break;
                }
            } else if (start < 0) {
                start = d;
            }
        }
        if (start < 0) return null;
        if (end < 0) end = 1.25;
        double room = end - start;
        double length = Math.min(STUB_CLEARANCE, Math.max(0.02, room - 0.01));
        double d = Math.min(start + length, end - 0.005);
        return anchor.add(dir.scale(Math.max(start + 0.005, d)));
    }

    private static boolean pointBlocked(Vec3 p, List<AABB> boxes) {
        for (AABB b : boxes) {
            if (p.x > b.minX && p.x < b.maxX && p.y > b.minY && p.y < b.maxY && p.z > b.minZ && p.z < b.maxZ) {
                return true;
            }
        }
        return false;
    }

    // --- guide route (A* + string pulling) ----------------------------------------------------

    private static final int[] DIRS = buildDirs();

    private static int[] buildDirs() {
        int[] out = new int[26 * 3];
        int k = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    out[k++] = dx;
                    out[k++] = dy;
                    out[k++] = dz;
                }
            }
        }
        return out;
    }

    private static List<Vec3> gridRoute(Vec3 a, Vec3 b, List<AABB> obstacles) {
        double minX = Math.min(a.x, b.x) - GRID_MARGIN;
        double minY = Math.min(a.y, b.y) - GRID_MARGIN;
        double minZ = Math.min(a.z, b.z) - GRID_MARGIN;
        double maxX = Math.max(a.x, b.x) + GRID_MARGIN;
        double maxY = Math.max(a.y, b.y) + GRID_MARGIN;
        double maxZ = Math.max(a.z, b.z) + GRID_MARGIN;

        double spanX = maxX - minX;
        double spanY = maxY - minY;
        double spanZ = maxZ - minZ;
        // Keep the search grid bounded: coarsen the cells for long links instead of allocating huge grids.
        double cell = GRID_CELL;
        int dimX, dimY, dimZ;
        while (true) {
            dimX = (int) Math.floor(spanX / cell) + 2;
            dimY = (int) Math.floor(spanY / cell) + 2;
            dimZ = (int) Math.floor(spanZ / cell) + 2;
            if ((long) dimX * dimY * dimZ <= MAX_GRID_CELLS || cell >= 2.0) break;
            cell *= 1.12;
        }
        double ox = Math.floor(minX / cell) * cell;
        double oy = Math.floor(minY / cell) * cell;
        double oz = Math.floor(minZ / cell) * cell;
        dimX = (int) Math.floor((maxX - ox) / cell) + 1;
        dimY = (int) Math.floor((maxY - oy) / cell) + 1;
        dimZ = (int) Math.floor((maxZ - oz) / cell) + 1;
        if (dimX <= 0 || dimY <= 0 || dimZ <= 0) return null;
        long totalLong = (long) dimX * dimY * dimZ;
        if (totalLong > MAX_GRID_CELLS) return null;
        int total = (int) totalLong;

        PointIndex index = new PointIndex(obstacles, 1.0);
        double[] cellX = new double[dimX];
        double[] cellY = new double[dimY];
        double[] cellZ = new double[dimZ];
        for (int i = 0; i < dimX; i++) cellX[i] = ox + (i + 0.5) * cell;
        for (int i = 0; i < dimY; i++) cellY[i] = oy + (i + 0.5) * cell;
        for (int i = 0; i < dimZ; i++) cellZ[i] = oz + (i + 0.5) * cell;

        byte[] blocked = new byte[total]; // 0 unknown, 1 free, 2 blocked
        int startNode = findFreeCellNear(a, index, cell, ox, oy, oz, dimX, dimY, dimZ, cellX, cellY, cellZ, blocked, obstacles);
        int endNode = findFreeCellNear(b, index, cell, ox, oy, oz, dimX, dimY, dimZ, cellX, cellY, cellZ, blocked, obstacles);
        if (startNode < 0 || endNode < 0) return null;

        double[] g = new double[total];
        java.util.Arrays.fill(g, Double.POSITIVE_INFINITY);
        int[] came = new int[total];
        java.util.Arrays.fill(came, -1);
        boolean[] closed = new boolean[total];
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        g[startNode] = 0;
        open.add(new Node(startNode, heuristic(startNode, endNode, dimY, dimZ, cell)));
        int expanded = 0;
        boolean found = false;
        while (!open.isEmpty()) {
            if ((expanded & 127) == 0) checkCancelled();
            Node cur = open.poll();
            if (closed[cur.id]) continue;
            closed[cur.id] = true;
            if (cur.id == endNode) {
                found = true;
                break;
            }
            if (++expanded > MAX_GRID_EXPANSIONS) break;
            int cz = cur.id % dimZ;
            int t = cur.id / dimZ;
            int cy = t % dimY;
            int cx = t / dimY;
            for (int k = 0; k < DIRS.length; k += 3) {
                int nx = cx + DIRS[k];
                int ny = cy + DIRS[k + 1];
                int nz = cz + DIRS[k + 2];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= dimX || ny >= dimY || nz >= dimZ) continue;
                int nid = (nx * dimY + ny) * dimZ + nz;
                if (closed[nid]) continue;
                if (!isCellFree(nid, nx, ny, nz, cell, ox, oy, oz, index, blocked)) continue;
                double stepCost = Math.sqrt(DIRS[k] * DIRS[k] + DIRS[k + 1] * DIRS[k + 1] + DIRS[k + 2] * DIRS[k + 2]) * cell;
                double ng = g[cur.id] + stepCost;
                if (ng < g[nid]) {
                    g[nid] = ng;
                    came[nid] = cur.id;
                    open.add(new Node(nid, ng + heuristic(nid, endNode, dimY, dimZ, cell)));
                }
            }
        }
        if (!found) return null;

        List<Vec3> raw = new ArrayList<>();
        int node = endNode;
        while (node >= 0) {
            int nz = node % dimZ;
            int t = node / dimZ;
            int ny = t % dimY;
            int nx = t / dimY;
            raw.add(new Vec3(cellX[nx], cellY[ny], cellZ[nz]));
            if (node == startNode) break;
            node = came[node];
        }
        java.util.Collections.reverse(raw);
        List<Vec3> path = new ArrayList<>(raw.size() + 2);
        path.add(a);
        path.addAll(raw);
        path.add(b);
        return stringPull(path, obstacles);
    }

    private static double heuristic(int from, int to, int dimY, int dimZ, double cell) {
        int fz = from % dimZ;
        int ft = from / dimZ;
        int fy = ft % dimY;
        int fx = ft / dimY;
        int tz = to % dimZ;
        int tt = to / dimZ;
        int ty = tt % dimY;
        int tx = tt / dimY;
        double dx = tx - fx;
        double dy = ty - fy;
        double dz = tz - fz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz) * cell;
    }

    /**
     * Finds a free grid cell near the given point whose centre has an unobstructed straight segment from it.
     * The stub endpoints can sit close to a surface, so the cell containing them may be only partially free.
     */
    private static int findFreeCellNear(Vec3 point, PointIndex index, double cell, double ox, double oy, double oz,
                                        int dimX, int dimY, int dimZ, double[] cellX, double[] cellY, double[] cellZ,
                                        byte[] blocked, List<AABB> obstacles) {
        int bx = (int) Math.floor((point.x - ox) / cell);
        int by = (int) Math.floor((point.y - oy) / cell);
        int bz = (int) Math.floor((point.z - oz) / cell);
        int best = -1;
        double bestDist = Double.POSITIVE_INFINITY;
        for (int r = 0; r <= 3 && best < 0; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) != r) continue;
                        int x = bx + dx, y = by + dy, z = bz + dz;
                        if (x < 0 || y < 0 || z < 0 || x >= dimX || y >= dimY || z >= dimZ) continue;
                        int id = (x * dimY + y) * dimZ + z;
                        if (!isCellFree(id, x, y, z, cell, ox, oy, oz, index, blocked)) continue;
                        Vec3 center = new Vec3(cellX[x], cellY[y], cellZ[z]);
                        double dist = center.distanceToSqr(point);
                        if (dist < bestDist && !segmentBlocked(point, center, obstacles)) {
                            bestDist = dist;
                            best = id;
                        }
                    }
                }
            }
        }
        return best;
    }

    private static boolean isCellFree(int id, int ix, int iy, int iz, double cell, double ox, double oy, double oz,
                                      PointIndex index, byte[] blocked) {
        byte b = blocked[id];
        if (b != 0) return b == 1;
        double x0 = ox + ix * cell;
        double y0 = oy + iy * cell;
        double z0 = oz + iz * cell;
        boolean free = !index.boxOverlaps(x0, y0, z0, x0 + cell, y0 + cell, z0 + cell);
        blocked[id] = (byte) (free ? 1 : 2);
        return free;
    }

    private static List<Vec3> stringPull(List<Vec3> points, List<AABB> obstacles) {
        List<Vec3> out = new ArrayList<>();
        out.add(points.get(0));
        int i = 0;
        while (i < points.size() - 1) {
            checkCancelled();
            int j = points.size() - 1;
            while (j > i + 1 && segmentBlocked(points.get(i), points.get(j), obstacles)) {
                j--;
            }
            out.add(points.get(j));
            i = j;
        }
        return out;
    }

    private static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    // --- geometry helpers ---------------------------------------------------------------------

    private static Vec3 normalizeOr(Vec3 v, Vec3 fallback) {
        double len = v.length();
        return len < 1e-9 ? fallback : v.scale(1.0 / len);
    }

    private static double polylineLength(List<Vec3> points) {
        double len = 0;
        for (int i = 1; i < points.size(); i++) len += points.get(i).distanceTo(points.get(i - 1));
        return len;
    }

    private static double sagFor(Vec3 a, Vec3 b) {
        double horiz = Math.sqrt((b.x - a.x) * (b.x - a.x) + (b.z - a.z) * (b.z - a.z));
        return 0.18 + 0.04 * horiz;
    }

    private static Vec3 sagControl(Vec3 a, Vec3 b) {
        return a.add(b).scale(0.5).subtract(0, sagFor(a, b), 0);
    }

    private static Vec3 bezier(Vec3 a, Vec3 c, Vec3 b, double t) {
        double u = 1 - t;
        return a.scale(u * u).add(c.scale(2 * u * t)).add(b.scale(t * t));
    }

    private static double sagCurveLength(Vec3 a, Vec3 b) {
        Vec3 c = sagControl(a, b);
        double len = 0;
        Vec3 prev = a;
        int samples = 128;
        for (int i = 1; i <= samples; i++) {
            Vec3 next = bezier(a, c, b, i / (double) samples);
            len += next.distanceTo(prev);
            prev = next;
        }
        return len;
    }

    private static void sampleSagCurve(Vec3 a, Vec3 b, int n, double[] xs, double[] ys, double[] zs) {
        Vec3 c = sagControl(a, b);
        int fine = 256;
        double[] cum = new double[fine + 1];
        Vec3 prev = a;
        for (int i = 1; i <= fine; i++) {
            Vec3 p = bezier(a, c, b, i / (double) fine);
            cum[i] = cum[i - 1] + p.distanceTo(prev);
            prev = p;
        }
        double total = cum[fine];
        int seg = 1;
        for (int k = 0; k <= n; k++) {
            double target = total * k / n;
            while (seg < fine && cum[seg] < target) seg++;
            double c0 = cum[seg - 1];
            double c1 = cum[seg];
            double frac = c1 > c0 ? (target - c0) / (c1 - c0) : 0;
            double t = ((seg - 1) + frac) / fine;
            Vec3 p = bezier(a, c, b, t);
            xs[k] = p.x;
            ys[k] = p.y;
            zs[k] = p.z;
        }
        xs[0] = a.x;
        ys[0] = a.y;
        zs[0] = a.z;
        xs[n] = b.x;
        ys[n] = b.y;
        zs[n] = b.z;
    }

    private static void samplePolyline(List<Vec3> points, int n, double[] xs, double[] ys, double[] zs) {
        int m = points.size();
        double[] cum = new double[m];
        for (int i = 1; i < m; i++) {
            cum[i] = cum[i - 1] + points.get(i).distanceTo(points.get(i - 1));
        }
        double total = cum[m - 1];
        if (total < 1e-9) {
            Vec3 p = points.get(0);
            for (int k = 0; k <= n; k++) {
                xs[k] = p.x;
                ys[k] = p.y;
                zs[k] = p.z;
            }
            return;
        }
        int seg = 1;
        for (int k = 0; k <= n; k++) {
            double target = total * k / n;
            while (seg < m - 1 && cum[seg] < target) seg++;
            Vec3 p0 = points.get(seg - 1);
            Vec3 p1 = points.get(seg);
            double c0 = cum[seg - 1];
            double c1 = cum[seg];
            double frac = c1 > c0 ? (target - c0) / (c1 - c0) : 0;
            xs[k] = p0.x + (p1.x - p0.x) * frac;
            ys[k] = p0.y + (p1.y - p0.y) * frac;
            zs[k] = p0.z + (p1.z - p0.z) * frac;
        }
        Vec3 last = points.get(m - 1);
        Vec3 first = points.get(0);
        xs[0] = first.x;
        ys[0] = first.y;
        zs[0] = first.z;
        xs[n] = last.x;
        ys[n] = last.y;
        zs[n] = last.z;
    }

    private static boolean segmentBlocked(Vec3 a, Vec3 b, List<AABB> boxes) {
        for (AABB box : boxes) {
            if (segmentHitsBox(a, b, box)) return true;
        }
        return false;
    }

    private static boolean segmentHitsBox(Vec3 a, Vec3 b, AABB box) {
        double minX = Math.min(a.x, b.x), maxX = Math.max(a.x, b.x);
        double minY = Math.min(a.y, b.y), maxY = Math.max(a.y, b.y);
        double minZ = Math.min(a.z, b.z), maxZ = Math.max(a.z, b.z);
        if (maxX < box.minX || minX > box.maxX || maxY < box.minY || minY > box.maxY || maxZ < box.minZ || minZ > box.maxZ) {
            return false;
        }
        double[] o = {a.x, a.y, a.z};
        double[] d = {b.x - a.x, b.y - a.y, b.z - a.z};
        double[] lo = {box.minX, box.minY, box.minZ};
        double[] hi = {box.maxX, box.maxY, box.maxZ};
        double tMin = 0.0;
        double tMax = 1.0;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1e-12) {
                if (o[axis] <= lo[axis] || o[axis] >= hi[axis]) return false;
            } else {
                double t1 = (lo[axis] - o[axis]) / d[axis];
                double t2 = (hi[axis] - o[axis]) / d[axis];
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tMin) tMin = t1;
                if (t2 < tMax) tMax = t2;
                if (tMin >= tMax) return false;
            }
        }
        return true;
    }

    // --- rope solver --------------------------------------------------------------------------

    private static void solveDistance(double[] xs, double[] ys, double[] zs, int i, int n, double rest) {
        int j = i + 1;
        double dx = xs[j] - xs[i];
        double dy = ys[j] - ys[i];
        double dz = zs[j] - zs[i];
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-9) return;
        double diff = (len - rest) / len;
        boolean fixI = i == 0;
        boolean fixJ = j == n;
        if (fixI && fixJ) return;
        if (fixI) {
            xs[j] -= dx * diff;
            ys[j] -= dy * diff;
            zs[j] -= dz * diff;
        } else if (fixJ) {
            xs[i] += dx * diff;
            ys[i] += dy * diff;
            zs[i] += dz * diff;
        } else {
            double half = diff * 0.5;
            xs[i] += dx * half;
            ys[i] += dy * half;
            zs[i] += dz * half;
            xs[j] -= dx * half;
            ys[j] -= dy * half;
            zs[j] -= dz * half;
        }
    }

    /**
     * Checks the midpoint of every rope segment and nudges its endpoints out if the straight chord cuts
     * through an obstacle corner. Without this a segment between two particles hugging adjacent faces can
     * clip the corner between them even though both particles themselves are clear.
     */
    private static void resolveSegmentMidpoints(double[] xs, double[] ys, double[] zs, int n, PointIndex index, double[] mid) {
        for (int i = 0; i < n; i++) {
            int j = i + 1;
            double mx = (xs[i] + xs[j]) * 0.5;
            double my = (ys[i] + ys[j]) * 0.5;
            double mz = (zs[i] + zs[j]) * 0.5;
            mid[0] = mx;
            mid[1] = my;
            mid[2] = mz;
            if (!index.pushOutPoint(mid)) continue;
            double dx = mid[0] - mx;
            double dy = mid[1] - my;
            double dz = mid[2] - mz;
            boolean fixI = i == 0;
            boolean fixJ = j == n;
            if (fixI && fixJ) continue;
            if (fixI) {
                xs[j] += dx;
                ys[j] += dy;
                zs[j] += dz;
            } else if (fixJ) {
                xs[i] += dx;
                ys[i] += dy;
                zs[i] += dz;
            } else {
                xs[i] += dx * 0.5;
                ys[i] += dy * 0.5;
                zs[i] += dz * 0.5;
                xs[j] += dx * 0.5;
                ys[j] += dy * 0.5;
                zs[j] += dz * 0.5;
            }
        }
    }

    private static void smooth(double[] xs, double[] ys, double[] zs, int n) {
        if (n < 3) return;
        double[] px = new double[n + 1];
        double[] py = new double[n + 1];
        double[] pz = new double[n + 1];
        System.arraycopy(xs, 0, px, 0, n + 1);
        System.arraycopy(ys, 0, py, 0, n + 1);
        System.arraycopy(zs, 0, pz, 0, n + 1);
        for (int i = 1; i < n; i++) {
            xs[i] = px[i] * 0.5 + (px[i - 1] + px[i + 1]) * 0.25;
            ys[i] = py[i] * 0.5 + (py[i - 1] + py[i + 1]) * 0.25;
            zs[i] = pz[i] * 0.5 + (pz[i - 1] + pz[i + 1]) * 0.25;
        }
    }

    private record Node(int id, double f) {}

    /**
     * Uniform-cell lookup of obstacle AABBs. Cells hold references to every box overlapping them, so a
     * query only tests the handful of boxes in the queried cell(s).
     */
    private static final class PointIndex {
        private final double originX;
        private final double originY;
        private final double originZ;
        private final double cellSize;
        private final int dimX;
        private final int dimY;
        private final int dimZ;
        @SuppressWarnings("unchecked")
        private final List<AABB>[] cells;
        private final double[] singleX = new double[1];
        private final double[] singleY = new double[1];
        private final double[] singleZ = new double[1];

        @SuppressWarnings("unchecked")
        PointIndex(List<AABB> boxes, double cellSize) {
            this.cellSize = cellSize;
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (AABB box : boxes) {
                minX = Math.min(minX, box.minX);
                minY = Math.min(minY, box.minY);
                minZ = Math.min(minZ, box.minZ);
                maxX = Math.max(maxX, box.maxX);
                maxY = Math.max(maxY, box.maxY);
                maxZ = Math.max(maxZ, box.maxZ);
            }
            if (!Double.isFinite(minX)) {
                originX = originY = originZ = 0;
                dimX = dimY = dimZ = 0;
                cells = (List<AABB>[]) new List[0];
                return;
            }
            originX = Math.floor(minX / cellSize) * cellSize;
            originY = Math.floor(minY / cellSize) * cellSize;
            originZ = Math.floor(minZ / cellSize) * cellSize;
            dimX = Math.max(1, (int) Math.floor((maxX - originX) / cellSize) + 1);
            dimY = Math.max(1, (int) Math.floor((maxY - originY) / cellSize) + 1);
            dimZ = Math.max(1, (int) Math.floor((maxZ - originZ) / cellSize) + 1);
            cells = (List<AABB>[]) new List[dimX * dimY * dimZ];
            for (AABB box : boxes) {
                int x0 = cellX(box.minX), x1 = cellX(box.maxX);
                int y0 = cellY(box.minY), y1 = cellY(box.maxY);
                int z0 = cellZ(box.minZ), z1 = cellZ(box.maxZ);
                for (int x = Math.max(0, x0); x <= Math.min(dimX - 1, x1); x++) {
                    for (int y = Math.max(0, y0); y <= Math.min(dimY - 1, y1); y++) {
                        for (int z = Math.max(0, z0); z <= Math.min(dimZ - 1, z1); z++) {
                            int idx = (x * dimY + y) * dimZ + z;
                            List<AABB> list = cells[idx];
                            if (list == null) {
                                list = new ArrayList<>(4);
                                cells[idx] = list;
                            }
                            list.add(box);
                        }
                    }
                }
            }
        }

        private int cellX(double x) {
            return (int) Math.floor((x - originX) / cellSize);
        }

        private int cellY(double y) {
            return (int) Math.floor((y - originY) / cellSize);
        }

        private int cellZ(double z) {
            return (int) Math.floor((z - originZ) / cellSize);
        }

        /** True when any obstacle box overlaps the open axis-aligned cube (strict overlap). */
        boolean boxOverlaps(double x0, double y0, double z0, double x1, double y1, double z1) {
            if (dimX == 0) return false;
            int cx0 = Math.max(0, cellX(x0)), cx1 = Math.min(dimX - 1, cellX(x1));
            int cy0 = Math.max(0, cellY(y0)), cy1 = Math.min(dimY - 1, cellY(y1));
            int cz0 = Math.max(0, cellZ(z0)), cz1 = Math.min(dimZ - 1, cellZ(z1));
            for (int x = cx0; x <= cx1; x++) {
                for (int y = cy0; y <= cy1; y++) {
                    for (int z = cz0; z <= cz1; z++) {
                        List<AABB> list = cells[(x * dimY + y) * dimZ + z];
                        if (list == null) continue;
                        for (AABB b : list) {
                            if (b.maxX > x0 && b.minX < x1
                                    && b.maxY > y0 && b.minY < y1
                                    && b.maxZ > z0 && b.minZ < z1) {
                                return true;
                            }
                        }
                    }
                }
            }
            return false;
        }

        /** Pushes a standalone point out of any inflated box; returns true when it was moved. */
        boolean pushOutPoint(double[] p) {
            if (dimX == 0) return false;
            singleX[0] = p[0];
            singleY[0] = p[1];
            singleZ[0] = p[2];
            pushOut(singleX, singleY, singleZ, 0);
            double dx = singleX[0] - p[0];
            double dy = singleY[0] - p[1];
            double dz = singleZ[0] - p[2];
            if (dx * dx + dy * dy + dz * dz < 1e-16) return false;
            p[0] = singleX[0];
            p[1] = singleY[0];
            p[2] = singleZ[0];
            return true;
        }

        /** True when the point is not strictly inside any inflated obstacle box. */
        private boolean isFreePoint(double x, double y, double z) {
            if (dimX == 0) return true;
            int cx = cellX(x), cy = cellY(y), cz = cellZ(z);
            if (cx < 0 || cy < 0 || cz < 0 || cx >= dimX || cy >= dimY || cz >= dimZ) return true;
            List<AABB> list = cells[(cx * dimY + cy) * dimZ + cz];
            if (list == null) return true;
            for (AABB b : list) {
                if (x > b.minX && x < b.maxX && y > b.minY && y < b.maxY && z > b.minZ && z < b.maxZ) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Pushes particle {@code i} out of any inflated obstacle box. The nearest faces are tried first, but a
         * face that lands inside a neighbouring box (e.g. the seam between two stacked solid blocks) is skipped
         * so the particle exits the union of obstacles instead of ping-ponging between inflated boxes.
         */
        void pushOut(double[] xs, double[] ys, double[] zs, int i) {
            if (dimX == 0) return;
            double[] depth = new double[6];
            double[] candX = new double[6];
            double[] candY = new double[6];
            double[] candZ = new double[6];
            for (int pass = 0; pass < 4; pass++) {
                double x = xs[i], y = ys[i], z = zs[i];
                int cx = cellX(x), cy = cellY(y), cz = cellZ(z);
                if (cx < 0 || cy < 0 || cz < 0 || cx >= dimX || cy >= dimY || cz >= dimZ) return;
                List<AABB> list = cells[(cx * dimY + cy) * dimZ + cz];
                if (list == null) return;
                boolean moved = false;
                for (AABB b : list) {
                    x = xs[i];
                    y = ys[i];
                    z = zs[i];
                    if (x <= b.minX || x >= b.maxX || y <= b.minY || y >= b.maxY || z <= b.minZ || z >= b.maxZ) continue;

                    // 0: x -> minX, 1: x -> maxX, 2: y -> minY, 3: y -> maxY, 4: z -> minZ, 5: z -> maxZ
                    depth[0] = x - b.minX;
                    depth[1] = b.maxX - x;
                    depth[2] = y - b.minY;
                    depth[3] = b.maxY - y;
                    depth[4] = z - b.minZ;
                    depth[5] = b.maxZ - z;
                    for (int f = 0; f < 6; f++) {
                        candX[f] = x;
                        candY[f] = y;
                        candZ[f] = z;
                    }
                    candX[0] = b.minX;
                    candX[1] = b.maxX;
                    candY[2] = b.minY;
                    candY[3] = b.maxY;
                    candZ[4] = b.minZ;
                    candZ[5] = b.maxZ;

                    boolean resolved = false;
                    for (int k = 0; k < 6; k++) {
                        int best = -1;
                        double bestDepth = Double.POSITIVE_INFINITY;
                        for (int f = 0; f < 6; f++) {
                            if (depth[f] < bestDepth) {
                                bestDepth = depth[f];
                                best = f;
                            }
                        }
                        if (best < 0) break;
                        if (isFreePoint(candX[best], candY[best], candZ[best])) {
                            xs[i] = candX[best];
                            ys[i] = candY[best];
                            zs[i] = candZ[best];
                            resolved = true;
                            break;
                        }
                        depth[best] = Double.POSITIVE_INFINITY;
                    }
                    if (!resolved) {
                        // Boxed in from every side (very rare): fall back to the nearest face; outer passes
                        // will keep resolving until a free point is found or the particle stops moving.
                        int best = 0;
                        for (int f = 1; f < 6; f++) {
                            if (depth[f] < depth[best]) best = f;
                        }
                        xs[i] = candX[best];
                        ys[i] = candY[best];
                        zs[i] = candZ[best];
                    }
                    moved = true;
                }
                if (!moved) return;
            }
        }
    }
}
