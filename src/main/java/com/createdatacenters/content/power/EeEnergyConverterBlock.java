package com.createdatacenters.content.power;

import com.george_vi.electroenergetics.devices.device.SimulatedDeviceType;
import com.george_vi.electroenergetics.foundation.device.ElectricalDeviceBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.Map;

/**
 * Energy converter exposed to Create: Electro Energetics as a two-terminal electrical load.
 * Both the "+" and "−" wire posts sit on the top face of the block.
 */
public class EeEnergyConverterBlock extends EnergyConverterBlock implements ElectricalDeviceBlock<EeEnergyConverterDevice> {
    private static final double NODE_Y = 11.2 / 16.0;
    private static final double NODE_OFFSET_X = 0.165;

    public EeEnergyConverterBlock(Properties properties) {
        super(properties);
    }

    @Override
    public SimulatedDeviceType<EeEnergyConverterDevice> getDevice() {
        return EeCompat.DEVICE_TYPE;
    }

    @Override
    public Map<Integer, Vec3> getNodePositions(Level level, BlockPos pos, BlockState state) {
        Direction facing = state.getValue(FACING);
        return Map.of(0, node(facing, 0), 1, node(facing, 1));
    }

    @Override
    public Vec3 getNodePosition(Level level, BlockPos pos, BlockState state, int node) {
        return node(state.getValue(FACING), node);
    }

    @Override
    public MutableComponent getNodeLabel(Level level, BlockPos pos, BlockState state, int node) {
        return Component.translatable(node == 0
                ? "tooltip.create_datacenters.energy_converter.node_negative"
                : "tooltip.create_datacenters.energy_converter.node_positive");
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level instanceof ServerLevel serverLevel) ensureNodesExist(serverLevel, pos, state);
    }

    private static Vec3 node(Direction facing, int id) {
        double dx = (id == 0 ? -NODE_OFFSET_X : NODE_OFFSET_X);
        double yaw = Math.toRadians(-facing.toYRot());
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        double rx = dx * cos;
        double rz = -dx * sin;
        return new Vec3(0.5 + rx, NODE_Y, 0.5 + rz);
    }
}
