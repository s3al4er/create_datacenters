package com.createdatacenters.client;

import com.createdatacenters.content.isp.GuiActionPayload;
import com.createdatacenters.content.isp.GuiSyncPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * Compact, responsive configuration / control screen for network devices:
 *  - RIR: register / delete providers (ASN + IPv4 prefix);
 *  - Core Router: ASN + prefix, BGP peer / RIB view, Internet transit toggle;
 *  - Edge Router: subscriber IPv4 pool + shared CGNAT IP (validated against the BGP table);
 *  - OLT / Switch: status view;
 *  - CPE Router: LAN subnet, scrollable discovered LAN devices (including servers behind rack/plain
 *    switches) and WAN -> LAN port forwarding rules;
 *  - Server: trust list, public access toggle, power control, hardware stats and SSH root password.
 *
 * <p>The layout is computed from the real GUI size and works down to 480x257 (Minecraft GUI scale 4
 * on a 1920x1080 window): long text is clipped, line lists and device lists scroll with the wheel,
 * and every widget is placed inside the panel.</p>
 */
public class DeviceConfigScreen extends Screen {
    private static final int LINE_H = 9;
    private static final int FIELD_H = 16;
    private static final int BTN_H = 16;
    private static final int MARGIN = 6;

    private record Field(EditBox box, String label) {}

    private record InlineLabel(String text, int x, int y) {}

    private GuiSyncPayload data;
    private String message = "";
    private int x0, y0, panelW, panelH;
    private int linesAreaTop, linesAreaBottom, lineScroll = 0;
    private int messageY, buttonsY;

    // --- generic screens (RIR / Core / Edge / OLT / Switch) ---
    private final List<Field> fields = new ArrayList<>();
    private final List<InlineLabel> inlineLabels = new ArrayList<>();
    private int fieldsTop = 0;

    // --- router screen ---
    private EditBox subnetField;
    private EditBox wanPortField;
    private EditBox deviceNumField;
    private EditBox lanPortField;
    private EditBox removeWanField;
    private EditBox routerTrustField;
    private EditBox routerPasswordField;
    private List<String> routerDevices = List.of();
    private List<String> routerForwards = List.of();
    private String routerSubnet = "192.168.1.1/24";
    private String routerOwner = "";
    private boolean routerHasWifiPassword = false;
    private String routerWifiSsid = "";
    private int routerTrustLabelX, routerTrustLabelY, routerPasswordLabelX, routerPasswordLabelY;
    private int deviceScroll = 0;
    private int devHeaderY, devListTop, devListHeight, devRowHeight = 10, devRowsVisible = 6;
    private int fwdHeaderY, fwdListTop, fwdListHeight, fwdRowHeight = 13, fwdRowsVisible = 2;
    private int routerControlsTop;

    // --- server screen ---
    private EditBox trustField;
    private EditBox passwordField;
    private int serverControlsTop;
    private int trustLabelX, trustLabelY, sshLabelX, sshLabelY;
    private String serverOwner = "";
    private boolean serverOn = false;
    private boolean serverPublic = false;
    private boolean serverHasSsh = false;
    private boolean serverMounted = false;

    public DeviceConfigScreen(GuiSyncPayload data) {
        super(Component.literal(titleFor(data.screen())));
        this.data = data;
        this.message = data.message() == null ? "" : data.message();
    }

    public boolean matches(GuiSyncPayload payload) {
        return data.screen() == payload.screen() && data.pos().equals(payload.pos())
                && data.slot() == payload.slot() && data.sub() == payload.sub();
    }

    public void applySync(GuiSyncPayload payload) {
        this.data = payload;
        this.message = payload.message() == null ? "" : payload.message();
        parseData();
        if (this.minecraft != null) rebuildWidgets();
    }

    private static String titleFor(int type) {
        return switch (type) {
            case GuiSyncPayload.TYPE_RIR -> "RIR - ISP Registry";
            case GuiSyncPayload.TYPE_ROUTER -> "CPE Router - Settings & WiFi";
            case GuiSyncPayload.TYPE_CORE -> "ISP Core Router (2U) - BGP";
            case GuiSyncPayload.TYPE_EDGE -> "ISP Edge Router / BNG (2U)";
            case GuiSyncPayload.TYPE_OLT -> "ISP OLT (2U)";
            case GuiSyncPayload.TYPE_SWITCH -> "Ethernet Switch (1U)";
            case GuiSyncPayload.TYPE_SERVER -> "Server Control";
            case GuiSyncPayload.TYPE_MANAGED_SWITCH -> "Managed Switch - VLANs";
            default -> "Network Device";
        };
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static String valueAt(List<String> values, int index, String fallback) {
        return index >= 0 && index < values.size() ? values.get(index) : fallback;
    }

    private void parseData() {
        if (data.screen() == GuiSyncPayload.TYPE_ROUTER) {
            List<String> v = data.values();
            routerSubnet = valueAt(v, 0, "192.168.1.1/24");
            int devCount = parseInt(valueAt(v, 1, "0"), 0);
            List<String> devs = new ArrayList<>();
            int idx = 2;
            for (int i = 0; i < devCount && idx < v.size(); i++, idx++) devs.add(v.get(idx));
            int fwdCount = parseInt(valueAt(v, idx, "0"), 0);
            idx++;
            List<String> fwds = new ArrayList<>();
            for (int i = 0; i < fwdCount && idx < v.size(); i++, idx++) fwds.add(v.get(idx));
            routerDevices = devs;
            routerForwards = fwds;
            routerOwner = valueAt(v, idx, "");
            routerHasWifiPassword = "1".equals(valueAt(v, idx + 1, "0"));
            routerWifiSsid = valueAt(v, idx + 2, "");
        } else if (data.screen() == GuiSyncPayload.TYPE_SERVER) {
            List<String> v = data.values();
            serverOn = "1".equals(valueAt(v, 1, "0"));
            serverPublic = "1".equals(valueAt(v, 2, "0"));
            serverOwner = valueAt(v, 3, "");
            serverHasSsh = "1".equals(valueAt(v, 5, "0"));
            serverMounted = "1".equals(valueAt(v, 7, "0"));
        }
    }

    // --- widget helpers -----------------------------------------------------------------------

    private EditBox addBox(String value, int bx, int by, int bw, int maxLen) {
        EditBox box = new EditBox(this.font, bx, by, bw, FIELD_H, Component.empty());
        box.setMaxLength(maxLen);
        box.setValue(value == null ? "" : value);
        addRenderableWidget(box);
        return box;
    }

    /** Box with a label drawn above it (generic forms). */
    private EditBox addLabeledField(String label, String value, int bx, int labelY, int bw) {
        EditBox box = addBox(value, bx, labelY + 9, bw, 256);
        fields.add(new Field(box, label));
        return box;
    }

    private Button addButton(String label, int bx, int by, int bw, int bh, Runnable action) {
        Button button = Button.builder(Component.literal(label), b -> action.run()).bounds(bx, by, bw, bh).build();
        addRenderableWidget(button);
        return button;
    }

    private void addInlineLabel(String text, int lx, int ly) {
        inlineLabels.add(new InlineLabel(text, lx, ly));
    }

    /** Right-aligned button row at buttonsY; returns nothing, widths must fit at 480px GUI width. */
    private void addButtonRow(int[] widths, String[] labels, Runnable[] actions) {
        int gap = 4;
        int total = 0;
        for (int w : widths) total += w;
        total += gap * (widths.length - 1);
        int x = x0 + panelW - MARGIN - total;
        for (int i = 0; i < widths.length; i++) {
            addButton(labels[i], x, buttonsY, widths[i], BTN_H, actions[i]);
            x += widths[i] + gap;
        }
    }

    private void send(int action, List<String> values) {
        PacketDistributor.sendToServer(new GuiActionPayload(data.screen(), action, data.pos(), data.slot(), data.sub(), values));
    }

    // --- init ---------------------------------------------------------------------------------

    @Override
    protected void init() {
        clearWidgets();
        fields.clear();
        inlineLabels.clear();
        subnetField = null;
        wanPortField = null;
        deviceNumField = null;
        lanPortField = null;
        removeWanField = null;
        routerTrustField = null;
        routerPasswordField = null;
        trustField = null;
        passwordField = null;
        lineScroll = 0;
        deviceScroll = 0;
        parseData();

        int maxW;
        int maxH;
        switch (data.screen()) {
            case GuiSyncPayload.TYPE_ROUTER -> {
                maxW = 720;
                maxH = 460;
            }
            case GuiSyncPayload.TYPE_SERVER -> {
                maxW = 580;
                maxH = 430;
            }
            case GuiSyncPayload.TYPE_CORE -> {
                maxW = 620;
                maxH = 420;
            }
            case GuiSyncPayload.TYPE_EDGE -> {
                maxW = 520;
                maxH = 380;
            }
            default -> {
                maxW = 520;
                maxH = 380;
            }
        }
        panelW = Math.min(this.width - 8, maxW);
        panelH = Math.min(this.height - 8, maxH);
        x0 = (this.width - panelW) / 2;
        y0 = (this.height - panelH) / 2;
        int bottom = y0 + panelH - 4;
        messageY = bottom - 9;
        buttonsY = messageY - 3 - BTN_H;
        linesAreaTop = y0 + 22;

        switch (data.screen()) {
            case GuiSyncPayload.TYPE_RIR -> initRir();
            case GuiSyncPayload.TYPE_ROUTER -> initRouter();
            case GuiSyncPayload.TYPE_CORE -> initCore();
            case GuiSyncPayload.TYPE_EDGE -> initEdge();
            case GuiSyncPayload.TYPE_OLT -> initOlt();
            case GuiSyncPayload.TYPE_MANAGED_SWITCH -> initManagedSwitch();
            case GuiSyncPayload.TYPE_SWITCH -> initStatusOnly();
            case GuiSyncPayload.TYPE_SERVER -> initServer();
            default -> initStatusOnly();
        }
    }

    private void initRir() {
        List<String> v = data.values();
        String[] labels = {"Provider name", "ASN (1..65535)", "IPv4 prefix (CIDR)", "ASN to remove (free)"};
        fieldsTop = buttonsY - 3 - 4 * 26;
        for (int i = 0; i < 4; i++) {
            EditBox box = addLabeledField(labels[i], valueAt(v, i, ""), x0 + MARGIN, fieldsTop + i * 26, panelW - 2 * MARGIN);
            box.setMaxLength(64);
        }
        linesAreaBottom = fieldsTop - 4;
        addButtonRow(new int[]{82, 74, 52, 44},
                new String[]{"Add provider", "Delete ASN", "Refresh", "Close"},
                new Runnable[]{
                        () -> {
                            List<String> out = new ArrayList<>();
                            for (int i = 0; i < 3 && i < fields.size(); i++) out.add(fields.get(i).box().getValue());
                            send(0, out);
                        },
                        () -> {
                            List<String> out = new ArrayList<>();
                            if (fields.size() >= 4) out.add(fields.get(3).box().getValue());
                            send(1, out);
                        },
                        () -> send(2, List.of()),
                        this::onClose
                });
    }

    private void initCore() {
        List<String> v = data.values();
        fieldsTop = buttonsY - 3 - 26;
        int asnW = Math.min(110, (panelW - 2 * MARGIN) / 3);
        int prefixX = x0 + MARGIN + asnW + 6;
        int prefixW = x0 + panelW - MARGIN - prefixX;
        EditBox asn = addLabeledField("ASN (RIR)", valueAt(v, 0, ""), x0 + MARGIN, fieldsTop, asnW);
        asn.setMaxLength(12);
        EditBox prefix = addLabeledField("IPv4 prefix (CIDR)", valueAt(v, 1, ""), prefixX, fieldsTop, prefixW);
        prefix.setMaxLength(32);
        linesAreaBottom = fieldsTop - 4;
        boolean transit = "1".equals(valueAt(v, 2, "1"));
        addButtonRow(new int[]{44, 86, 54, 44},
                new String[]{"Save", "Transit: " + (transit ? "ON" : "OFF"), "Refresh", "Close"},
                new Runnable[]{
                        () -> {
                            List<String> out = new ArrayList<>();
                            out.add(fields.get(0).box().getValue());
                            out.add(fields.get(1).box().getValue());
                            send(0, out);
                        },
                        () -> send(1, List.of()),
                        () -> send(2, List.of()),
                        this::onClose
                });
    }

    private void initEdge() {
        List<String> v = data.values();
        fieldsTop = buttonsY - 3 - 2 * 26;
        addLabeledField("Subscriber pool (CIDR, inside BGP-routed prefix)",
                valueAt(v, 0, ""), x0 + MARGIN, fieldsTop, panelW - 2 * MARGIN).setMaxLength(64);
        addLabeledField("Shared IPv4 (optional CGNAT)",
                valueAt(v, 1, ""), x0 + MARGIN, fieldsTop + 26, panelW - 2 * MARGIN).setMaxLength(32);
        linesAreaBottom = fieldsTop - 4;
        addButtonRow(new int[]{44, 54, 44}, new String[]{"Save", "Refresh", "Close"}, new Runnable[]{
                () -> {
                    List<String> out = new ArrayList<>();
                    out.add(fields.get(0).box().getValue());
                    out.add(fields.get(1).box().getValue());
                    send(0, out);
                },
                () -> send(2, List.of()),
                this::onClose
        });
    }

    private void initOlt() {
        List<String> v = data.values();
        fieldsTop = buttonsY - 3 - 26;
        int gap = 4;
        int fw = Math.max(40, (panelW - 2 * MARGIN - gap * 3) / 4);
        int labelY = fieldsTop;
        for (int i = 0; i < 4; i++) {
            EditBox box = addLabeledField("Port " + (i + 1), valueAt(v, i, "-1"),
                    x0 + MARGIN + i * (fw + gap), labelY, fw);
            box.setMaxLength(12);
        }
        linesAreaBottom = fieldsTop - 4;
        addButtonRow(new int[]{54, 54, 44}, new String[]{"Save", "Refresh", "Close"}, new Runnable[]{
                () -> {
                    List<String> out = new ArrayList<>();
                    for (int i = 0; i < 4 && i < fields.size(); i++) out.add(fields.get(i).box().getValue());
                    send(0, out);
                },
                () -> send(1, List.of()),
                this::onClose
        });
    }

    private void initManagedSwitch() {
        List<String> v = data.values();
        fieldsTop = buttonsY - 3 - 2 * 26;
        addLabeledField("VLAN name", valueAt(v, 0, ""), x0 + MARGIN, fieldsTop, panelW - 2 * MARGIN).setMaxLength(24);
        addLabeledField("Ports (1-8, e.g. 2,5)", valueAt(v, 1, ""), x0 + MARGIN, fieldsTop + 26, panelW - 2 * MARGIN).setMaxLength(40);
        linesAreaBottom = fieldsTop - 4;
        addButtonRow(new int[]{74, 84, 54, 44},
                new String[]{"Save VLAN", "Remove VLAN", "Refresh", "Close"},
                new Runnable[]{
                        () -> {
                            List<String> out = new ArrayList<>();
                            if (!fields.isEmpty()) out.add(fields.get(0).box().getValue());
                            if (fields.size() > 1) out.add(fields.get(1).box().getValue());
                            send(0, out);
                        },
                        () -> {
                            List<String> out = new ArrayList<>();
                            if (!fields.isEmpty()) out.add(fields.get(0).box().getValue());
                            send(1, out);
                        },
                        () -> {
                            send(2, List.of());
                        },
                        this::onClose
                });
    }

    private void initStatusOnly() {
        linesAreaBottom = buttonsY - 4;
        addButtonRow(new int[]{54, 44}, new String[]{"Refresh", "Close"}, new Runnable[]{
                () -> send(0, List.of()),
                this::onClose
        });
    }

    private void initRouter() {
        // Top: status lines (3 visible, scrollable). Bottom: 5 compact control rows + message.
        int rowWifiY = messageY - 3 - FIELD_H;
        int rowTrustY = rowWifiY - 2 - FIELD_H;
        int row3Y = rowTrustY - 2 - FIELD_H;
        int row2Y = row3Y - 2 - FIELD_H;
        int row1Y = row2Y - 2 - FIELD_H;
        routerControlsTop = row1Y;

        linesAreaTop = y0 + 22;
        linesAreaBottom = linesAreaTop + 27;
        devHeaderY = linesAreaBottom + 2;
        devListTop = devHeaderY + 10;

        fwdRowsVisible = 2;
        fwdListHeight = fwdRowsVisible * fwdRowHeight;
        fwdListTop = routerControlsTop - 4 - fwdListHeight;
        fwdHeaderY = fwdListTop - 10;
        int available = fwdHeaderY - 3 - devListTop;
        devRowsVisible = Math.max(2, available / devRowHeight);
        devListHeight = devRowsVisible * devRowHeight;

        // Per-forward Remove buttons at the right of each visible forwarding row.
        int fwdRows = Math.min(fwdRowsVisible, routerForwards.size());
        for (int i = 0; i < fwdRows; i++) {
            String raw = routerForwards.get(i);
            int wan = parseInt(raw.split("\\|", -1)[0], -1);
            int ry = fwdListTop + i * fwdRowHeight;
            addButton("Remove", x0 + panelW - MARGIN - 52, ry + 1, 50, 11, () -> send(2, List.of(String.valueOf(wan))));
        }

        // Row 1: inline "Subnet", field, Save subnet / Refresh / Close.
        int x = x0 + MARGIN;
        addInlineLabel("Subnet", x, row1Y + 4);
        x += this.font.width("Subnet") + 4;
        int saveW = 72;
        int refreshW = 52;
        int closeW = 44;
        int buttonsStart = x0 + panelW - MARGIN - (saveW + 4 + refreshW + 4 + closeW);
        int subnetW = Math.max(60, Math.min(150, buttonsStart - 4 - x));
        subnetField = addBox(routerSubnet, x, row1Y, subnetW, 32);
        addButton("Save subnet", buttonsStart, row1Y, saveW, BTN_H, () -> send(0, List.of(subnetField.getValue())));
        addButton("Refresh", buttonsStart + saveW + 4, row1Y, refreshW, BTN_H, () -> send(3, List.of()));
        addButton("Close", buttonsStart + saveW + 4 + refreshW + 4, row1Y, closeW, BTN_H, this::onClose);

        // Row 2: WAN port / device # / LAN port + Add forward. Default to the first discovered server.
        String defaultDevice = "1";
        for (String raw : routerDevices) {
            String[] parts = raw.split("\\|", -1);
            if (parts.length > 1 && parts[1].startsWith("Server")) {
                defaultDevice = parts[0];
                break;
            }
        }
        x = x0 + MARGIN;
        addInlineLabel("WAN", x, row2Y + 4);
        x += this.font.width("WAN") + 3;
        wanPortField = addBox("22", x, row2Y, 52, 6);
        x += 52 + 6;
        addInlineLabel("Dev", x, row2Y + 4);
        x += this.font.width("Dev") + 3;
        deviceNumField = addBox(defaultDevice, x, row2Y, 40, 6);
        x += 40 + 6;
        addInlineLabel("LAN", x, row2Y + 4);
        x += this.font.width("LAN") + 3;
        lanPortField = addBox("22", x, row2Y, 52, 6);
        x += 52 + 6;
        addButton("Add forward", x, row2Y, 84, BTN_H, () -> send(1, List.of(
                wanPortField.getValue(), deviceNumField.getValue(), lanPortField.getValue())));

        // Row 3: remove forward by WAN port.
        x = x0 + MARGIN;
        addInlineLabel("Remove WAN", x, row3Y + 4);
        x += this.font.width("Remove WAN") + 4;
        removeWanField = addBox("", x, row3Y, 52, 6);
        x += 52 + 6;
        addButton("Remove forward", x, row3Y, 88, BTN_H, () -> send(2, List.of(removeWanField.getValue())));

        // Row 4: trust list (owner/trusted players may edit router settings).
        int trustBtnW = 52;
        int untrustBtnW = 60;
        int trustButtonsStart = x0 + panelW - MARGIN - (trustBtnW + 4 + untrustBtnW);
        int labelX = x0 + MARGIN;
        routerTrustLabelX = labelX;
        routerTrustLabelY = rowTrustY + 4;
        int trustFieldX = labelX + this.font.width("Player:") + 4;
        int trustFieldW = Math.max(70, trustButtonsStart - 4 - trustFieldX);
        routerTrustField = addBox("", trustFieldX, rowTrustY, trustFieldW, 32);
        addButton("Trust", trustButtonsStart, rowTrustY, trustBtnW, BTN_H, () -> send(4, List.of(routerTrustField.getValue())));
        addButton("Untrust", trustButtonsStart + trustBtnW + 4, rowTrustY, untrustBtnW, BTN_H, () -> send(5, List.of(routerTrustField.getValue())));

        // Row 5: masked WiFi password (WPA2 / Argon2id) + Set / Clear.
        int setWifiBtnW = 94;
        int clearWifiBtnW = 46;
        int wifiButtonsStart = x0 + panelW - MARGIN - (setWifiBtnW + 4 + clearWifiBtnW);
        routerPasswordLabelX = labelX;
        routerPasswordLabelY = rowWifiY + 4;
        int wifiFieldX = labelX + this.font.width("WiFi pass:") + 4;
        int wifiFieldW = Math.max(70, wifiButtonsStart - 4 - wifiFieldX);
        routerPasswordField = addBox("", wifiFieldX, rowWifiY, wifiFieldW, 128);
        routerPasswordField.setFormatter((value, cursor) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        addButton("Set WiFi pass", wifiButtonsStart, rowWifiY, setWifiBtnW, BTN_H, () -> {
            send(6, List.of(routerPasswordField.getValue()));
            routerPasswordField.setValue("");
        });
        addButton("Clear", wifiButtonsStart + setWifiBtnW + 4, rowWifiY, clearWifiBtnW, BTN_H, () -> send(6, List.of("")));
    }

    private void initServer() {
        int bottom = y0 + panelH - 4;
        messageY = bottom - 9;
        int sshY = messageY - 3 - FIELD_H;
        int trustY = sshY - 2 - FIELD_H;
        int btnY = trustY - 4 - FIELD_H;
        serverControlsTop = btnY;

        // Row 1: power / public / refresh / close.
        int x = x0 + MARGIN;
        addButton(serverOn ? "Power OFF" : "Power ON", x, btnY, 74, BTN_H, () -> send(1, List.of()));
        x += 78;
        if (!serverMounted) {
            addButton("Open lid", x, btnY, 64, BTN_H, () -> {
                send(6, List.of());
                this.onClose();
            });
            x += 68;
        }
        addButton("Public access: " + (serverPublic ? "ON" : "OFF"), x, btnY, 120, BTN_H, () -> send(2, List.of()));
        x += 124;
        addButton("Refresh", x, btnY, 54, BTN_H, () -> send(0, List.of()));
        addButton("Close", x0 + panelW - MARGIN - 44, btnY, 44, BTN_H, this::onClose);

        // Row 2: Player field + Trust / Untrust.
        int trustBtnW = 56;
        int untrustBtnW = 62;
        int trustButtonsStart = x0 + panelW - MARGIN - (trustBtnW + 4 + untrustBtnW);
        int labelX = x0 + MARGIN;
        trustLabelX = labelX;
        trustLabelY = trustY + 4;
        int fieldX = labelX + this.font.width("Player:") + 4;
        int fieldW = Math.max(80, trustButtonsStart - 4 - fieldX);
        trustField = addBox("", fieldX, trustY, fieldW, 32);
        addButton("Trust", trustButtonsStart, trustY, trustBtnW, BTN_H, () -> send(3, List.of(trustField.getValue())));
        addButton("Untrust", trustButtonsStart + trustBtnW + 4, trustY, untrustBtnW, BTN_H, () -> send(4, List.of(trustField.getValue())));

        // Row 3: masked password field + Set password / Clear.
        int setBtnW = 84;
        int clearBtnW = 50;
        int sshButtonsStart = x0 + panelW - MARGIN - (setBtnW + 4 + clearBtnW);
        sshLabelX = labelX;
        sshLabelY = sshY + 4;
        int pwX = labelX + this.font.width("Password:") + 4;
        int pwW = Math.max(80, sshButtonsStart - 4 - pwX);
        passwordField = addBox("", pwX, sshY, pwW, 128);
        passwordField.setFormatter((value, cursor) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        addButton("Set password", sshButtonsStart, sshY, setBtnW, BTN_H, () -> {
            send(5, List.of(passwordField.getValue()));
            passwordField.setValue("");
        });
        addButton("Clear", sshButtonsStart + setBtnW + 4, sshY, clearBtnW, BTN_H, () -> send(5, List.of("")));

        linesAreaTop = y0 + 22;
        linesAreaBottom = serverControlsTop - 4;
    }

    // --- rendering ----------------------------------------------------------------------------

    private void drawPanel(GuiGraphics gui, String title) {
        gui.fill(0, 0, this.width, this.height, 0x99000000);
        gui.fill(x0 - 2, y0 - 2, x0 + panelW + 2, y0 + panelH + 2, 0xFF0B171D);
        gui.fill(x0, y0, x0 + panelW, y0 + panelH, 0xFF0D1117);
        gui.fill(x0, y0, x0 + panelW, y0 + 18, 0xFF12303C);
        gui.fill(x0, y0 + 18, x0 + panelW, y0 + 19, 0xFF2C6A7A);
        gui.drawString(this.font, clip(title, panelW - 16), x0 + 8, y0 + 5, 0xFFE6F7FF, false);
    }

    private String clip(String line, int width) {
        if (line == null) return "";
        if (this.font.width(line) <= width) return line;
        if (width <= 12) return "";
        return this.font.plainSubstrByWidth(line, width - 6) + "..";
    }

    private void drawLinesViewport(GuiGraphics gui, int top, int bottom, int color) {
        List<String> lines = data.lines();
        int maxLines = Math.max(1, (bottom - top) / LINE_H);
        int maxScroll = Math.max(0, lines.size() - maxLines);
        lineScroll = Math.max(0, Math.min(maxScroll, lineScroll));
        int clipW = panelW - 2 * MARGIN - (maxScroll > 0 ? 8 : 0);
        for (int i = 0; i < maxLines; i++) {
            int idx = lineScroll + i;
            if (idx >= lines.size()) break;
            gui.drawString(this.font, clip(lines.get(idx), clipW), x0 + MARGIN, top + i * LINE_H, color, false);
        }
        if (maxScroll > 0) {
            int barX = x0 + panelW - 8;
            int barH = Math.max(10, bottom - top);
            gui.fill(barX, top, barX + 3, top + barH, 0xFF1E2A30);
            int thumbH = Math.max(8, barH * maxLines / Math.max(1, lines.size()));
            int thumbY = top + (barH - thumbH) * lineScroll / maxScroll;
            gui.fill(barX, thumbY, barX + 3, thumbY + thumbH, 0xFF3C8A9E);
        }
    }

    private void drawMessage(GuiGraphics gui, int my) {
        if (message == null || message.isEmpty()) return;
        boolean ok = message.startsWith("Saved") || message.startsWith("Registered") || message.startsWith("Removed")
                || message.startsWith("Forward added") || message.startsWith("Internet transit")
                || message.startsWith("SSH root password") || message.startsWith("Trusted")
                || message.startsWith("WiFi") || message.startsWith("Public access")
                || message.startsWith("Server powered");
        gui.drawString(this.font, clip(message, panelW - 2 * MARGIN), x0 + MARGIN, my, ok ? 0xFF7FE7A0 : 0xFFFF7A7A, false);
    }

    private void drawInlineLabels(GuiGraphics gui) {
        for (InlineLabel label : inlineLabels) {
            int maxW = Math.max(10, x0 + panelW - MARGIN - label.x());
            gui.drawString(this.font, clip(label.text(), maxW), label.x(), label.y(), 0xFF8FB8C4, false);
        }
    }

    private void drawFieldLabels(GuiGraphics gui) {
        for (Field field : fields) {
            int maxW = Math.max(field.box().getWidth(), 40);
            gui.drawString(this.font, clip(field.label(), maxW), field.box().getX(), field.box().getY() - 9, 0xFF8FB8C4, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        drawPanel(gui, titleFor(data.screen()));
        switch (data.screen()) {
            case GuiSyncPayload.TYPE_ROUTER -> renderRouter(gui, mouseX, mouseY);
            case GuiSyncPayload.TYPE_SERVER -> renderServer(gui, mouseX, mouseY);
            default -> renderGeneric(gui);
        }
        super.render(gui, mouseX, mouseY, partialTick);
    }

    private void renderGeneric(GuiGraphics gui) {
        drawLinesViewport(gui, linesAreaTop, linesAreaBottom, 0xFFB9E6C4);
        drawFieldLabels(gui);
        drawMessage(gui, messageY);
    }

    private void renderRouter(GuiGraphics gui, int mouseX, int mouseY) {
        drawLinesViewport(gui, linesAreaTop, linesAreaBottom, 0xFFB9E6C4);

        // --- discovered LAN devices ---
        if (routerDevices.size() > devRowsVisible) {
            String scrollInfo = (deviceScroll + 1) + "-" + Math.min(routerDevices.size(), deviceScroll + devRowsVisible)
                    + "/" + routerDevices.size() + " wheel";
            int sx = x0 + panelW - MARGIN - this.font.width(scrollInfo);
            gui.drawString(this.font, scrollInfo, sx, devHeaderY, 0xFF6E8F84, false);
        }
        int headerW = panelW - 2 * MARGIN - (routerDevices.size() > devRowsVisible ? 62 : 0);
        gui.drawString(this.font, clip("LAN devices (" + routerDevices.size() + ") - click to select:", headerW),
                x0 + MARGIN, devHeaderY, 0xFF8FB8C4, false);

        int maxScroll = Math.max(0, routerDevices.size() - devRowsVisible);
        deviceScroll = Math.max(0, Math.min(maxScroll, deviceScroll));
        String selected = deviceNumField != null ? deviceNumField.getValue().trim() : "";
        for (int row = 0; row < devRowsVisible; row++) {
            int idx = deviceScroll + row;
            int ry = devListTop + row * devRowHeight;
            if (idx >= routerDevices.size()) break;
            String raw = routerDevices.get(idx);
            String[] parts = raw.split("\\|", -1);
            String num = parts.length > 0 ? parts[0] : String.valueOf(idx + 1);
            String label = parts.length > 1 ? parts[1] : raw;
            String ip = parts.length > 2 ? parts[2] : "";
            String services = parts.length > 3 ? parts[3] : "";
            boolean selectedRow = num.equals(selected);
            boolean hover = mouseX >= x0 + 4 && mouseX <= x0 + panelW - 4 && mouseY >= ry && mouseY < ry + devRowHeight;
            if (selectedRow) gui.fill(x0 + 4, ry - 1, x0 + panelW - 4, ry + devRowHeight - 1, 0x4436A6C4);
            else if (hover) gui.fill(x0 + 4, ry - 1, x0 + panelW - 4, ry + devRowHeight - 1, 0x222C6A7A);
            String text = "[" + num + "] " + label + " " + ip + " - " + services;
            gui.drawString(this.font, clip(text, panelW - 2 * MARGIN - 4), x0 + MARGIN, ry,
                    selectedRow ? 0xFFE6F7FF : 0xFFB9E6C4, false);
        }
        if (routerDevices.isEmpty()) {
            gui.drawString(this.font, "(no LAN devices reachable from this router)", x0 + MARGIN, devListTop, 0xFF6E8F84, false);
        }

        // --- port forwarding rules ---
        String fwdHeader = "Port forwards (" + routerForwards.size() + "): PUBLIC IP:port -> LAN IP:port [device]";
        if (routerForwards.size() > fwdRowsVisible) fwdHeader = "Port forwards " + routerForwards.size() + " (first " + fwdRowsVisible + " shown, use Remove WAN):";
        gui.drawString(this.font, clip(fwdHeader, panelW - 2 * MARGIN), x0 + MARGIN, fwdHeaderY, 0xFF8FB8C4, false);
        for (int row = 0; row < fwdRowsVisible; row++) {
            int ry = fwdListTop + row * fwdRowHeight;
            if (row < routerForwards.size()) {
                String raw = routerForwards.get(row);
                String[] parts = raw.split("\\|", -1);
                String wan = parts.length > 0 ? parts[0] : "?";
                String label = parts.length > 1 ? parts[1] : "?";
                String lan = parts.length > 2 ? parts[2] : "?";
                String pubIp = parts.length > 3 ? parts[3] : "";
                String lanIp = parts.length > 4 ? parts[4] : "";
                String text;
                if (pubIp.isEmpty()) {
                    text = "WAN " + wan + " -> " + (lanIp.isEmpty() ? "?" : lanIp) + ":" + lan + " [" + label + "] (no public IP)";
                } else {
                    text = pubIp + ":" + wan + " -> " + (lanIp.isEmpty() ? "?" : lanIp) + ":" + lan + " [" + label + "]";
                }
                gui.drawString(this.font, clip(text, panelW - 2 * MARGIN - 58), x0 + MARGIN, ry + 2, 0xFFB9E6C4, false);
            } else if (row == 0) {
                gui.drawString(this.font, clip("(no rules - all WAN ports closed)", panelW - 2 * MARGIN), x0 + MARGIN, ry + 2, 0xFF6E8F84, false);
            }
        }

        drawInlineLabels(gui);
        gui.drawString(this.font, "Player:", routerTrustLabelX, routerTrustLabelY, 0xFF8FB8C4, false);
        gui.drawString(this.font, "WiFi pass:", routerPasswordLabelX, routerPasswordLabelY, 0xFF8FB8C4, false);
        drawMessage(gui, messageY);
    }

    private void renderServer(GuiGraphics gui, int mouseX, int mouseY) {
        drawLinesViewport(gui, linesAreaTop, linesAreaBottom, 0xFFB9E6C4);
        gui.drawString(this.font, "Player:", trustLabelX, trustLabelY, 0xFF8FB8C4, false);
        gui.drawString(this.font, "Password:", sshLabelX, sshLabelY, 0xFF8FB8C4, false);
        drawMessage(gui, messageY);
    }

    // --- mouse --------------------------------------------------------------------------------

    private boolean scrollLines(int delta) {
        int maxLines = Math.max(1, (linesAreaBottom - linesAreaTop) / LINE_H);
        int maxScroll = Math.max(0, data.lines().size() - maxLines);
        if (maxScroll <= 0) return false;
        lineScroll = Math.max(0, Math.min(maxScroll, lineScroll + delta));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (data.screen() == GuiSyncPayload.TYPE_ROUTER && deviceNumField != null
                && mouseX >= x0 + 4 && mouseX <= x0 + panelW - 4
                && mouseY >= devListTop && mouseY < devListTop + devListHeight) {
            int row = (int) ((mouseY - devListTop) / devRowHeight);
            int idx = deviceScroll + row;
            if (row >= 0 && row < devRowsVisible && idx >= 0 && idx < routerDevices.size()) {
                String raw = routerDevices.get(idx);
                String num = raw.split("\\|", 2)[0];
                deviceNumField.setValue(num);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        int dir = -(int) Math.signum(scrollY);
        if (mouseX >= x0 && mouseX <= x0 + panelW && mouseY >= y0 && mouseY <= y0 + panelH) {
            if (data.screen() == GuiSyncPayload.TYPE_ROUTER) {
                if (mouseY >= devListTop && mouseY <= devListTop + devListHeight) {
                    int maxScroll = Math.max(0, routerDevices.size() - devRowsVisible);
                    deviceScroll = Math.max(0, Math.min(maxScroll, deviceScroll + dir));
                    return true;
                }
                if (mouseY >= linesAreaTop && mouseY <= linesAreaBottom && scrollLines(dir)) return true;
                return true;
            }
            if (mouseY >= linesAreaTop && mouseY <= linesAreaBottom && scrollLines(dir)) return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Keep the world sharp: the default 1.21 background applies a blur pass over everything drawn so far.
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
