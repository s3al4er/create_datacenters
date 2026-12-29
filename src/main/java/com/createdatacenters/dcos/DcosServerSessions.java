package com.createdatacenters.dcos;

import com.createdatacenters.client.DcosFs;
import com.createdatacenters.client.DcosProcessManager;
import com.createdatacenters.client.DcosShell;
import com.createdatacenters.content.laptop.LaptopBlock;
import com.createdatacenters.content.pc.PcBlock;
import com.createdatacenters.content.pc.PcBlockEntity;
import com.createdatacenters.content.pc.PcData;
import com.createdatacenters.content.pc.PcNetwork;
import com.createdatacenters.content.network.NetworkData;
import com.createdatacenters.content.network.NetworkEndpoint;
import com.createdatacenters.content.network.NetworkEngine;
import com.createdatacenters.content.network.NetworkGui;
import com.createdatacenters.content.server.ServerData;
import com.createdatacenters.util.HardwareProfile;
import com.createdatacenters.util.PingResult;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Server-authoritative DCOS terminal sessions for laptops.
 *
 * <p>One session exists per laptop block while its lid is open. It owns the terminal screen buffer,
 * login state, SSH session stack, DCOS filesystems and all running processes. Every subscribed
 * player receives the same screen snapshots and any of them can type into the shared terminal.
 * Closing the terminal screen only unsubscribes the player; the session (and its processes) keeps
 * running. Closing the lid or removing the laptop resets the session.</p>
 */
public final class DcosServerSessions {
    private DcosServerSessions() {}

    private static final Map<String, Session> SESSIONS = new HashMap<>();

    private static String key(ServerLevel level, BlockPos pos) {
        return "laptop|" + level.dimension().location() + "|" + pos.asLong();
    }

    public static void open(ServerPlayer player, BlockPos pos) {
        if (!(player.level() instanceof ServerLevel level)) return;
        BlockState state = level.getBlockState(pos);
        boolean laptop = state.getBlock() instanceof LaptopBlock && state.getValue(LaptopBlock.OPEN);
        boolean pc = state.getBlock() instanceof PcBlock && PcNetwork.canUseTerminal(level, pos);
        if (!laptop && !pc) {
            player.connection.send(DcosScreenPayload.closed(pos));
            return;
        }
        Session session = SESSIONS.get(key(level, pos));
        if (session == null) {
            session = new Session(level, pos.immutable(), pc);
            SESSIONS.put(key(level, pos), session);
        }
        session.subscribers.add(player.getUUID());
        session.broadcast(true);
    }

    public static void close(ServerPlayer player, BlockPos pos) {
        if (!(player.level() instanceof ServerLevel level)) return;
        Session session = SESSIONS.get(key(level, pos));
        if (session != null) session.subscribers.remove(player.getUUID());
    }

    public static void input(ServerPlayer player, BlockPos pos, String line) {
        if (!(player.level() instanceof ServerLevel level)) return;
        Session session = SESSIONS.get(key(level, pos));
        if (session == null || !session.subscribers.contains(player.getUUID())) return;
        session.handleLine(line == null ? "" : line);
    }

    public static void action(ServerPlayer player, BlockPos pos, int action, int keyCode, int codePoint,
                              int modifiers, String currentInput) {
        if (!(player.level() instanceof ServerLevel level)) return;
        Session session = SESSIONS.get(key(level, pos));
        if (session == null || !session.subscribers.contains(player.getUUID())) return;
        session.handleAction(action, keyCode, codePoint, modifiers, currentInput == null ? "" : currentInput);
    }

    public static void reset(ServerLevel level, BlockPos pos) {
        if (level == null || level.isClientSide) return;
        Session session = SESSIONS.remove(key(level, pos));
        if (session != null) session.reset();
    }

    public static void onServerPoweredOff(ServerLevel level, BlockPos pos, int slot) {
        if (level == null) return;
        String dim = level.dimension().location().toString();
        for (Session session : new ArrayList<>(SESSIONS.values())) {
            if (!session.level.dimension().location().toString().equals(dim)) continue;
            session.onServerPoweredOff(pos, slot);
        }
    }

    public static void onLogout(ServerPlayer player) {
        for (Session session : SESSIONS.values()) {
            session.subscribers.remove(player.getUUID());
        }
    }

    public static void onServerStopped(MinecraftServer server) {
        for (Session session : SESSIONS.values()) {
            session.disposeAll();
        }
        SESSIONS.clear();
        ScriptResourceManager.clearAll();
        DcosFsStore.flushAndClear(server);
    }

    public static void tick(MinecraftServer server) {
        if (SESSIONS.isEmpty()) return;
        for (Session session : new ArrayList<>(SESSIONS.values())) {
            if (session.level.getServer() == null) continue;
            if (session.level.isLoaded(session.laptopPos)) {
                BlockState state = session.level.getBlockState(session.laptopPos);
                boolean usable;
                if (state.getBlock() instanceof LaptopBlock) {
                    usable = state.getValue(LaptopBlock.OPEN);
                } else if (state.getBlock() instanceof PcBlock) {
                    usable = state.getValue(PcBlock.CLOSED);
                    if (usable) {
                        PcBlockEntity be = PcBlock.getBlockEntity(session.level, session.laptopPos);
                        usable = be != null && be.getData().isOn();
                    }
                } else {
                    usable = false;
                }
                if (!usable) {
                    reset(session.level, session.laptopPos);
                    continue;
                }
            }
            session.broadcast(false);
        }
    }

    // --- session -----------------------------------------------------------------------------

    private static final class Session {
        final ServerLevel level;
        final BlockPos laptopPos;
        final DcosProcessManager processes = new DcosProcessManager();
        final Set<UUID> subscribers = new LinkedHashSet<>();
        final List<Screen> stack = new ArrayList<>();
        final Screen root;
        final Object lock = new Object();
        final boolean pc;
        boolean dirty = true;
        long lastBroadcast = 0;

        Session(ServerLevel level, BlockPos laptopPos, boolean pc) {
            this.level = level;
            this.laptopPos = laptopPos;
            this.pc = pc;
            HardwareProfile hardware;
            com.createdatacenters.client.DcosFs fs;
            if (pc) {
                PcBlockEntity be = PcBlock.getBlockEntity(level, laptopPos);
                PcData data = be == null ? new PcData() : be.getData();
                hardware = HardwareProfile.pc(data);
                fs = DcosFsStore.forPc(level, laptopPos);
            } else {
                hardware = HardwareProfile.laptop();
                fs = DcosFsStore.forLaptop(level, laptopPos);
            }
            this.root = new Screen(this, null, null, -1, hardware, fs, false, pc ? "pc" : "laptop");
            stack.add(root);
            root.initBootLines();
            dirty = true;
        }

        NetworkEndpoint endpoint() {
            return new NetworkEndpoint(pc ? NetworkEndpoint.Kind.PC : NetworkEndpoint.Kind.LAPTOP, laptopPos, 0);
        }

        Screen top() {
            return stack.isEmpty() ? null : stack.get(stack.size() - 1);
        }

        void markDirty() {
            synchronized (lock) {
                dirty = true;
            }
        }

        void broadcast(boolean force) {
            DcosScreenPayload payload;
            List<UUID> targets = new ArrayList<>();
            MinecraftServer server = level.getServer();
            if (server == null) return;
            synchronized (lock) {
                long now = System.currentTimeMillis();
                if (!dirty && !force) return;
                if (!force && now - lastBroadcast < 40) return;
                if (subscribers.isEmpty()) {
                    dirty = false;
                    return;
                }
                Screen top = top();
                if (top == null) return;
                payload = top.toPayload(laptopPos);
                targets.addAll(subscribers);
                dirty = false;
                lastBroadcast = now;
            }
            for (UUID id : targets) {
                ServerPlayer p = server.getPlayerList().getPlayer(id);
                if (p == null) {
                    subscribers.remove(id);
                } else {
                    p.connection.send(payload);
                }
            }
        }

        void handleLine(String raw) {
            Screen top = top();
            if (top == null) return;
            top.handleLine(raw);
            broadcast(true);
        }

        void handleAction(int action, int keyCode, int codePoint, int modifiers, String currentInput) {
            Screen top = top();
            if (top == null) return;
            top.handleAction(action, keyCode, codePoint, modifiers, currentInput);
            broadcast(true);
        }

        void pushSsh(ServerPlayer player, NetworkGui.SshAuthOutcome outcome, String user, String host, int port) {
            ServerData data = outcome.data();
            if (data == null) return;
            DcosFs fs = DcosFsStore.forServer(level, data);
            String label = user + "@" + host + (port != 22 ? ":" + port : "");
            Screen child = new Screen(this, root, outcome.serverPos(), outcome.serverSlot(),
                    outcome.hardware() == null ? HardwareProfile.server(data) : outcome.hardware(),
                    fs, true, label);
            child.initServerBoot(outcome.message());
            stack.add(child);
            child.sshProc = processes.registerPassive("/usr/bin/ssh " + label, child);
            markDirty();
            broadcast(true);
        }

        void popScreen(Screen screen) {
            if (screen == root) return;
            processes.killByOwner(screen);
            if (screen.sshProc != null) {
                processes.retire(screen.sshProc);
                screen.sshProc = null;
            }
            stack.remove(screen);
            screen.dispose();
            markDirty();
            broadcast(true);
        }

        void onServerPoweredOff(BlockPos serverPos, int slot) {
            ScriptResourceManager.dropServer(level, serverPos, slot);
            boolean changed = false;
            for (Screen s : new ArrayList<>(stack)) {
                if (s == root) continue;
                if (s.serverScreen && s.serverPos != null && s.serverPos.equals(serverPos) && s.serverSlot == slot) {
                    if (s.parent != null) {
                        s.parent.appendText("Connection to " + s.sshLabel + " closed (server powered off).\n");
                    }
                    processes.killByOwner(s);
                    if (s.sshProc != null) {
                        processes.retire(s.sshProc);
                        s.sshProc = null;
                    }
                    stack.remove(s);
                    s.dispose();
                    changed = true;
                }
            }
            if (changed) {
                markDirty();
                broadcast(true);
            }
        }

        void reset() {
            ScriptResourceManager.dropLaptop(level, laptopPos);
            DcosScreenPayload closed = DcosScreenPayload.closed(laptopPos);
            MinecraftServer server = level.getServer();
            if (server != null) {
                for (UUID id : new ArrayList<>(subscribers)) {
                    ServerPlayer p = server.getPlayerList().getPlayer(id);
                    if (p != null) p.connection.send(closed);
                }
            }
            subscribers.clear();
            disposeAll();
            stack.clear();
        }

        void disposeAll() {
            for (Screen s : new ArrayList<>(stack)) {
                s.dispose();
            }
            processes.killAll();
        }
    }

    // --- screen ------------------------------------------------------------------------------

    private static final class Screen {
        final Session session;
        final Screen parent;
        final BlockPos serverPos;
        final int serverSlot;
        final HardwareProfile hardware;
        final DcosFs fs;
        final boolean serverScreen;
        final String sshLabel;
        final DcosShell shell;
        final List<String> lines = new ArrayList<>();
        final List<String> history = new ArrayList<>();
        boolean loggedIn = false;
        boolean awaitingSshPassword = false;
        String pendingSshUser = "root";
        String pendingSshHost = "";
        int pendingSshPort = 22;
        CompletableFuture<String> pendingInput;
        String pendingInputPrompt = "";
        EditorState editor;
        DcosProcessManager.Proc sshProc;
        final ScriptResourceManager.Target resourceTarget;
        volatile boolean disposed = false;

        Screen(Session session, Screen parent, BlockPos serverPos, int serverSlot, HardwareProfile hardware,
               DcosFs fs, boolean serverScreen, String sshLabel) {
            this.session = session;
            this.parent = parent;
            this.serverPos = serverPos;
            this.serverSlot = serverSlot;
            this.hardware = hardware == null ? HardwareProfile.laptop() : hardware;
            this.fs = fs;
            this.serverScreen = serverScreen;
            this.sshLabel = sshLabel;
            this.resourceTarget = (serverScreen && serverPos != null)
                    ? new ScriptResourceManager.Target(session.level, serverPos, serverSlot, false)
                    : new ScriptResourceManager.Target(session.level, session.laptopPos, -1, true);
            this.shell = new DcosShell(new DcosShell.Host() {
                @Override public void print(String text) { appendText(text); }
                @Override public void clearScreen() {
                    synchronized (session.lock) {
                        synchronized (lines) { lines.clear(); }
                        session.dirty = true;
                    }
                }
                @Override public void openEditor(String absPath) { openEditorState(absPath); }
                @Override public void logout() { handleLogout(); }
                @Override public List<String> history() { return history; }
                @Override public boolean hasInternet() { return screenHasInternet(); }
                @Override public DcosShell.NetConfig netConfig() { return screenNetConfig(); }
                @Override public PingResult pingHost(String target, int count) { return screenPing(target, count); }
                @Override public boolean hasRealInternet() { return screenHasRealInternet(); }
                @Override public void requestSsh(String user, String host, int port) { beginSsh(user, host, port); }
                @Override public String wifiScan() { return screenWifiScan(); }
                @Override public String wifiConnect(String ssid, String password) { return screenWifiConnect(ssid, password); }
                @Override public String wifiDisconnect() { return screenWifiDisconnect(); }
                @Override public String wifiStatus() { return screenWifiStatus(); }
                @Override public HardwareProfile hardware() { return Screen.this.hardware; }
                @Override public void runLater(Runnable task) {
                    MinecraftServer srv = session.level.getServer();
                    Runnable wrapped = () -> {
                        try {
                            task.run();
                        } finally {
                            session.markDirty();
                        }
                    };
                    if (srv != null) srv.execute(wrapped); else wrapped.run();
                }
                @Override public CompletableFuture<String> readLine(String prompt) { return beginReadLine(prompt); }
                @Override public DcosProcessManager processManager() { return session.processes; }
                @Override public Object processOwner() { return Screen.this; }
                @Override public DcosFs filesystem() { return fs; }
                @Override public Object resourceTarget() { return Screen.this.resourceTarget; }
                @Override public void refresh() { session.markDirty(); }
                @Override public int simulatedWanLimitMbps() {
                    try {
                        NetworkData net = NetworkData.get(session.level);
                        NetworkEndpoint ep = serverScreen && serverPos != null
                                ? new NetworkEndpoint(NetworkEndpoint.Kind.SERVER, serverPos, serverSlot)
                                : session.endpoint();
                        int best = -1;
                        for (BlockPos routerPos : NetworkEngine.routersForEndpoint(session.level, net, ep)) {
                            BlockPos ontPos = NetworkEngine.routerOnt(net, routerPos);
                            if (ontPos == null) continue;
                            int limit = NetworkEngine.ontSpeedLimitMbps(session.level, net, ontPos);
                            if (limit == 0) return 0;
                            if (limit > 0 && (best < 0 || limit < best)) best = limit;
                        }
                        return best;
                    } catch (Throwable t) {
                        return -1;
                    }
                }
            });
            if (serverScreen) shell.setHostname(this.hardware.hostname());
        }

        void initBootLines() {
            synchronized (lines) {
                lines.add("DCOS 1.0 (Minimal Linux)  tty1");
                lines.add("");
            }
            loggedIn = false;
        }

        void initServerBoot(String connectedMsg) {
            synchronized (lines) {
                lines.add("DCOS 1.0 (Minimal Linux)  tty1");
                lines.add("");
                lines.add("Connected to " + (serverSlot >= 0 ? "server slot " + (serverSlot + 1) : "server")
                        + " at " + (serverPos == null ? "?" : serverPos.toShortString()) + ".");
                lines.add("Welcome to DCOS 1.0 (Minimal Linux) with BusyBox.");
                lines.add("Type 'help' to list commands, 'nano <file>' to edit.");
                lines.add("");
            }
            loggedIn = true;
            shell.resetForLogin();
        }

        void dispose() {
            disposed = true;
            CompletableFuture<String> f = pendingInput;
            pendingInput = null;
            if (f != null) f.complete(null);
            editor = null;
            shell.dispose();
        }

        void appendText(String text) {
            if (disposed || text == null) return;
            synchronized (session.lock) {
                synchronized (lines) {
                    String t = text;
                    if (t.endsWith("\n")) t = t.substring(0, t.length() - 1);
                    for (String p : t.split("\n", -1)) {
                        if (p.endsWith("\r")) p = p.substring(0, p.length() - 1);
                        p = p.replace("\t", "    ");
                        if (p.length() > 1000) p = p.substring(0, 1000);
                        lines.add(p);
                    }
                    while (lines.size() > 800) lines.remove(0);
                }
                session.dirty = true;
            }
        }

        String prompt() {
            if (editor != null) return "";
            if (pendingInput != null) return pendingInputPrompt;
            if (awaitingSshPassword) return pendingSshUser + "@" + pendingSshHost + "'s password: ";
            if (!loggedIn) return "dcos login: ";
            return shell.prompt();
        }

        String title() {
            if (!loggedIn) return "login";
            return serverScreen ? "root@server" : "root@dcos";
        }

        DcosScreenPayload toPayload(BlockPos laptopPos) {
            if (disposed) return DcosScreenPayload.closed(laptopPos);
            List<String> linesCopy;
            synchronized (lines) { linesCopy = new ArrayList<>(lines); }
            String promptText = prompt();
            boolean mask = awaitingSshPassword;
            EditorState ed = editor;
            if (ed != null) {
                List<String> editLines = new ArrayList<>();
                for (StringBuilder sb : ed.lines) editLines.add(sb.toString());
                return new DcosScreenPayload(laptopPos, false, title(), promptText, mask, linesCopy,
                        true, ed.path, editLines, ed.cursorLine, ed.cursorCol, ed.status, ed.dirty);
            }
            return new DcosScreenPayload(laptopPos, false, title(), promptText, mask, linesCopy,
                    false, "", List.of(), 0, 0, "", false);
        }

        void handleLine(String raw) {
            if (disposed) return;
            if (editor != null) return;
            if (pendingInput != null) {
                CompletableFuture<String> f = pendingInput;
                String p = pendingInputPrompt;
                pendingInput = null;
                pendingInputPrompt = "";
                appendText(p + raw + "\n");
                session.markDirty();
                String value = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
                f.complete(value);
                return;
            }
            if (awaitingSshPassword) {
                String shown = pendingSshUser + "@" + pendingSshHost + "'s password: ";
                appendText(shown + "*".repeat(raw.length()) + "\n");
                awaitingSshPassword = false;
                String user = pendingSshUser;
                String host = pendingSshHost;
                int port = pendingSshPort;
                session.markDirty();
                handleSshPassword(user, host, port, raw);
                return;
            }
            if (loggedIn && shell.inChat()) {
                String chatPrompt = shell.prompt();
                appendText(chatPrompt + raw + "\n");
                session.markDirty();
                shell.feedChat(raw);
                return;
            }
            String promptBefore = prompt();
            appendText(promptBefore + raw + "\n");
            if (!loggedIn) {
                String name = raw.trim();
                if (name.equals("root")) {
                    login();
                } else if (!name.isEmpty()) {
                    appendText("Login incorrect\n");
                }
                session.markDirty();
                return;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty() && !shell.inRepl()) {
                session.markDirty();
                return;
            }
            if (!trimmed.isEmpty() && (history.isEmpty() || !history.get(history.size() - 1).equals(trimmed))) {
                history.add(trimmed);
            }
            shell.execute(shell.inRepl() ? raw : trimmed);
            session.markDirty();
        }

        void login() {
            loggedIn = true;
            shell.resetForLogin();
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss zzz yyyy", Locale.ENGLISH);
            appendText("\n");
            appendText("Last login: " + fmt.format(Instant.now().atZone(ZoneId.systemDefault())) + " on tty1\n");
            appendText("Welcome to DCOS 1.0 (Minimal Linux) with BusyBox.\n");
            appendText("Type 'help' to list commands, 'nano <file>' to edit.\n");
            appendText("\n");
        }

        void beginSsh(String user, String host, int port) {
            if (serverScreen) {
                appendText("ssh: nested sessions from a server terminal are not supported\n");
                session.markDirty();
                return;
            }
            pendingSshUser = user == null || user.isEmpty() ? "root" : user;
            pendingSshHost = host == null ? "" : host;
            pendingSshPort = port;
            awaitingSshPassword = true;
        }

        void handleSshPassword(String user, String host, int port, String password) {
            NetworkGui.SshAuthOutcome outcome = NetworkGui.authenticateSsh(session.level, session.laptopPos,
                    host, port, user, password);
            if (outcome.success()) {
                appendText("Connected: " + outcome.message() + "\n");
                session.pushSsh(null, outcome, user, host, port);
            } else {
                appendText((outcome.message() == null || outcome.message().isEmpty()
                        ? "Permission denied." : outcome.message()) + "\n");
                session.markDirty();
            }
        }

        CompletableFuture<String> beginReadLine(String promptText) {
            CompletableFuture<String> f = new CompletableFuture<>();
            synchronized (this) {
                if (disposed) {
                    f.complete(null);
                    return f;
                }
                pendingInput = f;
                pendingInputPrompt = promptText == null ? "" : promptText;
            }
            session.markDirty();
            return f;
        }

        void handleLogout() {
            if (disposed) return;
            if (serverScreen) {
                String label = sshLabel == null || sshLabel.isEmpty() ? "server" : sshLabel;
                if (parent != null) {
                    parent.appendText("logout\n");
                    parent.appendText("Connection to " + label + " closed.\n");
                }
                session.popScreen(this);
                return;
            }
            appendText("logout\n");
            loggedIn = false;
            shell.resetForLogin();
            session.markDirty();
        }

        void handleAction(int action, int keyCode, int codePoint, int modifiers, String currentInput) {
            if (disposed) return;
            switch (action) {
                case DcosActionPayload.ACTION_CTRL_C -> {
                    if (editor != null) return;
                    if (pendingInput != null) {
                        CompletableFuture<String> f = pendingInput;
                        String p = pendingInputPrompt;
                        pendingInput = null;
                        pendingInputPrompt = "";
                        appendText(p + currentInput + "^C\n");
                        session.markDirty();
                        f.cancel(false);
                    } else if (awaitingSshPassword) {
                        appendText(prompt() + "^C\n");
                        awaitingSshPassword = false;
                        session.markDirty();
                    } else if (shell.inRepl() || shell.isBusy()) {
                        appendText(prompt() + currentInput + "^C\n");
                        shell.interruptForeground();
                        session.markDirty();
                    } else {
                        appendText(prompt() + currentInput + "^C\n");
                        session.markDirty();
                    }
                }
                case DcosActionPayload.ACTION_CLEAR_LINES -> {
                    synchronized (lines) { lines.clear(); }
                    session.markDirty();
                }
                case DcosActionPayload.ACTION_EDITOR_KEY -> {
                    if (editor != null) {
                        editor.handleKey(keyCode, modifiers);
                        session.markDirty();
                    }
                }
                case DcosActionPayload.ACTION_EDITOR_CHAR -> {
                    if (editor != null) {
                        editor.handleChar(codePoint);
                        session.markDirty();
                    }
                }
                default -> {
                }
            }
        }

        void openEditorState(String absPath) {
            String content = fs.read(absPath);
            if (content == null) content = "";
            editor = new EditorState(this, absPath, content);
            session.markDirty();
        }

        DcosShell.NetConfig screenNetConfig() {
            try {
                NetworkData net = NetworkData.get(session.level);
                NetworkEndpoint ep = serverScreen && serverPos != null
                        ? new NetworkEndpoint(NetworkEndpoint.Kind.SERVER, serverPos, serverSlot)
                        : session.endpoint();
                NetworkEngine.IpConfig cfg = NetworkEngine.ipConfigForEndpoint(session.level, net, ep);
                if (cfg == null) return null;
                boolean wifi = !serverScreen && NetworkEngine.isOnWifi(session.level, net, ep);
                return new DcosShell.NetConfig(cfg.ipv4(), cfg.prefix(), cfg.cidr(),
                        cfg.gateway(), cfg.network(), cfg.broadcast(), cfg.netmask(), wifi);
            } catch (Throwable t) {
                return null;
            }
        }

        String screenWifiScan() {
            if (serverScreen) return "wifi: server has no wireless adapter (use LAN/SSH)";
            try {
                NetworkData net = NetworkData.get(session.level);
                List<NetworkEngine.WifiNetwork> networks = NetworkEngine.wifiNetworksNear(session.level, session.laptopPos);
                if (networks.isEmpty()) return "wifi: no networks found within 64 blocks";
                BlockPos connectedRouter = NetworkEngine.wifiRouterFor(session.level, net, session.laptopPos);
                StringBuilder sb = new StringBuilder("SSID                        SECURITY        SIGNAL  DISTANCE\n");
                for (NetworkEngine.WifiNetwork n : networks) {
                    int signal = (int) Math.max(5, Math.round(100.0 * (1.0 - n.distance() / NetworkData.WIFI_RADIUS)));
                    String connected = n.routerPos().equals(connectedRouter) ? "  *connected" : "";
                    sb.append(String.format(Locale.ROOT, "%-27s %-15s %3d%%    %.1f m%s%n",
                            n.ssid(), n.secured() ? "WPA2/Argon2id" : "open", signal, n.distance(), connected));
                }
                return sb.toString().stripTrailing();
            } catch (Throwable t) {
                return "wifi: scan failed";
            }
        }

        String screenWifiConnect(String ssid, String password) {
            if (serverScreen) return "wifi: server has no wireless adapter (use LAN/SSH)";
            try {
                NetworkData net = NetworkData.get(session.level);
                return NetworkEngine.wifiConnect(session.level, net, session.laptopPos, ssid, password);
            } catch (Throwable t) {
                return "wifi: connection failed";
            }
        }

        String screenWifiDisconnect() {
            if (serverScreen) return "wifi: server has no wireless adapter (use LAN/SSH)";
            try {
                NetworkData net = NetworkData.get(session.level);
                return NetworkEngine.wifiDisconnect(net, session.level, session.laptopPos);
            } catch (Throwable t) {
                return "wifi: disconnect failed";
            }
        }

        String screenWifiStatus() {
            if (serverScreen) return "wifi: server has no wireless adapter (use LAN/SSH)";
            try {
                NetworkData net = NetworkData.get(session.level);
                return NetworkEngine.wifiStatus(session.level, net, session.laptopPos);
            } catch (Throwable t) {
                return "wlan0: disconnected";
            }
        }

        PingResult screenPing(String target, int count) {
            try {
                NetworkData net = NetworkData.get(session.level);
                NetworkEndpoint ep = serverScreen && serverPos != null
                        ? new NetworkEndpoint(NetworkEndpoint.Kind.SERVER, serverPos, serverSlot)
                        : session.endpoint();
                return NetworkEngine.pingInternal(session.level, net, ep, target, count);
            } catch (Throwable t) {
                return null;
            }
        }

        boolean screenHasInternet() {
            try {
                NetworkData net = NetworkData.get(session.level);
                if (serverScreen && serverPos != null) {
                    if (serverSlot >= 0) return NetworkEngine.isMountedServerOnline(session.level, net, serverPos, serverSlot);
                    return NetworkEngine.isStandaloneServerOnline(session.level, net, serverPos);
                }
                return NetworkEngine.computerHasInternet(session.level, net, session.endpoint());
            } catch (Throwable t) {
                return false;
            }
        }

        boolean screenHasRealInternet() {
            try {
                NetworkData net = NetworkData.get(session.level);
                if (serverScreen && serverPos != null) {
                    return NetworkEngine.endpointHasRealInternet(session.level, net,
                            new NetworkEndpoint(NetworkEndpoint.Kind.SERVER, serverPos, serverSlot));
                }
                return NetworkEngine.endpointHasRealInternet(session.level, net, session.endpoint());
            } catch (Throwable t) {
                return false;
            }
        }
    }

    // --- editor ------------------------------------------------------------------------------

    private static final class EditorState {
        static final int KEY_ESCAPE = 256;
        static final int KEY_ENTER = 257;
        static final int KEY_TAB = 258;
        static final int KEY_BACKSPACE = 259;
        static final int KEY_DELETE = 261;
        static final int KEY_RIGHT = 262;
        static final int KEY_LEFT = 263;
        static final int KEY_DOWN = 264;
        static final int KEY_UP = 265;
        static final int KEY_PAGE_UP = 266;
        static final int KEY_PAGE_DOWN = 267;
        static final int KEY_HOME = 268;
        static final int KEY_END = 269;
        static final int KEY_KP_ENTER = 335;
        static final int KEY_S = 83;
        static final int KEY_X = 88;
        static final int KEY_O = 79;
        static final int KEY_K = 75;
        static final int MOD_CONTROL = 2;

        final Screen owner;
        final String path;
        final List<StringBuilder> lines = new ArrayList<>();
        int cursorLine = 0;
        int cursorCol = 0;
        int scroll = 0;
        boolean dirty = false;
        String status = "";
        final DcosFs fs;

        EditorState(Screen owner, String path, String content) {
            this.owner = owner;
            this.path = path;
            this.fs = owner.fs;
            String[] parts = content.split("\n", -1);
            if (parts.length == 1 && parts[0].isEmpty()) {
                lines.add(new StringBuilder());
            } else {
                for (String p : parts) lines.add(new StringBuilder(p.endsWith("\r") ? p.substring(0, p.length() - 1) : p));
            }
        }

        void handleKey(int keyCode, int modifiers) {
            boolean ctrl = (modifiers & MOD_CONTROL) != 0;
            if (keyCode == KEY_ESCAPE || (ctrl && keyCode == KEY_X)) {
                exitEditor();
                return;
            }
            if (ctrl && (keyCode == KEY_S || keyCode == KEY_O)) {
                saveEditor();
                return;
            }
            if (keyCode == KEY_ENTER || keyCode == KEY_KP_ENTER) {
                StringBuilder line = lines.get(cursorLine);
                int col = Math.min(cursorCol, line.length());
                String tail = line.substring(col);
                line.setLength(col);
                lines.add(cursorLine + 1, new StringBuilder(tail));
                cursorLine++;
                cursorCol = 0;
                markDirty();
                return;
            }
            if (keyCode == KEY_BACKSPACE) {
                if (cursorCol > 0) {
                    lines.get(cursorLine).deleteCharAt(cursorCol - 1);
                    cursorCol--;
                    markDirty();
                } else if (cursorLine > 0) {
                    StringBuilder prev = lines.get(cursorLine - 1);
                    int prevLen = prev.length();
                    prev.append(lines.get(cursorLine));
                    lines.remove(cursorLine);
                    cursorLine--;
                    cursorCol = prevLen;
                    markDirty();
                }
                return;
            }
            if (keyCode == KEY_DELETE) {
                StringBuilder line = lines.get(cursorLine);
                if (cursorCol < line.length()) {
                    line.deleteCharAt(cursorCol);
                    markDirty();
                } else if (cursorLine < lines.size() - 1) {
                    line.append(lines.get(cursorLine + 1));
                    lines.remove(cursorLine + 1);
                    markDirty();
                }
                return;
            }
            if (keyCode == KEY_LEFT) {
                if (cursorCol > 0) cursorCol--;
                else if (cursorLine > 0) {
                    cursorLine--;
                    cursorCol = lines.get(cursorLine).length();
                }
                return;
            }
            if (keyCode == KEY_RIGHT) {
                if (cursorCol < lines.get(cursorLine).length()) cursorCol++;
                else if (cursorLine < lines.size() - 1) {
                    cursorLine++;
                    cursorCol = 0;
                }
                return;
            }
            if (keyCode == KEY_UP) {
                if (cursorLine > 0) {
                    cursorLine--;
                    cursorCol = Math.min(cursorCol, lines.get(cursorLine).length());
                }
                return;
            }
            if (keyCode == KEY_DOWN) {
                if (cursorLine < lines.size() - 1) {
                    cursorLine++;
                    cursorCol = Math.min(cursorCol, lines.get(cursorLine).length());
                }
                return;
            }
            if (keyCode == KEY_HOME) {
                cursorCol = 0;
                return;
            }
            if (keyCode == KEY_END) {
                cursorCol = lines.get(cursorLine).length();
                return;
            }
            if (keyCode == KEY_TAB) {
                for (int i = 0; i < 4; i++) insertChar(' ');
                return;
            }
            if (keyCode == KEY_PAGE_UP) {
                scroll = Math.max(0, scroll - 10);
                return;
            }
            if (keyCode == KEY_PAGE_DOWN) {
                scroll += 10;
                return;
            }
            if (ctrl && keyCode == KEY_K) {
                lines.remove(cursorLine);
                if (lines.isEmpty()) lines.add(new StringBuilder());
                cursorLine = Math.min(cursorLine, lines.size() - 1);
                cursorCol = 0;
                markDirty();
            }
        }

        void handleChar(int codePoint) {
            if (codePoint >= 32 && codePoint != 127) insertChar((char) codePoint);
        }

        void insertChar(char c) {
            lines.get(cursorLine).insert(Math.min(cursorCol, lines.get(cursorLine).length()), c);
            cursorCol++;
            markDirty();
        }

        void markDirty() {
            dirty = true;
            status = "";
            if (owner != null) owner.session.markDirty();
        }

        void saveEditor() {
            saveNow();
        }

        private boolean saveNow() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines.get(i));
            }
            boolean ok = fs.write(path, sb.toString());
            status = ok ? "Saved " + path : "Error: can't write " + path;
            dirty = !ok;
            return ok;
        }

        void exitEditor() {
            boolean saved = false;
            if (dirty) saved = saveNow();
            String st = status;
            if (saved) owner.appendText("[ " + st + " ]\n");
            owner.editor = null;
            owner.session.markDirty();
        }
    }
}
