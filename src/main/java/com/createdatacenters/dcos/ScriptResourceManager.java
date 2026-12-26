package com.createdatacenters.dcos;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tracks the real runtime consumption of DCOS scripts (Python/Lua processes, REPL commands and
 * foreground pipeline commands) and enforces the hidden host RAM/core budget.
 *
 * <p>Installed hardware modules never reserve resources: an idle server consumes 0. Only actually
 * running scripts consume budget: memory is measured from allocations made by the script thread
 * (with explicit guards before large single allocations) and CPU load from the script thread's CPU
 * time. When the summed consumption exceeds a configured limit, the device that caused the excess
 * is powered off (server) or its terminal session reset (laptop); if still over, the devices with
 * the largest consumption are killed until the total fits.</p>
 */
public final class ScriptResourceManager {
    private ScriptResourceManager() {}

    public record Target(ServerLevel level, BlockPos pos, int slot, boolean laptop) {
        public String key() {
            return (laptop ? "laptop|" : "server|") + level.dimension().location() + "|"
                    + (pos == null ? 0 : pos.asLong()) + "|" + slot;
        }
    }

    public static final class ResourceLimitExceeded extends RuntimeException {
        public ResourceLimitExceeded() {
            super(null, null, false, false);
        }
    }

    public static final class Lease {
        final Target target;
        final Thread thread;
        final long threadId;
        final long baseAllocated;
        final long baseCpu;
        final Lease previous;
        long lastNanos;
        long lastAllocated;
        long lastCpu;
        long memoryBytes;
        long manualBytes;
        long millicores;
        int beatCounter;
        volatile boolean active = true;

        Lease(Target target, Lease previous) {
            this.target = target;
            this.thread = Thread.currentThread();
            this.threadId = thread.getId();
            this.previous = previous;
            this.baseAllocated = threadAllocated(threadId);
            this.baseCpu = threadCpu(threadId);
            this.lastAllocated = baseAllocated;
            this.lastCpu = baseCpu;
            this.lastNanos = System.nanoTime();
        }
    }

    private static final List<Lease> LEASES = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<Lease> CURRENT = new ThreadLocal<>();
    private static final ThreadMXBean MX = ManagementFactory.getThreadMXBean();
    private static final Method METHOD_ALLOCATED = findAllocatedMethod();

    private static Method findAllocatedMethod() {
        try {
            Class<?> cls = Class.forName("com.sun.management.ThreadMXBean");
            Method m = cls.getMethod("getThreadAllocatedBytes", long.class);
            try {
                MX.getClass().getMethod("setThreadAllocatedMemoryEnabled", boolean.class).invoke(MX, true);
            } catch (Throwable ignored) {
            }
            return m;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long threadAllocated(long threadId) {
        if (METHOD_ALLOCATED == null) return 0L;
        try {
            Object v = METHOD_ALLOCATED.invoke(MX, threadId);
            return v instanceof Long l && l > 0 ? l : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static long threadCpu(long threadId) {
        try {
            long v = MX.getThreadCpuTime(threadId);
            return Math.max(0L, v);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static Lease attach(Object targetObj) {
        if (!(targetObj instanceof Target target)) return null;
        Lease prev = CURRENT.get();
        Lease lease = new Lease(target, prev);
        CURRENT.set(lease);
        LEASES.add(lease);
        return lease;
    }

    public static void detach(Lease lease) {
        if (lease == null) return;
        lease.active = false;
        LEASES.remove(lease);
        Lease cur = CURRENT.get();
        if (cur == lease) {
            if (lease.previous != null) CURRENT.set(lease.previous);
            else CURRENT.remove();
        }
    }

    /** Called frequently from interpreter loops; samples and enforces at most every ~25 ms. */
    public static void heartbeat() {
        Lease l = CURRENT.get();
        if (l == null || !l.active) return;
        if ((++l.beatCounter & 63) != 0) return;
        long now = System.nanoTime();
        if (now - l.lastNanos < 25_000_000L) return;
        sampleLease(l);
        evaluate(l.target);
        if (!l.active) throw new ResourceLimitExceeded();
    }

    /** Pre-check a large allocation (bytes) before the JVM actually allocates it. */
    public static void preAllocate(long bytes) {
        Lease l = CURRENT.get();
        if (l == null || !l.active || bytes <= 0) return;
        if (bytes > (1L << 50)) bytes = 1L << 50;
        synchronized (l) {
            l.manualBytes = Long.MAX_VALUE - l.manualBytes < bytes ? Long.MAX_VALUE : l.manualBytes + bytes;
            long now = System.nanoTime();
            if (now - l.lastNanos >= 10_000_000L) sampleLease(l);
            l.memoryBytes = Math.max(l.memoryBytes, l.manualBytes);
        }
        evaluate(l.target);
        if (!l.active) throw new ResourceLimitExceeded();
    }

    private static void sampleLease(Lease l) {
        if (!l.active) return;
        long now = System.nanoTime();
        long allocated = threadAllocated(l.threadId);
        long cpu = threadCpu(l.threadId);
        synchronized (l) {
            long deltaWall = now - l.lastNanos;
            long deltaCpu = Math.max(0L, cpu - l.lastCpu);
            if (deltaWall > 0) {
                double cores = Math.min(1.0, deltaCpu / (double) deltaWall);
                l.millicores = Math.round(cores * 1000.0);
            }
            long sinceStart = allocated >= l.baseAllocated ? allocated - l.baseAllocated : 0L;
            l.memoryBytes = Math.max(l.manualBytes, sinceStart);
            l.lastNanos = now;
            l.lastCpu = cpu;
            l.lastAllocated = allocated;
        }
    }

    private static boolean overLimit(long memBytes, long millicores, long maxMemBytes, long maxMc) {
        return (maxMemBytes > 0 && maxMemBytes != Long.MAX_VALUE && memBytes > maxMemBytes)
                || (maxMc > 0 && maxMc != Long.MAX_VALUE && millicores > maxMc);
    }

    private static Map<String, long[]> groupedUsage() {
        Map<String, long[]> out = new LinkedHashMap<>();
        Map<String, Target> targets = new HashMap<>();
        for (Lease l : LEASES) {
            if (!l.active) continue;
            String key = l.target.key();
            long[] u = out.computeIfAbsent(key, k -> new long[2]);
            synchronized (l) {
                u[0] += l.memoryBytes;
                u[1] += l.millicores;
            }
        }
        return out;
    }

    private static Target targetForKey(String key) {
        for (Lease l : LEASES) {
            if (l.active && l.target.key().equals(key)) return l.target;
        }
        return null;
    }

    private static void evaluate(Target culprit) {
        int maxRamMb = DcosConfig.maxTotalRamMb();
        int maxCores = DcosConfig.maxTotalCores();
        if (maxRamMb <= 0 && maxCores <= 0) return;
        long maxMem = maxRamMb > 0 ? (long) maxRamMb * 1024L * 1024L : Long.MAX_VALUE;
        long maxMc = maxCores > 0 ? (long) maxCores * 1000L : Long.MAX_VALUE;

        if (!overLimit(totalMemory(), totalMillicores(), maxMem, maxMc)) return;
        if (culprit != null) {
            boolean has = false;
            for (Lease l : LEASES) if (l.active && l.target.key().equals(culprit.key())) { has = true; break; }
            if (has) killTarget(culprit);
            if (!overLimit(totalMemory(), totalMillicores(), maxMem, maxMc)) return;
        }
        int guard = 0;
        while (overLimit(totalMemory(), totalMillicores(), maxMem, maxMc) && guard++ < 1000) {
            Map<String, long[]> usage = groupedUsage();
            String bestKey = null;
            double best = -1;
            for (Map.Entry<String, long[]> e : usage.entrySet()) {
                double score = 0;
                if (maxMem != Long.MAX_VALUE) score += e.getValue()[0] / (double) maxMem;
                if (maxMc != Long.MAX_VALUE) score += e.getValue()[1] / (double) maxMc;
                if (score > best) {
                    best = score;
                    bestKey = e.getKey();
                }
            }
            if (bestKey == null) break;
            Target t = targetForKey(bestKey);
            if (t == null) break;
            killTarget(t);
        }
    }

    private static long totalMemory() {
        long sum = 0;
        for (Lease l : LEASES) {
            if (!l.active) continue;
            synchronized (l) {
                sum = Long.MAX_VALUE - sum < l.memoryBytes ? Long.MAX_VALUE : sum + l.memoryBytes;
            }
        }
        return sum;
    }

    private static long totalMillicores() {
        long sum = 0;
        for (Lease l : LEASES) {
            if (!l.active) continue;
            synchronized (l) {
                sum += l.millicores;
            }
        }
        return sum;
    }

    private static void killTarget(Target target) {
        String key = target.key();
        List<Lease> victims = new ArrayList<>();
        for (Lease l : LEASES) {
            if (l.active && l.target.key().equals(key)) {
                l.active = false;
                victims.add(l);
                LEASES.remove(l);
            }
        }
        for (Lease l : victims) {
            if (l.thread != null && l.thread != Thread.currentThread()) l.thread.interrupt();
        }
        if (target.laptop()) {
            DcosServerSessions.reset(target.level(), target.pos());
        } else {
            ServerResourceManager.forcePowerOff(target.level(), target.pos(), target.slot());
        }
    }

    /** Drop usage of a device without killing anything (normal power-off / reset). */
    public static void dropServer(ServerLevel level, BlockPos pos, int slot) {
        if (level == null) return;
        String prefix = "server|" + level.dimension().location() + "|" + (pos == null ? 0 : pos.asLong()) + "|" + slot;
        for (Lease l : LEASES) {
            if (l.target.key().equals(prefix)) {
                l.active = false;
                LEASES.remove(l);
            }
        }
    }

    public static void dropLaptop(ServerLevel level, BlockPos pos) {
        if (level == null) return;
        String key = "laptop|" + level.dimension().location() + "|" + (pos == null ? 0 : pos.asLong()) + "|-1";
        for (Lease l : LEASES) {
            if (l.target.key().equals(key)) {
                l.active = false;
                LEASES.remove(l);
            }
        }
    }

    public static void clearAll() {
        for (Lease l : LEASES) {
            l.active = false;
        }
        LEASES.clear();
    }

    /** Server tick hook: sample all active scripts and enforce limits. */
    public static void tick(MinecraftServer server) {
        if (LEASES.isEmpty()) return;
        for (Lease l : LEASES) sampleLease(l);
        evaluate(null);
    }
}
