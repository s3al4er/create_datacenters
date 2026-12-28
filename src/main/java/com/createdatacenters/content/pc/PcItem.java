package com.createdatacenters.content.pc;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * A fully assembled desktop PC. Right-click while holding it to place it as a block;
 * shift-right-click an existing PC case picks that one up instead.
 */
public class PcItem extends BlockItem {
    public PcItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext context) {
        BlockState state = super.getPlacementState(context);
        return state == null ? null : state.setValue(PcBlock.CLOSED, true);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()
                && context.getLevel().getBlockState(context.getClickedPos()).getBlock() instanceof PcBlock pc) {
            return pc.handlePickUp(context.getLevel(), context.getClickedPos(), context.getPlayer());
        }
        return super.useOn(context);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        PcData data = PcData.fromItem(stack);
        tooltip.add(Component.translatable("tooltip.create_datacenters.pc").withStyle(ChatFormatting.GRAY));
        for (PcPart part : PcPart.values()) {
            int count = data.get(part);
            if (count == 0 && part.requiredMin == 0) continue;
            boolean ok = count >= part.requiredMin;
            tooltip.add(Component.translatable("tooltip.create_datacenters.server.line", part.displayName(), count, part.maxCount)
                    .withStyle(ok ? ChatFormatting.DARK_GRAY : ChatFormatting.RED));
        }
        tooltip.add(Component.translatable("tooltip.create_datacenters.server.power",
                Component.translatable(data.isOn() ? "tooltip.create_datacenters.power.on" : "tooltip.create_datacenters.power.off")
                        .withStyle(data.isOn() ? ChatFormatting.GREEN : ChatFormatting.GRAY)).withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.create_datacenters.pc.hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
