package com.createdatacenters.content.network;

import com.createdatacenters.content.pc.PcPartItem;
import com.createdatacenters.content.server.PartItem;
import com.createdatacenters.registry.CDItems;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Full-block cable holder with a copycat skin: right-click with any block item to copy its
 * appearance, Shift+right-click to clear it, or click with a cable to route the cable through it.
 */
public class FillableHolderBlock extends BaseEntityBlock {
    public static final BooleanProperty FILLED = BooleanProperty.create("filled");

    public FillableHolderBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FILLED, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(FillableHolderBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return state.getValue(FILLED) ? RenderShape.ENTITYBLOCK_ANIMATED : RenderShape.MODEL;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FILLED);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new FillableHolderBlockEntity(pos, state);
    }

    @Nullable
    public static FillableHolderBlockEntity getBlockEntity(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof FillableHolderBlockEntity be ? be : null;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // Cables keep their normal holder-click behavior (and Shift clears a pending route).
        if (NetworkHelper.isNetworkCable(stack)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        // Components are not valid skins; let their own item logic run.
        if (stack.getItem() instanceof PartItem || stack.getItem() instanceof PcPartItem) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        FillableHolderBlockEntity be = getBlockEntity(level, pos);
        if (be == null) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;

        if (player.isShiftKeyDown()) {
            if (be.copiedState() == null) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (!level.isClientSide) clearFilling(level, pos, state, be);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        if (!(stack.getItem() instanceof BlockItem blockItem)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }
        Block targetBlock = blockItem.getBlock();
        BlockState targetState = targetBlock.defaultBlockState();
        if (targetState.isAir()) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;

        if (!level.isClientSide) {
            fill(level, pos, state, be, targetState, player, stack);
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        FillableHolderBlockEntity be = getBlockEntity(level, pos);
        if (be == null || be.copiedState() == null) return InteractionResult.PASS;
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide) clearFilling(level, pos, state, be);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return InteractionResult.PASS;
    }

    private static void fill(Level level, BlockPos pos, BlockState state, FillableHolderBlockEntity be,
                             BlockState targetState, Player player, ItemStack stack) {
        be.setCopiedState(targetState);
        if (!state.getValue(FILLED)) {
            level.setBlock(pos, state.setValue(FILLED, true), Block.UPDATE_ALL);
        }
        if (!player.isCreative()) stack.shrink(1);
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_ADD_ITEM, SoundSource.BLOCKS, 0.8F, 1.0F + 0.1F * level.random.nextFloat());
        if (level instanceof ServerLevel server) {
            server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, targetState),
                    pos.getX() + 0.5, pos.getY() + 0.55, pos.getZ() + 0.5, 10, 0.3, 0.3, 0.3, 0.02);
        }
    }

    private static void clearFilling(Level level, BlockPos pos, BlockState state, FillableHolderBlockEntity be) {
        BlockState old = be.copiedState();
        be.setCopiedState(null);
        if (state.getValue(FILLED)) {
            level.setBlock(pos, state.setValue(FILLED, false), Block.UPDATE_ALL);
        }
        level.playSound(null, pos, SoundEvents.ITEM_FRAME_REMOVE_ITEM, SoundSource.BLOCKS, 0.8F, 1.0F);
        if (old != null && level instanceof ServerLevel server) {
            server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, old),
                    pos.getX() + 0.5, pos.getY() + 0.55, pos.getZ() + 0.5, 8, 0.3, 0.3, 0.3, 0.02);
        }
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState();
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) NetworkData.removeWaypointsAt(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(CDItems.FILLABLE_HOLDER.get()));
    }
}
