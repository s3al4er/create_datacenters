package com.createdatacenters.content.server;

import com.createdatacenters.content.pc.PcPart;
import com.createdatacenters.content.pc.PcPartItem;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Every component that can be installed into a server chassis.
 *
 * To add a new component later:
 *  1. add an entry here (max count, how many are needed to close the lid, optional prerequisite),
 *  2. register a {@code PartItem} for it in {@code CDItems} (and its model/texture),
 *  3. add its anchor (and optional per-index step) in {@code ServerLayout} and build its model geometry
 *     in {@code tools/gen_assets.py},
 *  4. if it needs new placement rules, extend the switch in {@code ServerBlock#installPart}.
 */
public enum ServerPart {
    MOTHERBOARD(1, 1, null),
    CPU(1, 1, MOTHERBOARD),
    COOLER(1, 1, CPU),
    /** 64GB ECC DDR5 RDIMM modules. */
    RAM(8, 1, MOTHERBOARD),
    /** NVIDIA H100 NVL 94GB accelerator cards, plugged into the 8 PCIe x16 slots. Optional for boot. */
    GPU(8, 0, MOTHERBOARD),
    /** Desktop NVIDIA GeForce RTX 4090 cards (the PC GPU item), sharing the same 8 PCIe x16 slots. */
    DESKTOP_GPU(8, 0, MOTHERBOARD),
    /** Hot-swap power supplies: redundant configuration, one is enough to close the lid. */
    PSU(2, 1, null),
    SSD(2, 0, MOTHERBOARD);

    /** Maximum number of this part that fits into one chassis. */
    public final int maxCount;
    /** Minimum number needed before the lid can be closed (0 = optional). */
    public final int requiredMin;
    /** Part that has to be installed before this one (null = no prerequisite). */
    @Nullable
    public final ServerPart requires;

    ServerPart(int maxCount, int requiredMin, @Nullable ServerPart requires) {
        this.maxCount = maxCount;
        this.requiredMin = requiredMin;
        this.requires = requires;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean usesPcieSlot() {
        return this == GPU || this == DESKTOP_GPU;
    }

    public Component displayName() {
        return Component.translatable("part.create_datacenters." + key());
    }

    public Component coloredName() {
        return displayName().copy().withStyle(ChatFormatting.GOLD);
    }

    @Nullable
    public static ServerPart of(ItemStack stack) {
        if (stack.getItem() instanceof PartItem partItem) return partItem.part();
        if (stack.getItem() instanceof PcPartItem pcPartItem && pcPartItem.part() == PcPart.GPU) {
            return DESKTOP_GPU;
        }
        return null;
    }
}
