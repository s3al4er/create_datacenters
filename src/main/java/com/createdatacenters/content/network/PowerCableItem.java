package com.createdatacenters.content.network;

import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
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

        NetworkEndpoint target = null;
        if (state.getBlock() instanceof PowerGeneratorBlock) {
            target = new NetworkEndpoint(Kind.GENERATOR, pos, 0);
        } else if (state.getBlock() instanceof ServerRackBlock) {
            target = new NetworkEndpoint(Kind.RACK_POWER, ServerRackBlock.lowerPos(state, pos), 0);
        }
        if (target == null) {
            NetworkHelper.error(player, "message.create_datacenters.power_no_target");
            return InteractionResult.SUCCESS;
        }

        NetworkData net = NetworkData.get(level);
        NetworkEndpoint pending = NetworkHelper.getPending(stack);
        if (pending == null) {
            if (target.kind() == Kind.RACK_POWER && net.isLinked(target)) {
                NetworkHelper.error(player, "message.create_datacenters.power_rack_already");
                return InteractionResult.SUCCESS;
            }
            NetworkHelper.setPending(stack, target);
            NetworkHelper.message(player, "message.create_datacenters.power_plugged", target.describe(),
                    Component.translatable(target.kind() == Kind.GENERATOR ? "endpoint.create_datacenters.rack" : "endpoint.create_datacenters.generator"));
            NetworkHelper.playClick(level, pos);
            return InteractionResult.SUCCESS;
        }

        List<BlockPos> via = NetworkHelper.getPendingWaypoints(stack);
        NetworkHelper.setPending(stack, null);
        boolean validPair = (pending.kind() == Kind.GENERATOR && target.kind() == Kind.RACK_POWER)
                || (pending.kind() == Kind.RACK_POWER && target.kind() == Kind.GENERATOR);
        if (!validPair) {
            NetworkHelper.error(player, "message.create_datacenters.power_incompatible");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        NetworkEndpoint rack = pending.kind() == Kind.RACK_POWER ? pending : target;
        NetworkEndpoint generator = pending.kind() == Kind.GENERATOR ? pending : target;
        if (net.isLinked(rack)) {
            NetworkHelper.error(player, "message.create_datacenters.power_rack_already");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        if (NetworkHelper.tooFar(rack, generator)) {
            NetworkHelper.error(player, "message.create_datacenters.lan_too_far");
            NetworkHelper.playFail(level, pos);
            return InteractionResult.SUCCESS;
        }
        net.add(generator, rack, via);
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
