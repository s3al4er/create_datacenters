package com.createdatacenters.content.laptop;

import com.createdatacenters.client.ClientLaptopHooks;
import com.createdatacenters.content.network.CableRenderBlockEntity;
import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.RackLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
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
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Decorative laptop. Shift + RMB toggles the lid (open / closed); RMB on an open laptop opens the
 * DCOS terminal screen. No block entity / persistence yet - the terminal runs client-side.
 */
public class LaptopBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty OPEN = BooleanProperty.create("open");

    private static final Map<Direction, VoxelShape> SHAPES_CLOSED = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> SHAPES_OPEN = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES_CLOSED.put(facing, RackLayout.shapeFor(2.0f, 0f, 4.0f, 14.0f, 2.0f, 13.9f, facing));
            SHAPES_OPEN.put(facing, Shapes.or(
                    RackLayout.shapeFor(2.0f, 0f, 4.2f, 14.0f, 1.4f, 13.8f, facing),
                    RackLayout.shapeFor(2.2f, 1.4f, 3.3f, 13.8f, 10.2f, 4.15f, facing)));
        }
    }

    public LaptopBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(OPEN, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(LaptopBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new CableRenderBlockEntity(pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, OPEN);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return (state.getValue(OPEN) ? SHAPES_OPEN : SHAPES_CLOSED).get(state.getValue(FACING));
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(OPEN, false);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(CDItems.LAPTOP.get()));
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            NetworkData.removeAt(level, pos);
            if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
        } else if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientLaptopHooks.onLidClosed(pos);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(stack)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (player.isShiftKeyDown()) {
            toggleLid(state, level, pos, player);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        if (player.isShiftKeyDown()) {
            toggleLid(state, level, pos, player);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (!state.getValue(OPEN)) {
            if (!level.isClientSide) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.laptop_lid_closed")
                        .withStyle(ChatFormatting.GRAY), true);
                level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.5f, 1.2f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        if (level.isClientSide && FMLEnvironment.dist == Dist.CLIENT) {
            ClientLaptopHooks.openTerminal(pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static void toggleLid(BlockState state, Level level, BlockPos pos, Player player) {
        boolean open = state.getValue(OPEN);
        boolean next = !open;
        if (!level.isClientSide) {
            level.setBlock(pos, state.setValue(OPEN, next), Block.UPDATE_ALL);
            level.playSound(null, pos, next ? SoundEvents.IRON_TRAPDOOR_OPEN : SoundEvents.IRON_TRAPDOOR_CLOSE,
                    SoundSource.BLOCKS, 0.55f, next ? 1.5f : 1.35f);
            player.displayClientMessage(Component.translatable(next
                    ? "message.create_datacenters.laptop_opened"
                    : "message.create_datacenters.laptop_closed"), true);
            if (!next && level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
        } else if (FMLEnvironment.dist == Dist.CLIENT && !next) {
            ClientLaptopHooks.onLidClosed(pos);
        }
    }
}
