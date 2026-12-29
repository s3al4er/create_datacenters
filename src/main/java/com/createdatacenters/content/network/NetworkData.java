package com.createdatacenters.content.network;

import com.createdatacenters.content.isp.OntBlock;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.KeyboardBlock;
import com.createdatacenters.content.pc.MonitorBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.power.EnergyConverterBlock;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerPanelBlock;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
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

    /** WiFi coverage radius around a CPE router, in blocks. */
    public static final double WIFI_RADIUS = 64.0;

    /** One wireless computer associated with a CPE router (laptop or desktop PC). */
    public record WifiClient(BlockPos device, BlockPos router) {}

    private final List<Link> links = new ArrayList<>();
    private final List<WifiClient> wifiClients = new ArrayList<>();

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
        ListTag wifiTag = tag.getList("wifi", Tag.TAG_COMPOUND);
        for (int i = 0; i < wifiTag.size(); i++) {
            CompoundTag c = wifiTag.getCompound(i);
            data.wifiClients.add(new WifiClient(readPos(c, "device"), readPos(c, "router")));
        }
        return data;
    }

    private static CompoundTag writePos(BlockPos pos) {
        CompoundTag c = new CompoundTag();
        c.putInt("x", pos.getX());
        c.putInt("y", pos.getY());
        c.putInt("z", pos.getZ());
        return c;
    }

    private static BlockPos readPos(CompoundTag c, String key) {
        CompoundTag p = c.getCompound(key);
        return new BlockPos(p.getInt("x"), p.getInt("y"), p.getInt("z"));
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
        ListTag wifiTag = new ListTag();
        for (WifiClient w : wifiClients) {
            CompoundTag c = new CompoundTag();
            c.put("device", writePos(w.device()));
            c.put("router", writePos(w.router()));
            wifiTag.add(c);
        }
        tag.put("wifi", wifiTag);
        return tag;
    }

    public List<Link> links() {
        return List.copyOf(links);
    }

    public List<WifiClient> wifiClients() {
        return List.copyOf(wifiClients);
    }

    @Nullable
    public BlockPos wifiRouterFor(BlockPos device) {
        if (device == null) return null;
        for (WifiClient w : wifiClients) {
            if (w.device().equals(device)) return w.router();
        }
        return null;
    }

    public List<BlockPos> wifiDevicesFor(BlockPos router) {
        List<BlockPos> out = new ArrayList<>();
        for (WifiClient w : wifiClients) {
            if (w.router().equals(router)) out.add(w.device());
        }
        return out;
    }

    /** Associates a device with a WiFi router (null disconnects); returns true if changed. */
    public boolean setWifiRouter(BlockPos device, @Nullable BlockPos router) {
        BlockPos d = device.immutable();
        BlockPos r = router == null ? null : router.immutable();
        boolean changed = wifiClients.removeIf(w -> w.device().equals(d));
        if (r != null) {
            wifiClients.add(new WifiClient(d, r));
            changed = true;
        }
        if (changed) setDirty();
        return changed;
    }

    public boolean removeWifiDevice(BlockPos device) {
        boolean changed = wifiClients.removeIf(w -> w.device().equals(device));
        if (changed) setDirty();
        return changed;
    }

    public boolean removeWifiRouter(BlockPos router) {
        boolean changed = wifiClients.removeIf(w -> w.router().equals(router));
        if (changed) setDirty();
        return changed;
    }

    public static boolean withinWifiRange(BlockPos a, BlockPos b) {
        long dx = (long) a.getX() - b.getX();
        long dy = (long) a.getY() - b.getY();
        long dz = (long) a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz <= (long) (WIFI_RADIUS * WIFI_RADIUS);
    }

    /** Disconnects every wireless client of a router (used when its password changes or the router breaks). */
    public static void disconnectWifiRouter(Level level, BlockPos router) {
        if (level == null || level.isClientSide) return;
        NetworkData data = get(level);
        if (data.removeWifiRouter(router)) broadcast(level);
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

    /**
     * Drops links whose endpoint block/device no longer exists and removes stale holder waypoints.
     * This also catches removals that bypass {@code playerWillDestroy} (commands, explosions,
     * contraptions, chunk edits, etc.), so no ghost cables are left behind.
     */
    public static void pruneInvalid(Level level) {
        if (level == null || level.isClientSide) return;
        NetworkData data = get(level);
        if (data.pruneInvalidInternal(level)) {
            data.setDirty();
            broadcast(level);
        }
    }

    private boolean pruneInvalidInternal(Level level) {
        if (links.isEmpty()) return false;
        boolean changed = false;
        Iterator<Link> it = links.iterator();
        while (it.hasNext()) {
            Link link = it.next();
            EndpointState a = checkEndpoint(level, link.a());
            EndpointState b = a == EndpointState.INVALID ? EndpointState.INVALID : checkEndpoint(level, link.b());
            if (a == EndpointState.INVALID || b == EndpointState.INVALID) {
                it.remove();
                changed = true;
                continue;
            }
            if (a == EndpointState.UNLOADED || b == EndpointState.UNLOADED) continue;
            List<BlockPos> via = pruneVia(level, link.via());
            if (via != link.via()) {
                links.set(indexOf(link), new Link(link.a(), link.b(), via));
                changed = true;
            }
        }
        Iterator<WifiClient> wit = wifiClients.iterator();
        while (wit.hasNext()) {
            WifiClient w = wit.next();
            BlockPos device = w.device();
            BlockPos router = w.router();
            if (!level.isLoaded(device) || !level.isLoaded(router)) continue;
            BlockState deviceState = level.getBlockState(device);
            BlockState routerState = level.getBlockState(router);
            boolean deviceOk = deviceState.getBlock() instanceof LaptopBlock || deviceState.getBlock() instanceof PcBlock;
            boolean routerOk = routerState.getBlock() instanceof RouterBlock;
            if (!deviceOk || !routerOk || !withinWifiRange(device, router)) {
                wit.remove();
                changed = true;
            }
        }
        return changed;
    }

    private int indexOf(Link link) {
        for (int i = 0; i < links.size(); i++) {
            if (links.get(i) == link) return i;
        }
        return -1;
    }

    private static List<BlockPos> pruneVia(Level level, List<BlockPos> via) {
        if (via.isEmpty()) return via;
        List<BlockPos> out = null;
        for (int i = 0; i < via.size(); i++) {
            BlockPos p = via.get(i);
            if (level.isLoaded(p) && !CableHolderBlock.isHolder(level.getBlockState(p))) {
                if (out == null) out = new ArrayList<>(via.subList(0, i));
                continue;
            }
            if (out != null) out.add(p);
        }
        return out == null ? via : List.copyOf(out);
    }

    private enum EndpointState { VALID, INVALID, UNLOADED }

    private static EndpointState checkEndpoint(Level level, NetworkEndpoint e) {
        BlockPos pos = e.pos();
        if (!level.isLoaded(pos)) return EndpointState.UNLOADED;
        return isEndpointValid(level, e) ? EndpointState.VALID : EndpointState.INVALID;
    }

    private static boolean isLowerRack(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof ServerRackBlock
                && state.getValue(ServerRackBlock.HALF) == DoubleBlockHalf.LOWER;
    }

    private static boolean isEndpointValid(Level level, NetworkEndpoint e) {
        BlockPos pos = e.pos();
        BlockState state = level.getBlockState(pos);
        switch (e.kind()) {
            case ROUTER_PORT:
                return state.getBlock() instanceof RouterBlock
                        && e.port() >= 0 && e.port() < RouterBlock.PORT_COUNT;
            case ROUTER_WAN:
                return state.getBlock() instanceof RouterBlock;
            case SWITCH_PORT: {
                if (!isLowerRack(level, pos)) return false;
                return state.getBlock() instanceof ServerRackBlock rack && rack.hasBuiltInSwitch()
                        && e.port() >= 0 && e.port() < RackLayout.SWITCH_PORT_COUNT;
            }
            case SERVER: {
                if (e.port() < 0) return state.getBlock() instanceof ServerBlock;
                if (!isLowerRack(level, pos)) return false;
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
                return rack != null && e.port() < RackLayout.SLOT_COUNT && !rack.getServer(e.port()).isEmpty();
            }
            case GENERATOR:
                return state.getBlock() instanceof PowerGeneratorBlock;
            case CONVERTER:
                return state.getBlock() instanceof EnergyConverterBlock;
            case RACK_POWER:
                return isLowerRack(level, pos);
            case LAPTOP:
                return state.getBlock() instanceof LaptopBlock;
            case ONT_FIBER:
            case ONT_LAN:
                return state.getBlock() instanceof OntBlock;
            case CORE_FIBER:
            case EDGE_FIBER:
            case OLT_FIBER: {
                if (!isLowerRack(level, pos)) return false;
                ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
                if (rack == null) return false;
                int deviceIndex = RackDevices.deviceIndexFromPort(e.port());
                if (deviceIndex < 0 || deviceIndex >= RackLayout.SLOT_COUNT * RackLayout.RACK_DEVICES_PER_SLOT) return false;
                ItemStack device = rack.getDevice(deviceIndex);
                RackDevices.DeviceKind kind = RackDevices.kindOf(device);
                return kind != null && RackDevices.fiberKind(kind) == e.kind();
            }
            case PLAIN_SWITCH_PORT:
            case MANAGED_SWITCH_PORT: {
                if (state.getBlock() instanceof StandaloneSwitchBlock) {
                    return e.kind() == Kind.PLAIN_SWITCH_PORT && e.port() >= 0 && e.port() < RackLayout.PLAIN_SWITCH_PORTS;
                }
                if (state.getBlock() instanceof ManagedSwitchBlock) {
                    return e.kind() == Kind.MANAGED_SWITCH_PORT && e.port() >= 0 && e.port() < ManagedSwitchConfig.PORTS;
                }
                if (state.getBlock() instanceof ServerRackBlock) {
                    if (!isLowerRack(level, pos)) return false;
                    ServerRackBlockEntity rack = ServerRackBlock.getRack(level, pos);
                    if (rack == null) return false;
                    int unit = RackLayout.plainSwitchSlot(e.port());
                    if (unit < 0 || unit >= RackLayout.U_COUNT) return false;
                    ItemStack sw = rack.getSwitch(unit);
                    return e.kind() == Kind.MANAGED_SWITCH_PORT
                            ? RackDevices.isManagedSwitch(sw)
                            : RackDevices.isPlainSwitch(sw);
                }
                return false;
            }
            case STANDALONE_SWITCH_PORT:
                return state.getBlock() instanceof StandaloneSwitchBlock
                        && e.port() >= 0 && e.port() < RackLayout.PLAIN_SWITCH_PORTS;
            case PANEL_INPUT:
                return state.getBlock() instanceof PowerPanelBlock;
            case PANEL_OUTPUT:
                return state.getBlock() instanceof PowerPanelBlock
                        && e.port() >= 0 && e.port() < PowerPanelBlock.OUTPUT_COUNT;
            case PC:
            case PC_HDMI:
            case PC_USB:
            case PC_POWER:
                return state.getBlock() instanceof PcBlock;
            case MONITOR_HDMI:
                return state.getBlock() instanceof MonitorBlock;
            case KEYBOARD_USB:
                return state.getBlock() instanceof KeyboardBlock;
            default:
                return true;
        }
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
        boolean changed = links.removeIf(link -> link.a().pos().equals(pos) || link.b().pos().equals(pos));
        changed |= wifiClients.removeIf(w -> w.device().equals(pos) || w.router().equals(pos));
        if (changed) setDirty();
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
            if (partner.kind() == Kind.CONVERTER && EnergyConverterBlock.isSupplying(level, partner.pos())) return true;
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
            if (partner.kind() == Kind.CONVERTER && EnergyConverterBlock.isSupplying(level, partner.pos())) return true;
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
