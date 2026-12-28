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
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Desktop PC tower: an open case accepts PC components (motherboard, CPU, cooler, RAM, GPU, PSU,
 * SSD); an empty-hand right-click closes the side panel once the required parts are installed.
 * On a closed PC the front face toggles power and the other faces open the side panel;
 * shift-right-click picks the PC up (or dismantles an open case into parts).
 * Right-click a connected monitor or the keyboard to open the DCOS terminal.
 */
public class PcBlock extends BaseEntityBlock {
    public static final DirectionProperty FACING = HorizontalDirectionalBlock.FACING;
    public static final BooleanProperty CLOSED = BooleanProperty.create("closed");

    private static final Map<Direction, VoxelShape> SHAPES_OPEN = new EnumMap<>(Direction.class);
    private static final Map<Direction, VoxelShape> SHAPES_CLOSED = new EnumMap<>(Direction.class);

    static {
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            SHAPES_OPEN.put(facing, RackLayout.shapeFor(
                    PcLayout.CASE_X0_PX, 0f, PcLayout.CASE_Z0_PX,
                    PcLayout.CASE_X1_PX, PcLayout.CASE_HEIGHT_PX, PcLayout.CASE_Z1_PX, facing));
            SHAPES_CLOSED.put(facing, RackLayout.shapeFor(
                    PcLayout.CASE_X0_PX, 0f, PcLayout.CASE_Z0_PX,
                    PcLayout.CASE_X1_PX, PcLayout.CASE_HEIGHT_PX + 0.35f, PcLayout.CASE_Z1_PX, facing));
        }
    }

    public PcBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH).setValue(CLOSED, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(PcBlock::new);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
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
        return new PcBlockEntity(pos, state);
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
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof PcBlockEntity be) {
            if (stack.getItem() instanceof PcItem) {
                be.getData().copyFrom(PcData.fromItem(stack));
            }
            be.dataChanged();
        }
    }

    @Nullable
    public static PcBlockEntity getBlockEntity(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof PcBlockEntity be ? be : null;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(stack)) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide) pickUpServerSide(level, pos, player);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        PcPart part = PcPart.of(stack);
        if (part != null) {
            PcBlockEntity be = getBlockEntity(level, pos);
            if (be == null) return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            if (!level.isClientSide) installPart(level, pos, state, be, player, stack, part);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (NetworkHelper.isNetworkCable(player.getMainHandItem())) return InteractionResult.PASS;
        PcBlockEntity be = getBlockEntity(level, pos);
        if (be == null) return InteractionResult.PASS;
        if (!level.isClientSide) {
            if (player.isShiftKeyDown()) {
                pickUp(level, pos, state, be, player);
            } else if (state.getValue(CLOSED)) {
                if (hit.getDirection() == state.getValue(FACING)) {
                    togglePower(level, pos, be, player);
                } else {
                    openPanel(level, pos, state, player);
                }
            } else {
                closePanel(level, pos, state, be, player);
            }
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Nullable
    public InteractionResult handlePickUp(Level level, BlockPos pos, Player player) {
        PcBlockEntity be = getBlockEntity(level, pos);
        if (be == null) return InteractionResult.PASS;
        if (!level.isClientSide) pickUp(level, pos, level.getBlockState(pos), be, player);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // --- interaction logic --------------------------------------------------------------------

    private void installPart(Level level, BlockPos pos, BlockState state, PcBlockEntity be, Player player,
                             ItemStack stack, PcPart part) {
        PcData data = be.getData();
        if (state.getValue(CLOSED)) {
            message(player, "message.create_datacenters.pc_case_closed");
            playFail(level, pos);
            return;
        }
        if (part.requires != null && !data.has(part.requires)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.requires", part.requires.coloredName())
                    .withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }
        if (data.isFull(part)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.slots_full", part.coloredName(), part.maxCount)
                    .withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }
        int now = data.add(part);
        if (!player.isCreative()) stack.shrink(1);
        be.dataChanged();
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.7f, 0.85f + 0.06f * now);
        player.displayClientMessage(Component.translatable("message.create_datacenters.installed", part.coloredName(), now, part.maxCount), true);
        if (level instanceof ServerLevel serverLevel) {
            float[] anchor = PcLayout.anchor(part, now - 1);
            serverLevel.sendParticles(ParticleTypes.ELECTRIC_SPARK, pos.getX() + RackLayout.px(anchor[0]), pos.getY() + RackLayout.px(anchor[1]), pos.getZ() + RackLayout.px(anchor[2]), 4, 0.1, 0.05, 0.1, 0.01);
        }
    }

    private void closePanel(Level level, BlockPos pos, BlockState state, PcBlockEntity be, Player player) {
        PcData data = be.getData();
        if (!data.isComplete()) {
            Component missing = joinParts(data.missing());
            player.displayClientMessage(Component.translatable("message.create_datacenters.missing", missing)
                    .withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }
        be.dataChanged();
        level.setBlock(pos, state.setValue(CLOSED, true), Block.UPDATE_ALL);
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.9f, 0.9f);
        message(player, "message.create_datacenters.pc_case_closed_done");
        PcNetwork.refreshMonitorForPc(level, pos);
    }

    private void openPanel(Level level, BlockPos pos, BlockState state, Player player) {
        level.setBlock(pos, state.setValue(CLOSED, false), Block.UPDATE_ALL);
        level.playSound(null, pos, SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.BLOCKS, 0.8f, 1.1f);
        if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
        PcNetwork.refreshMonitorForPc(level, pos);
        message(player, "message.create_datacenters.pc_case_opened");
    }

    private void togglePower(Level level, BlockPos pos, PcBlockEntity be, Player player) {
        PcData data = be.getData();
        boolean on = !data.isOn();
        if (on && !NetworkData.get(level).isPcPowered(level, pos)) {
            player.displayClientMessage(Component.translatable("message.create_datacenters.pc_no_power")
                    .withStyle(ChatFormatting.RED), true);
            playFail(level, pos);
            return;
        }
        data.setOn(on);
        be.dataChanged();
        if (!on && level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
        PcNetwork.refreshMonitorForPc(level, pos);
        level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.7f, on ? 1.0f : 0.6f);
        message(player, on ? "message.create_datacenters.pc_power_on" : "message.create_datacenters.pc_power_off");
    }

    private void pickUpServerSide(Level level, BlockPos pos, Player player) {
        PcBlockEntity be = getBlockEntity(level, pos);
        if (be != null) pickUp(level, pos, level.getBlockState(pos), be, player);
    }

    private void pickUp(Level level, BlockPos pos, BlockState state, PcBlockEntity be, Player player) {
        List<ItemStack> loot = buildLoot(state, be.getData());
        List<BlockPos> monitors = PcNetwork.monitorsLinkedTo(level, pos);
        NetworkData.removeAt(level, pos);
        if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
        PcNetwork.refreshMonitors(level, monitors);
        level.removeBlock(pos, false);
        for (ItemStack stack : loot) {
            if (!player.getInventory().add(stack)) player.drop(stack, false);
        }
        level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 0.8f, 1.0f);
        message(player, state.getValue(CLOSED) ? "message.create_datacenters.pc_picked_up" : "message.create_datacenters.pc_picked_up_case");
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide) {
            List<BlockPos> monitors = PcNetwork.monitorsLinkedTo(level, pos);
            NetworkData.removeAt(level, pos);
            if (level instanceof ServerLevel sl) DcosServerSessions.reset(sl, pos);
            PcNetwork.refreshMonitors(level, monitors);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        BlockEntity be = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        PcData data = be instanceof PcBlockEntity pbe ? pbe.getData() : new PcData();
        return buildLoot(state, data);
    }

    /** What the block turns into when broken or picked up. */
    public static List<ItemStack> buildLoot(BlockState state, PcData data) {
        List<ItemStack> loot = new ArrayList<>();
        if (state.getValue(CLOSED)) {
            ItemStack pc = new ItemStack(CDItems.PC.get());
            data.writeToItem(pc);
            loot.add(pc);
        } else {
            loot.add(new ItemStack(CDItems.PC_CASE.get()));
            for (PcPart part : PcPart.values()) {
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

    private static void message(Player player, String key) {
        player.displayClientMessage(Component.translatable(key), true);
    }

    private static void playFail(Level level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.6f, 1.2f);
    }

    private static Component joinParts(List<PcPart> parts) {
        MutableComponent result = Component.empty();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) result.append(Component.literal(", "));
            result.append(parts.get(i).coloredName());
        }
        return result;
    }
}
