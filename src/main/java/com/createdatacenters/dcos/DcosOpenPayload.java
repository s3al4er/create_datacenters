package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: attach to the shared DCOS terminal session of the laptop at this position. */
public record DcosOpenPayload(BlockPos laptopPos) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<DcosOpenPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "dcos_open"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DcosOpenPayload> STREAM_CODEC =
            StreamCodec.of(DcosOpenPayload::encode, DcosOpenPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, DcosOpenPayload p) {
        buf.writeBlockPos(p.laptopPos);
    }

    private static DcosOpenPayload decode(RegistryFriendlyByteBuf buf) {
        return new DcosOpenPayload(buf.readBlockPos());
    }

    @Override public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return TYPE; }
}
