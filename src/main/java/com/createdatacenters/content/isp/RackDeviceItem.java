package com.createdatacenters.content.isp;

import com.createdatacenters.content.rack.ServerRackBlock;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** 2U ISP rack device item: mount it into a 42U rack with Shift + right-click. */
public class RackDeviceItem extends Item {
    private final String tooltipKey;

    public RackDeviceItem(Properties properties, String tooltipKey) {
        super(properties);
        this.tooltipKey = tooltipKey;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockState target = context.getLevel().getBlockState(context.getClickedPos());
        if (target.getBlock() instanceof ServerRackBlock rack) {
            if (context.getPlayer() == null) return InteractionResult.PASS;
            if (!context.getPlayer().isShiftKeyDown()) return InteractionResult.PASS;
            return rack.tryInsertDevice(context.getLevel(), context.getClickedPos(), target, context.getPlayer(),
                    context.getItemInHand(), context.getHand(), context.getClickLocation(), context.getClickedFace());
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable(tooltipKey).withStyle(ChatFormatting.DARK_GRAY));
    }
}
