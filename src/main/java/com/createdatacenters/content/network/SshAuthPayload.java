package com.createdatacenters.content.network;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server SSH login attempt from a laptop terminal. */
public record SshAuthPayload(BlockPos laptopPos, String host, int port, String user, String password)
        implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SshAuthPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "ssh_auth"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SshAuthPayload> STREAM_CODEC =
            StreamCodec.of(SshAuthPayload::encode, SshAuthPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SshAuthPayload p) {
        buf.writeBlockPos(p.laptopPos);
        buf.writeUtf(p.host == null ? "" : p.host, 256);
        buf.writeVarInt(p.port);
        buf.writeUtf(p.user == null ? "" : p.user, 64);
        buf.writeUtf(p.password == null ? "" : p.password, 1024);
    }

    private static SshAuthPayload decode(RegistryFriendlyByteBuf buf) {
        return new SshAuthPayload(buf.readBlockPos(), buf.readUtf(256), buf.readVarInt(),
                buf.readUtf(64), buf.readUtf(1024));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
