package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client -> server terminal control action (Ctrl+C, clear, editor key/char). */
public record DcosActionPayload(BlockPos laptopPos, int action, int keyCode, int codePoint, int modifiers,
                                String currentInput) implements CustomPacketPayload {
    public static final int ACTION_CTRL_C = 0;
    public static final int ACTION_CLEAR_LINES = 1;
    public static final int ACTION_EDITOR_KEY = 2;
    public static final int ACTION_EDITOR_CHAR = 3;

    public static final CustomPacketPayload.Type<DcosActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "dcos_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DcosActionPayload> STREAM_CODEC =
            StreamCodec.of(DcosActionPayload::encode, DcosActionPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, DcosActionPayload p) {
        buf.writeBlockPos(p.laptopPos);
        buf.writeVarInt(p.action);
        buf.writeVarInt(p.keyCode);
        buf.writeVarInt(p.codePoint);
        buf.writeVarInt(p.modifiers);
        buf.writeUtf(p.currentInput == null ? "" : p.currentInput, 4096);
    }

    private static DcosActionPayload decode(RegistryFriendlyByteBuf buf) {
        return new DcosActionPayload(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readVarInt(), buf.readUtf(4096));
    }

    @Override public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return TYPE; }
}
