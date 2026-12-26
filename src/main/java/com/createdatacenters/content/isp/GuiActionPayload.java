package com.createdatacenters.content.isp;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Client -> server "save / add" action from a configuration screen. */
public record GuiActionPayload(int screen, int action, BlockPos pos, int slot, int sub, List<String> values) implements CustomPacketPayload {
    public GuiActionPayload(int screen, BlockPos pos, int slot, int sub, List<String> values) {
        this(screen, 0, pos, slot, sub, values);
    }

    public static final CustomPacketPayload.Type<GuiActionPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "gui_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GuiActionPayload> STREAM_CODEC =
            StreamCodec.of(GuiActionPayload::encode, GuiActionPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, GuiActionPayload p) {
        buf.writeVarInt(p.screen);
        buf.writeVarInt(p.action);
        buf.writeBlockPos(p.pos);
        buf.writeVarInt(p.slot);
        buf.writeVarInt(p.sub);
        buf.writeVarInt(p.values.size());
        for (String s : p.values) buf.writeUtf(s, 4096);
    }

    private static GuiActionPayload decode(RegistryFriendlyByteBuf buf) {
        int screen = buf.readVarInt();
        int action = buf.readVarInt();
        BlockPos pos = buf.readBlockPos();
        int slot = buf.readVarInt();
        int sub = buf.readVarInt();
        int n = buf.readVarInt();
        List<String> values = new ArrayList<>(n);
        for (int i = 0; i < n; i++) values.add(buf.readUtf(4096));
        return new GuiActionPayload(screen, action, pos, slot, sub, values);
    }

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
