package com.createdatacenters.content.power;

import com.george_vi.electroenergetics.devices.device.DevicesSavedData;
import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.SimpleElectricalDevice;
import com.george_vi.electroenergetics.simulation.BridgeCollector;
import com.george_vi.electroenergetics.simulation.SimulationResults;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;

/**
 * EE-side device for the Energy Converter: draws real electrical power from the EE wire network
 * (across nodes 0/1) and stores it as FE in the converter's buffer.
 */
public class EeEnergyConverterDevice extends SimpleElectricalDevice {
    private static final double DEFAULT_RESISTANCE = 100.0;
    private static final double MIN_RESISTANCE = 0.001;
    private static final double MAX_RESISTANCE = 1.0e9;

    private EnergyConverterBlockEntity converter;
    private double voltageEstimate;
    private double smoothedPower;

    public EeEnergyConverterDevice(SimulatedDeviceType<?> type, Level level, BlockPos pos, DevicesSavedData data) {
        super(level, pos, data, type);
    }

    private EnergyConverterBlockEntity converter() {
        if (converter != null && converter.isRemoved()) converter = null;
        if (converter == null && level.isLoaded(pos)
                && level.getBlockEntity(pos) instanceof EnergyConverterBlockEntity be) {
            converter = be;
        }
        return converter;
    }

    @Override
    public void preTick(BridgeCollector bridge) {
        EnergyConverterBlockEntity be = converter();
        if (be == null || be.isRemoved()) return;
        int room = be.getMaxEnergyStored() - be.getEnergyStored();
        if (room <= 0) {
            voltageEstimate = 0.0;
            return;
        }
        double rate = conversionRate();
        if (rate <= 0.0) return;
        // Aim to refill a full buffer in about a second, but never exceed the converter's FE/t intake.
        double targetFe = Math.min(EnergyConverterBlockEntity.MAX_RECEIVE, Math.max(200.0, room / 20.0));
        double targetWatts = targetFe * rate;
        double resistance = DEFAULT_RESISTANCE;
        if (voltageEstimate > 1.0) {
            resistance = (voltageEstimate * voltageEstimate) / targetWatts;
            resistance = Mth.clamp(resistance, MIN_RESISTANCE, MAX_RESISTANCE);
        }
        bridge.builder(pos).resistor(0, 1, resistance);
    }

    @Override
    public void postTick(SimulationResults results) {
        EnergyConverterBlockEntity be = converter();
        if (be == null || be.isRemoved()) return;
        double voltage = Math.abs(results.getVoltageAt(pos, 0, 1));
        double current = Math.abs(results.getCurrentThrough(pos, 0, 1));
        double power = voltage * current;
        smoothedPower = smoothedPower <= 0.0 ? power : smoothedPower * 0.7 + power * 0.3;
        if (voltage > 1.0) {
            voltageEstimate = voltageEstimate <= 0.0 ? voltage : voltageEstimate * 0.6 + voltage * 0.4;
        } else {
            voltageEstimate *= 0.8;
        }
        if (smoothedPower <= 0.0) return;
        double rate = conversionRate();
        if (rate <= 0.0) return;
        int fe = (int) Math.min(EnergyConverterBlockEntity.MAX_RECEIVE, Math.round(smoothedPower / rate));
        if (fe > 0) be.receiveEnergy(fe, false);
    }

    private static double conversionRate() {
        // Read EE's W -> FE/t rate reflectively so this addon stays free of a Create/Catnip compile dependency.
        try {
            Class<?> configs = Class.forName("com.george_vi.electroenergetics.config.CEEConfigs");
            Object server = configs.getMethod("server").invoke(null);
            Object config = server.getClass().getField("wattFeTConversionRate").get(server);
            Object value = config.getClass().getMethod("get").invoke(config);
            return value instanceof Number number ? number.doubleValue() : 0.0;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return 1.0;
        }
    }
}
