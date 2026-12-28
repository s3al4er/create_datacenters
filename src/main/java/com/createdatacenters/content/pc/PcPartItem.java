package com.createdatacenters.content.pc;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;

import java.util.List;

/**
 * A desktop PC component. Right-click an open PC case with it to install it; shift-right-click an
 * open case picks the case back up.
 */
public class PcPartItem extends Item {
    private final PcPart part;

    public PcPartItem(PcPart part, Properties properties) {
        super(properties);
        this.part = part;
    }

    public PcPart part() {
        return part;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()
                && context.getLevel().getBlockState(context.getClickedPos()).getBlock() instanceof PcBlock pc) {
            return pc.handlePickUp(context.getLevel(), context.getClickedPos(), context.getPlayer());
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.create_datacenters.part", part.coloredName()).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_datacenters.pc_part_slots", part.maxCount).withStyle(ChatFormatting.DARK_GRAY));
        if (part.usesPcieSlot()) {
            tooltip.add(Component.translatable("tooltip.create_datacenters.pc_pcie_slots", PcData.PCIE_SLOTS).withStyle(ChatFormatting.DARK_GRAY));
        }
        if (part.requires != null) {
            tooltip.add(Component.translatable("tooltip.create_datacenters.part_requires", part.requires.coloredName()).withStyle(ChatFormatting.DARK_GRAY));
        }
        tooltip.add(Component.translatable("tooltip.create_datacenters.pc_part_hint").withStyle(ChatFormatting.DARK_GRAY));
        if (part == PcPart.GPU) {
            tooltip.add(Component.translatable("tooltip.create_datacenters.desktop_gpu_server_hint").withStyle(ChatFormatting.DARK_GRAY));
        }
    }
}
