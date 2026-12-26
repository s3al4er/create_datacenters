package com.createdatacenters.content.network;

import com.createdatacenters.CreateDatacenters;
import com.createdatacenters.util.HardwareProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Server -> client SSH login result; on success the client opens the server's DCOS terminal. */
public record SshAuthResultPayload(BlockPos serverPos, int serverSlot, boolean success, String message,
                                   HardwareProfile hardware) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SshAuthResultPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "ssh_result"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SshAuthResultPayload> STREAM_CODEC =
            StreamCodec.of(SshAuthResultPayload::encode, SshAuthResultPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, SshAuthResultPayload p) {
        buf.writeBlockPos(p.serverPos);
        buf.writeVarInt(p.serverSlot);
        buf.writeBoolean(p.success);
        buf.writeUtf(p.message == null ? "" : p.message, 1024);
        buf.writeUtf(p.hardware == null ? "" : p.hardware.toWire(), 512);
    }

    private static SshAuthResultPayload decode(RegistryFriendlyByteBuf buf) {
        return new SshAuthResultPayload(buf.readBlockPos(), buf.readVarInt(), buf.readBoolean(),
                buf.readUtf(1024), HardwareProfile.fromWire(buf.readUtf(512)));
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
