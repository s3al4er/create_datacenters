package com.createdatacenters.content.power;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.dcos.ServerResourceManager;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.RackLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Electrical distribution panel ("щитовая"): one power input (top face), ten breaker-protected
 * outputs (bottom front strip). The front door only covers the breaker area and opens/closes on
 * an empty-hand click; breakers are toggled by clicking inside while the door is open.
 */
public class PowerPanelBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
    public static final int OUTPUT_COUNT = PowerPanelBlockEntity.OUTPUT_COUNT;

    public static final float DOOR_X0 = 2.2f;
    public static final float DOOR_X1 = 13.8f;
    public static final float DOOR_Y0 = 2.2f;
    public static final float DOOR_Y1 = 15.6f;
    public static final float DOOR_Z_FRONT = 12.7f;

    private static final float BODY_X0 = 2.0f, BODY_X1 = 14.0f;
    private static final float BODY_Y0 = 0.0f, BODY_Y1 = 16.0f;
    private static final float BODY_Z0 = 4.0f, BODY_Z1 = 12.0f;
    private static final float STRIP_Y1 = 2.0f;

    private static final float PORT_X0 = 2.6f;
    private static final float PORT_STEP = 1.2f;

    private static final Map<Direction, VoxelShape> SHAPES_CLOSED = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> SHAPES_OPEN = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            VoxelShape body = RackLayout.shapeFor(BODY_X0, BODY_Y0, BODY_Z0, BODY_X1, BODY_Y1, BODY_Z1, facing);
            VoxelShape strip = RackLayout.shapeFor(BODY_X0, 0f, BODY_Z1, BODY_X1, STRIP_Y1, DOOR_Z_FRONT, facing);
            VoxelShape input = RackLayout.shapeFor(7.0f, 15.9f, 7.0f, 9.0f, 16.0f, 9.0f, facing);
            VoxelShape door = RackLayout.shapeFor(DOOR_X0, DOOR_Y0, BODY_Z1, DOOR_X1, DOOR_Y1, DOOR_Z_FRONT, facing);
            SHAPES_OPEN.put(facing, Shapes.or(body, strip, input));
            SHAPES_CLOSED.put(facing, Shapes.or(body, strip, input, door));
        }
    }

    public PowerPanelBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(OPEN, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(PowerPanelBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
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
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PowerPanelBlockEntity(pos, state);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        return List.of(new ItemStack(CDItems.POWER_PANEL.get()));
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) NetworkData.removeAt(level, pos);
        return super.playerWillDestroy(level, pos, state, player);
    }

    /** Model-space X of output port centre (0..9), in model pixels. */
    public static float outputPortX(int output) {
        return PORT_X0 + output * PORT_STEP;
    }

    /** Model-space output index at a front-strip hit, or -1. */
    public static int outputAtModelPx(float xPx, float yPx) {
        if (yPx < 0.0f || yPx > STRIP_Y1 + 0.15f) return -1;
        if (xPx < BODY_X0 - 0.2f || xPx > BODY_X1 + 0.2f) return -1;
        int idx = Math.round((xPx - PORT_X0) / PORT_STEP);
        return Math.max(0, Math.min(OUTPUT_COUNT - 1, idx));
    }

    /** Breaker index (0..9) at a front hit inside the open panel, or -1. */
    public static int breakerAtModelPx(float xPx, float yPx) {
        if (yPx < 3.2f || yPx > 14.7f) return -1;
        boolean left = xPx >= 3.2f && xPx <= 7.6f;
        boolean right = xPx >= 8.4f && xPx <= 12.8f;
        if (!left && !right) return -1;
        int row = (int) Math.floor((yPx - 3.2f) / 2.3f);
        if (row < 0 || row >= 5) return -1;
        float localY = yPx - (3.2f + row * 2.3f);
        if (localY > 1.9f) return -1;
        return row * 2 + (left ? 0 : 1);
    }

    public static float breakerRowY(int output) {
        return 3.2f + (output / 2) * 2.3f;
    }

    public static float breakerColX(int output) {
        return (output % 2 == 0) ? 3.2f : 8.4f;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        Direction facing = state.getValue(FACING);
        boolean front = hit.getDirection() == facing;
        float[] m = RackLayout.toModelPx(pos, hit.getLocation(), facing);
        boolean open = state.getValue(OPEN);

        if (player.isShiftKeyDown()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!open) {
            boolean onDoor = front && m[0] >= DOOR_X0 && m[0] <= DOOR_X1 && m[1] >= DOOR_Y0 && m[1] <= DOOR_Y1;
            if (!onDoor) return InteractionResult.PASS;
            level.setBlock(pos, state.setValue(OPEN, true), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.7f, 1.05f);
            return InteractionResult.CONSUME;
        }

        if (front) {
            int breaker = breakerAtModelPx(m[0], m[1]);
            if (breaker >= 0 && level.getBlockEntity(pos) instanceof PowerPanelBlockEntity be) {
                boolean on = be.toggle(breaker);
                be.markChanged();
                NetworkData net = NetworkData.get(level);
                if (!on) cutOutputPower(level, net, pos, breaker);
                level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6f, on ? 1.0f : 0.7f);
                player.displayClientMessage(Component.translatable(
                        on ? "message.create_datacenters.panel_breaker_on" : "message.create_datacenters.panel_breaker_off",
                        breaker + 1), true);
                return InteractionResult.CONSUME;
            }
            if (m[1] > STRIP_Y1) {
                level.setBlock(pos, state.setValue(OPEN, false), Block.UPDATE_ALL);
                level.playSound(null, pos, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 0.7f, 1.0f);
                return InteractionResult.CONSUME;
            }
        }
        return InteractionResult.SUCCESS;
    }

    /** Cuts power to everything fed by one output (connected rack(s) and chained panels). */
    private static void cutOutputPower(Level level, NetworkData net, BlockPos panelPos, int output) {
        NetworkEndpoint out = new NetworkEndpoint(Kind.PANEL_OUTPUT, panelPos, output);
        for (NetworkEndpoint partner : net.partnersOf(out)) {
            if (partner.kind() == Kind.RACK_POWER) {
                powerOffRack(level, partner.pos());
            } else if (partner.kind() == Kind.PANEL_INPUT) {
                cutWholePanel(level, net, partner.pos(), new HashSet<>());
            }
        }
    }

    private static void cutWholePanel(Level level, NetworkData net, BlockPos panelPos, Set<BlockPos> visited) {
        if (!visited.add(panelPos)) return;
        for (int p = 0; p < OUTPUT_COUNT; p++) {
            NetworkEndpoint out = new NetworkEndpoint(Kind.PANEL_OUTPUT, panelPos, p);
            for (NetworkEndpoint partner : net.partnersOf(out)) {
                if (partner.kind() == Kind.RACK_POWER) {
                    powerOffRack(level, partner.pos());
                } else if (partner.kind() == Kind.PANEL_INPUT) {
                    cutWholePanel(level, net, partner.pos(), visited);
                }
            }
        }
    }

    private static void powerOffRack(Level level, BlockPos rackPos) {
        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, rackPos);
        if (rack == null) return;
        for (int slot = 0; slot < RackLayout.SLOT_COUNT; slot++) {
            ItemStack stack = rack.getServer(slot);
            if (stack.isEmpty()) continue;
            ServerData data = ServerData.fromItem(stack);
            if (!data.isOn()) continue;
            data.setOn(false);
            data.writeToItem(stack);
            rack.markChanged();
            ServerResourceManager.leave(level, rackPos, slot);
            if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, rackPos, slot);
        }
    }
}
