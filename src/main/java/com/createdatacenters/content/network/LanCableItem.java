package com.createdatacenters.content.network;

import com.createdatacenters.content.server.ServerBlock;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Ethernet patch cable. Right-click a port (router back, rack switch at the rear top, or a server's LAN port),
 * then right-click the second device to link them. Shift + right-click clears the pending end.
 */
public class LanCableItem extends Item {
    public LanCableItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        if (player == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        ItemStack stack = context.getItemInHand();
        BlockPos pos = context.getClickedPos();
        BlockState state = level.getBlockState(pos);

        if (player.isShiftKeyDown()) {
            if (NetworkHelper.getPending(stack) != null) {
                NetworkHelper.setPending(stack, null);
                NetworkHelper.message(player, "message.create_datacenters.lan_cleared");
            }
            return InteractionResult.SUCCESS;
        }

        if (NetworkHelper.tryHolderClick(level, player, stack, state, pos)) return InteractionResult.SUCCESS;

        NetworkEndpoint target = NetworkHelper.resolveLanEndpoint(level, state, pos, context.getClickedFace(), context.getClickLocation());
        if (target == null) {
            NetworkHelper.error(player, "message.create_datacenters.lan_no_port");
            return InteractionResult.SUCCESS;
        }

        NetworkData net = NetworkData.get(level);
        NetworkEndpoint pending = NetworkHelper.getPending(stack);
        if (pending == null) {
            if (net.isLinked(target)) {
                NetworkHelper.error(player, "message.create_datacenters.lan_port_busy");
                NetworkHelper.playFail(level, pos);
                return InteractionResult.SUCCESS;
            }
            NetworkHelper.setPending(stack, target);
            NetworkHelper.message(player, "message.create_datacenters.lan_plugged", target.describe());
            NetworkHelper.playClick(level, pos);
            return InteractionResult.SUCCESS;
        }

        List<BlockPos> via = NetworkHelper.getPendingWaypoints(stack);
        NetworkHelper.setPending(stack, null);
        if (!NetworkHelper.canLinkLan(pending, target)) {
            NetworkHelper.error(player, "message.create_datacenters.lan_incompatible");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        if (net.isLinked(pending) || net.isLinked(target)) {
            NetworkHelper.error(player, "message.create_datacenters.lan_port_busy");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        if (NetworkHelper.lanRouteTooFar(pending, target, via)) {
            NetworkHelper.error(player, "message.create_datacenters.lan_too_far");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        net.add(pending, target, via);
        NetworkData.broadcast(level);
        NetworkHelper.message(player, "message.create_datacenters.lan_connected", pending.describe(), target.describe());
        NetworkHelper.playClick(level, pos);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.create_datacenters.lan_cable.hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
