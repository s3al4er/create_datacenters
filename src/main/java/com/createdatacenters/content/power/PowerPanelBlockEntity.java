package com.createdatacenters.content.power;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Holds the ten per-output circuit breakers of an electrical distribution panel. */
public class PowerPanelBlockEntity extends BlockEntity {
    public static final int OUTPUT_COUNT = 10;
    private final boolean[] breakers = new boolean[OUTPUT_COUNT];

    public PowerPanelBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.POWER_PANEL.get(), pos, state);
        java.util.Arrays.fill(breakers, true);
    }

    public boolean isOn(int output) {
        if (output < 0 || output >= breakers.length) return false;
        return breakers[output];
    }

    public void setOn(int output, boolean on) {
        if (output < 0 || output >= breakers.length) return;
        breakers[output] = on;
    }

    public boolean toggle(int output) {
        boolean next = !isOn(output);
        setOn(output, next);
        return next;
    }

    public void markChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            BlockState state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        int[] packed = new int[breakers.length];
        for (int i = 0; i < breakers.length; i++) packed[i] = breakers[i] ? 1 : 0;
        tag.putIntArray("Breakers", packed);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        java.util.Arrays.fill(breakers, true);
        if (tag.contains("Breakers")) {
            int[] packed = tag.getIntArray("Breakers");
            for (int i = 0; i < Math.min(packed.length, breakers.length); i++) breakers[i] = packed[i] != 0;
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
