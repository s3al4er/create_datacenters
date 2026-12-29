package com.createdatacenters.content.network;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * CPE router block entity: stores the LAN subnet, port forwards, owner/trust list and the
 * Argon2id-hashed WiFi password. WiFi coverage is 64 blocks.
 */
public class RouterBlockEntity extends BlockEntity {
    public record PortForward(int wanPort, String deviceKey, String deviceLabel, int lanPort) {}

    private String lanSubnet = "192.168.1.1/24";
    private final java.util.List<PortForward> forwards = new java.util.ArrayList<>();
    @Nullable
    private UUID owner;
    private String ownerName = "";
    private final Map<UUID, String> trusted = new LinkedHashMap<>();
    private String wifiPasswordHash = "";

    public RouterBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.ROUTER.get(), pos, state);
    }

    @Nullable
    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName == null ? "" : ownerName;
    }

    public void setOwner(UUID uuid, String name) {
        this.owner = uuid;
        this.ownerName = name == null ? "" : name;
    }

    public Map<UUID, String> trusted() {
        return new LinkedHashMap<>(trusted);
    }

    public void trust(UUID uuid, String name) {
        if (uuid != null) trusted.put(uuid, name == null ? uuid.toString() : name);
    }

    public boolean untrustByName(String name) {
        if (name == null) return false;
        String clean = name.trim();
        return trusted.entrySet().removeIf(e -> e.getValue().equalsIgnoreCase(clean)
                || e.getKey().toString().equalsIgnoreCase(clean));
    }

    public boolean canControl(UUID player) {
        if (player == null) return false;
        if (owner == null) return true;
        return owner.equals(player) || trusted.containsKey(player);
    }

    public String wifiPasswordHash() {
        return wifiPasswordHash == null ? "" : wifiPasswordHash;
    }

    public void setWifiPasswordHash(String hash) {
        this.wifiPasswordHash = hash == null ? "" : hash;
    }

    public boolean hasWifiPassword() {
        return wifiPasswordHash != null && !wifiPasswordHash.isEmpty();
    }

    /** Deterministic SSID shown by {@code wifi scan}; unique per router position. */
    public String wifiSsid() {
        BlockPos pos = getBlockPos();
        return "DC-Router-" + pos.getX() + "-" + pos.getY() + "-" + pos.getZ();
    }

    public String getLanSubnet() {
        return lanSubnet;
    }

    public void setLanSubnet(String lanSubnet) {
        this.lanSubnet = lanSubnet;
        markChanged();
    }

    public java.util.List<PortForward> getForwards() {
        return java.util.List.copyOf(forwards);
    }

    public String addForward(int wanPort, String deviceKey, String deviceLabel, int lanPort) {
        if (wanPort < 1 || wanPort > 65535) return "Invalid WAN port";
        if (lanPort < 1 || lanPort > 65535) return "Invalid LAN port";
        for (PortForward f : forwards) {
            if (f.wanPort() == wanPort) return "WAN port " + wanPort + " is already forwarded";
        }
        forwards.add(new PortForward(wanPort, deviceKey, deviceLabel, lanPort));
        markChanged();
        return null;
    }

    public boolean removeForward(int wanPort) {
        boolean removed = forwards.removeIf(f -> f.wanPort() == wanPort);
        if (removed) markChanged();
        return removed;
    }

    public void markChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putString("LanSubnet", lanSubnet);
        if (owner != null) tag.putString("Owner", owner.toString());
        tag.putString("OwnerName", ownerName);
        ListTag trustedTag = new ListTag();
        for (Map.Entry<UUID, String> e : trusted.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("uuid", e.getKey().toString());
            c.putString("name", e.getValue());
            trustedTag.add(c);
        }
        tag.put("Trusted", trustedTag);
        tag.putString("WifiPasswordHash", wifiPasswordHash);
        ListTag list = new ListTag();
        for (PortForward f : forwards) {
            CompoundTag c = new CompoundTag();
            c.putInt("wanPort", f.wanPort());
            c.putString("deviceKey", f.deviceKey());
            c.putString("deviceLabel", f.deviceLabel());
            c.putInt("lanPort", f.lanPort());
            list.add(c);
        }
        tag.put("Forwards", list);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("LanSubnet")) lanSubnet = tag.getString("LanSubnet");
        owner = null;
        if (tag.contains("Owner")) {
            try {
                owner = UUID.fromString(tag.getString("Owner"));
            } catch (IllegalArgumentException ignored) {
            }
        }
        ownerName = tag.getString("OwnerName");
        trusted.clear();
        ListTag trustedTag = tag.getList("Trusted", Tag.TAG_COMPOUND);
        for (int i = 0; i < trustedTag.size(); i++) {
            CompoundTag c = trustedTag.getCompound(i);
            try {
                trusted.put(UUID.fromString(c.getString("uuid")), c.getString("name"));
            } catch (IllegalArgumentException ignored) {
            }
        }
        wifiPasswordHash = tag.getString("WifiPasswordHash");
        forwards.clear();
        ListTag list = tag.getList("Forwards", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            forwards.add(new PortForward(c.getInt("wanPort"), c.getString("deviceKey"),
                    c.getString("deviceLabel"), c.getInt("lanPort")));
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
