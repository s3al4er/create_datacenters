package com.createdatacenters.content.power;

import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * Bridges NeoForge FE (produced/consumed by Create: Electro Energetics' Converter or any FE storage)
 * into the datacenter power network. It buffers FE and acts as a power source for linked racks/PCs/panels.
 */
public class EnergyConverterBlockEntity extends BlockEntity implements IEnergyStorage {
    public static final int CAPACITY = 1_000_000;
    public static final int MAX_RECEIVE = 20_000;
    private static final int DRAIN_PER_LOAD = 100;

    private int energy;

    public EnergyConverterBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.ENERGY_CONVERTER.get(), pos, state);
    }

    @Override
    public int receiveEnergy(int toReceive, boolean simulate) {
        if (toReceive <= 0) return 0;
        int accepted = Math.min(Math.min(toReceive, MAX_RECEIVE), CAPACITY - energy);
        if (accepted <= 0) return 0;
        if (!simulate) {
            energy += accepted;
            markChanged();
        }
        return accepted;
    }

    @Override
    public int extractEnergy(int toExtract, boolean simulate) {
        return 0;
    }

    @Override
    public int getEnergyStored() {
        return energy;
    }

    @Override
    public int getMaxEnergyStored() {
        return CAPACITY;
    }

    @Override
    public boolean canExtract() {
        return false;
    }

    @Override
    public boolean canReceive() {
        return true;
    }

    private void markChanged() {
        // FE arrives every tick from external converters; only persist the buffer (no client sync needed).
        setChanged();
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, EnergyConverterBlockEntity be) {
        if (level == null || level.isClientSide) return;
        boolean changed = false;
        if (be.energy < CAPACITY) {
            for (Direction dir : Direction.values()) {
                IEnergyStorage storage = level.getCapability(Capabilities.EnergyStorage.BLOCK,
                        pos.relative(dir), dir.getOpposite());
                if (storage == null || storage == be || !storage.canExtract()) continue;
                int room = CAPACITY - be.energy;
                if (room <= 0) break;
                int want = Math.min(MAX_RECEIVE, room);
                int got = storage.extractEnergy(want, true);
                if (got <= 0) continue;
                got = storage.extractEnergy(got, false);
                if (got > 0) {
                    be.energy += got;
                    changed = true;
                }
            }
        }
        int loads = countLinkedLoads(level, pos);
        if (loads > 0 && be.energy > 0) {
            int drain = Math.min(be.energy, DRAIN_PER_LOAD * Math.min(loads, 64));
            if (drain > 0) {
                be.energy -= drain;
                changed = true;
            }
        }
        if (changed) be.setChanged();
    }

    private static int countLinkedLoads(Level level, BlockPos pos) {
        int loads = 0;
        NetworkEndpoint source = new NetworkEndpoint(NetworkEndpoint.Kind.CONVERTER, pos, 0);
        for (NetworkEndpoint partner : NetworkData.get(level).partnersOf(source)) {
            if (partner.kind() == NetworkEndpoint.Kind.RACK_POWER
                    || partner.kind() == NetworkEndpoint.Kind.PC_POWER
                    || partner.kind() == NetworkEndpoint.Kind.PANEL_INPUT) {
                loads++;
            }
        }
        return loads;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Energy", energy);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        energy = Math.max(0, Math.min(CAPACITY, tag.getInt("Energy")));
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
