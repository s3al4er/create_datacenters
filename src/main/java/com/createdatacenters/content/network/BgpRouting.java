package com.createdatacenters.content.network;

import com.createdatacenters.content.isp.DeviceConfig;
import com.createdatacenters.content.isp.IspRegistryData;
import com.createdatacenters.content.isp.RackDevices;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import com.createdatacenters.util.Ipv4Util;
import com.createdatacenters.util.RackLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Simplified BGP for the ISP core routers.
 *
 * <p>A fiber link between two Core Routers is an eBGP session. Every Core Router with a valid
 * RIR registration advertises its own IPv4 prefix; routes propagate through directly linked peer
 * cores (transit is allowed) with AS-path loop prevention. A Core Router with the "Internet
 * transit" flag additionally announces a default route (0.0.0.0/0), so every AS reachable through
 * it gets a real-Internet exit. Prefixes and AS paths are recomputed on demand from the cable
 * graph, so nothing needs to be ticked or persisted separately.</p>
 */
public final class BgpRouting {
    private BgpRouting() {}

    public static final int MAX_HOPS = 16;

    public record CoreInfo(BlockPos pos, int deviceIndex, int asn, String prefix, boolean valid,
                           boolean transit, NetworkEndpoint endpoint) {
        public String key() {
            return pos.asLong() + ":" + deviceIndex;
        }
    }

    /** A route installed at the source core: {@code asPath} starts with the first peer ASN, ends with the origin ASN. */
    public record Route(CoreInfo origin, List<Integer> asPath, NetworkEndpoint nextHop, CoreInfo nextHopCore) {
        public boolean isLocal() {
            return asPath.isEmpty();
        }
    }

    private record State(CoreInfo core, List<Integer> asPath, NetworkEndpoint firstHop, CoreInfo firstHopCore) {}

    @Nullable
    public static CoreInfo coreInfo(Level level, NetworkEndpoint fiberEndpoint) {
        if (fiberEndpoint == null) return null;
        if (RackDevices.kindOfFiber(fiberEndpoint.kind()) != RackDevices.DeviceKind.CORE) return null;
        ItemStack stack = NetworkEngine.deviceStack(level, fiberEndpoint);
        if (stack == null || RackDevices.kindOf(stack) != RackDevices.DeviceKind.CORE) return null;
        int index = RackDevices.deviceIndexFromPort(fiberEndpoint.port());
        int asn = DeviceConfig.getAsn(stack);
        String prefix = DeviceConfig.getPrefix(stack);
        boolean valid = asn > 0 && IspRegistryData.get(level).isValidProvider(asn, prefix);
        boolean transit = DeviceConfig.getTransit(stack);
        NetworkEndpoint normalized = new NetworkEndpoint(Kind.CORE_FIBER, fiberEndpoint.pos(),
                RackDevices.encodeFiberPort(index, 0));
        return new CoreInfo(fiberEndpoint.pos(), index, asn, prefix, valid, transit, normalized);
    }

    /** All Core Router devices directly linked by fiber to the given core (configured or not). */
    public static List<CoreInfo> peers(Level level, NetworkData net, NetworkEndpoint coreFiber) {
        List<CoreInfo> out = new ArrayList<>();
        CoreInfo self = coreInfo(level, coreFiber);
        if (self == null) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (int p = 0; p < RackLayout.RACK_DEVICE_FIBER_PORTS; p++) {
            NetworkEndpoint port = new NetworkEndpoint(Kind.CORE_FIBER, coreFiber.pos(),
                    RackDevices.encodeFiberPort(self.deviceIndex(), p));
            for (NetworkEndpoint partner : net.partnersOf(port)) {
                if (partner.kind() != Kind.CORE_FIBER) continue;
                CoreInfo info = coreInfo(level, partner);
                if (info == null) continue;
                if (info.key().equals(self.key())) continue;
                if (seen.add(info.key())) out.add(info);
            }
        }
        return out;
    }

    /**
     * Routes known by the source core: its own prefix plus every prefix of a valid core reachable
     * through eBGP peer links. Paths are loop-free (no ASN repeats) and shortest by hop count.
     */
    public static List<Route> routes(Level level, NetworkData net, NetworkEndpoint sourceFiber) {
        CoreInfo source = coreInfo(level, sourceFiber);
        if (source == null || !source.valid()) return List.of();
        List<Route> out = new ArrayList<>();
        out.add(new Route(source, List.of(), source.endpoint(), source));
        Deque<State> queue = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        visited.add(source.key());
        queue.add(new State(source, List.of(source.asn()), null, null));
        while (!queue.isEmpty()) {
            State state = queue.poll();
            if (state.asPath().size() > MAX_HOPS) continue;
            for (CoreInfo peer : peers(level, net, state.core().endpoint())) {
                if (!peer.valid()) continue;
                if (visited.contains(peer.key())) continue;
                boolean sameLocalAs = peer.asn() == source.asn();
                // eBGP AS-path loop prevention; iBGP peers in the same AS do not prepend the ASN.
                if (!sameLocalAs && state.asPath().contains(peer.asn())) continue;
                List<Integer> path = new ArrayList<>(state.asPath());
                if (!sameLocalAs) path.add(peer.asn());
                NetworkEndpoint firstHop = state.firstHop() != null ? state.firstHop() : peer.endpoint();
                CoreInfo firstHopCore = state.firstHopCore() != null ? state.firstHopCore() : peer;
                visited.add(peer.key());
                List<Integer> advertisedPath = path.size() > 1 ? List.copyOf(path.subList(1, path.size())) : List.of();
                out.add(new Route(peer, advertisedPath, firstHop, firstHopCore));
                queue.add(new State(peer, path, firstHop, firstHopCore));
            }
        }
        return out;
    }

    /** Route covering an IPv4 address at the source core, or null. */
    @Nullable
    public static Route routeCoveringIp(Level level, NetworkData net, NetworkEndpoint sourceFiber, long ip) {
        for (Route route : routes(level, net, sourceFiber)) {
            Ipv4Util.Cidr cidr = Ipv4Util.parseCidr(route.origin().prefix());
            if (cidr != null && cidr.contains(ip)) return route;
        }
        return null;
    }

    /** Route whose prefix contains the whole CIDR block, or null. */
    @Nullable
    public static Route routeCoveringCidr(Level level, NetworkData net, NetworkEndpoint sourceFiber, Ipv4Util.Cidr inner) {
        if (inner == null) return null;
        for (Route route : routes(level, net, sourceFiber)) {
            Ipv4Util.Cidr outer = Ipv4Util.parseCidr(route.origin().prefix());
            if (outer != null && outer.contains(inner)) return route;
        }
        return null;
    }

    /** True when the source core can reach the destination core through eBGP (or they are the same AS). */
    public static boolean routeToCore(Level level, NetworkData net, NetworkEndpoint sourceFiber, NetworkEndpoint destFiber) {
        CoreInfo source = coreInfo(level, sourceFiber);
        CoreInfo dest = coreInfo(level, destFiber);
        if (source == null || dest == null || !source.valid() || !dest.valid()) return false;
        if (source.key().equals(dest.key())) return true;
        if (source.asn() == dest.asn()) return true;
        for (Route route : routes(level, net, sourceFiber)) {
            if (route.origin().key().equals(dest.key())) return true;
        }
        return false;
    }

    /** True when real Internet transit is available at the source core (own uplink or a BGP peer with transit). */
    public static boolean hasRealInternet(Level level, NetworkData net, NetworkEndpoint sourceFiber) {
        CoreInfo source = coreInfo(level, sourceFiber);
        if (source == null || !source.valid()) return false;
        for (Route route : routes(level, net, sourceFiber)) {
            if (route.origin().transit()) return true;
        }
        return false;
    }

    @Nullable
    public static CoreInfo transitCore(Level level, NetworkData net, NetworkEndpoint sourceFiber) {
        CoreInfo source = coreInfo(level, sourceFiber);
        if (source == null || !source.valid()) return null;
        for (Route route : routes(level, net, sourceFiber)) {
            if (route.origin().transit()) return route.origin();
        }
        return null;
    }

    public static String formatAsPath(List<Integer> asPath) {
        if (asPath.isEmpty()) return "local";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < asPath.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append("AS").append(asPath.get(i));
        }
        return sb.toString();
    }

    /** Peers grouped for display (key -> info). */
    public static Map<String, CoreInfo> peerMap(Level level, NetworkData net, NetworkEndpoint coreFiber) {
        Map<String, CoreInfo> out = new LinkedHashMap<>();
        for (CoreInfo peer : peers(level, net, coreFiber)) out.put(peer.key(), peer);
        return out;
    }
}
