package com.createdatacenters.client;

import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** Client-side copy of the cable links, synced from the server via {@code NetworkSyncPayload}. */
public final class ClientNetwork {
    private ClientNetwork() {}

    /** A link (with optional cable-holder waypoints) plus the block position whose renderer draws it. */
    public record LinkView(NetworkEndpoint a, NetworkEndpoint b, List<BlockPos> via, BlockPos ownerPos) {
        public LinkView(NetworkEndpoint a, NetworkEndpoint b, BlockPos ownerPos) {
            this(a, b, List.of(), ownerPos);
        }
    }

    private static volatile List<LinkView> LINKS = List.of();
    private static volatile java.util.Set<BlockPos> ONLINE_LAPTOPS = java.util.Set.of();
    private static volatile java.util.Set<String> ONLINE_SERVERS = java.util.Set.of();
    private static volatile java.util.Set<BlockPos> INTERNET_LAPTOPS = java.util.Set.of();
    private static volatile java.util.Set<String> INTERNET_SERVERS = java.util.Set.of();
    private static volatile long REVISION = 0;

    public static void setLinks(List<NetworkEndpoint> flat, List<List<BlockPos>> via, List<BlockPos> onlineLaptops,
                                List<com.createdatacenters.content.network.NetworkSyncPayload.ServerRef> onlineServers,
                                List<BlockPos> internetLaptops,
                                List<com.createdatacenters.content.network.NetworkSyncPayload.ServerRef> internetServers) {
        List<LinkView> out = new ArrayList<>();
        int linkIndex = 0;
        for (int i = 0; i + 1 < flat.size(); i += 2) {
            NetworkEndpoint a = flat.get(i);
            NetworkEndpoint b = flat.get(i + 1);
            // Pick one endpoint whose block has a block entity renderer that draws the whole cable.
            NetworkEndpoint owner = null;
            int best = Integer.MAX_VALUE;
            for (NetworkEndpoint e : new NetworkEndpoint[]{a, b}) {
                int priority = ownerPriority(e.kind());
                if (priority < best) {
                    best = priority;
                    owner = e;
                }
            }
            if (owner == null) owner = a;
            List<BlockPos> waypoints = linkIndex < via.size() ? via.get(linkIndex) : List.of();
            out.add(new LinkView(a, b, waypoints, owner.pos()));
            linkIndex++;
        }
        LINKS = List.copyOf(out);
        ONLINE_LAPTOPS = java.util.Set.copyOf(onlineLaptops);
        ONLINE_SERVERS = java.util.Set.copyOf(keys(onlineServers));
        INTERNET_LAPTOPS = java.util.Set.copyOf(internetLaptops);
        INTERNET_SERVERS = java.util.Set.copyOf(keys(internetServers));
        REVISION++;
    }

    private static java.util.Set<String> keys(List<com.createdatacenters.content.network.NetworkSyncPayload.ServerRef> refs) {
        java.util.Set<String> serverKeys = new java.util.HashSet<>();
        for (var ref : refs) serverKeys.add(serverKey(ref.pos(), ref.slot()));
        return serverKeys;
    }

    private static int ownerPriority(Kind kind) {
        return switch (kind) {
            case RACK_POWER, SWITCH_PORT, SERVER, CORE_FIBER, EDGE_FIBER, OLT_FIBER, PLAIN_SWITCH_PORT, MANAGED_SWITCH_PORT -> 0;
            case ROUTER_PORT, ROUTER_WAN -> 1;
            case ONT_LAN, ONT_FIBER -> 2;
            case LAPTOP, PC -> 3;
            default -> 4;
        };
    }

    public static List<LinkView> links() {
        return LINKS;
    }

    public static boolean isLaptopOnline(BlockPos pos) {
        return ONLINE_LAPTOPS.contains(pos);
    }

    private static String serverKey(BlockPos pos, int slot) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ() + ":" + slot;
    }

    public static boolean isServerOnline(BlockPos pos, int slot) {
        return ONLINE_SERVERS.contains(serverKey(pos, slot));
    }

    /** Connected to the ISP network and has a real-Internet transit route (curl/DNS available). */
    public static boolean isLaptopRealInternet(BlockPos pos) {
        return INTERNET_LAPTOPS.contains(pos);
    }

    public static boolean isServerRealInternet(BlockPos pos, int slot) {
        return INTERNET_SERVERS.contains(serverKey(pos, slot));
    }

    public static boolean isLinked(NetworkEndpoint endpoint) {
        for (LinkView link : LINKS) {
            if (link.a().equals(endpoint) || link.b().equals(endpoint)) return true;
        }
        return false;
    }

    /** Increments whenever the synced link set changes; used to invalidate cached cable routes. */
    public static long revision() {
        return REVISION;
    }
}
