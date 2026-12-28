package com.createdatacenters.content.pc;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.PcLayout;
import com.createdatacenters.util.RackLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Desktop monitor. Connect it to a PC with an HDMI cable; its screen lights up while the connected
 * PC is assembled and powered on. Right-click an active monitor (with a keyboard placed nearby)
 * to open the PC's DCOS terminal.
 */
public class MonitorBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty ON = BooleanProperty.create("on");

    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES.put(facing, RackLayout.shapeFor(
                    PcLayout.MONITOR_X0_PX, 0f, PcLayout.MONITOR_Z0_PX,
                    PcLayout.MONITOR_X1_PX, PcLayout.MONITOR_HEIGHT_PX, PcLayout.MONITOR_Z1_PX, facing));
        }
    }

    public MonitorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(ON, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(MonitorBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ON);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new com.createdatacenters.content.network.CableRenderBlockEntity(pos, state);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(ON, false);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                com.createdatacenters.client.ClientPcHooks.openFromMonitor(pos);
            }
        } else {
            BlockPos pcPos = PcNetwork.pcLinkedToMonitor(level, pos);
            if (pcPos == null) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.monitor_not_connected")
                        .withStyle(ChatFormatting.RED), true);
            } else {
                String err = PcNetwork.terminalErrorKey(level, pcPos);
                if (err != null) {
                    player.displayClientMessage(Component.translatable(err).withStyle(ChatFormatting.RED), true);
                }
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            BlockPos pcPos = PcNetwork.pcLinkedToMonitor(level, pos);
            NetworkData.removeAt(level, pos);
            if (pcPos != null && level instanceof net.minecraft.server.level.ServerLevel sl) {
                DcosServerSessions.reset(sl, pcPos);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(CDItems.MONITOR.get()));
    }
}
