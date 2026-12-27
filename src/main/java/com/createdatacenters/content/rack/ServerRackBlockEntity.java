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
    private final NonNullList<ItemStack> switches = NonNullList.withSize(RackLayout.U_COUNT, ItemStack.EMPTY);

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

    /** Free 1U plain-switch unit closest to {@code preferred}, or -1. */
    public int findFreePlainSwitchSlot(int preferred) {
        int clamped = Math.max(0, Math.min(switches.size() - 1, preferred));
        if (plainSwitchSlotFree(clamped)) return clamped;
        for (int d = 1; d < switches.size(); d++) {
            int up = clamped + d;
            if (up < switches.size() && plainSwitchSlotFree(up)) return up;
            int down = clamped - d;
            if (down >= 0 && plainSwitchSlotFree(down)) return down;
        }
        return -1;
    }

    private boolean plainSwitchSlotFree(int unit) {
        if (switches.get(unit).isEmpty() == false) return false;
        int serverSlot = unit / RackLayout.SERVER_U;
        if (!servers.get(serverSlot).isEmpty()) return false;
        return deviceUnitAt(unit) < 0;
    }

    /** Device index whose 2U footprint covers the given rack unit, or -1. */
    private int deviceUnitAt(int unit) {
        int slot = unit / RackLayout.SERVER_U;
        int local = unit % RackLayout.SERVER_U;
        for (int sub = 0; sub < RackLayout.RACK_DEVICES_PER_SLOT; sub++) {
            int start = sub * RackLayout.RACK_DEVICE_U;
            if (local >= start && local < start + RackLayout.RACK_DEVICE_U) {
                int idx = RackLayout.deviceIndex(slot, sub);
                if (!devices.get(idx).isEmpty()) return idx;
            }
        }
        return -1;
    }

    /** Free 2U sub-slot in the given 7U slot closest to {@code preferred}, or -1. */
    public int findFreeDeviceSubslot(int slot, int preferred) {
        if (slot < 0 || slot >= RackLayout.SLOT_COUNT) return -1;
        if (!servers.get(slot).isEmpty()) return -1;
        int clamped = Math.max(0, Math.min(RackLayout.RACK_DEVICES_PER_SLOT - 1, preferred));
        if (deviceSubslotFree(slot, clamped)) return clamped;
        for (int d = 1; d < RackLayout.RACK_DEVICES_PER_SLOT; d++) {
            int up = clamped + d;
            if (up < RackLayout.RACK_DEVICES_PER_SLOT && deviceSubslotFree(slot, up)) return up;
            int down = clamped - d;
            if (down >= 0 && deviceSubslotFree(slot, down)) return down;
        }
        return -1;
    }

    private boolean deviceSubslotFree(int slot, int sub) {
        int idx = RackLayout.deviceIndex(slot, sub);
        if (!devices.get(idx).isEmpty()) return false;
        int u0 = slot * RackLayout.SERVER_U + sub * RackLayout.RACK_DEVICE_U;
        for (int du = 0; du < RackLayout.RACK_DEVICE_U; du++) {
            if (u0 + du < switches.size() && !switches.get(u0 + du).isEmpty()) return false;
        }
        return true;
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
        int u0 = slot * RackLayout.SERVER_U;
        for (int u = u0; u < u0 + RackLayout.SERVER_U && u < switches.size(); u++) {
            if (!switches.get(u).isEmpty()) return true;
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
