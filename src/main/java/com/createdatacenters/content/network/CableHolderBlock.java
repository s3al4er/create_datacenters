package com.createdatacenters.content.network;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.EnumMap;
import java.util.Map;

/**
 * Small metal cradle that routes any cable type (LAN, fiber, power) through it.
 * Place it on any face of a block; while laying a cable, click holders between the two ports to
 * pin the cable to them. The holder itself is not an obstacle for cable routing.
 *
 * <p>{@link #FACING} is the clicked face (the outward normal of the mounting surface): a floor
 * holder is {@code up}, a ceiling holder is {@code down}, etc.</p>
 */
public class CableHolderBlock extends Block {
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction d : Direction.values()) {
            switch (d) {
                case UP -> SHAPES.put(d, box(4, 0, 4, 12, 4, 12));
                case DOWN -> SHAPES.put(d, box(4, 12, 4, 12, 16, 12));
                case NORTH -> SHAPES.put(d, box(4, 4, 12, 12, 12, 16));
                case SOUTH -> SHAPES.put(d, box(4, 4, 0, 12, 12, 4));
                case EAST -> SHAPES.put(d, box(0, 4, 4, 4, 12, 12));
                case WEST -> SHAPES.put(d, box(12, 4, 4, 16, 12, 12));
            }
        }
    }

    private static VoxelShape box(float x0, float y0, float z0, float x1, float y1, float z1) {
        return Shapes.box(x0 / 16.0, y0 / 16.0, z0 / 16.0, x1 / 16.0, y1 / 16.0, z1 / 16.0);
    }

    public CableHolderBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.UP));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(CableHolderBlock::new);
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
        return defaultBlockState().setValue(FACING, context.getClickedFace());
    }

    /** True for both the small cradle holder and the full-block fillable copycat holder. */
    public static boolean isHolder(BlockState state) {
        return state.getBlock() instanceof CableHolderBlock || state.getBlock() instanceof FillableHolderBlock;
    }

    /** World point where the cable is clamped (2 px from the mounting surface, in the cradle centre). */
    public static Vec3 anchor(BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof FillableHolderBlock) {
            return new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        }
        Direction f = state.getValue(FACING);
        return new Vec3(
                pos.getX() + 0.5 - f.getStepX() * 0.375,
                pos.getY() + 0.5 - f.getStepY() * 0.375,
                pos.getZ() + 0.5 - f.getStepZ() * 0.375);
    }

    /** Outward normal from the mounting surface (the direction a cable leaves the clip). */
    public static Vec3 normal(BlockState state) {
        if (state.getBlock() instanceof FillableHolderBlock) {
            return new Vec3(0, 1, 0);
        }
        Direction f = state.getValue(FACING);
        return new Vec3(f.getStepX(), f.getStepY(), f.getStepZ());
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) NetworkData.removeWaypointsAt(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }
}
