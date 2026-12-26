package com.createdatacenters.content.server;

import com.createdatacenters.registry.CDItems;
import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkGui;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.dcos.ServerResourceManager;
import com.createdatacenters.registry.CDBlocks;
import com.createdatacenters.util.RackLayout;
import com.createdatacenters.util.ServerLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The server chassis / assembled server block.
 *
 * Open chassis: right-click components to install them, right-click with an empty hand to close the lid
 * (only once the minimum build is complete). Shift-right-click picks the block up: a closed server turns
 * into a Server item, an open chassis turns back into a chassis plus its components.
 * Right-click a closed server to open the lid again.
 */
public class ServerBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty CLOSED = BooleanProperty.create("closed");

    private static final Map<Direction, VoxelShape> SHAPES_OPEN = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> SHAPES_CLOSED = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES_OPEN.put(facing, shapeFor(RackLayout.SERVER_HEIGHT_PX, facing));
            SHAPES_CLOSED.put(facing, shapeFor(RackLayout.LID_TOP_PX, facing));
        }
    }

    public ServerBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(CLOSED, false));
    }

    private static VoxelShape shapeFor(float heightPx, Direction facing) {
        float[] a = RackLayout.rotateXZ(RackLayout.px(RackLayout.CHASSIS_X0_PX), RackLayout.px(RackLayout.CHASSIS_Z0_PX), facing);
        float[] b = RackLayout.rotateXZ(RackLayout.px(RackLayout.CHASSIS_X1_PX), RackLayout.px(RackLayout.CHASSIS_Z1_PX), facing);
        double x0 = Math.min(a[0], b[0]);
        double z0 = Math.min(a[1], b[1]);
        double x1 = Math.max(a[0], b[0]);
        double z1 = Math.max(a[1], b[1]);
        return Shapes.box(x0, 0.0, z0, x1, RackLayout.px(heightPx), z1);
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(ServerBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        // BaseEntityBlock defaults to INVISIBLE (for blocks that render entirely in a BER).
        // The chassis and lid are regular JSON models; only the installed components are drawn by the BER.
        return RenderShape.MODEL;
    }

    @Override
    protected VoxelShape getShape(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        return (state.getValue(CLOSED) ? SHAPES_CLOSED : SHAPES_OPEN).get(facing);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ServerBlockEntity(pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, CLOSED);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite())
                .setValue(CLOSED, false);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ServerBlockEntity be) {
            if (stack.getItem() instanceof ServerItem) {
                be.getData().copyFrom(ServerData.fromItem(stack));
            }
            if (be.getData().owner() == null && placer instanceof Player player) {
                be.getData().setOwner(player.getUUID(), player.getGameProfile().getName());
            }
            be.dataChanged();
            if (level instanceof ServerLevel sl && be.getData().isOn()) {
                ServerResourceManager.registerAndEnforce(sl, pos, -1, be.getData());
            }
        }
    }

    @Nullable
    public static ServerBlockEntity getBlockEntity(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ServerBlockEntity be ? be : null;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // Shift-right-click with an empty hand arrives here; with an item in hand it usually goes to
        // Item#useOn (PartItem / ServerItem) which calls handlePickUp as well.
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide) pickUpServerSide(level, pos, player);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        ServerPart part = ServerPart.of(stack);
        if (part != null) {
            ServerBlockEntity be = getBlockEntity(level, pos);
            if (be == null) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (!level.isClientSide) installPart(level, pos, state, be, player, stack, part);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        // Empty hand and everything else: let the default block interaction run (lid, power button, cables).
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        ServerBlockEntity be = getBlockEntity(level, pos);
        if (be == null) return InteractionResult.PASS;
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                pickUp(level, pos, state, be, player);
            } else if (state.getValue(CLOSED)) {
                if (hit.getDirection() == state.getValue(FACING)) {
                    NetworkGui.openServerScreen(player, level, pos, -1);
                } else {
                    toggleLid(level, pos, state, be, player);
                }
            } else {
                toggleLid(level, pos, state, be, player);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Opens the lid of a standalone closed server (also used from the Server Control GUI). */
    public static boolean openStandaloneLid(Level level, BlockPos pos, Player player) {
        BlockState state = level.getBlockState(pos);
        ServerBlockEntity be = getBlockEntity(level, pos);
        if (be == null || !(state.getBlock() instanceof ServerBlock) || !state.getValue(CLOSED)) return false;
        level.setBlock(pos, state.setValue(CLOSED, false), Block.UPDATE_ALL);
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.1f);
        if (player != null) message(player, "message.create_datacenters.lid_opened");
        return true;
    }

    /** True when the click landed on the power button on the front bezel. */
    public static boolean isPowerButtonHit(BlockState state, BlockPos pos, BlockHitResult hit) {
        Direction facing = state.getValue(FACING);
        if (hit.getDirection() != facing) return false; // front face only
        float[] m = RackLayout.toModelPx(pos, hit.getLocation(), facing);
        return m[0] >= RackLayout.POWER_BUTTON_X0_PX && m[0] <= RackLayout.POWER_BUTTON_X1_PX
                && m[1] >= RackLayout.POWER_BUTTON_Y0_PX && m[1] <= RackLayout.POWER_BUTTON_Y1_PX;
    }

    private void togglePower(Level level, BlockPos pos, ServerBlockEntity be, Player player) {
        ServerData data = be.getData();
        if (data.isOn()) {
            data.setOn(false);
            be.dataChanged();
            ServerResourceManager.leave(level, pos, -1);
            if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, pos, -1);
            level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.7f, 0.6f);
            message(player, "message.create_datacenters.powered_off");
            return;
        }
        data.setOn(true);
        be.dataChanged();
        if (level instanceof ServerLevel sl && ServerResourceManager.registerAndEnforce(sl, pos, -1, data).culpritKilled()) {
            return;
        }
        level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.7f, 1.0f);
        boolean online = NetworkData.get(level).isStandaloneServerOnline(level, pos);
        player.displayClientMessage(Component.translatable(online ? "message.create_datacenters.powered_on_net" : "message.create_datacenters.powered_on_nonet")
                .withStyle(online ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
    }

    private void pickUpServerSide(Level level, BlockPos pos, Player player) {
        ServerBlockEntity be = getBlockEntity(level, pos);
        if (be != null) pickUp(level, pos, level.getBlockState(pos), be, player);
    }

    /** Shift-right-click entry point, also called from PartItem#useOn when a component is held. */
    public InteractionResult handlePickUp(Level level, BlockPos pos, Player player) {
        if (getBlockEntity(level, pos) == null) return InteractionResult.PASS;
        if (!level.isClientSide) pickUpServerSide(level, pos, player);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // --- interaction logic --------------------------------------------------------------------

    private void installPart(Level level, BlockPos pos, BlockState state, ServerBlockEntity be, Player player, ItemStack stack, ServerPart part) {
        ServerData data = be.getData();

        if (state.getValue(CLOSED)) {
            message(player, "message.create_datacenters.lid_is_closed");
            playFail(level, pos);
            return;
        }
        if (part.requires != null && !data.has(part.requires)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.requires", part.requires.coloredName()).withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }
        if (data.isFull(part)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.slots_full", part.coloredName(), part.maxCount).withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }

        int now = data.add(part);
        if (!player.isCreative()) stack.shrink(1);
        be.dataChanged();
        if (level instanceof ServerLevel sl && data.isOn()) {
            ServerResourceManager.Result rr = ServerResourceManager.refresh(sl, pos, -1, data);
            if (rr.culpritKilled()) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.powered_off"), true);
            }
        }

        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.7f, 0.85f + 0.06f * now);
        player.displayClientMessage(Component.translatable("message.create_datacenters.installed", part.coloredName(), now, part.maxCount), true);
        if (level instanceof ServerLevel serverLevel) {
            float[] anchor = ServerLayout.anchor(part, now - 1);
            serverLevel.sendParticles(ParticleTypes.ELECTRIC_SPARK, pos.getX() + 0.5, pos.getY() + RackLayout.px(anchor[1]) + 0.1, pos.getZ() + 0.5, 4, 0.1, 0.05, 0.1, 0.01);
        }
    }

    private void toggleLid(Level level, BlockPos pos, BlockState state, ServerBlockEntity be, Player player) {
        if (state.getValue(CLOSED)) {
            level.setBlock(pos, state.setValue(CLOSED, false), Block.UPDATE_ALL);
            level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.1f);
            message(player, "message.create_datacenters.lid_opened");
            return;
        }

        ServerData data = be.getData();
        if (!data.isComplete()) {
            Component missing = joinParts(data.missing());
            player.displayClientMessage(Component.translatable("message.create_datacenters.missing", missing).withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }

        if (data.owner() == null) data.setOwner(player.getUUID(), player.getGameProfile().getName());
        be.dataChanged();
        level.setBlock(pos, state.setValue(CLOSED, true), Block.UPDATE_ALL);
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.9f, 0.9f);
        message(player, "message.create_datacenters.lid_closed");
    }

    private void pickUp(Level level, BlockPos pos, BlockState state, ServerBlockEntity be, Player player) {
        List<ItemStack> loot = buildLoot(state, be.getData());
        NetworkData.removeAt(level, pos);
        ServerResourceManager.leave(level, pos, -1);
        if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, pos, -1);
        level.removeBlock(pos, false);
        giveOrDrop(player, loot);
        level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.8f, 1.0f);
        message(player, state.getValue(CLOSED) ? "message.create_datacenters.picked_up" : "message.create_datacenters.picked_up_chassis");
    }

    private static void giveOrDrop(Player player, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            if (!player.getInventory().add(stack)) player.drop(stack, false);
        }
    }

    private static void message(Player player, String key) {
        player.displayClientMessage(Component.translatable(key), true);
    }

    private static void playFail(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
    }

    private static Component joinParts(List<ServerPart> parts) {
        MutableComponent result = Component.empty();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) result.append(Component.literal(", "));
            result.append(parts.get(i).coloredName());
        }
        return result;
    }

    /** What the block turns into when broken or picked up. */
    public static List<ItemStack> buildLoot(BlockState state, ServerData data) {
        List<ItemStack> loot = new ArrayList<>();
        if (state.getValue(CLOSED)) {
            ItemStack server = new ItemStack(CDItems.SERVER.get());
            data.writeToItem(server);
            loot.add(server);
        } else {
            loot.add(new ItemStack(CDItems.SERVER_CHASSIS.get()));
            for (ServerPart part : ServerPart.values()) {
                int count = data.get(part);
                while (count > 0) {
                    int n = Math.min(count, 64);
                    loot.add(new ItemStack(CDItems.itemFor(part), n));
                    count -= n;
                }
            }
        }
        return loot;
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            NetworkData.removeAt(level, pos);
            ServerResourceManager.leave(level, pos, -1);
            if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, pos, -1);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        BlockEntity be = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        ServerData data = be instanceof ServerBlockEntity sbe ? sbe.getData() : new ServerData();
        return buildLoot(state, data);
    }
}
