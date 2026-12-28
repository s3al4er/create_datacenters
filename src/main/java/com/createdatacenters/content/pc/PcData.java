package com.createdatacenters.content.pc;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Installed components and power state of one desktop PC. Persisted in the block entity NBT and
 * in the assembled PC item's custom data.
 */
public final class PcData {
    public static final String ITEM_TAG = "PcData";
    /** Number of PCIe x16 slots on the ASUS ROG STRIX Z790-E motherboard. */
    public static final int PCIE_SLOTS = 3;

    private final EnumMap<PcPart, Integer> counts = new EnumMap<>(PcPart.class);
    private boolean on = false;

    public PcData() {
        for (PcPart part : PcPart.values()) {
            counts.put(part, 0);
        }
    }

    public int get(PcPart part) {
        return counts.getOrDefault(part, 0);
    }

    public boolean has(PcPart part) {
        return get(part) > 0;
    }

    public int pcieCards() {
        return get(PcPart.GPU) + get(PcPart.H100);
    }

    public boolean isFull(PcPart part) {
        if (part.usesPcieSlot()) return pcieCards() >= PCIE_SLOTS;
        return get(part) >= part.maxCount;
    }

    public void set(PcPart part, int amount) {
        counts.put(part, Math.max(0, Math.min(part.maxCount, amount)));
    }

    public int add(PcPart part) {
        set(part, get(part) + 1);
        return get(part);
    }

    public boolean isComplete() {
        for (PcPart part : PcPart.values()) {
            if (get(part) < part.requiredMin) return false;
        }
        return true;
    }

    public List<PcPart> missing() {
        List<PcPart> missing = new ArrayList<>();
        for (PcPart part : PcPart.values()) {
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

    public PcData copy() {
        PcData copy = new PcData();
        copy.counts.putAll(counts);
        copy.on = on;
        return copy;
    }

    public void copyFrom(PcData other) {
        counts.putAll(other.counts);
        on = other.on;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        for (Map.Entry<PcPart, Integer> entry : counts.entrySet()) {
            tag.putInt(entry.getKey().key(), entry.getValue());
        }
        tag.putBoolean("on", on);
        return tag;
    }

    public void load(CompoundTag tag) {
        for (PcPart part : PcPart.values()) {
            set(part, tag.getInt(part.key()));
        }
        on = tag.getBoolean("on");
    }

    public static PcData fromItem(ItemStack stack) {
        PcData data = new PcData();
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

    public void save(HolderLookup.Provider registries, CompoundTag tag) {
        tag.put("PcData", save());
    }

    public void loadAdditional(HolderLookup.Provider registries, CompoundTag tag) {
        if (tag.contains("PcData", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            load(tag.getCompound("PcData"));
        }
    }
}
