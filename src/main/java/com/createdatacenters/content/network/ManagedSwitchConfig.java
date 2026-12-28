package com.createdatacenters.content.network;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * VLAN configuration of a managed 8-port switch: named VLANs, each owning a set of ports.
 * A port belongs to at most one named VLAN; ports not in any VLAN stay in the default group.
 */
public final class ManagedSwitchConfig {
    public static final int PORTS = 8;
    private static final String ITEM_TAG = "DcosManagedSwitch";
    private final LinkedHashMap<String, Integer> vlans = new LinkedHashMap<>();

    public ManagedSwitchConfig() {}

    public ManagedSwitchConfig copy() {
        ManagedSwitchConfig c = new ManagedSwitchConfig();
        c.vlans.putAll(vlans);
        return c;
    }

    public Map<String, Integer> vlans() {
        return new LinkedHashMap<>(vlans);
    }

    /** VLAN name for a port (0-based), or "" for the default unassigned group. */
    public String vlanForPort(int port) {
        if (port < 0 || port >= PORTS) return "";
        int bit = 1 << port;
        for (Map.Entry<String, Integer> e : vlans.entrySet()) {
            if ((e.getValue() & bit) != 0) return e.getKey();
        }
        return "";
    }

    public int unassignedMask() {
        int used = 0;
        for (int mask : vlans.values()) used |= mask;
        return ((1 << PORTS) - 1) & ~used;
    }

    /** Assigns ports (0-based) to the named VLAN; those ports are removed from all other VLANs. */
    public void setVlan(String name, List<Integer> ports) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return;
        int mask = 0;
        for (int p : ports) {
            if (p >= 0 && p < PORTS) mask |= 1 << p;
        }
        List<String> empty = new ArrayList<>();
        for (Map.Entry<String, Integer> e : vlans.entrySet()) {
            if (e.getKey().equals(clean)) continue;
            int remaining = e.getValue() & ~mask;
            if (remaining == 0) empty.add(e.getKey());
            else e.setValue(remaining);
        }
        for (String k : empty) vlans.remove(k);
        if (mask == 0) vlans.remove(clean);
        else vlans.put(clean, mask);
    }

    public boolean removeVlan(String name) {
        if (name == null) return false;
        return vlans.remove(name.trim()) != null;
    }

    public static List<Integer> parsePorts(String raw) {
        List<Integer> out = new ArrayList<>();
        if (raw == null) return out;
        for (String part : raw.trim().split("[,\\s]+")) {
            if (part.isEmpty()) continue;
            try {
                int p = Integer.parseInt(part);
                if (p >= 1 && p <= PORTS && !out.contains(p - 1)) out.add(p - 1);
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static String encodePorts(int mask) {
        List<String> parts = new ArrayList<>();
        for (int p = 0; p < PORTS; p++) {
            if ((mask & (1 << p)) != 0) parts.add(String.valueOf(p + 1));
        }
        return String.join(", ", parts);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (Map.Entry<String, Integer> e : vlans.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("name", e.getKey());
            c.putInt("ports", e.getValue());
            list.add(c);
        }
        tag.put("vlans", list);
        return tag;
    }

    public void load(CompoundTag tag) {
        vlans.clear();
        if (tag == null) return;
        ListTag list = tag.getList("vlans", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            String name = c.getString("name");
            int mask = c.getInt("ports") & ((1 << PORTS) - 1);
            if (!name.isEmpty() && mask != 0) vlans.put(name, mask);
        }
    }

    public static ManagedSwitchConfig fromStack(ItemStack stack) {
        ManagedSwitchConfig cfg = new ManagedSwitchConfig();
        if (stack == null || stack.isEmpty()) return cfg;
        CustomData custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom != null) {
            CompoundTag root = custom.copyTag();
            if (root.contains(ITEM_TAG, Tag.TAG_COMPOUND)) cfg.load(root.getCompound(ITEM_TAG));
        }
        return cfg;
    }

    public void writeToStack(ItemStack stack) {
        CompoundTag own = save();
        CustomData.update(DataComponents.CUSTOM_DATA, stack, root -> root.put(ITEM_TAG, own));
    }

    public static ManagedSwitchConfig fromNbt(CompoundTag tag, String key) {
        ManagedSwitchConfig cfg = new ManagedSwitchConfig();
        if (tag != null && tag.contains(key, Tag.TAG_COMPOUND)) cfg.load(tag.getCompound(key));
        return cfg;
    }

    public void saveTo(HolderLookup.Provider registries, CompoundTag tag, String key) {
        tag.put(key, save());
    }

    public void loadFrom(HolderLookup.Provider registries, CompoundTag tag, String key) {
        if (tag != null && tag.contains(key, Tag.TAG_COMPOUND)) load(tag.getCompound(key));
    }
}
