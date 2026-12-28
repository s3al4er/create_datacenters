package com.createdatacenters.content.pc;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Every component that can be installed into a desktop PC case.
 *
 * <p>Desktop components are intentionally separate items from the server parts: they have their
 * own real-world models/names and a different set of prerequisites and slot counts.</p>
 */
public enum PcPart {
    MOTHERBOARD(1, 1, null),
    CPU(1, 1, MOTHERBOARD),
    COOLER(1, 1, CPU),
    /** Corsair Vengeance DDR5-6000 32GB modules (4 DIMM slots). */
    RAM(4, 1, MOTHERBOARD),
    /** NVIDIA GeForce RTX 4090 Founders Edition (PCIe x16; 3 PCIe slots shared with H100). */
    GPU(3, 0, MOTHERBOARD),
    /** NVIDIA H100 NVL 94GB with a custom air-cooling shroud for desktop cases (no video outputs). */
    H100(3, 0, MOTHERBOARD),
    PSU(1, 1, null),
    /** Samsung 990 PRO 2TB NVMe M.2 drives. */
    SSD(2, 0, MOTHERBOARD);

    public final int maxCount;
    public final int requiredMin;
    @Nullable
    public final PcPart requires;

    PcPart(int maxCount, int requiredMin, @Nullable PcPart requires) {
        this.maxCount = maxCount;
        this.requiredMin = requiredMin;
        this.requires = requires;
    }

    public String key() {
        return "pc_" + name().toLowerCase(Locale.ROOT);
    }

    public boolean usesPcieSlot() {
        return this == GPU || this == H100;
    }

    public Component displayName() {
        return Component.translatable("pcpart.create_datacenters." + key());
    }

    public Component coloredName() {
        return displayName().copy().withStyle(ChatFormatting.GOLD);
    }

    @Nullable
    public static PcPart of(ItemStack stack) {
        return stack.getItem() instanceof PcPartItem partItem ? partItem.part() : null;
    }
}
