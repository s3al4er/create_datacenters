package com.createdatacenters.content.network;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Client -> server request from cable cutters: cut the cable between two endpoints at the hit point. */
public record CutCablePayload(NetworkEndpoint a, NetworkEndpoint b, Vec3 hit) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<CutCablePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "cut_cable"));

    public static final StreamCodec<RegistryFriendlyByteBuf, CutCablePayload> STREAM_CODEC =
            StreamCodec.of(CutCablePayload::encode, CutCablePayload::decode);

    private static void writeEndpoint(RegistryFriendlyByteBuf buf, NetworkEndpoint e) {
        buf.writeVarInt(e.kind().ordinal());
        buf.writeBlockPos(e.pos());
        buf.writeVarInt(e.port());
    }

    private static NetworkEndpoint readEndpoint(RegistryFriendlyByteBuf buf) {
        NetworkEndpoint.Kind[] kinds = NetworkEndpoint.Kind.values();
        int kind = buf.readVarInt();
        return new NetworkEndpoint(kinds[Math.floorMod(kind, kinds.length)], buf.readBlockPos(), buf.readVarInt());
    }

    private static void encode(RegistryFriendlyByteBuf buf, CutCablePayload p) {
        writeEndpoint(buf, p.a);
        writeEndpoint(buf, p.b);
        buf.writeDouble(p.hit == null ? 0 : p.hit.x);
        buf.writeDouble(p.hit == null ? 0 : p.hit.y);
        buf.writeDouble(p.hit == null ? 0 : p.hit.z);
    }

    private static CutCablePayload decode(RegistryFriendlyByteBuf buf) {
        NetworkEndpoint a = readEndpoint(buf);
        NetworkEndpoint b = readEndpoint(buf);
        Vec3 hit = new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble());
        return new CutCablePayload(a, b, hit);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
