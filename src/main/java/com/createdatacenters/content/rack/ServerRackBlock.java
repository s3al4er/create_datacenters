package com.createdatacenters.content.rack;

import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.network.NetworkGui;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkHelper;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.dcos.DcosServerSessions;
import com.createdatacenters.dcos.ServerResourceManager;
import net.minecraft.server.level.ServerLevel;
import com.createdatacenters.content.server.ServerItem;
import com.createdatacenters.registry.CDBlocks;
import com.createdatacenters.registry.CDItems;
import com.createdatacenters.util.RackLayout;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * The 42U server rack: two blocks tall, 42 rack units (y = 3px .. 31px) with 6 server slots of 7U.
 *
 * Interactions:
 *  - right-click with an empty hand: open / close the mesh door
 *  - shift-right-click with an assembled server item: mount it into the slot under the crosshair
 *  - shift-right-click with an empty hand: take the server under the crosshair out of the rack
 */
public class ServerRackBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    public static final BooleanProperty OPEN = BooleanProperty.create("open");

    public ServerRackBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.SOUTH)
                .setValue(HALF, DoubleBlockHalf.LOWER)
                .setValue(OPEN, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(ServerRackBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return Shapes.block();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HALF, OPEN);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new ServerRackBlockEntity(pos, state) : null;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockPos pos = context.getClickedPos();
        Level level = context.getLevel();
        if (pos.getY() < level.getMaxBuildHeight() - 1 && level.getBlockState(pos.above()).canBeReplaced(context)) {
            return defaultBlockState()
                    .setValue(FACING, context.getHorizontalDirection().getOpposite())
                    .setValue(HALF, DoubleBlockHalf.LOWER)
                    .setValue(OPEN, false);
        }
        return null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        level.setBlock(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
    }

    @Override
    protected BlockState updateShape(BlockState state, Direction direction, BlockState neighborState, LevelAccessor level, BlockPos pos, BlockPos neighborPos) {
        DoubleBlockHalf half = state.getValue(HALF);
        if (direction.getAxis() == Direction.Axis.Y && (half == DoubleBlockHalf.LOWER) == (direction == Direction.UP)) {
            if (neighborState.is(this) && neighborState.getValue(HALF) != half) {
                return state.setValue(FACING, neighborState.getValue(FACING)).setValue(OPEN, neighborState.getValue(OPEN));
            }
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, direction, neighborState, level, pos, neighborPos);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            // drop LAN / switch / power links that belong to this rack
            NetworkData.removeAt(level, lowerPos(state, pos));
            BlockPos lower = lowerPos(state, pos);
            if (level instanceof ServerLevel sl) {
                ServerResourceManager.leaveRack(sl, lower);
                for (int s = 0; s < RackLayout.SLOT_COUNT; s++) DcosServerSessions.onServerPoweredOff(sl, lower, s);
            }
        }
        if (!level.isClientSide && state.getValue(HALF) == DoubleBlockHalf.UPPER) {
            // The drop lives on the lower half; drop it here since the lower half disappears silently.
            BlockPos lowerPos = pos.below();
            BlockState lowerState = level.getBlockState(lowerPos);
            if (lowerState.is(this) && lowerState.getValue(HALF) == DoubleBlockHalf.LOWER) {
                if (!player.isCreative()) {
                    for (ItemStack drop : buildLoot(lowerState, getRack(level, lowerPos))) {
                        Block.popResource(level, lowerPos, drop);
                    }
                }
                level.setBlock(lowerPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                level.levelEvent(player, 2001, lowerPos, Block.getId(lowerState));
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        if (state.getValue(HALF) == DoubleBlockHalf.UPPER) return List.of();
        BlockEntity be = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        return buildLoot(state, be instanceof ServerRackBlockEntity rack ? rack : null);
    }

    /** True for the original rack with the built-in 8-port switch head; APC NetShelter has none. */
    public boolean hasBuiltInSwitch() {
        return true;
    }

    protected ItemStack rackDropItem() {
        return new ItemStack(CDItems.SERVER_RACK.get());
    }

    protected List<ItemStack> buildLoot(BlockState state, @Nullable ServerRackBlockEntity rack) {
        List<ItemStack> loot = new ArrayList<>();
        loot.add(rackDropItem());
        if (rack != null) {
            rack.collectServers(loot);
            rack.collectDevices(loot);
        }
        return loot;
    }

    // --- helpers ------------------------------------------------------------------------------

    public static BlockPos lowerPos(BlockState state, BlockPos pos) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
    }

    @Nullable
    public static ServerRackBlockEntity getRack(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        BlockPos lower = state.getBlock() instanceof ServerRackBlock ? lowerPos(state, pos) : pos;
        return level.getBlockEntity(lower) instanceof ServerRackBlockEntity rack ? rack : null;
    }

    // --- interactions -------------------------------------------------------------------------

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.getItem() instanceof ServerItem && player.isShiftKeyDown()) {
            // Shift + item normally bypasses the block (Item#useOn handles it); this covers the rest.
            InteractionResult result = tryInsertServer(level, pos, state, player, stack, hand, hit.getLocation(), hit.getDirection());
            if (result.consumesAction()) {
                return ItemInteractionResult.sidedSuccess(level.isClientSide);
            }
        }
        // Empty hand -> useWithoutItem (door / extraction); other items -> normal placement/use.
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        BlockPos lowerPos = lowerPos(state, pos);
        BlockState lowerState = level.getBlockState(lowerPos);
        ServerRackBlockEntity rack = getRack(level, lowerPos);
        if (rack == null) return InteractionResult.PASS;

        if (!level.isClientSide) {
            Vec3 hitLocation = adjustFrontHit(lowerPos, lowerState, hit.getLocation(), hit.getDirection(), player);
            BlockHitResult adjusted = new BlockHitResult(hitLocation, hit.getDirection(), hit.getBlockPos(), hit.isInside());
            if (player.isShiftKeyDown()) {
                extractServer(level, lowerPos, lowerState, rack, player, hitLocation);
            } else {
                handleEmptyHandClick(level, lowerPos, lowerState, rack, player, adjusted);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * Mounted equipment is visually recessed ~1px behind the full-cube rack collider. Intersecting the
     * player's look ray with the equipment front plane (z = 15px) avoids vertical drift when clicking
     * a 1U switch at an angle (which otherwise hit a server several rack units away).
     */
    private static Vec3 adjustFrontHit(BlockPos lowerPos, BlockState lowerState, Vec3 hitLocation, Direction clickedFace, Player player) {
        if (player == null || clickedFace != lowerState.getValue(FACING)) return hitLocation;
        Direction facing = lowerState.getValue(FACING);
        Vec3 eye = player.getEyePosition(1.0f);
        Vec3 look = player.getLookAngle();
        float wx = (float) ((eye.x - lowerPos.getX()) * 16.0);
        float wy = (float) ((eye.y - lowerPos.getY()) * 16.0);
        float wz = (float) ((eye.z - lowerPos.getZ()) * 16.0);
        float mx, my = wy, mz;
        float mdx, mdy = (float) look.y, mdz;
        switch (facing) {
            case WEST -> { mx = wz; mz = 16.0f - wx; mdx = (float) look.z; mdz = (float) -look.x; }
            case NORTH -> { mx = 16.0f - wx; mz = 16.0f - wz; mdx = (float) -look.x; mdz = (float) -look.z; }
            case EAST -> { mx = 16.0f - wz; mz = wx; mdx = (float) -look.z; mdz = (float) look.x; }
            default -> { mx = wx; mz = wz; mdx = (float) look.x; mdz = (float) look.z; }
        }
        if (Math.abs(mdz) < 1e-4f) return hitLocation;
        float targetZ = RackLayout.CHASSIS_Z1_PX;
        float t = (targetZ - mz) / mdz;
        if (t <= 0.0f) return hitLocation;
        float hitX = mx + t * mdx;
        float hitY = my + t * mdy;
        if (hitX < 0.5f || hitX > 15.5f || hitY < 0.5f || hitY > 31.5f) return hitLocation;
        float[] worldLocal = RackLayout.rotateXZ(hitX / 16.0f, targetZ / 16.0f, facing);
        return new Vec3(
                lowerPos.getX() + worldLocal[0],
                lowerPos.getY() + hitY / 16.0f,
                lowerPos.getZ() + worldLocal[1]);
    }

    /**
     * Empty-hand click on the rack (door open or closed):
     *  - closed door: only the mesh door area of the front face opens it;
     *  - open door: clicking a mounted server does NOT touch the door - the power button on the server's front
     *    bezel toggles it, the rest of the server front is ignored; the frame / an empty bay closes the door.
     */
    private void handleEmptyHandClick(Level level, BlockPos lowerPos, BlockState lowerState, ServerRackBlockEntity rack, Player player, BlockHitResult hit) {
        Direction facing = lowerState.getValue(FACING);
        boolean front = hit.getDirection() == facing;
        float[] m = RackLayout.toModelPx(lowerPos, hit.getLocation(), facing);
        float x = m[0];
        float y = m[1];
        boolean open = lowerState.getValue(OPEN);

        if (!open) {
            boolean onDoor = front && x >= RackLayout.DOOR_X0_PX && x <= RackLayout.DOOR_X1_PX
                    && y >= RackLayout.DOOR_Y0_PX && y <= RackLayout.DOOR_Y1_PX;
            if (onDoor) {
                setOpen(level, lowerPos, lowerState, true);
                level.playSound(null, lowerPos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.0f);
            }
            return;
        }

        if (front && x >= RackLayout.CHASSIS_X0_PX && x <= RackLayout.CHASSIS_X1_PX
                && y >= RackLayout.RACK_BOTTOM_PX && y <= RackLayout.RACK_TOP_PX) {
            int unit = RackLayout.rackUnitAtPx(y);
            if (!rack.getSwitch(unit).isEmpty()) {
                if (RackDevices.isManagedSwitch(rack.getSwitch(unit))) {
                    NetworkGui.openManagedSwitchScreen(player, level, lowerPos, unit);
                } else {
                    NetworkGui.openSwitchScreen(player, level, lowerPos, unit);
                }
                return; // clicked a mounted 1U switch: never toggles the door
            }
            int slot = RackLayout.slotAt(y / 16.0);
            if (!rack.getServer(slot).isEmpty()) {
                NetworkGui.openServerScreen(player, level, lowerPos, slot);
                return; // clicked a mounted server: open its GUI, never toggles the door
            }
            float localY = y - RackLayout.slotBottomPx(slot);
            float deviceZone = RackLayout.RACK_DEVICES_PER_SLOT * RackLayout.RACK_DEVICE_HEIGHT_PX;
            if (localY >= 0 && localY < deviceZone) {
                int sub = Math.max(0, Math.min(RackLayout.RACK_DEVICES_PER_SLOT - 1,
                        (int) Math.floor(localY / RackLayout.RACK_DEVICE_HEIGHT_PX)));
                int deviceIndex = RackLayout.deviceIndex(slot, sub);
                if (!rack.getDevice(deviceIndex).isEmpty()) {
                    NetworkGui.openDeviceScreen(player, level, lowerPos, slot, sub);
                    return; // clicked a mounted 2U device: never toggles the door
                }
            }
        }

        // frame, empty bay or anywhere else: close the door
        setOpen(level, lowerPos, lowerState, false);
        level.playSound(null, lowerPos, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 0.8f, 1.0f);
    }

    private void toggleMountedPower(Level level, BlockPos lowerPos, ServerRackBlockEntity rack, int slot, Player player) {
        ItemStack stack = rack.getServer(slot);
        ServerData data = ServerData.fromItem(stack);
        if (data.isOn()) {
            data.setOn(false);
            data.writeToItem(stack);
            rack.markChanged();
            ServerResourceManager.leave(level, lowerPos, slot);
            if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, lowerPos, slot);
            level.playSound(null, lowerPos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.7f, 0.6f);
            player.displayClientMessage(Component.translatable("message.create_datacenters.powered_off"), true);
            return;
        }
        NetworkData net = NetworkData.get(level);
        if (!net.isRackPowered(level, lowerPos)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.no_power").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return;
        }
        data.setOn(true);
        data.writeToItem(stack);
        rack.markChanged();
        if (level instanceof ServerLevel sl && ServerResourceManager.registerAndEnforce(sl, lowerPos, slot, data).culpritKilled()) {
            return;
        }
        level.playSound(null, lowerPos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.7f, 1.0f);
        boolean online = net.isServerMountedOnline(level, lowerPos, slot);
        player.displayClientMessage(Component.translatable(online ? "message.create_datacenters.powered_on_net" : "message.create_datacenters.powered_on_nonet")
                .withStyle(online ? ChatFormatting.GREEN : ChatFormatting.YELLOW), true);
    }

    /** Called from ServerItem#useOn when shift-right-clicking the rack with an assembled server. */
    public InteractionResult tryInsertServer(Level level, BlockPos clickedPos, BlockState state, Player player,
                                             ItemStack stack, InteractionHand hand, Vec3 hitLocation, Direction clickedFace) {
        BlockPos lowerPos = lowerPos(state, clickedPos);
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!(lowerState.getBlock() instanceof ServerRackBlock)) return InteractionResult.PASS;
        ServerRackBlockEntity rack = getRack(level, lowerPos);
        if (rack == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!lowerState.getValue(OPEN)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_door_closed").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return InteractionResult.CONSUME;
        }

        hitLocation = adjustFrontHit(lowerPos, lowerState, hitLocation, clickedFace, player);
        int aimed = RackLayout.slotAt(hitLocation.y - lowerPos.getY());
        int slot = rack.findFreeSlot(aimed);
        if (slot < 0) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_full").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return InteractionResult.CONSUME;
        }

        ItemStack mounted = stack.copyWithCount(1);
        ServerData mountedData = ServerData.fromItem(mounted);
        if (mountedData.owner() == null) {
            mountedData.setOwner(player.getUUID(), player.getGameProfile().getName());
            mountedData.writeToItem(mounted);
        }
        rack.setServer(slot, mounted);
        if (!player.isCreative()) stack.shrink(1);
        rack.markChanged();
        if (level instanceof ServerLevel sl && mountedData.isOn()) {
            ServerResourceManager.Result rr = ServerResourceManager.registerAndEnforce(sl, lowerPos, slot, mountedData);
            if (rr.culpritKilled()) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.powered_off"), true);
            }
        }

        int uFrom = slot * RackLayout.SERVER_U + 1;
        int uTo = (slot + 1) * RackLayout.SERVER_U;
        level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.8f, 1.0f);
        player.displayClientMessage(Component.translatable("message.create_datacenters.rack_inserted", slot + 1, RackLayout.SLOT_COUNT, uFrom, uTo), true);
        return InteractionResult.CONSUME;
    }

    private void extractServer(Level level, BlockPos lowerPos, BlockState lowerState, ServerRackBlockEntity rack, Player player, Vec3 hitLocation) {
        if (!lowerState.getValue(OPEN)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_door_closed").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return;
        }

        int aimedUnit = RackLayout.rackUnitAt(hitLocation.y - lowerPos.getY());
        int aimed = RackLayout.slotAt(hitLocation.y - lowerPos.getY());
        float yPx = (float) ((hitLocation.y - lowerPos.getY()) * 16.0);
        float localY = yPx - RackLayout.slotBottomPx(aimed);
        // A mounted 1U plain switch in the aimed rack unit is taken out first.
        if (!rack.getSwitch(aimedUnit).isEmpty()) {
            ItemStack sw = rack.removeSwitch(aimedUnit);
            NetworkData.removePlainSwitchLinks(level, lowerPos, aimedUnit);
            rack.markChanged();
            if (!player.getInventory().add(sw)) player.drop(sw, false);
            level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.25f);
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_switch_removed", aimedUnit + 1), true);
            return;
        }
        // A mounted 2U device under the crosshair is taken out first.
        float deviceZone = RackLayout.RACK_DEVICES_PER_SLOT * RackLayout.RACK_DEVICE_HEIGHT_PX;
        if (localY >= 0 && localY < deviceZone) {
            int sub = Math.max(0, Math.min(RackLayout.RACK_DEVICES_PER_SLOT - 1,
                    (int) Math.floor(localY / RackLayout.RACK_DEVICE_HEIGHT_PX)));
            int deviceIndex = RackLayout.deviceIndex(aimed, sub);
            ItemStack device = rack.getDevice(deviceIndex);
            RackDevices.DeviceKind kind = RackDevices.kindOf(device);
            if (kind != null) {
                rack.removeDevice(deviceIndex);
                NetworkData.removeDeviceLinks(level, lowerPos, RackDevices.fiberKind(kind), deviceIndex);
                rack.markChanged();
                if (!player.getInventory().add(device)) player.drop(device, false);
                level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.15f);
                player.displayClientMessage(Component.translatable("message.create_datacenters.rack_device_removed", aimed + 1, sub + 1), true);
                return;
            }
        }

        int slot = rack.findOccupiedSlot(aimed);
        if (slot < 0) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_empty").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return;
        }

        ItemStack server = rack.removeServer(slot);
        NetworkData.removeEndpoint(level, new NetworkEndpoint(NetworkEndpoint.Kind.SERVER, lowerPos, slot));
        ServerResourceManager.leave(level, lowerPos, slot);
        if (level instanceof ServerLevel sl) DcosServerSessions.onServerPoweredOff(sl, lowerPos, slot);
        rack.markChanged();
        if (!server.isEmpty() && !player.getInventory().add(server)) {
            player.drop(server, false);
        }
        level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.0f);
        player.displayClientMessage(Component.translatable("message.create_datacenters.rack_removed", slot + 1), true);
    }

    /** Called from RackDeviceItem#useOn when shift-right-clicking the rack with a 2U ISP device. */
    public InteractionResult tryInsertDevice(Level level, BlockPos clickedPos, BlockState state, Player player,
                                             ItemStack stack, InteractionHand hand, Vec3 hitLocation, Direction clickedFace) {
        BlockPos lowerPos = lowerPos(state, clickedPos);
        BlockState lowerState = level.getBlockState(lowerPos);
        if (!(lowerState.getBlock() instanceof ServerRackBlock)) return InteractionResult.PASS;
        ServerRackBlockEntity rack = getRack(level, lowerPos);
        if (rack == null) return InteractionResult.PASS;
        boolean plainSwitch = RackDevices.isRackSwitch(stack);
        if (!plainSwitch && RackDevices.kindOf(stack) == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (!lowerState.getValue(OPEN)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_door_closed").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return InteractionResult.CONSUME;
        }
        hitLocation = adjustFrontHit(lowerPos, lowerState, hitLocation, clickedFace, player);
        int slot = RackLayout.slotAt(hitLocation.y - lowerPos.getY());
        if (!rack.getServer(slot).isEmpty()) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_device_blocked").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return InteractionResult.CONSUME;
        }
        if (plainSwitch) {
            int aimedUnit = RackLayout.rackUnitAt(hitLocation.y - lowerPos.getY());
            int freeUnit = rack.findFreePlainSwitchSlot(aimedUnit);
            if (freeUnit < 0) {
                player.displayClientMessage(Component.translatable("message.create_datacenters.rack_device_no_space").withStyle(ChatFormatting.RED), true);
                level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
                return InteractionResult.CONSUME;
            }
            rack.setSwitch(freeUnit, stack.copyWithCount(1));
            if (!player.isCreative()) stack.shrink(1);
            rack.markChanged();
            level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.8f, 1.3f);
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_switch_inserted", freeUnit + 1), true);
            return InteractionResult.CONSUME;
        }
        float yPx = (float) ((hitLocation.y - lowerPos.getY()) * 16.0);
        float localY = yPx - RackLayout.slotBottomPx(slot);
        int preferredSub = localY < 0 ? 0 : Math.min(RackLayout.RACK_DEVICES_PER_SLOT - 1,
                (int) Math.floor(localY / RackLayout.RACK_DEVICE_HEIGHT_PX));
        int sub = rack.findFreeDeviceSubslot(slot, preferredSub);
        if (sub < 0) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.rack_device_no_space").withStyle(ChatFormatting.RED), true);
            level.playSound(null, lowerPos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
            return InteractionResult.CONSUME;
        }
        rack.setDevice(RackLayout.deviceIndex(slot, sub), stack.copyWithCount(1));
        if (!player.isCreative()) stack.shrink(1);
        rack.markChanged();
        level.playSound(null, lowerPos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.8f, 1.2f);
        player.displayClientMessage(Component.translatable("message.create_datacenters.rack_device_inserted", slot + 1, sub + 1), true);
        return InteractionResult.CONSUME;
    }

    private static void setOpen(Level level, BlockPos lowerPos, BlockState lowerState, boolean open) {
        level.setBlock(lowerPos, lowerState.setValue(OPEN, open), Block.UPDATE_ALL);
        BlockPos upperPos = lowerPos.above();
        BlockState upperState = level.getBlockState(upperPos);
        if (upperState.is(lowerState.getBlock())) {
            level.setBlock(upperPos, upperState.setValue(OPEN, open), Block.UPDATE_ALL);
        }
    }
}
