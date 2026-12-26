package com.createdatacenters.content.rack;

import com.createdatacenters.registry.CDBlockEntities;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Holds the servers mounted in a rack. Only the lower half of the rack has a block entity.
 */
public class ServerRackBlockEntity extends BlockEntity {
    private final NonNullList<ItemStack> servers = NonNullList.withSize(RackLayout.SLOT_COUNT, ItemStack.EMPTY);
    private final NonNullList<ItemStack> devices = NonNullList.withSize(
            RackLayout.SLOT_COUNT * RackLayout.RACK_DEVICES_PER_SLOT, ItemStack.EMPTY);
    private final NonNullList<ItemStack> switches = NonNullList.withSize(RackLayout.SLOT_COUNT, ItemStack.EMPTY);

    public ServerRackBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.SERVER_RACK.get(), pos, state);
    }

    public ItemStack getServer(int slot) {
        if (slot < 0 || slot >= servers.size()) return ItemStack.EMPTY;
        return servers.get(slot);
    }

    public void setServer(int slot, ItemStack stack) {
        if (slot < 0 || slot >= servers.size()) return;
        servers.set(slot, stack);
    }

    public ItemStack removeServer(int slot) {
        if (slot < 0 || slot >= servers.size()) return ItemStack.EMPTY;
        ItemStack removed = servers.get(slot);
        servers.set(slot, ItemStack.EMPTY);
        return removed;
    }

    public void collectServers(List<ItemStack> out) {
        for (ItemStack stack : servers) {
            if (!stack.isEmpty()) out.add(stack.copy());
        }
    }

    // --- 2U ISP devices ----------------------------------------------------------------------

    public ItemStack getDevice(int deviceIndex) {
        if (deviceIndex < 0 || deviceIndex >= devices.size()) return ItemStack.EMPTY;
        return devices.get(deviceIndex);
    }

    public void setDevice(int deviceIndex, ItemStack stack) {
        if (deviceIndex < 0 || deviceIndex >= devices.size()) return;
        devices.set(deviceIndex, stack);
    }

    public ItemStack removeDevice(int deviceIndex) {
        if (deviceIndex < 0 || deviceIndex >= devices.size()) return ItemStack.EMPTY;
        ItemStack removed = devices.get(deviceIndex);
        devices.set(deviceIndex, ItemStack.EMPTY);
        return removed;
    }

    public void collectDevices(List<ItemStack> out) {
        for (ItemStack stack : devices) {
            if (!stack.isEmpty()) out.add(stack.copy());
        }
        for (ItemStack stack : switches) {
            if (!stack.isEmpty()) out.add(stack.copy());
        }
    }

    public ItemStack getSwitch(int slot) {
        if (slot < 0 || slot >= switches.size()) return ItemStack.EMPTY;
        return switches.get(slot);
    }

    public void setSwitch(int slot, ItemStack stack) {
        if (slot < 0 || slot >= switches.size()) return;
        switches.set(slot, stack);
    }

    public ItemStack removeSwitch(int slot) {
        if (slot < 0 || slot >= switches.size()) return ItemStack.EMPTY;
        ItemStack removed = switches.get(slot);
        switches.set(slot, ItemStack.EMPTY);
        return removed;
    }

    /** Free 1U plain-switch slot closest to {@code preferred}, or -1. */
    public int findFreePlainSwitchSlot(int preferred) {
        int count = servers.size();
        int clamped = Math.max(0, Math.min(count - 1, preferred));
        if (plainSwitchSlotFree(clamped)) return clamped;
        for (int d = 1; d < count; d++) {
            int up = clamped + d;
            if (up < count && plainSwitchSlotFree(up)) return up;
            int down = clamped - d;
            if (down >= 0 && plainSwitchSlotFree(down)) return down;
        }
        return -1;
    }

    private boolean plainSwitchSlotFree(int slot) {
        return servers.get(slot).isEmpty() && switches.get(slot).isEmpty();
    }

    /** Free 2U sub-slot in the given 7U slot closest to {@code preferred}, or -1. */
    public int findFreeDeviceSubslot(int slot, int preferred) {
        if (slot < 0 || slot >= RackLayout.SLOT_COUNT) return -1;
        if (!servers.get(slot).isEmpty()) return -1;
        int clamped = Math.max(0, Math.min(RackLayout.RACK_DEVICES_PER_SLOT - 1, preferred));
        int idx = RackLayout.deviceIndex(slot, clamped);
        if (devices.get(idx).isEmpty()) return clamped;
        for (int d = 1; d < RackLayout.RACK_DEVICES_PER_SLOT; d++) {
            int up = clamped + d;
            if (up < RackLayout.RACK_DEVICES_PER_SLOT && devices.get(RackLayout.deviceIndex(slot, up)).isEmpty()) return up;
            int down = clamped - d;
            if (down >= 0 && devices.get(RackLayout.deviceIndex(slot, down)).isEmpty()) return down;
        }
        return -1;
    }

    /** Free slot closest to {@code preferred}, or -1 if the rack is full. */
    public int findFreeSlot(int preferred) {
        return findSlot(preferred, true);
    }

    /** Occupied slot closest to {@code preferred}, or -1 if there is none. */
    public int findOccupiedSlot(int preferred) {
        return findSlot(preferred, false);
    }

    private int findSlot(int preferred, boolean free) {
        int clamped = Math.max(0, Math.min(servers.size() - 1, preferred));
        if (slotMatches(clamped, free)) return clamped;
        for (int d = 1; d < servers.size(); d++) {
            int up = clamped + d;
            if (up < servers.size() && slotMatches(up, free)) return up;
            int down = clamped - d;
            if (down >= 0 && slotMatches(down, free)) return down;
        }
        return -1;
    }

    private boolean slotMatches(int slot, boolean free) {
        boolean serverEmpty = servers.get(slot).isEmpty();
        if (!free) return !serverEmpty;
        return serverEmpty && !slotHasDevices(slot);
    }

    public boolean slotHasDevices(int slot) {
        for (int sub = 0; sub < RackLayout.RACK_DEVICES_PER_SLOT; sub++) {
            if (!devices.get(RackLayout.deviceIndex(slot, sub)).isEmpty()) return true;
        }
        return false;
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
        ContainerHelper.saveAllItems(tag, servers, registries);
        CompoundTag deviceTag = new CompoundTag();
        ContainerHelper.saveAllItems(deviceTag, devices, registries);
        tag.put("Devices", deviceTag);
        CompoundTag switchTag = new CompoundTag();
        ContainerHelper.saveAllItems(switchTag, switches, registries);
        tag.put("Switches", switchTag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        servers.clear();
        ContainerHelper.loadAllItems(tag, servers, registries);
        devices.clear();
        if (tag.contains("Devices", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            ContainerHelper.loadAllItems(tag.getCompound("Devices"), devices, registries);
        }
        switches.clear();
        if (tag.contains("Switches", net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            ContainerHelper.loadAllItems(tag.getCompound("Switches"), switches, registries);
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
