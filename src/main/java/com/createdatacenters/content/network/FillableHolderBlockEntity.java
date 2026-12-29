package com.createdatacenters.content.network;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/** Stores the copied block appearance of a fillable cable holder. */
public class FillableHolderBlockEntity extends BlockEntity {
    @Nullable
    private BlockState copiedState;

    public FillableHolderBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.FILLABLE_HOLDER.get(), pos, state);
    }

    @Nullable
    public BlockState copiedState() {
        return copiedState;
    }

    public void setCopiedState(@Nullable BlockState state) {
        this.copiedState = state;
        markChanged();
    }

    private void markChanged() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (copiedState != null) {
            tag.put("CopiedState", NbtUtils.writeBlockState(copiedState));
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("CopiedState", Tag.TAG_COMPOUND)) {
            BlockState state = NbtUtils.readBlockState(registries.lookupOrThrow(Registries.BLOCK), tag.getCompound("CopiedState"));
            copiedState = state.isAir() ? null : state;
        } else {
            copiedState = null;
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
