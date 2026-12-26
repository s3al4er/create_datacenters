package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: the player closed the terminal screen (session stays alive). */
public record DcosClosePayload(BlockPos laptopPos) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<DcosClosePayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "dcos_close"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DcosClosePayload> STREAM_CODEC =
            StreamCodec.of(DcosClosePayload::encode, DcosClosePayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, DcosClosePayload p) {
        buf.writeBlockPos(p.laptopPos);
    }

    private static DcosClosePayload decode(RegistryFriendlyByteBuf buf) {
        return new DcosClosePayload(buf.readBlockPos());
    }

    @Override public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return TYPE; }
}
