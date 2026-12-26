package com.createdatacenters.dcos;

import com.createdatacenters.CreateDatacenters;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/** Server -> client: full shared screen snapshot of a laptop terminal session. */
public record DcosScreenPayload(BlockPos laptopPos, boolean closed, String title, String prompt,
                                boolean passwordMask, List<String> lines,
                                boolean editor, String editPath, List<String> editLines,
                                int cursorLine, int cursorCol, String editStatus, boolean editDirty)
        implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<DcosScreenPayload> TYPE =
            new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath(CreateDatacenters.MOD_ID, "dcos_screen"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DcosScreenPayload> STREAM_CODEC =
            StreamCodec.of(DcosScreenPayload::encode, DcosScreenPayload::decode);

    public static DcosScreenPayload closed(BlockPos pos) {
        return new DcosScreenPayload(pos, true, "", "", false, List.of(),
                false, "", List.of(), 0, 0, "", false);
    }

    private static void writeLines(RegistryFriendlyByteBuf buf, List<String> list) {
        List<String> safe = list == null ? List.of() : list;
        buf.writeVarInt(safe.size());
        for (String s : safe) buf.writeUtf(s == null ? "" : s, 16384);
    }

    private static List<String> readLines(RegistryFriendlyByteBuf buf) {
        int n = Math.min(buf.readVarInt(), 4000);
        List<String> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(buf.readUtf(16384));
        return out;
    }

    private static void encode(RegistryFriendlyByteBuf buf, DcosScreenPayload p) {
        buf.writeBlockPos(p.laptopPos);
        buf.writeBoolean(p.closed);
        buf.writeUtf(p.title == null ? "" : p.title, 256);
        buf.writeUtf(p.prompt == null ? "" : p.prompt, 4096);
        buf.writeBoolean(p.passwordMask);
        writeLines(buf, p.lines);
        buf.writeBoolean(p.editor);
        buf.writeUtf(p.editPath == null ? "" : p.editPath, 4096);
        writeLines(buf, p.editLines);
        buf.writeVarInt(p.cursorLine);
        buf.writeVarInt(p.cursorCol);
        buf.writeUtf(p.editStatus == null ? "" : p.editStatus, 1024);
        buf.writeBoolean(p.editDirty);
    }

    private static DcosScreenPayload decode(RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        boolean closed = buf.readBoolean();
        String title = buf.readUtf(256);
        String prompt = buf.readUtf(4096);
        boolean mask = buf.readBoolean();
        List<String> lines = readLines(buf);
        boolean editor = buf.readBoolean();
        String editPath = buf.readUtf(4096);
        List<String> editLines = readLines(buf);
        int cursorLine = buf.readVarInt();
        int cursorCol = buf.readVarInt();
        String editStatus = buf.readUtf(1024);
        boolean editDirty = buf.readBoolean();
        return new DcosScreenPayload(pos, closed, title, prompt, mask, lines, editor, editPath, editLines,
                cursorLine, cursorCol, editStatus, editDirty);
    }

    @Override public CustomPacketPayload.Type<? extends CustomPacketPayload> type() { return TYPE; }
}
