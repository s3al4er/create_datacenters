package com.createdatacenters.content.network;

import com.createdatacenters.registry.CDBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** CPE router block entity: stores the LAN subnet and serves as cable renderer owner. */
public class RouterBlockEntity extends BlockEntity {
    public record PortForward(int wanPort, String deviceKey, String deviceLabel, int lanPort) {}

    private String lanSubnet = "192.168.1.1/24";
    private final java.util.List<PortForward> forwards = new java.util.ArrayList<>();

    public RouterBlockEntity(BlockPos pos, BlockState state) {
        super(CDBlockEntities.ROUTER.get(), pos, state);
    }

    public String getLanSubnet() {
        return lanSubnet;
    }

    public void setLanSubnet(String lanSubnet) {
        this.lanSubnet = lanSubnet;
        markChanged();
    }

    public java.util.List<PortForward> getForwards() {
        return java.util.List.copyOf(forwards);
    }

    public String addForward(int wanPort, String deviceKey, String deviceLabel, int lanPort) {
        if (wanPort < 1 || wanPort > 65535) return "Invalid WAN port";
        if (lanPort < 1 || lanPort > 65535) return "Invalid LAN port";
        for (PortForward f : forwards) {
            if (f.wanPort() == wanPort) return "WAN port " + wanPort + " is already forwarded";
        }
        forwards.add(new PortForward(wanPort, deviceKey, deviceLabel, lanPort));
        markChanged();
        return null;
    }

    public boolean removeForward(int wanPort) {
        boolean removed = forwards.removeIf(f -> f.wanPort() == wanPort);
        if (removed) markChanged();
        return removed;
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
        tag.putString("LanSubnet", lanSubnet);
        ListTag list = new ListTag();
        for (PortForward f : forwards) {
            CompoundTag c = new CompoundTag();
            c.putInt("wanPort", f.wanPort());
            c.putString("deviceKey", f.deviceKey());
            c.putString("deviceLabel", f.deviceLabel());
            c.putInt("lanPort", f.lanPort());
            list.add(c);
        }
        tag.put("Forwards", list);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("LanSubnet")) lanSubnet = tag.getString("LanSubnet");
        forwards.clear();
        ListTag list = tag.getList("Forwards", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            forwards.add(new PortForward(c.getInt("wanPort"), c.getString("deviceKey"),
                    c.getString("deviceLabel"), c.getInt("lanPort")));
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
