package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server: a submitted terminal input line. */
public record DcosInputPayload(BlockPos laptopPos, String line) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<DcosInputPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "dcos_input"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DcosInputPayload> STREAM_CODEC =
            StreamCodec.of(DcosInputPayload::encode, DcosInputPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, DcosInputPayload p) {
        buf.writeBlockPos(p.laptopPos);
        buf.writeUtf(p.line == null ? "" : p.line, 4096);
    }

    private static DcosInputPayload decode(RegistryFriendlyByteBuf buf) {
        return new DcosInputPayload(buf.readBlockPos(), buf.readUtf(4096));
    }

    @Override public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return TYPE; }
}
