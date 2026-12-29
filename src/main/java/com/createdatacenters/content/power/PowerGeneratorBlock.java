package com.createdatacenters.content.power;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.util.RackLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Kinetic generator: converts Create rotation (a shaft / cogwheel / any kinetic block entity directly adjacent
 * to it) into power for the datacenter network. Right-click (empty hand) reports the detected RPM.
 */
public class PowerGeneratorBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    private static final Map<Direction, VoxelShape> SHAPES = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES.put(facing, RackLayout.shapeFor(1.5f, 0f, 0f, 14.5f, 11.5f, 16f, facing));
        }
    }

    public PowerGeneratorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(PowerGeneratorBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PowerGeneratorBlockEntity(pos, state);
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

    /** True when any adjacent block entity is a Create kinetic block (or compatible) rotating at >= 1 RPM. */
    public static boolean isGenerating(Level level, BlockPos pos) {
        return findRpm(level, pos) >= 1.0f;
    }

    /**
     * Duck-typed read of the rotation speed: Create's kinetic block entities expose a public {@code getSpeed()}
     * (RPM). Looking it up dynamically keeps this addon free of a hard compile-time dependency on Create.
     * Only the two shaft ends (along the generator's FACING axis) drive the generator; a motor or shaft
     * placed on a side face does not connect to the generator's shaft.
     */
    public static float findRpm(Level level, BlockPos pos) {
        return Math.abs(findSignedRpm(level, pos));
    }

    /** Signed RPM at the generator's shaft ends (negative when a Create motor turns in reverse). */
    public static float findSignedRpm(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        Direction facing = state.getBlock() instanceof PowerGeneratorBlock
                ? state.getValue(FACING) : Direction.SOUTH;
        float best = 0f;
        for (Direction direction : new Direction[]{facing, facing.getOpposite()}) {
            BlockEntity be = level.getBlockEntity(pos.relative(direction));
            if (!isKinetic(be)) continue;
            try {
                Method method = be.getClass().getMethod("getSpeed");
                Object result = method.invoke(be);
                if (result instanceof Number number) {
                    float speed = number.floatValue();
                    if (Math.abs(speed) > Math.abs(best)) best = speed;
                }
            } catch (ReflectiveOperationException | RuntimeException ignored) {
                // not a kinetic block entity
            }
        }
        return best;
    }

    /** True when the given direction at the generator's shaft axis holds a Create kinetic block. */
    public static boolean hasKineticNeighbor(Level level, BlockPos pos, Direction direction) {
        return isKinetic(level.getBlockEntity(pos.relative(direction)));
    }

    private static boolean isKinetic(BlockEntity be) {
        if (be == null) return false;
        try {
            be.getClass().getMethod("getSpeed");
            return true;
        } catch (NoSuchMethodException | RuntimeException ignored) {
            return false;
        }
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        if (!level.isClientSide) {
            float rpm = findRpm(level, pos);
            boolean running = rpm >= 1.0f;
            player.displayClientMessage(Component.translatable("message.create_datacenters.generator_status",
                    Component.translatable(running ? "message.create_datacenters.generator_running" : "message.create_datacenters.generator_stopped"),
                    String.format(Locale.ROOT, "%.0f", rpm)), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) NetworkData.removeAt(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }
}
