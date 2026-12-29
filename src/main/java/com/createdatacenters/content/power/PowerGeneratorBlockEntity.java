package com.createdatacenters.content.power;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** Block entity marker for the kinetic generator (the rotating shaft is drawn by its BER). */
public class PowerGeneratorBlockEntity extends BlockEntity {
    public PowerGeneratorBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.POWER_GENERATOR.get(), pos, state);
    }
}
