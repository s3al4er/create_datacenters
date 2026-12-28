package com.createdatacenters.client;

import com.createdatacenters.dcos.DcosActionPayload;
import com.createdatacenters.dcos.DcosClosePayload;
import com.createdatacenters.dcos.DcosInputPayload;
import com.createdatacenters.dcos.DcosOpenPayload;
import com.createdatacenters.dcos.DcosScreenPayload;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/**
 * Thin remote view of a server-authoritative DCOS laptop session. The server owns the shell,
 * filesystem, processes and SSH stack; every player attached to the same laptop renders the same
 * screen snapshots and can type into the shared terminal.
 */
public class LaptopTerminalScreen extends Screen {
    private static final int LINE_HEIGHT = 10;
    private static final int COLOR_BG = 0xFF05090D;
    private static final int COLOR_TEXT = 0xFFB9E6C4;
    private static final int COLOR_PROMPT = 0xFF7FE7FF;
    private static final int COLOR_TITLE = 0xFFE6F7FF;
    private static final int COLOR_TITLE_BG = 0xFF12303C;
    private static final int COLOR_TITLE_LINE = 0xFF2C6A7A;
    private static final int COLOR_BORDER = 0xFF0B171D;
    private static final int COLOR_PANEL = 0xFF0D1117;
    private static final int COLOR_STATUS_BG = 0xFF101A20;
    private static final int COLOR_CURSOR = 0xFFE6F7FF;

    private final BlockPos laptopPos;

    // remote screen state (kept in sync by DcosScreenPayload)
    private final List<String> lines = new ArrayList<>();
    private String title = "login";
    private String promptText = "";
    private boolean passwordMask = false;
    private boolean editorActive = false;
    private String editPath = "";
    private final List<String> editLines = new ArrayList<>();
    private int cursorLine = 0;
    private int cursorCol = 0;
    private String editStatus = "";
    private boolean editDirty = false;

    // local input/view state
    private final StringBuilder input = new StringBuilder();
    private final List<String> history = new ArrayList<>();
    private int historyIndex = 0;
    private int scroll = 0;
    private int maxScroll = 0;
    private int editScroll = 0;
    private boolean subscribed = false;
    private volatile boolean disposed = false;

    public LaptopTerminalScreen(BlockPos laptopPos) {
        super(Component.literal("DCOS Terminal"));
        this.laptopPos = laptopPos.immutable();
    }

    public BlockPos laptopPos() {
        return laptopPos;
    }

    public boolean matches(BlockPos pos) {
        return laptopPos.equals(pos);
    }

    public boolean isDisposed() {
        return disposed;
    }

    /** Called by the client cache when the lid closes or the block disappears. */
    public void disposeLocal() {
        disposed = true;
        subscribed = false;
        input.setLength(0);
        editorActive = false;
    }

    @Override
    public void added() {
        super.added();
        if (!disposed) {
            subscribed = true;
            PacketDistributor.sendToServer(new DcosOpenPayload(laptopPos));
        }
    }

    @Override
    public void removed() {
        super.removed();
        sendClose();
    }

    @Override
    public void onClose() {
        sendClose();
        super.onClose();
    }

    private void sendClose() {
        if (subscribed) {
            subscribed = false;
            PacketDistributor.sendToServer(new DcosClosePayload(laptopPos));
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    public void applySnapshot(DcosScreenPayload p) {
        if (disposed) return;
        if (p.closed()) {
            disposed = true;
            subscribed = false;
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == this) mc.setScreen(null);
            return;
        }
        boolean wasEditor = editorActive;
        title = p.title() == null ? "" : p.title();
        promptText = p.prompt() == null ? "" : p.prompt();
        passwordMask = p.passwordMask();
        synchronized (lines) {
            lines.clear();
            lines.addAll(p.lines());
        }
        editorActive = p.editor();
        if (editorActive) {
            editPath = p.editPath();
            editLines.clear();
            editLines.addAll(p.editLines());
            cursorLine = p.cursorLine();
            cursorCol = p.cursorCol();
            editStatus = p.editStatus() == null ? "" : p.editStatus();
            editDirty = p.editDirty();
            if (!wasEditor) editScroll = 0;
        }
        scroll = 0;
    }

    // --- rendering ---------------------------------------------------------------------------

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int panelW = Math.min(this.width - 24, editorActive ? 520 : 480);
        int panelH = Math.min(this.height - 24, editorActive ? 320 : 290);
        int x0 = (this.width - panelW) / 2;
        int y0 = (this.height - panelH) / 2;
        int titleH = 18;

        gui.fill(0, 0, this.width, this.height, 0x99000000);
        gui.fill(x0 - 2, y0 - 2, x0 + panelW + 2, y0 + panelH + 2, COLOR_BORDER);
        gui.fill(x0, y0, x0 + panelW, y0 + panelH, COLOR_PANEL);
        gui.fill(x0, y0, x0 + panelW, y0 + titleH, COLOR_TITLE_BG);
        gui.fill(x0, y0 + titleH, x0 + panelW, y0 + titleH + 1, COLOR_TITLE_LINE);
        gui.fill(x0 + 4, y0 + titleH + 4, x0 + panelW - 4, y0 + panelH - 4, COLOR_BG);

        if (editorActive) {
            renderEditor(gui, x0, y0, panelW, panelH, titleH);
        } else {
            renderTerminal(gui, x0, y0, panelW, panelH, titleH);
        }
    }

    private void renderTerminal(GuiGraphics gui, int x0, int y0, int panelW, int panelH, int titleH) {
        String shownTitle = title == null || title.isEmpty() ? "login" : title;
        gui.drawString(this.font, "DCOS Terminal - " + shownTitle, x0 + 8, y0 + 5, COLOR_TITLE, false);
        String hint = "ESC close";
        gui.drawString(this.font, hint, x0 + panelW - 8 - this.font.width(hint), y0 + 5, 0xFF8FB8C4, false);

        int textX = x0 + 8;
        int textY = y0 + titleH + 8;
        int lineWidth = panelW - 16;
        int visibleLines = Math.max(1, (panelH - titleH - 14) / LINE_HEIGHT);

        List<String> wrappedHistory = new ArrayList<>();
        synchronized (lines) {
            for (String raw : lines) wrap(raw, lineWidth, wrappedHistory);
        }
        List<String> wrappedPrompt = new ArrayList<>();
        boolean cursorOn = (Util.getMillis() / 500L) % 2L == 0L;
        String shownInput = passwordMask ? "*".repeat(input.length()) : input.toString();
        if ((promptText != null && !promptText.isEmpty()) || shownInput.length() > 0) {
            wrap(promptText + shownInput + (cursorOn ? "_" : " "), lineWidth, wrappedPrompt);
        }

        List<String> all = new ArrayList<>(wrappedHistory.size() + wrappedPrompt.size());
        all.addAll(wrappedHistory);
        all.addAll(wrappedPrompt);
        maxScroll = Math.max(0, all.size() - visibleLines);
        scroll = Mth.clamp(scroll, 0, maxScroll);
        int start = Math.max(0, all.size() - visibleLines - scroll);
        int end = Math.min(all.size(), start + visibleLines);
        int historyCount = wrappedHistory.size();
        for (int i = start; i < end; i++) {
            int color = i >= historyCount ? COLOR_PROMPT : COLOR_TEXT;
            gui.drawString(this.font, all.get(i), textX, textY + (i - start) * LINE_HEIGHT, color, false);
        }
    }

    private void renderEditor(GuiGraphics gui, int x0, int y0, int panelW, int panelH, int titleH) {
        String left = "nano  " + editPath + (editDirty ? " *" : "");
        gui.drawString(this.font, left, x0 + 8, y0 + 5, COLOR_TITLE, false);
        String hint = "Ctrl+S save  Ctrl+X exit";
        gui.drawString(this.font, hint, x0 + panelW - 8 - this.font.width(hint), y0 + 5, 0xFF8FB8C4, false);

        int textX = x0 + 8;
        int textY = y0 + titleH + 8;
        int statusH = 22;
        int visibleLines = Math.max(1, (panelH - titleH - 14 - statusH) / LINE_HEIGHT);
        cursorLine = Mth.clamp(cursorLine, 0, Math.max(0, editLines.size() - 1));
        if (cursorLine < editScroll) editScroll = cursorLine;
        if (cursorLine >= editScroll + visibleLines) editScroll = cursorLine - visibleLines + 1;
        editScroll = Mth.clamp(editScroll, 0, Math.max(0, editLines.size() - visibleLines));

        gui.enableScissor(x0 + 4, y0 + titleH + 4, x0 + panelW - 4, y0 + panelH - statusH - 4);
        boolean cursorOn = (Util.getMillis() / 500L) % 2L == 0L;
        for (int row = 0; row < visibleLines; row++) {
            int idx = editScroll + row;
            if (idx >= editLines.size()) break;
            String text = editLines.get(idx);
            int lineY = textY + row * LINE_HEIGHT;
            gui.drawString(this.font, text, textX, lineY, COLOR_TEXT, false);
            if (idx == cursorLine) {
                int col = Math.min(cursorCol, text.length());
                int cx = textX + this.font.width(text.substring(0, col));
                if (cursorOn) gui.fill(cx, lineY - 1, cx + 1, lineY + 9, COLOR_CURSOR);
            }
        }
        gui.disableScissor();

        int statusY = y0 + panelH - statusH - 4;
        gui.fill(x0 + 4, statusY, x0 + panelW - 4, y0 + panelH - 4, COLOR_STATUS_BG);
        String status = editStatus.isEmpty() ? (editDirty ? "Modified" : "Ready") : editStatus;
        gui.drawString(this.font, status, x0 + 8, statusY + 5, editDirty ? 0xFFF2D27A : 0xFF9DD4B0, false);
        String pos = "Ln " + (cursorLine + 1) + ", Col " + (cursorCol + 1);
        gui.drawString(this.font, pos, x0 + panelW - 8 - this.font.width(pos), statusY + 5, 0xFFB8D0DC, false);
    }

    private void wrap(String raw, int maxWidth, List<String> out) {
        if (raw == null) return;
        String[] parts = raw.split("\n", -1);
        for (String part : parts) {
            if (part.isEmpty()) {
                out.add("");
                continue;
            }
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (cur.length() > 0 && this.font.width(cur.toString() + c) > maxWidth) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(c);
            }
            out.add(cur.toString());
        }
    }

    // --- input -------------------------------------------------------------------------------

    private int currentModifiers(int modifiers) {
        int mods = modifiers;
        if (Screen.hasControlDown()) mods |= GLFW.GLFW_MOD_CONTROL;
        if (Screen.hasShiftDown()) mods |= GLFW.GLFW_MOD_SHIFT;
        if (Screen.hasAltDown()) mods |= GLFW.GLFW_MOD_ALT;
        return mods;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (disposed) return true;
        int mods = currentModifiers(modifiers);
        if (editorActive) {
            PacketDistributor.sendToServer(new DcosActionPayload(laptopPos,
                    DcosActionPayload.ACTION_EDITOR_KEY, keyCode, 0, mods, ""));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            submit();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_BACKSPACE) {
            if (input.length() > 0) {
                input.deleteCharAt(input.length() - 1);
                scroll = 0;
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP) {
            historyUp();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_DOWN) {
            historyDown();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_L && Screen.hasControlDown()) {
            PacketDistributor.sendToServer(new DcosActionPayload(laptopPos,
                    DcosActionPayload.ACTION_CLEAR_LINES, 0, 0, mods, ""));
            scroll = 0;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_C && Screen.hasControlDown()) {
            PacketDistributor.sendToServer(new DcosActionPayload(laptopPos,
                    DcosActionPayload.ACTION_CTRL_C, 0, 0, mods, input.toString()));
            input.setLength(0);
            scroll = 0;
            return true;
        }
        return true;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (disposed) return true;
        if (Screen.hasControlDown()) return true;
        if (editorActive) {
            if (codePoint >= 32 && codePoint != 127) {
                PacketDistributor.sendToServer(new DcosActionPayload(laptopPos,
                        DcosActionPayload.ACTION_EDITOR_CHAR, 0, codePoint, currentModifiers(modifiers), ""));
            }
            return true;
        }
        if (codePoint >= 32 && codePoint != 127 && input.length() < 200) {
            input.append(codePoint);
            scroll = 0;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY != 0) {
            int delta = (int) Math.signum(scrollY);
            if (editorActive) {
                editScroll = Math.max(0, editScroll - delta * 3);
            } else {
                scroll = Mth.clamp(scroll + delta * 3, 0, Math.max(0, maxScroll));
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void submit() {
        String raw = input.toString();
        input.setLength(0);
        scroll = 0;
        String trimmed = raw.trim();
        if (!trimmed.isEmpty() && (history.isEmpty() || !history.get(history.size() - 1).equals(trimmed))) {
            history.add(trimmed);
        }
        historyIndex = history.size();
        PacketDistributor.sendToServer(new DcosInputPayload(laptopPos, raw));
    }

    private void historyUp() {
        if (history.isEmpty()) return;
        if (historyIndex > history.size()) historyIndex = history.size();
        if (historyIndex > 0) {
            historyIndex--;
            input.setLength(0);
            input.append(history.get(historyIndex));
            scroll = 0;
        }
    }

    private void historyDown() {
        if (history.isEmpty()) return;
        if (historyIndex < history.size() - 1) {
            historyIndex++;
            input.setLength(0);
            input.append(history.get(historyIndex));
        } else {
            historyIndex = history.size();
            input.setLength(0);
        }
        scroll = 0;
    }
}
