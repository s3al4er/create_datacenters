package com.createdatacenters.content.server;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;

import java.util.List;

/**
 * A server component. Right-click an open chassis with it to install it; shift-right-click an open
 * chassis picks the chassis back up (same as shift-right-click with an empty hand).
 */
public class PartItem extends Item {
    private final ServerPart part;

    public PartItem(ServerPart part, Properties properties) {
        super(properties);
        this.part = part;
    }

    public ServerPart part() {
        return part;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        // Shift-right-click skips the block interaction in vanilla and goes straight to the item.
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown()
                && context.getLevel().getBlockState(context.getClickedPos()).getBlock() instanceof ServerBlock server) {
            return server.handlePickUp(context.getLevel(), context.getClickedPos(), context.getPlayer());
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.create_datacenters.part", part.coloredName()).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.create_datacenters.part_slots", part.maxCount).withStyle(ChatFormatting.DARK_GRAY));
        if (part.requires != null) {
            tooltip.add(Component.translatable("tooltip.create_datacenters.part_requires", part.requires.coloredName()).withStyle(ChatFormatting.DARK_GRAY));
        }
        tooltip.add(Component.translatable("tooltip.create_datacenters.part_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
