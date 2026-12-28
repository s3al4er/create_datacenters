package com.createdatacenters.content.network;

import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;

/**
 * World-wide list of cable connections (LAN and power). Saved with the overworld.
 */
public class NetworkData extends SavedData {
    private static final String NAME = "create_datacenters_network";

    /** A cable link plus optional cable-holder waypoints the cable is routed through. */
    public record Link(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via) {
        public Link(NetworkEndpoint a, NetworkEndpoint b) {
            this(a, b, List.of());
        }

        public Link {
            via = via == null ? List.of() : List.copyOf(via);
        }
    }

    private final List<Link> links = new ArrayList<>();

    public static NetworkData get(Level level) {
        if (level == null || level.isClientSide || level.getServer() == null) return new NetworkData();
        ServerLevel overworld = level.getServer().overworld();
        return overworld.getDataStorage().computeIfAbsent(new SavedData.Factory<>(NetworkData::new, NetworkData::load, null), NAME);
    }

    public static NetworkData load(CompoundTag tag, HolderLookup.Provider registries) {
        NetworkData data = new NetworkData();
        ListTag list = tag.getList("links", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            List<BlockPos> via = new ArrayList<>();
            ListTag viaTag = c.getList("via", Tag.TAG_COMPOUND);
            for (int k = 0; k < viaTag.size(); k++) {
                CompoundTag pc = viaTag.getCompound(k);
                via.add(new BlockPos(pc.getInt("x"), pc.getInt("y"), pc.getInt("z")));
            }
            data.links.add(new Link(NetworkEndpoint.load(c.getCompound("a")), NetworkEndpoint.load(c.getCompound("b")), via));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Link link : links) {
            CompoundTag c = new CompoundTag();
            c.put("a", link.a().save());
            c.put("b", link.b().save());
            if (!link.via().isEmpty()) {
                ListTag viaTag = new ListTag();
                for (BlockPos pos : link.via()) {
                    CompoundTag pc = new CompoundTag();
                    pc.putInt("x", pos.getX());
                    pc.putInt("y", pos.getY());
                    pc.putInt("z", pos.getZ());
                    viaTag.add(pc);
                }
                c.put("via", viaTag);
            }
            list.add(c);
        }
        tag.put("links", list);
        return tag;
    }

    public List<Link> links() {
        return List.copyOf(links);
    }

    /** Removes all links of one mounted 2U device (all its fiber ports) and syncs clients. */
    public static void removeDeviceLinks(Level level, BlockPos rackPos, Kind kind, int deviceIndex) {
        if (level == null || level.isClientSide) return;
        NetworkData data = get(level);
        boolean changed = data.links.removeIf(link -> isDeviceEndpoint(link.a(), rackPos, kind, deviceIndex)
                || isDeviceEndpoint(link.b(), rackPos, kind, deviceIndex));
        if (changed) {
            data.setDirty();
            broadcast(level);
        }
    }

    /** Removes all LAN links of one mounted 1U plain switch (all its ports) and syncs clients. */
    public static void removePlainSwitchLinks(Level level, BlockPos rackPos, int slot) {
        if (level == null || level.isClientSide) return;
        NetworkData data = get(level);
        boolean changed = data.links.removeIf(link -> isPlainSwitchEndpoint(link.a(), rackPos, slot)
                || isPlainSwitchEndpoint(link.b(), rackPos, slot));
        if (changed) {
            data.setDirty();
            broadcast(level);
        }
    }

    private static boolean isPlainSwitchEndpoint(NetworkEndpoint e, BlockPos rackPos, int slot) {
        return (e.kind() == Kind.PLAIN_SWITCH_PORT || e.kind() == Kind.MANAGED_SWITCH_PORT) && e.pos().equals(rackPos)
                && com.createdatacenters.util.RackLayout.plainSwitchSlot(e.port()) == slot;
    }

    private static boolean isDeviceEndpoint(NetworkEndpoint e, BlockPos rackPos, Kind kind, int deviceIndex) {
        return e.kind() == kind && e.pos().equals(rackPos)
                && com.createdatacenters.content.isp.RackDevices.deviceIndexFromPort(e.port()) == deviceIndex;
    }

    // --- link bookkeeping --------------------------------------------------------------------

    public List<NetworkEndpoint> partnersOf(NetworkEndpoint endpoint) {
        List<NetworkEndpoint> out = new ArrayList<>();
        for (Link link : links) {
            if (link.a().equals(endpoint)) out.add(link.b());
            else if (link.b().equals(endpoint)) out.add(link.a());
        }
        return out;
    }

    public boolean isLinked(NetworkEndpoint endpoint) {
        for (Link link : links) {
            if (link.a().equals(endpoint) || link.b().equals(endpoint)) return true;
        }
        return false;
    }

    public void add(NetworkEndpoint a, NetworkEndpoint b) {
        add(a, b, List.of());
    }

    /** Adds a cable link routed through the given holder waypoints. */
    public void add(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via) {
        links.add(new Link(a, b, via));
        setDirty();
    }

    /** Removes one exact link (in either endpoint order) and syncs clients. */
    public static boolean removeLink(Level level, NetworkEndpoint a, NetworkEndpoint b) {
        if (level == null || level.isClientSide) return false;
        NetworkData data = get(level);
        boolean removed = data.links.removeIf(link ->
                (link.a().equals(a) && link.b().equals(b)) || (link.a().equals(b) && link.b().equals(a)));
        if (removed) {
            data.setDirty();
            broadcast(level);
        }
        return removed;
    }

    /** Drops a broken cable holder from every routed cable and re-syncs clients. */
    public static void removeWaypointsAt(Level level, BlockPos pos) {
        if (level == null || level.isClientSide) return;
        NetworkData data = get(level);
        boolean changed = false;
        for (int i = 0; i < data.links.size(); i++) {
            Link link = data.links.get(i);
            if (!link.via().contains(pos)) continue;
            List<BlockPos> via = new ArrayList<>(link.via());
            via.removeIf(p -> p.equals(pos));
            data.links.set(i, new Link(link.a(), link.b(), via));
            changed = true;
        }
        if (changed) {
            data.setDirty();
            broadcast(level);
        }
    }

    /** Sends the full link list to every online player (used for cable rendering on the client). */
    public static void broadcast(Level level) {
        if (level == null || level.isClientSide || level.getServer() == null) return;
        NetworkData data = get(level);
        NetworkSyncPayload payload = NetworkSyncPayload.of(data, level);
        for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
            player.connection.send(payload);
        }
    }

    /** Removes all links of a block position and syncs clients. */
    public static void removeAt(Level level, BlockPos pos) {
        if (level == null || level.isClientSide) return;
        get(level).removeAt(pos);
        broadcast(level);
    }

    /** Removes a single endpoint's link and syncs clients. */
    public static void removeEndpoint(Level level, NetworkEndpoint endpoint) {
        if (level == null || level.isClientSide) return;
        get(level).removeEndpoint(endpoint);
        broadcast(level);
    }

    public void removeAt(BlockPos pos) {
        if (links.removeIf(link -> link.a().pos().equals(pos) || link.b().pos().equals(pos))) setDirty();
    }

    public void removeEndpoint(NetworkEndpoint endpoint) {
        if (links.removeIf(link -> link.a().equals(endpoint) || link.b().equals(endpoint))) setDirty();
    }

    public int countLinks(NetworkData self, Kind kind, BlockPos pos) {
        int n = 0;
        for (Link link : links) {
            if ((link.a().kind() == kind && link.a().pos().equals(pos)) || (link.b().kind() == kind && link.b().pos().equals(pos))) n++;
        }
        return n;
    }

    // --- queries -----------------------------------------------------------------------------

    /** True when the rack's power input is linked to a generator that currently receives Create rotation. */
    public boolean isRackPowered(Level level, BlockPos rackPos) {
        NetworkEndpoint rack = new NetworkEndpoint(Kind.RACK_POWER, rackPos, 0);
        for (NetworkEndpoint partner : partnersOf(rack)) {
            if (partner.kind() == Kind.GENERATOR && PowerGeneratorBlock.isGenerating(level, partner.pos())) return true;
            if (partner.kind() == Kind.PANEL_OUTPUT
                    && NetworkEngine.panelOutputActive(level, this, partner.pos(), partner.port())) return true;
        }
        return false;
    }

    /** True when the PC's power input is linked to a running generator or an active panel output. */
    public boolean isPcPowered(Level level, BlockPos pcPos) {
        NetworkEndpoint input = new NetworkEndpoint(Kind.PC_POWER, pcPos, 0);
        for (NetworkEndpoint partner : partnersOf(input)) {
            if (partner.kind() == Kind.GENERATOR && PowerGeneratorBlock.isGenerating(level, partner.pos())) return true;
            if (partner.kind() == Kind.PANEL_OUTPUT
                    && NetworkEngine.panelOutputActive(level, this, partner.pos(), partner.port())) return true;
        }
        return false;
    }

    /**
     * True when the mounted server is patched to the rack switch (or directly to a router LAN port) and
     * that router has a working ISP chain: ONT -> OLT -> Edge -> configured Core Router.
     */
    public boolean isServerMountedOnline(Level level, BlockPos rackPos, int slot) {
        return NetworkEngine.isMountedServerOnline(level, this, rackPos, slot);
    }

    /** True when a standalone server block's LAN port is linked to a router that has internet. */
    public boolean isStandaloneServerOnline(Level level, BlockPos pos) {
        return NetworkEngine.isStandaloneServerOnline(level, this, pos);
    }

    /** Convenience: unlink a server endpoint when it is pulled out of a rack slot. */
    public static void unlinkServer(Level level, BlockPos rackPos, int slot) {
        removeEndpoint(level, new NetworkEndpoint(Kind.SERVER, rackPos, slot));
    }

    /** True if the server stack has its power flag set and (if mounted in a rack) the rack has power. */
    public static boolean isPoweredInRack(NetworkData net, Level level, BlockPos rackPos, ServerRackBlockEntity rack) {
        return net.isRackPowered(level, rackPos);
    }
}
