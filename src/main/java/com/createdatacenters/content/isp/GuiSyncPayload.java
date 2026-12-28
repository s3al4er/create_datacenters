package com.createdatacenters.content.isp;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Server -> client snapshot for RIR / router / ISP device configuration screens. */
public record GuiSyncPayload(int screen, BlockPos pos, int slot, int sub, List<String> lines,
                             List<String> values, String message) implements CustomPacketPayload {
    public static final int TYPE_RIR = 0;
    public static final int TYPE_ROUTER = 1;
    public static final int TYPE_CORE = 2;
    public static final int TYPE_EDGE = 3;
    public static final int TYPE_OLT = 4;
    public static final int TYPE_ONT = 5;
    public static final int TYPE_SWITCH = 6;
    public static final int TYPE_SERVER = 7;
    public static final int TYPE_GATEWAY = 8;
    public static final int TYPE_MANAGED_SWITCH = 9;

    public static final CustomPacketPayload.Type<GuiSyncPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "gui_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GuiSyncPayload> STREAM_CODEC =
            StreamCodec.of(GuiSyncPayload::encode, GuiSyncPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, GuiSyncPayload p) {
        buf.writeVarInt(p.screen);
        buf.writeBlockPos(p.pos);
        buf.writeVarInt(p.slot);
        buf.writeVarInt(p.sub);
        buf.writeVarInt(p.lines.size());
        for (String s : p.lines) buf.writeUtf(s, 4096);
        buf.writeVarInt(p.values.size());
        for (String s : p.values) buf.writeUtf(s, 4096);
        buf.writeUtf(p.message == null ? "" : p.message, 4096);
    }

    private static GuiSyncPayload decode(RegistryFriendlyByteBuf buf) {
        int screen = buf.readVarInt();
        BlockPos pos = buf.readBlockPos();
        int slot = buf.readVarInt();
        int sub = buf.readVarInt();
        int n = buf.readVarInt();
        List<String> lines = new ArrayList<>(n);
        for (int i = 0; i < n; i++) lines.add(buf.readUtf(4096));
        int v = buf.readVarInt();
        List<String> values = new ArrayList<>(v);
        for (int i = 0; i < v; i++) values.add(buf.readUtf(4096));
        String msg = buf.readUtf(4096);
        return new GuiSyncPayload(screen, pos, slot, sub, lines, values, msg);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
