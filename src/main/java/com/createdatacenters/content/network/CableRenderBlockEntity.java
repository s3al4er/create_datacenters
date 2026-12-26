package com.createdatacenters.content.network;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Marker block entity whose only job is to have a client renderer that draws cables owned by the block. */
public class CableRenderBlockEntity extends BlockEntity {
    public CableRenderBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.CABLE_RENDER.get(), pos, state);
    }
}
