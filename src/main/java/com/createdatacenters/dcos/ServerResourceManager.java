package com.createdatacenters.dcos;

import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlockEntity;
import com.createdatacenters.content.server.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tracks which servers are powered on so that script resource accounting can power them off and
 * remove entries when they are dismantled/extracted. Installed hardware never reserves any budget:
 * limits only apply to real DCOS script consumption tracked by {@link ScriptResourceManager}.
 */
public final class ServerResourceManager {
    private ServerResourceManager() {}

    private static final String DATA_NAME = "create_datacenters_powered_servers";

    public record Ref(ServerLevel level, BlockPos pos, int slot) {}

    public record Result(boolean culpritKilled, List<Ref> killed) {
        public boolean anyKilled() {
            return !killed.isEmpty();
        }
    }

    public record Entry(String dimension, BlockPos pos, int slot, int ramMb, int millicores) {}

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
                        new Entry(dim, pos, slot, 0, 0));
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

    /** Registers a powered-on server; no resources are reserved by hardware itself. */
    public static Result registerAndEnforce(ServerLevel level, BlockPos pos, int slot, ServerData data) {
        if (!data.isOn()) {
            leave(level, pos, slot);
            return new Result(false, List.of());
        }
        PoweredServers dataStore = data(level.getServer());
        String key = key(level, pos, slot);
        if (!dataStore.entries.containsKey(key)) {
            dataStore.entries.put(key, new Entry(level.dimension().location().toString(), pos.immutable(), slot, 0, 0));
            dataStore.setDirty();
        }
        return new Result(false, List.of());
    }

    public static Result refresh(ServerLevel level, BlockPos pos, int slot, ServerData data) {
        return registerAndEnforce(level, pos, slot, data);
    }

    public static void leave(Level level, BlockPos pos, int slot) {
        if (level == null || level.isClientSide || level.getServer() == null) return;
        PoweredServers dataStore = data(level.getServer());
        if (dataStore.entries.remove(key(level, pos, slot)) != null) dataStore.setDirty();
        if (level instanceof ServerLevel sl) ScriptResourceManager.dropServer(sl, pos, slot);
    }

    public static void leaveRack(ServerLevel level, BlockPos rackPos) {
        PoweredServers dataStore = data(level.getServer());
        String dim = level.dimension().location().toString();
        String prefix = dim + "|" + rackPos.asLong() + "|";
        boolean changed = dataStore.entries.keySet().removeIf(k -> k.startsWith(prefix));
        if (changed) dataStore.setDirty();
        for (int slot = 0; slot < 6; slot++) ScriptResourceManager.dropServer(level, rackPos, slot);
    }

    /** Kept for API compatibility; real consumption enforcement lives in ScriptResourceManager. */
    public static Result enforce(MinecraftServer server, @Nullable Ref culprit) {
        return new Result(false, List.of());
    }

    /** Immediately powers off the server at the given location and closes its DCOS sessions. */
    public static void forcePowerOff(ServerLevel level, BlockPos pos, int slot) {
        if (level == null) return;
        if (slot >= 0) {
            ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
            if (rack != null) {
                ItemStack stack = rack.getServer(slot);
                if (!stack.isEmpty()) {
                    ServerData data = ServerData.fromItem(stack);
                    if (data.isOn()) {
                        data.setOn(false);
                        data.writeToItem(stack);
                        rack.markChanged();
                    }
                }
            }
        } else if (level.getBlockEntity(pos) instanceof ServerBlockEntity be) {
            if (be.getData().isOn()) {
                be.getData().setOn(false);
                be.dataChanged();
            }
        }
        leave(level, pos, slot);
        DcosServerSessions.onServerPoweredOff(level, pos, slot);
    }

    public static void tick(MinecraftServer server) {
        // ScriptResourceManager.tick is called from the server tick event.
    }
}
