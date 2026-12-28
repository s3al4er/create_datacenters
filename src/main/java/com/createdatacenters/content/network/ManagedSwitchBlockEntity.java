package com.createdatacenters.content.network;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Stores VLAN configuration for a free-standing managed switch. */
public class ManagedSwitchBlockEntity extends BlockEntity {
    private final ManagedSwitchConfig data = new ManagedSwitchConfig();

    public ManagedSwitchBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.MANAGED_SWITCH.get(), pos, state);
    }

    public ManagedSwitchConfig getData() {
        return data;
    }

    public void markChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        data.saveTo(registries, tag, "ManagedSwitch");
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        data.loadFrom(registries, tag, "ManagedSwitch");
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
