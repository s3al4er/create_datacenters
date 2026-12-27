package com.createdatacenters.content.network;

import com.createdatacenters.content.isp.DeviceConfig;
import com.createdatacenters.content.isp.IspRegistryData;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.power.PowerGeneratorBlock;
import com.createdatacenters.content.power.PowerPanelBlockEntity;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.content.rack.ServerRackBlock;
import com.createdatacenters.content.rack.ServerRackBlockEntity;
import com.createdatacenters.content.server.ServerBlock;
import com.createdatacenters.content.server.ServerBlockEntity;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.util.Ipv4Util;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import java.util.Locale;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Server-side reachability model for the ISP chain:
 * Core Router (registered in RIR) -> Edge Router -> OLT -> ONT -> CPE Router WAN -> LAN -> servers/laptop.
 * Routers and switches are logical L2/L3 nodes; no real TCP/IP stack is simulated.
 */
public final class NetworkEngine {
    private NetworkEngine() {}

    // --- device lookup -----------------------------------------------------------------------

    @Nullable
    public static ItemStack deviceStack(Level level, NetworkEndpoint fiberEndpoint) {
        RackDevices.DeviceKind expected = RackDevices.kindOfFiber(fiberEndpoint.kind());
        if (expected == null) return null;
        ServerRackBlockEntity rack = ServerRackBlock.getRack(level, fiberEndpoint.pos());
        if (rack == null) return null;
        int index = RackDevices.deviceIndexFromPort(fiberEndpoint.port());
        ItemStack stack = rack.getDevice(index);
        RackDevices.DeviceKind actual = RackDevices.kindOf(stack);
        return actual == expected ? stack : null;
    }

    public static List<NetworkEndpoint> devicePartners(NetworkData net, NetworkEndpoint fiberEndpoint, Kind targetKind) {
        List<NetworkEndpoint> out = new ArrayList<>();
        int index = RackDevices.deviceIndexFromPort(fiberEndpoint.port());
        for (int p = 0; p < RackLayout.RACK_DEVICE_FIBER_PORTS; p++) {
            NetworkEndpoint port = new NetworkEndpoint(fiberEndpoint.kind(), fiberEndpoint.pos(),
                    RackDevices.encodeFiberPort(index, p));
            for (NetworkEndpoint partner : net.partnersOf(port)) {
                if (partner.kind() == targetKind) out.add(partner);
            }
        }
        return out;
    }

    // --- core router -------------------------------------------------------------------------

    public static boolean isCoreConfigured(Level level, NetworkEndpoint coreFiber) {
        ItemStack stack = deviceStack(level, coreFiber);
        if (stack == null) return false;
        int asn = DeviceConfig.getAsn(stack);
        String prefix = DeviceConfig.getPrefix(stack);
        return asn > 0 && IspRegistryData.get(level).isValidProvider(asn, prefix);
    }

    public static int coreAsn(Level level, NetworkEndpoint coreFiber) {
        ItemStack stack = deviceStack(level, coreFiber);
        return stack == null ? 0 : DeviceConfig.getAsn(stack);
    }

    public static String corePrefix(Level level, NetworkEndpoint coreFiber) {
        ItemStack stack = deviceStack(level, coreFiber);
        return stack == null ? "" : DeviceConfig.getPrefix(stack);
    }

    public static List<NetworkEndpoint> coreUplinks(Level level, NetworkData net, NetworkEndpoint coreFiber) {
        List<NetworkEndpoint> out = new ArrayList<>();
        for (NetworkEndpoint partner : devicePartners(net, coreFiber, Kind.EDGE_FIBER)) {
            if (deviceStack(level, partner) != null) out.add(partner);
        }
        return out;
    }

    // --- edge router -------------------------------------------------------------------------

    @Nullable
    public static Ipv4Util.Cidr edgePool(Level level, NetworkEndpoint edgeFiber) {
        ItemStack stack = deviceStack(level, edgeFiber);
        if (stack == null) return null;
        return Ipv4Util.parseCidr(DeviceConfig.getPool(stack));
    }

    public static boolean edgeHasCoreUplink(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        for (NetworkEndpoint core : devicePartners(net, edgeFiber, Kind.CORE_FIBER)) {
            if (isCoreConfigured(level, core)) return true;
        }
        return false;
    }

    @Nullable
    public static String edgeSharedIp(Level level, NetworkEndpoint edgeFiber) {
        ItemStack stack = deviceStack(level, edgeFiber);
        if (stack == null) return null;
        String s = DeviceConfig.getSharedIp(stack).trim();
        return Ipv4Util.parseIp(s) >= 0 ? s : null;
    }

    public static boolean edgeOnline(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        return (edgePool(level, edgeFiber) != null || edgeSharedIp(level, edgeFiber) != null)
                && edgeHasCoreUplink(level, net, edgeFiber);
    }

    /** Core Routers linked to an Edge Router by fiber (eBGP uplinks). */
    public static List<NetworkEndpoint> coresForEdge(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        List<NetworkEndpoint> out = new ArrayList<>();
        for (NetworkEndpoint core : devicePartners(net, edgeFiber, Kind.CORE_FIBER)) {
            if (BgpRouting.coreInfo(level, core) != null) out.add(core);
        }
        return out;
    }

    /** True when the Edge Router's core uplink(s) have a BGP route covering the given prefix. */
    public static boolean edgeCoversPrefix(Level level, NetworkData net, NetworkEndpoint edgeFiber, Ipv4Util.Cidr prefix) {
        for (NetworkEndpoint core : coresForEdge(level, net, edgeFiber)) {
            if (BgpRouting.routeCoveringCidr(level, net, core, prefix) != null) return true;
        }
        return false;
    }

    /** True when the Edge Router's core uplink(s) have a BGP route covering the given IPv4 address. */
    public static boolean edgeCoversIp(Level level, NetworkData net, NetworkEndpoint edgeFiber, long ip) {
        for (NetworkEndpoint core : coresForEdge(level, net, edgeFiber)) {
            if (BgpRouting.routeCoveringIp(level, net, core, ip) != null) return true;
        }
        return false;
    }

    /** Core Routers reachable from a CPE router via ONT -> OLT -> Edge -> fiber. */
    public static List<NetworkEndpoint> coresForRouter(Level level, NetworkData net, BlockPos routerPos) {
        List<NetworkEndpoint> out = new ArrayList<>();
        BlockPos ontPos = routerOnt(net, routerPos);
        if (ontPos == null) return out;
        NetworkEndpoint ontFiber = new NetworkEndpoint(Kind.ONT_FIBER, ontPos, 0);
        Set<String> seen = new LinkedHashSet<>();
        for (NetworkEndpoint olt : net.partnersOf(ontFiber)) {
            if (olt.kind() != Kind.OLT_FIBER || deviceStack(level, olt) == null) continue;
            NetworkEndpoint edge = findEdgeForOlt(level, net, olt);
            if (edge == null) continue;
            for (NetworkEndpoint core : coresForEdge(level, net, edge)) {
                BgpRouting.CoreInfo info = BgpRouting.coreInfo(level, core);
                String key = info != null ? info.key() : core.toString();
                if (seen.add(key)) out.add(core);
            }
        }
        return out;
    }

    /** CPE router attached to the given ONT's LAN port (ONT LAN -> router WAN), or null. */
    @Nullable
    public static BlockPos routerForOnt(NetworkData net, BlockPos ontPos) {
        NetworkEndpoint ontLan = new NetworkEndpoint(Kind.ONT_LAN, ontPos, 0);
        for (NetworkEndpoint partner : net.partnersOf(ontLan)) {
            if (partner.kind() == Kind.ROUTER_WAN) return partner.pos();
        }
        return null;
    }

    /** All CPE routers reachable from an endpoint (laptop / server) through direct LAN links and switch chains. */
    public static List<BlockPos> routersForEndpoint(NetworkData net, NetworkEndpoint start) {
        Set<BlockPos> routers = new LinkedHashSet<>();
        Deque<SwitchDomain> domains = new ArrayDeque<>();
        Set<SwitchDomain> visited = new LinkedHashSet<>();
        for (NetworkEndpoint partner : net.partnersOf(start)) {
            if (partner.kind() == Kind.ROUTER_PORT) routers.add(partner.pos());
            SwitchDomain d = domainOf(partner);
            if (d != null && visited.add(d)) domains.add(d);
        }
        while (!domains.isEmpty()) {
            SwitchDomain d = domains.poll();
            for (NetworkEndpoint port : domainPorts(d)) {
                for (NetworkEndpoint partner : net.partnersOf(port)) {
                    if (partner.kind() == Kind.ROUTER_PORT) {
                        routers.add(partner.pos());
                    } else {
                        SwitchDomain other = domainOf(partner);
                        if (other != null && visited.add(other)) domains.add(other);
                    }
                }
            }
        }
        return new ArrayList<>(routers);
    }

    /** True when at least one core reachable from the CPE router provides real-Internet transit. */
    public static boolean routerHasRealInternet(Level level, NetworkData net, BlockPos routerPos) {
        if (!routerHasInternet(level, net, routerPos)) return false;
        for (NetworkEndpoint core : coresForRouter(level, net, routerPos)) {
            if (BgpRouting.hasRealInternet(level, net, core)) return true;
        }
        return false;
    }

    /** True when the endpoint is connected to a CPE router with a real-Internet exit. */
    public static boolean endpointHasRealInternet(Level level, NetworkData net, NetworkEndpoint endpoint) {
        for (BlockPos routerPos : routersForEndpoint(net, endpoint)) {
            if (routerHasRealInternet(level, net, routerPos)) return true;
        }
        return false;
    }

    /** All OLT devices that are linked to the given Edge Router. */
    public static List<NetworkEndpoint> edgeOltLinks(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        List<NetworkEndpoint> out = new ArrayList<>();
        for (NetworkEndpoint olt : devicePartners(net, edgeFiber, Kind.OLT_FIBER)) {
            if (deviceStack(level, olt) != null) out.add(olt);
        }
        return out;
    }

    /** All ONT fiber endpoints connected through any OLT linked to the Edge Router, sorted by position. */
    public static List<BlockPos> edgeOnterPositions(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        Set<BlockPos> onts = new LinkedHashSet<>();
        for (NetworkEndpoint olt : edgeOltLinks(level, net, edgeFiber)) {
            for (NetworkEndpoint ont : devicePartners(net, olt, Kind.ONT_FIBER)) {
                onts.add(ont.pos());
            }
        }
        List<BlockPos> sorted = new ArrayList<>(onts);
        sorted.sort((a, b) -> {
            int c = Integer.compare(a.getX(), b.getX());
            if (c != 0) return c;
            c = Integer.compare(a.getY(), b.getY());
            return c != 0 ? c : Integer.compare(a.getZ(), b.getZ());
        });
        return sorted;
    }

    /** Leases assigned by an Edge Router from its pool (stable order by ONT position). */
    public static List<String> edgeLeases(Level level, NetworkData net, NetworkEndpoint edgeFiber) {
        List<String> out = new ArrayList<>();
        Ipv4Util.Cidr pool = edgePool(level, edgeFiber);
        String sharedIp = edgeSharedIp(level, edgeFiber);
        List<BlockPos> onts = edgeOnterPositions(level, net, edgeFiber);
        if (pool == null && sharedIp == null) {
            out.add("Pool not configured");
            return out;
        }
        for (int i = 0; i < onts.size(); i++) {
            String ip = sharedIp != null ? sharedIp : Ipv4Util.formatIp(Ipv4Util.nthAddress(pool, i));
            out.add(onts.get(i).getX() + "," + onts.get(i).getY() + "," + onts.get(i).getZ() + " -> " + ip
                    + (sharedIp != null ? " (CGNAT shared)" : ""));
        }
        if (out.isEmpty()) out.add("No subscribers connected");
        return out;
    }

    @Nullable
    public static NetworkEndpoint findEdgeForOlt(Level level, NetworkData net, NetworkEndpoint oltFiber) {
        for (NetworkEndpoint edge : devicePartners(net, oltFiber, Kind.EDGE_FIBER)) {
            if (deviceStack(level, edge) != null) return edge;
        }
        return null;
    }

    @Nullable
    public static NetworkEndpoint findEdgeForOnt(Level level, NetworkData net, BlockPos ontPos) {
        NetworkEndpoint ontFiber = new NetworkEndpoint(Kind.ONT_FIBER, ontPos, 0);
        for (NetworkEndpoint olt : net.partnersOf(ontFiber)) {
            if (olt.kind() != Kind.OLT_FIBER || deviceStack(level, olt) == null) continue;
            NetworkEndpoint edge = findEdgeForOlt(level, net, olt);
            if (edge != null) return edge;
        }
        return null;
    }

    @Nullable
    public static String ontLease(Level level, NetworkData net, BlockPos ontPos) {
        NetworkEndpoint edge = findEdgeForOnt(level, net, ontPos);
        if (edge == null) return null;
        String sharedIp = edgeSharedIp(level, edge);
        if (sharedIp != null) return sharedIp;
        Ipv4Util.Cidr pool = edgePool(level, edge);
        if (pool == null) return null;
        List<BlockPos> onts = edgeOnterPositions(level, net, edge);
        int index = onts.indexOf(ontPos);
        if (index < 0) return null;
        return Ipv4Util.formatIp(Ipv4Util.nthAddress(pool, index));
    }

    public static boolean ontOnline(Level level, NetworkData net, BlockPos ontPos) {
        NetworkEndpoint edge = findEdgeForOnt(level, net, ontPos);
        return edge != null && edgeOnline(level, net, edge);
    }

    // --- CPE router / LAN --------------------------------------------------------------------

    /** ONT block feeding the router WAN port (through a LAN cable), or null. */
    @Nullable
    public static BlockPos routerOnt(NetworkData net, BlockPos routerPos) {
        NetworkEndpoint wan = new NetworkEndpoint(Kind.ROUTER_WAN, routerPos, 0);
        for (NetworkEndpoint partner : net.partnersOf(wan)) {
            if (partner.kind() == Kind.ONT_LAN) return partner.pos();
        }
        return null;
    }

    public static boolean routerHasInternet(Level level, NetworkData net, BlockPos routerPos) {
        BlockPos ontPos = routerOnt(net, routerPos);
        return ontPos != null && ontOnline(level, net, ontPos);
    }

    @Nullable
    public static String routerWanIp(Level level, NetworkData net, BlockPos routerPos) {
        BlockPos ontPos = routerOnt(net, routerPos);
        if (ontPos == null) return null;
        return ontLease(level, net, ontPos);
    }

    /** One broadcast domain: the built-in 8-port rack switch or one mounted 1U plain switch. */
    private record SwitchDomain(Kind kind, BlockPos pos, int slot) {}

    @Nullable
    private static SwitchDomain domainOf(NetworkEndpoint e) {
        if (e.kind() == Kind.SWITCH_PORT) return new SwitchDomain(Kind.SWITCH_PORT, e.pos(), -1);
        if (e.kind() == Kind.PLAIN_SWITCH_PORT) {
            return new SwitchDomain(Kind.PLAIN_SWITCH_PORT, e.pos(), RackLayout.plainSwitchSlot(e.port()));
        }
        if (e.kind() == Kind.STANDALONE_SWITCH_PORT) {
            return new SwitchDomain(Kind.STANDALONE_SWITCH_PORT, e.pos(), -1);
        }
        return null;
    }

    private static List<NetworkEndpoint> domainPorts(SwitchDomain d) {
        List<NetworkEndpoint> out = new ArrayList<>(8);
        if (d.kind() == Kind.STANDALONE_SWITCH_PORT) {
            for (int p = 0; p < RackLayout.PLAIN_SWITCH_PORTS; p++) {
                out.add(new NetworkEndpoint(Kind.STANDALONE_SWITCH_PORT, d.pos(), p));
            }
            return out;
        }
        int count = d.kind() == Kind.PLAIN_SWITCH_PORT ? RackLayout.PLAIN_SWITCH_PORTS : RackLayout.SWITCH_PORT_COUNT;
        for (int p = 0; p < count; p++) {
            int port = d.kind() == Kind.PLAIN_SWITCH_PORT ? RackLayout.plainSwitchPort(d.slot(), p) : p;
            out.add(new NetworkEndpoint(d.kind(), d.pos(), port));
        }
        return out;
    }

    /**
     * True when the switch domain has a router LAN uplink (directly or through a chain of switches).
     * Switches are pure L2 bridges, so all ports of chained switches form one broadcast domain.
     */
    public static boolean domainHasInternetUplink(Level level, NetworkData net, SwitchDomain start) {
        Deque<SwitchDomain> queue = new ArrayDeque<>();
        Set<SwitchDomain> visited = new LinkedHashSet<>();
        queue.add(start);
        visited.add(start);
        while (!queue.isEmpty()) {
            SwitchDomain d = queue.poll();
            for (NetworkEndpoint port : domainPorts(d)) {
                for (NetworkEndpoint partner : net.partnersOf(port)) {
                    if (partner.kind() == Kind.ROUTER_PORT) {
                        if (routerHasInternet(level, net, partner.pos())) return true;
                    } else {
                        SwitchDomain other = domainOf(partner);
                        if (other != null && visited.add(other)) queue.add(other);
                    }
                }
            }
        }
        return false;
    }

    public static boolean switchHasInternetUplink(Level level, NetworkData net, BlockPos rackPos) {
        return domainHasInternetUplink(level, net, new SwitchDomain(Kind.SWITCH_PORT, rackPos, -1));
    }

    public static boolean plainSwitchOnline(Level level, NetworkData net, BlockPos rackPos, int slot) {
        return domainHasInternetUplink(level, net, new SwitchDomain(Kind.PLAIN_SWITCH_PORT, rackPos, slot));
    }

    public static boolean standaloneSwitchOnline(Level level, NetworkData net, BlockPos pos) {
        return domainHasInternetUplink(level, net, new SwitchDomain(Kind.STANDALONE_SWITCH_PORT, pos, -1));
    }

    public static boolean isMountedServerOnline(Level level, NetworkData net, BlockPos rackPos, int slot) {
        NetworkEndpoint server = new NetworkEndpoint(Kind.SERVER, rackPos, slot);
        for (NetworkEndpoint partner : net.partnersOf(server)) {
            if (partner.kind() == Kind.SWITCH_PORT && partner.pos().equals(rackPos)) {
                if (switchHasInternetUplink(level, net, rackPos)) return true;
            } else if (partner.kind() == Kind.PLAIN_SWITCH_PORT && partner.pos().equals(rackPos)) {
                if (plainSwitchOnline(level, net, rackPos, RackLayout.plainSwitchSlot(partner.port()))) return true;
            } else if (partner.kind() == Kind.ROUTER_PORT) {
                if (routerHasInternet(level, net, partner.pos())) return true;
            }
        }
        return false;
    }

    public static boolean isStandaloneServerOnline(Level level, NetworkData net, BlockPos pos) {
        NetworkEndpoint server = new NetworkEndpoint(Kind.SERVER, pos, -1);
        for (NetworkEndpoint partner : net.partnersOf(server)) {
            if (partner.kind() == Kind.ROUTER_PORT && routerHasInternet(level, net, partner.pos())) return true;
        }
        return false;
    }

    public static boolean laptopHasInternet(Level level, NetworkData net, BlockPos laptopPos) {
        NetworkEndpoint laptop = new NetworkEndpoint(Kind.LAPTOP, laptopPos, 0);
        for (NetworkEndpoint partner : net.partnersOf(laptop)) {
            if (partner.kind() == Kind.ROUTER_PORT) {
                if (routerHasInternet(level, net, partner.pos())) return true;
            } else if (partner.kind() == Kind.SWITCH_PORT) {
                if (switchHasInternetUplink(level, net, partner.pos())) return true;
            } else if (partner.kind() == Kind.PLAIN_SWITCH_PORT) {
                if (plainSwitchOnline(level, net, partner.pos(), RackLayout.plainSwitchSlot(partner.port()))) return true;
            } else if (partner.kind() == Kind.STANDALONE_SWITCH_PORT) {
                if (standaloneSwitchOnline(level, net, partner.pos())) return true;
            }
        }
        return false;
    }

    public static List<NetworkSyncPayload.ServerRef> onlineServers(Level level, NetworkData net) {
        Set<NetworkSyncPayload.ServerRef> out = new LinkedHashSet<>();
        for (NetworkData.Link link : net.links()) {
            for (NetworkEndpoint e : new NetworkEndpoint[]{link.a(), link.b()}) {
                if (e.kind() != Kind.SERVER) continue;
                boolean online = e.port() == -1 ? isStandaloneServerOnline(level, net, e.pos())
                        : isMountedServerOnline(level, net, e.pos(), e.port());
                if (online) out.add(new NetworkSyncPayload.ServerRef(e.pos(), e.port()));
            }
        }
        return new ArrayList<>(out);
    }

    public static List<BlockPos> onlineLaptops(Level level, NetworkData net) {
        Set<BlockPos> out = new LinkedHashSet<>();
        for (NetworkData.Link link : net.links()) {
            for (NetworkEndpoint e : new NetworkEndpoint[]{link.a(), link.b()}) {
                if (e.kind() == Kind.LAPTOP && laptopHasInternet(level, net, e.pos())) out.add(e.pos());
            }
        }
        return new ArrayList<>(out);
    }

    /** Laptops that are connected to the ISP network AND have a real-Internet transit route (for curl/DNS). */
    public static List<BlockPos> realInternetLaptops(Level level, NetworkData net) {
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos pos : onlineLaptops(level, net)) {
            if (endpointHasRealInternet(level, net, new NetworkEndpoint(Kind.LAPTOP, pos, 0))) out.add(pos);
        }
        return out;
    }

    /** Servers that are online AND have a real-Internet transit route (for curl/DNS in their DCOS shell). */
    public static List<NetworkSyncPayload.ServerRef> realInternetServers(Level level, NetworkData net) {
        List<NetworkSyncPayload.ServerRef> out = new ArrayList<>();
        for (NetworkSyncPayload.ServerRef ref : onlineServers(level, net)) {
            if (endpointHasRealInternet(level, net, new NetworkEndpoint(Kind.SERVER, ref.pos(), ref.slot()))) out.add(ref);
        }
        return out;
    }

    // --- SSH reachability ----------------------------------------------------------------------

    public record SshTarget(BlockPos pos, int slot, String label, String via) {}

    public record SshResolution(@Nullable SshTarget target, @Nullable String error) {
        public static SshResolution ok(SshTarget target) {
            return new SshResolution(target, null);
        }

        public static SshResolution fail(String error) {
            return new SshResolution(null, error);
        }
    }

    private static SshTarget sshTarget(Level level, NetworkEndpoint endpoint, String via) {
        boolean mounted = level.getBlockState(endpoint.pos()).getBlock() instanceof ServerRackBlock;
        int slot = mounted ? endpoint.port() : -1;
        return new SshTarget(endpoint.pos(), slot, serverLabel(level, endpoint), via);
    }

    private static Set<BlockPos> allOntPositions(NetworkData net) {
        Set<BlockPos> out = new LinkedHashSet<>();
        for (NetworkData.Link link : net.links()) {
            for (NetworkEndpoint e : new NetworkEndpoint[]{link.a(), link.b()}) {
                if (e.kind() == Kind.ONT_LAN || e.kind() == Kind.ONT_FIBER) out.add(e.pos());
            }
        }
        return out;
    }

    /**
     * Resolves an SSH destination from a laptop:
     *  - LAN IP of a server reachable through the laptop's CPE router / switches (port 22);
     *  - public IP (edge lease / shared CGNAT) + a port-forward rule on the subscriber's CPE router
     *    (the forward must target the server's port 22); cross-AS destinations require a BGP route
     *    between the source and destination Core Routers.
     */
    public static SshResolution resolveSshTarget(Level level, NetworkData net, BlockPos laptopPos, String rawHost, int port) {
        String host = rawHost == null ? "" : rawHost.trim();
        if (host.startsWith("[") && host.endsWith("]") && host.length() > 2) host = host.substring(1, host.length() - 1);
        if (port < 1 || port > 65535) return SshResolution.fail("ssh: invalid port");
        NetworkEndpoint laptop = new NetworkEndpoint(Kind.LAPTOP, laptopPos, 0);
        List<BlockPos> routers = routersForEndpoint(net, laptop);
        if (routers.isEmpty()) {
            return SshResolution.fail("ssh: connect to host " + host + " port " + port + ": Network is unreachable");
        }
        // 1) LAN: server's private address on the same CPE LAN.
        if (port == 22) {
            for (BlockPos routerPos : routers) {
                for (LanDevice d : routerLanDevices(level, net, routerPos)) {
                    if (d.endpoint().kind() == Kind.SERVER && d.ipv4().equals(host)) {
                        return SshResolution.ok(sshTarget(level, d.endpoint(), "LAN " + host));
                    }
                }
            }
        }
        // 2) Public IP + CPE port forwarding (same WAN IP the Router GUI shows).
        long ip = Ipv4Util.parseIp(host);
        if (ip < 0) {
            return SshResolution.fail("ssh: Could not resolve hostname " + host
                    + ": Name or service not known (use an IP from the Router/Server GUI)");
        }
        Set<BlockPos> allRouters = new LinkedHashSet<>();
        for (NetworkData.Link link : net.links()) {
            for (NetworkEndpoint e : new NetworkEndpoint[]{link.a(), link.b()}) {
                if (e.kind() == Kind.ROUTER_PORT || e.kind() == Kind.ROUTER_WAN) allRouters.add(e.pos());
            }
        }
        String routingError = null;
        String forwardHint = null;
        String noForwardHint = null;
        for (BlockPos routerPos : allRouters) {
            String wanIp = routerWanIp(level, net, routerPos);
            if (wanIp == null || !wanIp.equals(host)) continue;
            if (!(level.getBlockEntity(routerPos) instanceof RouterBlockEntity router)) continue;
            RouterBlockEntity.PortForward forward = null;
            for (RouterBlockEntity.PortForward f : router.getForwards()) {
                if (f.wanPort() == port) {
                    forward = f;
                    break;
                }
            }
            if (forward == null) {
                if (noForwardHint == null) {
                    noForwardHint = "ssh: connect to host " + host + " port " + port
                            + ": Connection refused - no forward on WAN port " + port + " on the router";
                    if (!router.getForwards().isEmpty()) {
                        RouterBlockEntity.PortForward alt = router.getForwards().get(0);
                        String cmd = "ssh " + (alt.wanPort() == 22 ? "" : "-p " + alt.wanPort() + " ") + "root@" + host;
                        noForwardHint += " (existing rule: WAN " + alt.wanPort() + " -> " + alt.deviceLabel()
                                + ":" + alt.lanPort() + "; try: " + cmd + ")";
                    }
                }
                continue;
            }
            LanDevice targetDevice = null;
            for (LanDevice d : routerLanDevices(level, net, routerPos)) {
                if (d.key().equals(forward.deviceKey())) {
                    targetDevice = d;
                    break;
                }
            }
            if (targetDevice == null || targetDevice.endpoint().kind() != Kind.SERVER) {
                forwardHint = "ssh: WAN port " + port + " on " + host + " forwards to " + forward.deviceLabel()
                        + ", which is not a server (LAN " + targetDevice + ")";
                continue;
            }
            if (forward.lanPort() != 22) {
                forwardHint = "ssh: WAN port " + port + " -> " + forward.deviceLabel() + ":" + forward.lanPort()
                        + ", but DCOS SSH listens on LAN port 22 (re-add the forward with LAN port 22)";
                continue;
            }
            NetworkEndpoint targetEndpoint = targetDevice.endpoint();
            boolean routed = routers.contains(routerPos);
            if (!routed) {
                BlockPos ontPos = routerOnt(net, routerPos);
                NetworkEndpoint edge = ontPos == null ? null : findEdgeForOnt(level, net, ontPos);
                List<NetworkEndpoint> destCores = edge == null ? List.of() : coresForEdge(level, net, edge);
                List<NetworkEndpoint> sourceCores = new ArrayList<>();
                for (BlockPos r : routers) sourceCores.addAll(coresForRouter(level, net, r));
                outer:
                for (NetworkEndpoint sc : sourceCores) {
                    for (NetworkEndpoint dc : destCores) {
                        if (BgpRouting.routeToCore(level, net, sc, dc)) {
                            routed = true;
                            break outer;
                        }
                    }
                }
            }
            if (!routed) {
                routingError = "ssh: connect to host " + host + " port " + port
                        + ": No route to host (destination prefix is not reachable via BGP from this AS)";
                continue;
            }
            return SshResolution.ok(sshTarget(level, targetEndpoint,
                    "WAN " + host + ":" + port + " -> " + forward.deviceLabel() + ":" + forward.lanPort()));
        }
        if (routingError != null) return SshResolution.fail(routingError);
        if (forwardHint != null) return SshResolution.fail(forwardHint);
        if (noForwardHint != null) return SshResolution.fail(noForwardHint);
        return SshResolution.fail("ssh: connect to host " + host + " port " + port
                + ": Connection refused" + (port == 22 ? " (port 22 is not exposed on the router by default)" : ""));
    }

    /** Direct LAN switches/routers count for the CPE router status screen. */
    public static List<String> routerClients(Level level, NetworkData net, BlockPos routerPos) {
        List<String> out = new ArrayList<>();
        for (int port = 0; port < 4; port++) {
            NetworkEndpoint lan = new NetworkEndpoint(Kind.ROUTER_PORT, routerPos, port);
            for (NetworkEndpoint partner : net.partnersOf(lan)) {
                String desc = switch (partner.kind()) {
                    case SWITCH_PORT, PLAIN_SWITCH_PORT, STANDALONE_SWITCH_PORT -> "switch@" + partner.pos().toShortString();
                    case SERVER -> "server@" + partner.pos().toShortString();
                    case LAPTOP -> "laptop@" + partner.pos().toShortString();
                    default -> partner.describe().getString();
                };
                out.add("LAN" + (port + 1) + " -> " + desc);
            }
        }
        if (out.isEmpty()) out.add("No LAN clients on router ports (uplink may go through a rack switch)");
        return out;
    }

    // --- CPE LAN device discovery & port forwarding ------------------------------------------

    public record LanDevice(String key, String label, String ipv4, List<String> services, NetworkEndpoint endpoint) {}

    @Nullable
    public static ServerData serverDataAt(Level level, NetworkEndpoint serverEndpoint) {
        if (serverEndpoint.kind() != Kind.SERVER) return null;
        if (serverEndpoint.pos() != null && level.getBlockState(serverEndpoint.pos()).getBlock() instanceof ServerRackBlock) {
            ServerRackBlockEntity rack = ServerRackBlock.getRack(level, serverEndpoint.pos());
            if (rack == null) return null;
            ItemStack stack = rack.getServer(serverEndpoint.port());
            return stack.isEmpty() ? null : ServerData.fromItem(stack);
        }
        if (level.getBlockEntity(serverEndpoint.pos()) instanceof ServerBlockEntity be) return be.getData();
        return null;
    }

    public static String serverLabel(Level level, NetworkEndpoint serverEndpoint) {
        if (serverEndpoint.pos() != null && level.getBlockState(serverEndpoint.pos()).getBlock() instanceof ServerRackBlock) {
            return "Server (rack " + serverEndpoint.pos().getX() + "," + serverEndpoint.pos().getY() + ","
                    + serverEndpoint.pos().getZ() + " slot " + (serverEndpoint.port() + 1) + ")";
        }
        return "Server (" + serverEndpoint.pos().getX() + "," + serverEndpoint.pos().getY() + ","
                + serverEndpoint.pos().getZ() + ")";
    }

    /** Devices behind a CPE router (direct LAN ports and through any chain of rack/plain switches). */
    public static List<LanDevice> routerLanDevices(Level level, NetworkData net, BlockPos routerPos) {
        Set<NetworkEndpoint> found = new LinkedHashSet<>();
        Deque<SwitchDomain> domains = new ArrayDeque<>();
        Set<SwitchDomain> visitedDomains = new LinkedHashSet<>();
        for (int p = 0; p < 4; p++) {
            NetworkEndpoint lan = new NetworkEndpoint(Kind.ROUTER_PORT, routerPos, p);
            for (NetworkEndpoint partner : net.partnersOf(lan)) {
                collectLanDevice(partner, found, domains, visitedDomains);
            }
        }
        while (!domains.isEmpty()) {
            SwitchDomain d = domains.poll();
            for (NetworkEndpoint port : domainPorts(d)) {
                for (NetworkEndpoint partner : net.partnersOf(port)) {
                    collectLanDevice(partner, found, domains, visitedDomains);
                }
            }
        }
        Ipv4Util.Cidr subnet = level.getBlockEntity(routerPos) instanceof com.createdatacenters.content.network.RouterBlockEntity be
                ? Ipv4Util.parseCidr(be.getLanSubnet()) : null;
        List<String> keys = new ArrayList<>();
        java.util.Map<String, NetworkEndpoint> byKey = new java.util.LinkedHashMap<>();
        for (NetworkEndpoint ep : found) {
            String key = deviceKey(ep);
            if (byKey.putIfAbsent(key, ep) == null) keys.add(key);
        }
        keys.sort(String::compareTo);
        List<LanDevice> out = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            NetworkEndpoint ep = byKey.get(keys.get(i));
            String ip = subnet != null ? Ipv4Util.formatIp(Ipv4Util.nthAddress(subnet, 10 + i))
                    : "192.168.1." + (10 + i);
            List<String> services = new ArrayList<>();
            String label;
            if (ep.kind() == Kind.SERVER) {
                label = serverLabel(level, ep);
                ServerData data = serverDataAt(level, ep);
                if (data == null) {
                    services.add("server data unavailable");
                } else {
                    services.add(data.isOn() ? "powered ON" : "powered OFF");
                    services.add(data.hasSshPassword() ? "SSH 22 (Argon2id root password set)" : "SSH disabled (root password not set)");
                }
            } else {
                label = "Laptop (" + ep.pos().getX() + "," + ep.pos().getY() + "," + ep.pos().getZ() + ")";
                services.add("LAN client");
            }
            out.add(new LanDevice(keys.get(i), label, ip, services, ep));
        }
        return out;
    }

    /** IPv4 configuration of a device on a CPE router LAN: the exact address shown in the Router GUI. */
    public record IpConfig(String ipv4, int prefix, String cidr, String gateway, String network,
                           String broadcast, String netmask) {}

    /**
     * Returns the DHCP address the router assigned to this exact device together with the router's
     * LAN prefix/gateway. Uses the same sorted device table as {@link #routerLanDevices}, so
     * {@code ip a}/{@code ifconfig} match the Router GUI and two laptops can never collide.
     */
    @Nullable
    public static IpConfig ipConfigForEndpoint(Level level, NetworkData net, NetworkEndpoint endpoint) {
        for (BlockPos routerPos : routersForEndpoint(net, endpoint)) {
            LanDevice device = null;
            for (LanDevice d : routerLanDevices(level, net, routerPos)) {
                if (d.endpoint().equals(endpoint)) {
                    device = d;
                    break;
                }
            }
            if (device == null) continue;
            String subnetText = level.getBlockEntity(routerPos) instanceof RouterBlockEntity be
                    ? be.getLanSubnet() : "192.168.1.1/24";
            Ipv4Util.Cidr subnet = Ipv4Util.parseCidr(subnetText);
            int prefix = subnet != null ? subnet.prefix() : 24;
            long mask = prefix <= 0 ? 0L : ((0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL);
            long ip = Ipv4Util.parseIp(device.ipv4());
            long gateway = Ipv4Util.parseIp(subnetText.split("/", 2)[0]);
            if (gateway < 0 && subnet != null) gateway = Ipv4Util.nthAddress(subnet, 0);
            if (gateway < 0) gateway = (ip & mask) | 1L;
            long network = subnet != null ? subnet.network() : (ip & mask);
            long broadcast = subnet != null ? subnet.lastAddress() : (network | (~mask & 0xFFFFFFFFL));
            return new IpConfig(
                    device.ipv4(), prefix, device.ipv4() + "/" + prefix,
                    Ipv4Util.formatIp(gateway), Ipv4Util.formatIp(network),
                    Ipv4Util.formatIp(broadcast), Ipv4Util.formatIp(mask));
        }
        return null;
    }

    private static void collectLanDevice(NetworkEndpoint ep, Set<NetworkEndpoint> found, Deque<SwitchDomain> domains,
                                         Set<SwitchDomain> visitedDomains) {
        if (ep.kind() == Kind.SERVER || ep.kind() == Kind.LAPTOP) {
            found.add(ep);
            return;
        }
        SwitchDomain d = domainOf(ep);
        if (d != null && visitedDomains.add(d)) domains.add(d);
    }

    private static String deviceKey(NetworkEndpoint ep) {
        if (ep.kind() == Kind.LAPTOP) return "laptop:" + ep.pos().asLong();
        return "server:" + ep.pos().asLong() + ":" + ep.port();
    }

    /** Status lines for a mounted 1U plain switch (ports, chained switches, LAN uplink). */
    public static List<String> plainSwitchLines(Level level, NetworkData net, BlockPos rackPos, int slot) {
        List<String> out = new ArrayList<>();
        boolean online = plainSwitchOnline(level, net, rackPos, slot);
        out.add("Type: 8-port Ethernet switch (1U)");
        out.add("LAN / Internet uplink: " + (online ? "UP" : "DOWN"));
        out.add("");
        out.add("Ports:");
        int used = 0;
        for (int p = 0; p < RackLayout.PLAIN_SWITCH_PORTS; p++) {
            NetworkEndpoint ep = new NetworkEndpoint(Kind.PLAIN_SWITCH_PORT, rackPos, RackLayout.plainSwitchPort(slot, p));
            List<NetworkEndpoint> partners = net.partnersOf(ep);
            if (partners.isEmpty()) continue;
            used++;
            for (NetworkEndpoint partner : partners) {
                String desc = switch (partner.kind()) {
                    case ROUTER_PORT -> "router@" + partner.pos().toShortString();
                    case SERVER -> "server@" + partner.pos().toShortString();
                    case LAPTOP -> "laptop@" + partner.pos().toShortString();
                    case SWITCH_PORT, PLAIN_SWITCH_PORT, STANDALONE_SWITCH_PORT -> "switch@" + partner.pos().toShortString();
                    default -> partner.describe().getString();
                };
                out.add("  port " + (p + 1) + " -> " + desc);
            }
        }
        if (used == 0) out.add("  (no cables connected)");
        return out;
    }

    /** Status lines for a free-standing 8-port Ethernet switch. */
    public static List<String> standaloneSwitchLines(Level level, NetworkData net, BlockPos pos) {
        List<String> out = new ArrayList<>();
        boolean online = standaloneSwitchOnline(level, net, pos);
        out.add("Type: free-standing 8-port Ethernet switch");
        out.add("LAN / Internet uplink: " + (online ? "UP" : "DOWN"));
        out.add("");
        out.add("Ports:");
        int used = 0;
        for (int p = 0; p < RackLayout.PLAIN_SWITCH_PORTS; p++) {
            NetworkEndpoint ep = new NetworkEndpoint(Kind.STANDALONE_SWITCH_PORT, pos, p);
            List<NetworkEndpoint> partners = net.partnersOf(ep);
            if (partners.isEmpty()) continue;
            used++;
            for (NetworkEndpoint partner : partners) {
                String desc = switch (partner.kind()) {
                    case ROUTER_PORT -> "router@" + partner.pos().toShortString();
                    case SERVER -> "server@" + partner.pos().toShortString();
                    case LAPTOP -> "laptop@" + partner.pos().toShortString();
                    case SWITCH_PORT, PLAIN_SWITCH_PORT, STANDALONE_SWITCH_PORT -> "switch@" + partner.pos().toShortString();
                    default -> partner.describe().getString();
                };
                out.add("  port " + (p + 1) + " -> " + desc);
            }
        }
        if (used == 0) out.add("  (no cables connected)");
        return out;
    }

    // --- power distribution panels ------------------------------------------------------------

    public static boolean panelOutputOn(Level level, NetworkData net, BlockPos panelPos, int output) {
        return level.getBlockEntity(panelPos) instanceof PowerPanelBlockEntity be && be.isOn(output);
    }

    /** True when a panel input receives power from a generator or an enabled upstream panel output. */
    public static boolean panelInputPowered(Level level, NetworkData net, BlockPos panelPos) {
        return panelInputPowered(level, net, panelPos, new LinkedHashSet<>());
    }

    private static boolean panelInputPowered(Level level, NetworkData net, BlockPos panelPos, Set<BlockPos> visited) {
        if (!visited.add(panelPos)) return false;
        NetworkEndpoint input = new NetworkEndpoint(Kind.PANEL_INPUT, panelPos, 0);
        for (NetworkEndpoint partner : net.partnersOf(input)) {
            if (partner.kind() == Kind.GENERATOR && PowerGeneratorBlock.isGenerating(level, partner.pos())) return true;
            if (partner.kind() == Kind.PANEL_OUTPUT
                    && panelOutputOn(level, net, partner.pos(), partner.port())
                    && panelInputPowered(level, net, partner.pos(), visited)) return true;
        }
        return false;
    }

    public static boolean panelOutputActive(Level level, NetworkData net, BlockPos panelPos, int output) {
        return panelOutputOn(level, net, panelPos, output) && panelInputPowered(level, net, panelPos);
    }

    // --- simulated ICMP ping ----------------------------------------------------------------

    /**
     * Pings targets inside the simulated DCOS/ISP network: loopback, own IP, CPE router gateway,
     * LAN devices (DHCP table) and router public IPs reachable over the BGP graph.
     * Returns null when the target is not internal and should be resolved on the real Internet.
     */
    @Nullable
    public static String pingInternal(Level level, NetworkData net, NetworkEndpoint source, String rawTarget, int count) {
        String target = rawTarget == null ? "" : rawTarget.trim();
        if (target.isEmpty()) return null;
        String lower = target.toLowerCase(Locale.ROOT);
        String sourceIp = null;
        IpConfig srcCfg = ipConfigForEndpoint(level, net, source);
        if (srcCfg != null) sourceIp = srcCfg.ipv4();

        if (lower.equals("localhost") || lower.equals("dcos") || lower.equals("127.0.0.1") || lower.equals("::1")) {
            return formatPing(target, "127.0.0.1", count, 0.05, 0.01, 64);
        }
        if (sourceIp != null && target.equals(sourceIp)) {
            return formatPing(target, sourceIp, count, 0.05, 0.01, 64);
        }

        List<BlockPos> routers = routersForEndpoint(net, source);
        if (routers.isEmpty()) {
            return "ping: connect: Network is unreachable (no LAN cable to a router)";
        }

        // Same LAN: router gateway and DHCP devices (server must be powered on to reply).
        for (BlockPos routerPos : routers) {
            String subnetText = level.getBlockEntity(routerPos) instanceof RouterBlockEntity be
                    ? be.getLanSubnet() : "192.168.1.1/24";
            String gateway = subnetText.split("/", 2)[0].trim();
            if (target.equals(gateway)) {
                return formatPing(target, gateway, count, 0.25, 0.03, 64);
            }
            for (LanDevice d : routerLanDevices(level, net, routerPos)) {
                if (!target.equals(d.ipv4())) continue;
                if (d.endpoint().kind() == Kind.SERVER) {
                    ServerData data = serverDataAt(level, d.endpoint());
                    if (data != null && !data.isOn()) {
                        return formatPingLoss(target, d.ipv4(), count, sourceIp);
                    }
                }
                int seed = (source.toString() + "|" + target).hashCode();
                double base = 0.35 + Math.floorMod(seed, 80) / 100.0;
                return formatPing(target, d.ipv4(), count, base, 0.03, 64);
            }
        }

        // Simulated ISP public IPs (ONT edge leases / shared CGNAT).
        long targetIp = Ipv4Util.parseIp(target);
        if (targetIp >= 0) {
            Set<BlockPos> allRouters = new LinkedHashSet<>();
            for (NetworkData.Link link : net.links()) {
                for (NetworkEndpoint e : new NetworkEndpoint[]{link.a(), link.b()}) {
                    if (e.kind() == Kind.ROUTER_PORT || e.kind() == Kind.ROUTER_WAN) allRouters.add(e.pos());
                }
            }
            boolean anyRouterMatches = false;
            for (BlockPos routerPos : allRouters) {
                String wanIp = routerWanIp(level, net, routerPos);
                if (wanIp == null || !wanIp.equals(target)) continue;
                anyRouterMatches = true;
                if (!routerHasInternet(level, net, routerPos)) continue;
                boolean reachable = false;
                for (BlockPos srcRouter : routers) {
                    if (!routerHasInternet(level, net, srcRouter)) continue;
                    if (srcRouter.equals(routerPos)) {
                        reachable = true;
                        break;
                    }
                    for (NetworkEndpoint core : coresForRouter(level, net, srcRouter)) {
                        if (BgpRouting.routeCoveringIp(level, net, core, targetIp) != null) {
                            reachable = true;
                            break;
                        }
                    }
                    if (reachable) break;
                }
                if (reachable) {
                    int seed = (source.toString() + "|" + target).hashCode();
                    double base = 7.0 + Math.floorMod(seed, 2400) / 100.0;
                    return formatPing(target, wanIp, count, base, 0.15, 54);
                }
            }
            if (anyRouterMatches) {
                return formatPingLoss(target, target, count, sourceIp);
            }
            if (isPrivateIp(targetIp)) {
                return formatPingLoss(target, target, count, sourceIp);
            }
        }
        return null;
    }

    private static boolean isPrivateIp(long ip) {
        long a = (ip >>> 24) & 255;
        long b = (ip >>> 16) & 255;
        return a == 10 || a == 127 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168)
                || (a == 169 && b == 254);
    }

    private static String formatPing(String target, String ip, int count, double base, double jitter, int ttl) {
        StringBuilder sb = new StringBuilder();
        sb.append("PING ").append(target).append(" (").append(ip).append("): 56 data bytes");
        double min = Double.POSITIVE_INFINITY, max = 0, sum = 0;
        for (int i = 1; i <= count; i++) {
            double t = base + (i % 3) * jitter;
            min = Math.min(min, t);
            max = Math.max(max, t);
            sum += t;
            sb.append('\n').append(String.format(Locale.ROOT,
                    "64 bytes from %s: icmp_seq=%d ttl=%d time=%.2f ms", ip, i, ttl, t));
        }
        sb.append("\n\n--- ").append(target).append(" ping statistics ---\n");
        sb.append(count).append(" packets transmitted, ").append(count)
                .append(" packets received, 0% packet loss\n");
        sb.append(String.format(Locale.ROOT, "rtt min/avg/max/mdev = %.2f/%.2f/%.2f/%.2f ms",
                min, sum / count, max, Math.max(0.01, (max - min) / 4.0)));
        return sb.toString();
    }

    private static String formatPingLoss(String target, String ip, int count, @Nullable String sourceIp) {
        StringBuilder sb = new StringBuilder();
        sb.append("PING ").append(target).append(" (").append(ip).append("): 56 data bytes");
        for (int i = 1; i <= count; i++) {
            String from = sourceIp == null ? "router" : sourceIp;
            sb.append('\n').append(from).append(" icmp_seq=").append(i).append(" Destination Host Unreachable");
        }
        sb.append("\n\n--- ").append(target).append(" ping statistics ---\n");
        sb.append(count).append(" packets transmitted, 0 packets received, 100% packet loss");
        return sb.toString();
    }
}
