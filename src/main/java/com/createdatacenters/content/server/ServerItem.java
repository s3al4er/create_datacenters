package com.createdatacenters.content.server;

import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.util.RackLayout;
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
 * A fully assembled, closed server. Right-click while holding it to place it as a block.
 * Shift-right-click a 42U rack with it to mount it into the rack slot you are aiming at.
 */
public class ServerItem extends BlockItem {
    public ServerItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    protected BlockState getPlacementState(BlockPlaceContext context) {
        BlockState state = super.getPlacementState(context);
        return state == null ? null : state.setValue(ServerBlock.CLOSED, true);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        BlockState target = context.getLevel().getBlockState(context.getClickedPos());
        if (target.getBlock() instanceof ServerRackBlock rack) {
            if (context.getPlayer() == null) return InteractionResult.PASS;
            return rack.tryInsertServer(context.getLevel(), context.getClickedPos(), target, context.getPlayer(),
                    context.getItemInHand(), context.getHand(), context.getClickLocation(), context.getClickedFace());
        }
        if (context.getPlayer() != null && context.getPlayer().isShiftKeyDown() && target.getBlock() instanceof ServerBlock server) {
            return server.handlePickUp(context.getLevel(), context.getClickedPos(), context.getPlayer());
        }
        return super.useOn(context);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        ServerData data = ServerData.fromItem(stack);
        tooltip.add(Component.translatable("tooltip.create_datacenters.server").withStyle(ChatFormatting.GRAY));
        for (ServerPart part : ServerPart.values()) {
            int count = data.get(part);
            if (count == 0 && part.requiredMin == 0) continue;
            boolean ok = count >= part.requiredMin;
            tooltip.add(Component.translatable("tooltip.create_datacenters.server.line", part.displayName(), count, part.maxCount)
                    .withStyle(ok ? ChatFormatting.DARK_GRAY : ChatFormatting.RED));
        }
        tooltip.add(Component.translatable("tooltip.create_datacenters.server.power",
                Component.translatable(data.isOn() ? "tooltip.create_datacenters.power.on" : "tooltip.create_datacenters.power.off")
                        .withStyle(data.isOn() ? ChatFormatting.GREEN : ChatFormatting.GRAY)).withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.create_datacenters.server.slots", RackLayout.SERVER_U).withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.create_datacenters.server.hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
