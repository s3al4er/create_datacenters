package com.createdatacenters.content.power;

import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;

/**
 * Optional Create: Electro Energetics integration. The compat classes reference EE types directly,
 * so they are only loaded when the EE mod is present.
 */
public final class PowerCompat {
    public static final String ELECTRO_ENERGETICS_MOD_ID = "electroenergetics";

    private PowerCompat() {}

    public static EnergyConverterBlock createBlock(BlockBehaviour.Properties properties) {
        if (ModList.get().isLoaded(ELECTRO_ENERGETICS_MOD_ID)) {
            return EeCompat.createBlock(properties);
        }
        return new EnergyConverterBlock(properties);
    }

    public static void register(IEventBus modBus) {
        if (ModList.get().isLoaded(ELECTRO_ENERGETICS_MOD_ID)) {
            EeCompat.register(modBus);
        }
    }
}
