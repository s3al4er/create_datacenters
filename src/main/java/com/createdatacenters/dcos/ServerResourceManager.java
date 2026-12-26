package com.createdatacenters.dcos;

import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlockEntity;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.content.server.ServerPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Hidden host resource accounting for all powered-on servers.
 *
 * <p>Each powered-on server consumes 1 GiB of the real RAM budget per installed 64 GB RAM module
 * and 500 millicores per installed EPYC socket. When the total exceeds the configured limit, the
 * server that caused the overflow is powered off first; if the total is still over the limit the
 * fattest remaining servers are powered off one by one until the total fits. The limits are never
 * exposed to players; large hardware builds remain fully installable.</p>
 */
public final class ServerResourceManager {
    private ServerResourceManager() {}

    public static final int RAM_MB_PER_MODULE = 1024;
    public static final int MILLICORES_PER_CPU_SOCKET = 500;
    private static final String DATA_NAME = "create_datacenters_powered_servers";

    public record Ref(ServerLevel level, BlockPos pos, int slot) {}

    public record Result(boolean culpritKilled, List<Ref> killed) {
        public boolean anyKilled() {
            return !killed.isEmpty();
        }
    }

    public record Entry(String dimension, BlockPos pos, int slot, int ramMb, int millicores) {}

    public static int ramMb(ServerData data) {
        return Math.max(1, data.get(ServerPart.RAM)) * RAM_MB_PER_MODULE;
    }

    public static int millicores(ServerData data) {
        return Math.max(1, data.get(ServerPart.CPU)) * MILLICORES_PER_CPU_SOCKET;
    }

    public static String key(Level level, BlockPos pos, int slot) {
        return level.dimension().location() + "|" + pos.asLong() + "|" + slot;
    }

    public static final class PoweredServers extends SavedData {
        final Map<String, Entry> entries = new LinkedHashMap<>();

        static PoweredServers load(CompoundTag tag, HolderLookup.Provider registries) {
            PoweredServers data = new PoweredServers();
            ListTag list = tag.getList("servers", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag c = list.getCompound(i);
                String dim = c.getString("dim");
                BlockPos pos = new BlockPos(c.getInt("x"), c.getInt("y"), c.getInt("z"));
                int slot = c.getInt("slot");
                data.entries.put(dim + "|" + pos.asLong() + "|" + slot,
                        new Entry(dim, pos, slot, c.getInt("ramMb"), c.getInt("millicores")));
            }
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            ListTag list = new ListTag();
            for (Entry e : entries.values()) {
                CompoundTag c = new CompoundTag();
                c.putString("dim", e.dimension());
                c.putInt("x", e.pos().getX());
                c.putInt("y", e.pos().getY());
                c.putInt("z", e.pos().getZ());
                c.putInt("slot", e.slot());
                c.putInt("ramMb", e.ramMb());
                c.putInt("millicores", e.millicores());
                list.add(c);
            }
            tag.put("servers", list);
            return tag;
        }
    }

    private static PoweredServers data(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        return overworld.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(PoweredServers::new, PoweredServers::load, null), DATA_NAME);
    }

    /** Registers a powered-on server (or removes it when off) and enforces the hidden budget. */
    public static Result registerAndEnforce(ServerLevel level, BlockPos pos, int slot, ServerData data) {
        if (!data.isOn()) {
            leave(level, pos, slot);
            return new Result(false, List.of());
        }
        PoweredServers dataStore = data(level.getServer());
        String key = key(level, pos, slot);
        dataStore.entries.put(key, new Entry(level.dimension().location().toString(), pos.immutable(), slot,
                ramMb(data), millicores(data)));
        dataStore.setDirty();
        return enforce(level.getServer(), new Ref(level, pos.immutable(), slot));
    }

    public static Result refresh(ServerLevel level, BlockPos pos, int slot, ServerData data) {
        return registerAndEnforce(level, pos, slot, data);
    }

    public static void leave(Level level, BlockPos pos, int slot) {
        if (level == null || level.isClientSide || level.getServer() == null) return;
        PoweredServers dataStore = data(level.getServer());
        if (dataStore.entries.remove(key(level, pos, slot)) != null) dataStore.setDirty();
    }

    public static void leaveRack(ServerLevel level, BlockPos rackPos) {
        PoweredServers dataStore = data(level.getServer());
        boolean changed = false;
        String dim = level.dimension().location().toString();
        String prefix = dim + "|" + rackPos.asLong() + "|";
        changed = dataStore.entries.keySet().removeIf(k -> k.startsWith(prefix));
        if (changed) dataStore.setDirty();
    }

    private static long[] totals(PoweredServers dataStore) {
        long ram = 0, cores = 0;
        for (Entry e : dataStore.entries.values()) {
            ram += e.ramMb();
            cores += e.millicores();
        }
        return new long[]{ram, cores};
    }

    private static boolean over(long ram, long cores, int maxRamMb, long maxMillicores) {
        return (maxRamMb > 0 && ram > maxRamMb) || (maxMillicores > 0 && cores > maxMillicores);
    }

    /** Powers off the culprit first, then fattest servers until the hidden budget is respected. */
    public static Result enforce(MinecraftServer server, @Nullable Ref culprit) {
        PoweredServers dataStore = data(server);
        int maxRamMb = DcosConfig.maxTotalRamMb();
        int maxCores = DcosConfig.maxTotalCores();
        long maxMillicores = (long) maxCores * 1000L;
        if (maxRamMb <= 0 && maxCores <= 0) return new Result(false, List.of());

        List<Ref> killed = new ArrayList<>();
        boolean culpritKilled = false;
        if (!over(totals(dataStore)[0], totals(dataStore)[1], maxRamMb, maxMillicores)) {
            return new Result(false, List.of());
        }

        if (culprit != null) {
            String ck = key(culprit.level(), culprit.pos(), culprit.slot());
            Entry ce = dataStore.entries.get(ck);
            if (ce != null) {
                powerOff(server, dataStore, ck, ce);
                killed.add(new Ref(culprit.level(), culprit.pos(), culprit.slot()));
                culpritKilled = true;
            }
            long[] t = totals(dataStore);
            if (!over(t[0], t[1], maxRamMb, maxMillicores)) {
                return new Result(culpritKilled, killed);
            }
        }

        int guard = 0;
        while (over(totals(dataStore)[0], totals(dataStore)[1], maxRamMb, maxMillicores) && guard++ < 10000) {
            Entry fattestKey = null;
            String fattestScore = null;
            double best = -1;
            for (Map.Entry<String, Entry> e : dataStore.entries.entrySet()) {
                Entry en = e.getValue();
                double score = 0;
                if (maxRamMb > 0) score += en.ramMb() / (double) maxRamMb;
                if (maxCores > 0) score += en.millicores() / (double) maxMillicores;
                if (score > best) {
                    best = score;
                    fattestKey = en;
                    fattestScore = e.getKey();
                }
            }
            if (fattestKey == null) break;
            powerOff(server, dataStore, fattestScore, fattestKey);
            ServerLevel lvl = dimensionLevel(server, fattestKey.dimension());
            if (lvl != null) killed.add(new Ref(lvl, fattestKey.pos(), fattestKey.slot()));
        }
        return new Result(culpritKilled, killed);
    }

    private static ServerLevel dimensionLevel(MinecraftServer server, String dimension) {
        try {
            return server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dimension)));
        } catch (Exception e) {
            return null;
        }
    }

    private static void powerOff(MinecraftServer server, PoweredServers dataStore, String entryKey, Entry entry) {
        dataStore.entries.remove(entryKey);
        dataStore.setDirty();
        ServerLevel level = dimensionLevel(server, entry.dimension());
        if (level == null) return;
        if (entry.slot() >= 0) {
            ServerRackBlockEntity rack = ServerRackBlock.getRack(level, entry.pos());
            if (rack != null) {
                ItemStack stack = rack.getServer(entry.slot());
                if (!stack.isEmpty()) {
                    ServerData data = ServerData.fromItem(stack);
                    data.setOn(false);
                    data.writeToItem(stack);
                    rack.markChanged();
                }
            }
        } else if (level.getBlockEntity(entry.pos()) instanceof ServerBlockEntity be) {
            be.getData().setOn(false);
            be.dataChanged();
        }
        DcosServerSessions.onServerPoweredOff(level, entry.pos(), entry.slot());
    }

    private static int tickCounter = 0;

    /** Periodic hidden enforcement (also covers config reloads and stale entries). */
    public static void tick(MinecraftServer server) {
        if (server == null || server.getTickCount() % 20 != 0) return;
        try {
            enforce(server, null);
        } catch (Throwable ignored) {
        }
    }
}
