package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.client.DcosFs;
import com.createdatacenters.content.server.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Server-side persistent store for per-device DCOS filesystems. Every laptop and every assembled
 * server gets its own simulated filesystem saved as an NBT file under
 * {@code <world>/create_datacenters/fs/<key>.dat}. The filesystem instance is shared between all
 * players and SSH sessions and saved on every mutation.
 */
public final class DcosFsStore {
    private DcosFsStore() {}

    private static final Map<String, DcosFs> CACHE = new ConcurrentHashMap<>();

    /** Debounced background persistence: bulk operations never compress NBT on the server thread. */
    private static final ScheduledExecutorService SAVER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dcos-fs-saver");
        t.setDaemon(true);
        return t;
    });
    private static final Map<String, ScheduledFuture<?>> PENDING_SAVES = new ConcurrentHashMap<>();
    private static final long SAVE_DELAY_MS = 250L;

    private static String cacheKey(MinecraftServer server, String key) {
        return dir(server).toAbsolutePath() + "|" + key;
    }

    private static void scheduleSave(MinecraftServer server, String key, DcosFs fs) {
        String cacheKey = cacheKey(server, key);
        PENDING_SAVES.compute(cacheKey, (k, existing) -> {
            if (existing != null && !existing.isDone()) return existing;
            return SAVER.schedule(() -> {
                PENDING_SAVES.remove(k);
                save(server, key, fs);
            }, SAVE_DELAY_MS, TimeUnit.MILLISECONDS);
        });
    }

    private static String sanitize(String s) {
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static String laptopKey(ServerLevel level, BlockPos pos) {
        return "laptop_" + sanitize(level.dimension().location().toString()) + "_"
                + pos.getX() + "_" + pos.getY() + "_" + pos.getZ();
    }

    public static String serverKey(ServerData data) {
        return "server_" + sanitize(data.deviceId());
    }

    public static String pcKey(ServerLevel level, BlockPos pos) {
        return "pc_" + sanitize(level.dimension().location().toString()) + "_"
                + pos.getX() + "_" + pos.getY() + "_" + pos.getZ();
    }

    public static DcosFs forPc(ServerLevel level, BlockPos pos) {
        return get(level.getServer(), pcKey(level, pos));
    }

    public static DcosFs forLaptop(ServerLevel level, BlockPos pos) {
        return get(level.getServer(), laptopKey(level, pos));
    }

    public static DcosFs forServer(ServerLevel level, ServerData data) {
        return get(level.getServer(), serverKey(data));
    }

    private static Path dir(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("create_datacenters").resolve("fs");
    }

    private static DcosFs get(MinecraftServer server, String key) {
        Path dir = dir(server);
        return CACHE.computeIfAbsent(cacheKey(server, key), k -> loadOrCreate(server, key, dir));
    }

    private static DcosFs loadOrCreate(MinecraftServer server, String key, Path dir) {
        Path file = dir.resolve(key + ".dat");
        DcosFs fs;
        if (Files.isRegularFile(file)) {
            try {
                CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                fs = DcosFs.create();
                fs.loadFromTag(tag);
            } catch (Exception e) {
                CreateDatacenters.LOGGER.warn("Failed to read DCOS filesystem {}: {}", file, e.toString());
                fs = DcosFs.create();
            }
        } else {
            fs = DcosFs.create();
        }
        final DcosFs result = fs;
        result.setBlobRoot(dir.resolve("blobs").resolve(sanitize(key)));
        result.setChangeListener(() -> scheduleSave(server, key, result));
        if (!Files.isRegularFile(file)) {
            save(server, key, result);
        }
        return result;
    }

    public static synchronized void save(MinecraftServer server, String key, DcosFs fs) {
        try {
            Path dir = dir(server);
            Files.createDirectories(dir);
            Path file = dir.resolve(key + ".dat");
            Path tmp = dir.resolve(key + ".dat.tmp");
            NbtIo.writeCompressed(fs.toTag(), tmp);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            CreateDatacenters.LOGGER.error("Failed to save DCOS filesystem {}: {}", key, e.toString());
        }
    }

    /** Saves all cached filesystems and drops references (server stopping). */
    public static synchronized void flushAndClear(MinecraftServer server) {
        String baseDir = dir(server).toAbsolutePath().toString();
        for (Map.Entry<String, ScheduledFuture<?>> e : PENDING_SAVES.entrySet()) {
            if (!e.getKey().startsWith(baseDir)) continue;
            ScheduledFuture<?> f = e.getValue();
            if (f != null) f.cancel(false);
            PENDING_SAVES.remove(e.getKey());
        }
        for (Map.Entry<String, DcosFs> e : CACHE.entrySet()) {
            int sep = e.getKey().lastIndexOf('|');
            if (sep < 0) continue;
            String base = e.getKey().substring(0, sep);
            if (!base.startsWith(baseDir)) continue;
            String key = e.getKey().substring(sep + 1);
            save(server, key, e.getValue());
        }
        CACHE.clear();
    }
}
