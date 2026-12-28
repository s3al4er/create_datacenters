package com.createdatacenters.content.server;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.component.DataComponents;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The installed components of one server. Persisted in block entity NBT and in the item's custom data.
 */
public final class ServerData {
    public static final String ITEM_TAG = "ServerData";
    /** Number of PCIe x16 slots on the server motherboard. */
    public static final int PCIE_SLOTS = 8;

    private final EnumMap<ServerPart, Integer> counts = new EnumMap<>(ServerPart.class);
    private boolean on = false;
    private UUID owner;
    private String ownerName = "";
    private final Map<UUID, String> trusted = new LinkedHashMap<>();
    private boolean publicAccess = false;
    private String sshPasswordHash = "";
    private String deviceId = "";

    public ServerData() {
        for (ServerPart part : ServerPart.values()) {
            counts.put(part, 0);
        }
    }

    public int get(ServerPart part) {
        return counts.getOrDefault(part, 0);
    }

    public boolean has(ServerPart part) {
        return get(part) > 0;
    }

    /** Number of free slots left for the given part. */
    public int remaining(ServerPart part) {
        return Math.max(0, part.maxCount - get(part));
    }

    public int pcieCards() {
        return get(ServerPart.GPU) + get(ServerPart.DESKTOP_GPU);
    }

    public boolean isFull(ServerPart part) {
        if (part.usesPcieSlot()) return pcieCards() >= PCIE_SLOTS;
        return get(part) >= part.maxCount;
    }

    public void set(ServerPart part, int amount) {
        counts.put(part, Math.max(0, Math.min(part.maxCount, amount)));
    }

    /** Adds one part (clamped to the part's maximum) and returns the new count. */
    public int add(ServerPart part) {
        set(part, get(part) + 1);
        return get(part);
    }

    public boolean isEmpty() {
        for (int n : counts.values()) {
            if (n > 0) return false;
        }
        return true;
    }

    /** True when every required component (motherboard, CPU, cooler, at least one RAM stick, PSU) is present. */
    public boolean isComplete() {
        for (ServerPart part : ServerPart.values()) {
            if (get(part) < part.requiredMin) return false;
        }
        return true;
    }

    /** Parts that still have to be installed before the lid can be closed. */
    public List<ServerPart> missing() {
        List<ServerPart> missing = new ArrayList<>();
        for (ServerPart part : ServerPart.values()) {
            if (get(part) < part.requiredMin) missing.add(part);
        }
        return missing;
    }

    public boolean isOn() {
        return on;
    }

    public void setOn(boolean on) {
        this.on = on;
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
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
        return trusted.entrySet().removeIf(e -> e.getValue().equalsIgnoreCase(clean) || e.getKey().toString().equalsIgnoreCase(clean));
    }

    public boolean isPublicAccess() {
        return publicAccess;
    }

    public void setPublicAccess(boolean publicAccess) {
        this.publicAccess = publicAccess;
    }

    /** Persistent identity of this simulated server; used to key its saved DCOS filesystem. */
    public String deviceId() {
        if (deviceId == null || deviceId.isEmpty()) deviceId = UUID.randomUUID().toString();
        return deviceId;
    }

    public String knownDeviceId() {
        return deviceId == null ? "" : deviceId;
    }

    public void setDeviceId(String id) {
        this.deviceId = id == null ? "" : id;
    }

    public String sshPasswordHash() {
        return sshPasswordHash;
    }

    public void setSshPasswordHash(String hash) {
        this.sshPasswordHash = hash == null ? "" : hash;
    }

    public boolean hasSshPassword() {
        return sshPasswordHash != null && !sshPasswordHash.isEmpty();
    }

    /** True when the player may control the server: public, owner, or explicitly trusted. */
    public boolean canControl(UUID player) {
        if (publicAccess) return true;
        if (owner == null) return true;
        return owner.equals(player) || trusted.containsKey(player);
    }

    public ServerData copy() {
        ServerData copy = new ServerData();
        copy.counts.putAll(counts);
        copy.on = on;
        copy.owner = owner;
        copy.ownerName = ownerName;
        copy.trusted.putAll(trusted);
        copy.publicAccess = publicAccess;
        copy.sshPasswordHash = sshPasswordHash;
        copy.deviceId = deviceId;
        return copy;
    }

    public void copyFrom(ServerData other) {
        counts.putAll(other.counts);
        on = other.on;
        owner = other.owner;
        ownerName = other.ownerName;
        trusted.clear();
        trusted.putAll(other.trusted);
        publicAccess = other.publicAccess;
        sshPasswordHash = other.sshPasswordHash;
        deviceId = other.deviceId;
        deviceId();
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<ServerPart, Integer> entry : counts.entrySet()) {
            tag.putInt(entry.getKey().key(), entry.getValue());
        }
        tag.putBoolean("on", on);
        if (owner != null) tag.putString("owner", owner.toString());
        tag.putString("ownerName", ownerName);
        tag.putBoolean("publicAccess", publicAccess);
        tag.putString("sshPasswordHash", sshPasswordHash);
        tag.putString("deviceId", deviceId());
        net.minecraft.nbt.ListTag trustedTag = new net.minecraft.nbt.ListTag();
        for (Map.Entry<UUID, String> e : trusted.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("uuid", e.getKey().toString());
            c.putString("name", e.getValue());
            trustedTag.add(c);
        }
        tag.put("trusted", trustedTag);
        return tag;
    }

    public void load(CompoundTag tag) {
        for (ServerPart part : ServerPart.values()) {
            set(part, tag.getInt(part.key()));
        }
        on = tag.getBoolean("on");
        owner = null;
        if (tag.contains("owner")) {
            try {
                owner = UUID.fromString(tag.getString("owner"));
            } catch (IllegalArgumentException ignored) {
            }
        }
        ownerName = tag.getString("ownerName");
        publicAccess = tag.getBoolean("publicAccess");
        sshPasswordHash = tag.getString("sshPasswordHash");
        deviceId = tag.getString("deviceId");
        deviceId();
        trusted.clear();
        net.minecraft.nbt.ListTag trustedTag = tag.getList("trusted", net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (int i = 0; i < trustedTag.size(); i++) {
            CompoundTag c = trustedTag.getCompound(i);
            try {
                trusted.put(UUID.fromString(c.getString("uuid")), c.getString("name"));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    // --- item stack helpers -------------------------------------------------------------------

    public static ServerData fromItem(ItemStack stack) {
        ServerData data = new ServerData();
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom != null) {
            CompoundTag root = custom.copyTag();
            if (root.contains(ITEM_TAG, net.minecraft.nbt.Tag.TAG_COMPOUND)) {
                data.load(root.getCompound(ITEM_TAG));
            }
        }
        return data;
    }

    public void writeToItem(ItemStack stack) {
        CompoundTag own = save();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> root.put(ITEM_TAG, own));
    }

    // --- block entity helpers -----------------------------------------------------------------

    public void save(HolderLookup.Provider registries, CompoundTag tag) {
        tag.put("ServerData", save());
    }

    public void loadAdditional(HolderLookup.Provider registries, CompoundTag tag) {
        if (tag.contains("ServerData", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            load(tag.getCompound("ServerData"));
        }
    }
}
