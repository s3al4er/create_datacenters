package com.createdatacenters.content.pc;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.registry.CDItems;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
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
 * Desk keyboard. Connect it to a PC with a USB cable and right-click it to open that PC's DCOS
 * terminal (same as clicking the monitor).
 */
public class KeyboardBlock extends Block {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES.put(facing, RackLayout.shapeFor(
                    PcLayout.KEYBOARD_X0_PX, 0f, PcLayout.KEYBOARD_Z0_PX,
                    PcLayout.KEYBOARD_X1_PX, PcLayout.KEYBOARD_HEIGHT_PX, PcLayout.KEYBOARD_Z1_PX, facing));
        }
    }

    public KeyboardBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(KeyboardBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPES.get(state.getValue(FACING));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide) {
            if (FMLEnvironment.dist == Dist.CLIENT) {
                com.createdatacenters.client.ClientPcHooks.openFromKeyboard(pos);
            }
        } else {
            BlockPos pcPos = PcNetwork.pcLinkedToKeyboard(level, pos);
            if (pcPos == null) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.keyboard_no_pc")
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
            BlockPos pcPos = PcNetwork.pcLinkedToKeyboard(level, pos);
            NetworkData.removeAt(level, pos);
            if (pcPos != null && level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pcPos);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(CDItems.KEYBOARD.get()));
    }
}
