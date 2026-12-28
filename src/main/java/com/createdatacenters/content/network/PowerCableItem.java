package com.createdatacenters.content.network;

import com.createdatacenters.content.network.NetworkEndpoint.Kind;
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
 * Power cable: connects the kinetic generator to a rack. Right-click the generator, then the rack
 * (or the other way round). Shift + right-click clears the pending end.
 */
public class PowerCableItem extends Item {
    public PowerCableItem(Properties properties) {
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

        NetworkEndpoint target = NetworkHelper.resolvePowerEndpoint(level, state, pos, context.getClickedFace(), context.getClickLocation());
        if (target == null) {
            NetworkHelper.error(player, "message.create_datacenters.power_no_target");
            return InteractionResult.SUCCESS;
        }

        NetworkData net = NetworkData.get(level);
        NetworkEndpoint pending = NetworkHelper.getPending(stack);
        if (pending == null) {
            if (net.isLinked(target)) {
                NetworkHelper.error(player, target.kind() == Kind.RACK_POWER
                        ? "message.create_datacenters.power_rack_already"
                        : target.kind() == Kind.PC_POWER
                        ? "message.create_datacenters.power_pc_already" : "message.create_datacenters.lan_port_busy");
                NetworkHelper.playFail(level, pos);
                return InteractionResult.SUCCESS;
            }
            NetworkHelper.setPending(stack, target);
            NetworkHelper.message(player, "message.create_datacenters.power_plugged", target.describe(),
                    Component.translatable("message.create_datacenters.power_click_second"));
            NetworkHelper.playClick(level, pos);
            return InteractionResult.SUCCESS;
        }

        List<BlockPos> via = NetworkHelper.getPendingWaypoints(stack);
        NetworkHelper.setPending(stack, null);
        if (!NetworkHelper.canLinkPower(pending, target)) {
            NetworkHelper.error(player, "message.create_datacenters.power_incompatible");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        if (net.isLinked(pending) || net.isLinked(target)) {
            NetworkHelper.error(player, (pending.kind() == Kind.RACK_POWER || target.kind() == Kind.RACK_POWER)
                    ? "message.create_datacenters.power_rack_already"
                    : (pending.kind() == Kind.PC_POWER || target.kind() == Kind.PC_POWER)
                    ? "message.create_datacenters.power_pc_already" : "message.create_datacenters.lan_port_busy");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        net.add(pending, target, via);
        NetworkData.broadcast(level);
        NetworkHelper.message(player, "message.create_datacenters.power_connected");
        NetworkHelper.playClick(level, pos);
        return InteractionResult.SUCCESS;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.create_datacenters.power_cable.hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
