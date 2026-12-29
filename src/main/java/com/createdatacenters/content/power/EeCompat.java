package com.createdatacenters.content.power;

import com.createdatacenters.CreateDatacenters;
import com.george_vi.electroenergetics.CEERegistries;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Create: Electro Energetics bridge (only loaded when EE is installed). */
public final class EeCompat {
    public static final ResourceLocation DEVICE_ID =
            ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "energy_converter");

    public static final SimulatedDeviceType<EeEnergyConverterDevice> DEVICE_TYPE =
            new SimulatedDeviceType<>(DEVICE_ID, EeEnergyConverterDevice::new);

    private EeCompat() {}

    public static EnergyConverterBlock createBlock(BlockBehaviour.Properties properties) {
        return new EeEnergyConverterBlock(properties);
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(EeCompat::onRegister);
    }

    private static void onRegister(RegisterEvent event) {
        event.register(CEERegistries.SIMULATED_DEVICE_TYPE.key(),
                helper -> helper.register(DEVICE_ID, DEVICE_TYPE));
    }
}
