package com.createdatacenters.content.network;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.content.network.NetworkEndpoint.Kind;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Server -> client sync of all cable links, online laptop/server positions (ISP connectivity) and
 * real-Internet (transit) laptop/server positions used by the DCOS shell.
 */
public record NetworkSyncPayload(List<NetworkEndpoint> flat, List<List<BlockPos>> via, List<BlockPos> onlineLaptops,
                                 List<ServerRef> onlineServers, List<BlockPos> internetLaptops,
                                 List<ServerRef> internetServers) implements CustomPacketPayload {
    public record ServerRef(BlockPos pos, int slot) {}

    public static final CustomPacketPayload.Type<NetworkSyncPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "network_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, NetworkSyncPayload> STREAM_CODEC =
            StreamCodec.of(NetworkSyncPayload::encode, NetworkSyncPayload::decode);

    public static NetworkSyncPayload of(NetworkData data, net.minecraft.world.level.Level level) {
        List<NetworkData.Link> links = data.links();
        List<NetworkEndpoint> flat = new ArrayList<>(links.size() * 2);
        List<List<BlockPos>> via = new ArrayList<>(links.size());
        for (NetworkData.Link link : links) {
            flat.add(link.a());
            flat.add(link.b());
            via.add(link.via());
        }
        return new NetworkSyncPayload(flat, via,
                NetworkEngine.onlineLaptops(level, data), NetworkEngine.onlineServers(level, data),
                NetworkEngine.realInternetLaptops(level, data), NetworkEngine.realInternetServers(level, data));
    }

    private static void encode(RegistryFriendlyByteBuf buf, NetworkSyncPayload payload) {
        buf.writeVarInt(payload.flat.size());
        for (NetworkEndpoint e : payload.flat) {
            buf.writeVarInt(e.kind().ordinal());
            buf.writeBlockPos(e.pos());
            buf.writeVarInt(e.port());
        }
        buf.writeVarInt(payload.via.size());
        for (List<BlockPos> waypoints : payload.via) {
            buf.writeVarInt(waypoints.size());
            for (BlockPos p : waypoints) buf.writeBlockPos(p);
        }
        writeServers(buf, payload.onlineServers);
        buf.writeVarInt(payload.onlineLaptops.size());
        for (BlockPos p : payload.onlineLaptops) buf.writeBlockPos(p);
        writeServers(buf, payload.internetServers);
        buf.writeVarInt(payload.internetLaptops.size());
        for (BlockPos p : payload.internetLaptops) buf.writeBlockPos(p);
    }

    private static void writeServers(RegistryFriendlyByteBuf buf, List<ServerRef> servers) {
        buf.writeVarInt(servers.size());
        for (ServerRef ref : servers) {
            buf.writeBlockPos(ref.pos());
            buf.writeVarInt(ref.slot());
        }
    }

    private static List<ServerRef> readServers(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        List<ServerRef> servers = new ArrayList<>(n);
        for (int i = 0; i < n; i++) servers.add(new ServerRef(buf.readBlockPos(), buf.readVarInt()));
        return servers;
    }

    private static NetworkSyncPayload decode(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        Kind[] kinds = Kind.values();
        List<NetworkEndpoint> flat = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            int kind = buf.readVarInt();
            BlockPos pos = buf.readBlockPos();
            int port = buf.readVarInt();
            flat.add(new NetworkEndpoint(kinds[Math.floorMod(kind, kinds.length)], pos, port));
        }
        int nVia = buf.readVarInt();
        List<List<BlockPos>> via = new ArrayList<>(nVia);
        for (int i = 0; i < nVia; i++) {
            int count = buf.readVarInt();
            List<BlockPos> waypoints = new ArrayList<>(count);
            for (int k = 0; k < count; k++) waypoints.add(buf.readBlockPos());
            via.add(waypoints);
        }
        List<ServerRef> servers = readServers(buf);
        int nLaptops = buf.readVarInt();
        List<BlockPos> laptops = new ArrayList<>(nLaptops);
        for (int i = 0; i < nLaptops; i++) laptops.add(buf.readBlockPos());
        List<ServerRef> internetServers = readServers(buf);
        int nInternetLaptops = buf.readVarInt();
        List<BlockPos> internetLaptops = new ArrayList<>(nInternetLaptops);
        for (int i = 0; i < nInternetLaptops; i++) internetLaptops.add(buf.readBlockPos());
        return new NetworkSyncPayload(flat, via, laptops, servers, internetLaptops, internetServers);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
