package com.createdatacenters.client;

import com.createdatacenters.client.lua.DcosLua;
import com.createdatacenters.dcos.DcosConfig;
import com.createdatacenters.dcos.ScriptResourceManager;
import com.createdatacenters.client.python.DcosPython;
import com.createdatacenters.client.python.PyEnv;
import com.createdatacenters.util.HardwareProfile;
import com.createdatacenters.util.Ipv4Util;
import com.createdatacenters.util.PingResult;

import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Command interpreter for the DCOS laptop terminal. Implements a BusyBox-style userland on top of
 * {@link DcosFs}: file management, text tools, small editors and system/network information commands,
 * including simple pipelines (|) and redirections (&gt;, &gt;&gt;, &lt;).
 */
public final class DcosShell {
    /** IPv4 configuration assigned to this device by its CPE router LAN. */
    public record NetConfig(String ipv4, int prefix, String cidr, String gateway, String network,
                            String broadcast, String netmask, boolean wifi) {
        public String iface() {
            return wifi ? "wlan0" : "eth0";
        }
    }

    public interface Host {
        void print(String text);

        void clearScreen();

        void openEditor(String absPath);

        void logout();

        List<String> history();

        boolean hasInternet();

        /** DHCP address + prefix/gateway from the connected router, or null when no LAN link. */
        default NetConfig netConfig() {
            return null;
        }

        /**
         * Simulated DCOS-network ping (LAN / router gateway / ISP public IPs). Returns the reply
         * plan when the target belongs to the simulated network, or null for real Internet targets.
         */
        default PingResult pingHost(String target, int count) {
            return null;
        }

        /** True when a Core Router with Internet transit is reachable (curl / DNS to the real network works). */
        default boolean hasRealInternet() {
            return hasInternet();
        }

        /** Called by the {@code ssh} applet; the terminal prompts for a password and sends the auth request. */
        default void requestSsh(String user, String host, int port) {
            print("ssh: not supported on this host");
        }

        /** WiFi scan output for the {@code wifi scan} applet. */
        default String wifiScan() {
            return "wifi: not supported on this host";
        }

        /** Connects to a WiFi network by SSID (empty = nearest) using the given password. */
        default String wifiConnect(String ssid, String password) {
            return "wifi: not supported on this host";
        }

        default String wifiDisconnect() {
            return "wifi: not supported on this host";
        }

        default String wifiStatus() {
            return "wifi: not supported on this host";
        }

        /** Hardware this DCOS instance runs on (laptop or a specific assembled server). */
        default HardwareProfile hardware() {
            return HardwareProfile.laptop();
        }

        void runLater(Runnable task);

        /** Terminal input request (used by Python input() / Lua io.read). May return null on EOF. */
        default CompletableFuture<String> readLine(String prompt) {
            return CompletableFuture.completedFuture(null);
        }

        /** Process table shared by all shells of the owning laptop session. */
        default DcosProcessManager processManager() {
            return null;
        }

        /** Opaque token used to kill the processes owned by this terminal (e.g. an SSH session). */
        default Object processOwner() {
            return null;
        }

        /** Filesystem backing this shell (per-device on the server). */
        default DcosFs filesystem() {
            return DcosFs.get();
        }

        /** Effective OLT port speed limit for this device's WAN path: -1 unlimited, 0 offline, or Mbps. */
        default int simulatedWanLimitMbps() {
            return -1;
        }

        /** Device resource target for hidden script consumption accounting. */
        default Object resourceTarget() {
            return null;
        }

        /** Called when the shell prompt visibility changes (busy/finished); marks the screen dirty. */
        default void refresh() {
        }
    }

    public static final List<String> APPLETS = List.of(
            "ash", "base64", "basename", "busybox", "cat", "chgrp", "chmod", "chown", "clear", "cmp", "cp",
            "cut", "date", "dcllm", "dd", "df", "diff", "dirname", "dmesg", "du", "echo", "egrep", "env", "expr",
            "false", "find", "free", "grep", "groups", "halt", "head", "hexdump", "hostname", "id",
            "ifconfig", "ip", "iwconfig", "kill", "killall", "less", "ln", "ls", "lsmod", "lspci", "lsusb",
            "lua", "md5sum", "mkdir", "mktemp", "more", "mount", "mv", "nano", "netstat", "nslookup", "nvidia-smi", "od",
            "passwd", "ping", "poweroff", "printenv", "printf", "ps", "pwd", "python", "python3",
            "readlink", "realpath", "reboot", "reset", "rm", "rmdir", "route", "sed", "seq", "sh",
            "sha256sum", "sleep", "sort", "ssh", "stat", "su", "sync", "tail", "tee", "test", "top",
            "touch", "tr", "tree", "true", "tty", "type", "umount", "uname", "uniq", "unset", "uptime",
            "vi", "vim", "w", "wc", "wget", "which", "who", "whoami", "wifi", "xxd", "yes");

    private static final String DISTRO = "DCOS";
    private static final String VERSION = "1.0";
    private static final String KERNEL = "6.1.0-dcos";
    private static final DateTimeFormatter LS_DATE = DateTimeFormatter.ofPattern("MMM dd HH:mm", Locale.ENGLISH);

    private final Host host;
    private final DcosFs fs;
    private final Map<String, String> env = new HashMap<>();
    private final long bootMillis = System.currentTimeMillis();
    private String cwd = "/root";
    private String prevCwd = "/root";

    private final DcosProcessManager procs;
    private final Object owner;
    private final int shellPid;
    private volatile boolean disposed = false;
    private volatile ChatSession activeChat;
    private volatile Thread chatWorker;
    private volatile boolean asyncActive = false;
    private volatile long asyncToken = 0;

    private static final class ChatSession {
        final String repo;
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        volatile boolean waitingInput = false;
        ChatSession(String repo) { this.repo = repo; }
        String prompt() { return "you> "; }
    }

    public boolean inChat() { return activeChat != null; }

    public String chatPrompt() { return activeChat != null ? activeChat.prompt() : "you> "; }

    public void feedChat(String line) {
        ChatSession chat = activeChat;
        if (chat != null) {
            chat.waitingInput = false;
            chat.queue.offer(line == null ? "" : line);
        }
    }

    private long beginAsync() {
        asyncToken++;
        asyncActive = true;
        host.refresh();
        return asyncToken;
    }

    private boolean asyncCurrent(long token) {
        return !disposed && asyncActive && asyncToken == token;
    }

    private void finishAsync(long token) {
        if (asyncToken == token) {
            asyncActive = false;
            host.refresh();
        }
    }

    private void printAsync(long token, String text) {
        host.runLater(() -> {
            if (asyncCurrent(token)) host.print(text);
        });
    }

    private void finishAsyncLater(long token) {
        host.runLater(() -> {
            if (asyncToken == token) {
                asyncActive = false;
                host.refresh();
            }
        });
    }

    private void chatReady(ChatSession session) {
        host.runLater(() -> {
            if (!disposed && activeChat == session) {
                session.waitingInput = true;
                host.refresh();
            }
        });
    }
    private boolean busy = false;
    private DcosProcessManager.Proc foregroundProc;
    private ScriptSession activeRepl;
    private Thread replWorker;
    private volatile boolean replBusy = false;
    private final ThreadLocal<LineSink> pipelineSink = new ThreadLocal<>();

    public DcosShell(Host host) {
        this.host = host;
        DcosFs backingFs = host.filesystem();
        this.fs = backingFs == null ? DcosFs.get() : backingFs;
        DcosProcessManager manager = host.processManager();
        this.procs = manager != null ? manager : new DcosProcessManager();
        Object token = host.processOwner();
        this.owner = token != null ? token : this;
        this.shellPid = procs.allocatePid();
        env.put("PATH", "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin");
        env.put("HOME", "/root");
        env.put("USER", "root");
        env.put("LOGNAME", "root");
        env.put("SHELL", "/bin/sh");
        env.put("HOSTNAME", "dcos");
        env.put("TERM", "xterm-256color");
        env.put("LANG", "C.UTF-8");
    }

    public String cwd() {
        return cwd;
    }

    public void setHostname(String hostname) {
        env.put("HOSTNAME", hostname == null || hostname.isEmpty() ? "dcos" : hostname);
    }

    public String prompt() {
        ChatSession chat = activeChat;
        if (chat != null) return chat.waitingInput ? chat.prompt() : "";
        if (activeRepl != null) return replBusy ? "" : activeRepl.prompt();
        if (busy || asyncActive) return "";
        return "root@" + env.getOrDefault("HOSTNAME", "dcos") + ":" + (cwd.equals("/root") ? "~" : cwd) + "# ";
    }

    public void resetForLogin() {
        cwd = "/root";
        prevCwd = "/root";
    }

    private static final class Command {
        final List<String> args = new ArrayList<>();
        String inFile;
        String outFile;
        boolean append;
    }

    public void execute(String line) {
        if (line == null || disposed) return;
        ChatSession chatInput = activeChat;
        if (chatInput != null) {
            chatInput.queue.offer(line);
            return;
        }
        if (activeRepl != null) {
            if (replBusy) {
                host.print("sh: interpreter is busy (Ctrl+C to interrupt)");
                return;
            }
            final ScriptSession session = activeRepl;
            replBusy = true;
            Thread t = new Thread(() -> {
                ScriptResourceManager.Lease lease = attachResources();
                try {
                    session.feed(line);
                } catch (ScriptResourceManager.ResourceLimitExceeded ignored) {
                } catch (Throwable err) {
                    if (!disposed) host.runLater(() -> host.print("interpreter error: " + err));
                } finally {
                    ScriptResourceManager.detach(lease);
                    host.runLater(() -> {
                        if (activeRepl == session && session.exited()) {
                            session.close();
                            activeRepl = null;
                        }
                        replBusy = false;
                        replWorker = null;
                    });
                }
            }, "dcos-repl");
            t.setDaemon(true);
            replWorker = t;
            t.start();
            return;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return;
        if (busy || asyncActive) {
            host.print("sh: a process is already running (Ctrl+C to interrupt)");
            return;
        }
        List<String> tokens = tokenize(trimmed);
        if (tokens.isEmpty()) return;
        if (!hasShellOperators(tokens)) {
            if (tokens.get(0).equals("dcllm")) {
                runDcllm(tokens);
                return;
            }
            if (tokens.get(0).equals("curl")) {
                runCurlAsync(tokens);
                return;
            }
            if (tokens.get(0).equals("nslookup")) {
                runNslookupAsync(tokens);
                return;
            }
            if (tokens.get(0).equals("ping")) {
                runPingAsync(tokens);
                return;
            }
        }

        // Split into command lists separated by ;, &&, || or &.
        List<List<String>> segments = new ArrayList<>();
        List<Boolean> backgrounds = new ArrayList<>();
        List<String> segment = new ArrayList<>();
        for (String t : tokens) {
            if (t.equals(";") || t.equals("&&") || t.equals("||") || t.equals("&")) {
                if (!segment.isEmpty()) {
                    segments.add(segment);
                    backgrounds.add(t.equals("&"));
                }
                segment = new ArrayList<>();
            } else {
                segment.add(t);
            }
        }
        if (!segment.isEmpty()) {
            segments.add(segment);
            backgrounds.add(false);
        }
        for (int i = 0; i < segments.size(); i++) {
            if (disposed) return;
            executePipeline(segments.get(i), backgrounds.get(i));
        }
    }

    public boolean isBusy() {
        return busy || asyncActive || activeChat != null;
    }

    public boolean inRepl() {
        return activeRepl != null;
    }

    public String currentReplPrompt() {
        return activeRepl != null ? activeRepl.prompt() : null;
    }

    public void interruptForeground() {
        if (activeChat != null) {
            Thread t = chatWorker;
            if (t != null) t.interrupt();
            return;
        }
        if (asyncActive) {
            asyncToken++;
            asyncActive = false;
            host.refresh();
            return;
        }
        if (activeRepl != null) {
            Thread t = replWorker;
            if (replBusy && t != null) t.interrupt();
            activeRepl.cancel();
            return;
        }
        DcosProcessManager.Proc p = foregroundProc;
        if (p != null) {
            p.kill();
            foregroundProc = null;
            busy = false;
        }
    }

    public void cancelReplInput() {
        if (activeRepl != null) activeRepl.cancel();
    }

    public void dispose() {
        disposed = true;
        busy = false;
        asyncToken++;
        asyncActive = false;
        Thread cw = chatWorker;
        if (cw != null) cw.interrupt();
        activeChat = null;
        Thread rw = replWorker;
        if (rw != null) rw.interrupt();
        replBusy = false;
        if (activeRepl != null) {
            activeRepl.close();
            activeRepl = null;
        }
        DcosProcessManager.Proc p = foregroundProc;
        if (p != null) {
            p.kill();
            foregroundProc = null;
        }
        procs.killByOwner(owner);
    }

    private ScriptResourceManager.Lease attachResources() {
        return ScriptResourceManager.attach(host.resourceTarget());
    }

    private void executePipeline(List<String> tokens, boolean background) {
        List<Command> pipeline = new ArrayList<>();
        Command current = new Command();
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            switch (t) {
                case "|" -> {
                    if (current.args.isEmpty()) {
                        emit("sh: syntax error: unexpected '|'");
                        return;
                    }
                    pipeline.add(current);
                    current = new Command();
                }
                case ">" -> {
                    if (i + 1 >= tokens.size()) {
                        emit("sh: syntax error: unexpected 'newline'");
                        return;
                    }
                    current.outFile = tokens.get(++i);
                    current.append = false;
                }
                case ">>" -> {
                    if (i + 1 >= tokens.size()) {
                        emit("sh: syntax error: unexpected 'newline'");
                        return;
                    }
                    current.outFile = tokens.get(++i);
                    current.append = true;
                }
                case "<" -> {
                    if (i + 1 >= tokens.size()) {
                        emit("sh: syntax error: unexpected 'newline'");
                        return;
                    }
                    current.inFile = tokens.get(++i);
                }
                default -> current.args.add(t);
            }
        }
        if (current.args.isEmpty()) {
            emit("sh: syntax error: unexpected 'newline'");
            return;
        }
        pipeline.add(current);

        Command first = pipeline.get(0);
        if (pipeline.size() == 1) {
            String head = canonicalHead(first.args.get(0));
            if (head.equals("python") || head.equals("python3") || head.equals("lua")) {
                if (launchScript(first, head, background)) return;
            } else if (head.equals("sleep")) {
                if (launchSleep(first, background)) return;
            }
        }
        if (background) {
            launchBackgroundPipeline(pipeline, tokens);
            return;
        }
        executePipelineCommands(pipeline);
    }

    private void executePipelineCommands(List<Command> pipeline) {
        String stdin = null;
        for (int i = 0; i < pipeline.size(); i++) {
            Command spec = pipeline.get(i);
            if (spec.inFile != null) {
                String path = normalize(spec.inFile);
                String content = readText(path);
                if (content == null) {
                    emit("sh: can't open " + spec.inFile + ": No such file or directory");
                    stdin = "";
                } else {
                    stdin = content;
                }
            }
            String out = run(spec.args, stdin);
            boolean last = i == pipeline.size() - 1;
            if (!last) {
                stdin = out == null ? "" : out;
            } else if (spec.outFile != null) {
                String path = normalize(spec.outFile);
                boolean ok = spec.append ? fs.append(path, out == null ? "" : out) : fs.write(path, out == null ? "" : out);
                if (!ok) {
                    emit("sh: can't create " + spec.outFile + ": No such file or directory");
                }
            } else if (out != null) {
                emit(out);
            }
        }
    }

    private static String canonicalHead(String cmd) {
        if (cmd.startsWith("./")) cmd = cmd.substring(2);
        if (cmd.equals("python3")) return "python";
        return cmd;
    }

    private void emit(String text) {
        if (text == null) return;
        LineSink sink = pipelineSink.get();
        if (sink != null) {
            sink.text(text);
        } else {
            host.print(text);
        }
    }

    private String normalize(String path) {
        return DcosFs.normalize(cwd, path);
    }

    /** Reads a file, preferring the host hardware-backed virtual /proc files over the static seed. */
    private String readText(String path) {
        String virtual = virtualFile(path);
        return virtual != null ? virtual : fs.read(path);
    }

    private String virtualFile(String path) {
        if (path == null) return null;
        HardwareProfile hw = host.hardware();
        if (hw == null) hw = HardwareProfile.laptop();
        return switch (path) {
            case "/proc/cpuinfo" -> genCpuInfo(hw);
            case "/proc/meminfo" -> genMemInfo(hw);
            case "/proc/uptime" -> {
                double sec = Math.max(0.0, (System.currentTimeMillis() - bootMillis) / 1000.0);
                yield String.format(Locale.ROOT, "%.2f %.2f", sec, sec);
            }
            case "/var/log/dcos.log" -> genDmesg(hw);
            case "/etc/hostname" -> hw.hostname();
            default -> null;
        };
    }

    private static String genCpuInfo(HardwareProfile hw) {
        int total = hw.totalThreads();
        int perSocket = Math.max(1, hw.coresPerSocket());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < total; i++) {
            if (i > 0) sb.append('\n');
            sb.append("processor\t: ").append(i).append('\n');
            if (hw.server()) {
                sb.append("vendor_id\t: AuthenticAMD\n");
                sb.append("cpu family\t: 25\n");
                sb.append("model\t\t: 17\n");
                sb.append("model name\t: ").append(hw.cpuModel()).append('\n');
                sb.append("stepping\t: 1\n");
                sb.append("cpu MHz\t\t: ").append(String.format(Locale.ROOT, "%.3f", hw.cpuMhz())).append('\n');
                sb.append("physical id\t: ").append(i / perSocket).append('\n');
                sb.append("siblings\t: ").append(perSocket).append('\n');
                sb.append("core id\t\t: ").append(i % perSocket).append('\n');
                sb.append("cpu cores\t: ").append(perSocket).append('\n');
                sb.append("flags\t\t: fpu vme de pse tsc msr sse sse2 avx avx2 avx512f avx512dq sha_ni\n");
            } else {
                sb.append("vendor_id\t: DCOS\n");
                sb.append("model name\t: ").append(hw.cpuModel()).append('\n');
                sb.append("cpu MHz\t\t: ").append(String.format(Locale.ROOT, "%.3f", hw.cpuMhz())).append('\n');
                sb.append("flags\t\t: fpu vme de pse tsc msr sse sse2 x86_64\n");
            }
        }
        return sb.toString();
    }

    private static String genMemInfo(HardwareProfile hw) {
        long total = Math.max(1024L, hw.memTotalKb());
        return String.format(Locale.ROOT,
                "MemTotal:       %d kB\nMemFree:        %d kB\nMemAvailable:   %d kB\nBuffers:        %d kB\nCached:         %d kB\nSwapTotal:             0 kB\nSwapFree:              0 kB",
                total, hw.memFreeKb(), hw.memAvailableKb(), hw.memBuffersKb(), hw.memCachedKb());
    }

    private String genDmesg(HardwareProfile hw) {
        List<String> out = new ArrayList<>();
        out.add("[    0.000000] DCOS kernel " + KERNEL + " booting");
        out.add("[    0.084000] Memory: " + (hw.memTotalKb() / 1024L) + "M available (" + humanSize(hw.memTotalKb() * 1024L) + ")");
        out.add("[    0.120000] smp: Brought up " + Math.max(1, hw.cpuSockets()) + " node(s), " + hw.totalThreads() + " CPUs");
        out.add("[    0.160000] CPU: " + hw.cpuSockets() + " x " + hw.cpuModel());
        if (hw.server()) {
            for (int i = 0; i < hw.gpuCount(); i++) {
                out.add(String.format(Locale.ROOT, "[    0.220000] nvidia: %s detected at PCI %02x:00.0", hw.gpuModel(), 1 + i));
            }
            for (int i = 0; i < hw.ssdCount(); i++) {
                out.add("[    0.260000] nvme nvme" + i + ": Enterprise NVMe SSD ready (" + humanSize(3_840_000_000_000L) + ")");
            }
            out.add("[    0.280000] psu: " + hw.psuCount() + " x 1600W hot-swap power supplies");
            out.add("[    0.290000] hwmon: motherboard " + (hw.motherboard() ? "OK" : "MISSING")
                    + ", CPU cooler " + (hw.cooler() ? "OK" : "MISSING"));
        }
        out.add("[    0.302000] dcos-agent: waiting for network");
        out.add("[    0.418000] dcos-agent: terminal ready");
        return String.join("\n", out);
    }

    // --- main dispatch ------------------------------------------------------------------------

    private String run(List<String> originalArgs, String stdin) {
        if (originalArgs.isEmpty()) return null;
        List<String> args = new ArrayList<>(originalArgs);
        String cmd = args.get(0);
        if (cmd.equals("ll") || cmd.equals("la") || cmd.equals("egrep")) {
            List<String> expanded = new ArrayList<>();
            expanded.add(cmd.equals("egrep") ? "grep" : "ls");
            expanded.add(cmd.equals("ll") ? "-l" : cmd.equals("la") ? "-la" : "-E");
            expanded.addAll(originalArgs.subList(1, originalArgs.size()));
            args = expanded;
        } else if (cmd.equals("dir")) {
            args.set(0, "ls");
        } else if (cmd.equals("vim")) {
            args.set(0, "vi");
        } else if (cmd.equals("od")) {
            args.set(0, "hexdump");
        }
        cmd = args.get(0);
        if (cmd.startsWith("./")) cmd = cmd.substring(2);

        if (cmd.equals("busybox")) {
            if (args.size() == 1) {
                return "BusyBox v1.36.1 (DCOS " + VERSION + ") multi-call binary.\n"
                        + "Usage: busybox [function [arguments]...]\n"
                        + "   or: busybox --list\n"
                        + "Currently defined functions:\n  " + String.join(", ", APPLETS);
            }
            String sub = args.get(1);
            if (sub.equals("--list")) return String.join("\n", APPLETS);
            if (sub.equals("--help")) {
                return "BusyBox v1.36.1 multi-call binary.\nUsage: busybox [function [arguments]...]";
            }
            List<String> rest = new ArrayList<>();
            rest.add(sub);
            rest.addAll(args.subList(2, args.size()));
            args = rest;
            cmd = sub;
        }
        if (cmd.equals("sh") || cmd.equals("ash")) {
            if (args.size() >= 3 && args.get(1).equals("-c")) {
                execute(args.get(2));
                return null;
            }
            return null;
        }

        switch (cmd) {
            case "help": return cmdHelp();
            case "clear", "reset": host.clearScreen(); return null;
            case "pwd": return cwd;
            case "cd": return cmdCd(args);
            case "ls": return cmdLs(args);
            case "cat": return cmdCat(args, stdin);
            case "echo": return cmdEcho(args);
            case "printf": return cmdPrintf(args);
            case "touch": return cmdTouch(args);
            case "mkdir": return cmdMkdir(args);
            case "rmdir": return cmdRmdir(args);
            case "rm": return cmdRm(args);
            case "cp": return cmdCp(args);
            case "mv": return cmdMv(args);
            case "ln": return cmdLn(args);
            case "stat": return cmdStat(args);
            case "readlink", "realpath": return cmdRealpath(args);
            case "basename": return cmdBasename(args);
            case "dirname": return cmdDirname(args);
            case "find": return cmdFind(args);
            case "tree": return cmdTree(args);
            case "du": return cmdDu(args);
            case "df": return cmdDf(args);
            case "wc": return cmdWc(args, stdin);
            case "head": return cmdHeadTail(args, stdin, true);
            case "tail": return cmdHeadTail(args, stdin, false);
            case "more", "less": return cmdPager(args, stdin);
            case "grep": return cmdGrep(args, stdin);
            case "sort": return cmdSort(args, stdin);
            case "uniq": return cmdUniq(args, stdin);
            case "cut": return cmdCut(args, stdin);
            case "tr": return cmdTr(args, stdin);
            case "sed": return cmdSed(args, stdin);
            case "tee": return cmdTee(args, stdin);
            case "curl": return "curl: pipes/redirection are not supported; use 'curl -o FILE URL'";
            case "md5sum": return cmdChecksum(args, stdin, "MD5");
            case "sha256sum": return cmdChecksum(args, stdin, "SHA-256");
            case "base64": return cmdBase64(args, stdin);
            case "hexdump", "xxd": return cmdHexdump(args, stdin);
            case "cmp": return cmdCmp(args);
            case "diff": return cmdDiff(args);
            case "mktemp": return cmdMktemp(args);
            case "chmod": return cmdChmod(args);
            case "chown", "chgrp": return null;
            case "dd": return cmdDd(args, stdin);
            case "nano", "vi": return cmdEditor(args, cmd);
            case "uname": return cmdUname(args);
            case "hostname": {
                HardwareProfile hw = host.hardware();
                String hn = hw == null || hw.hostname() == null || hw.hostname().isEmpty() ? "dcos" : hw.hostname();
                return args.size() > 1 && args.get(1).equals("-f") ? hn + ".local" : hn;
            }
            case "whoami": return "root";
            case "id": return "uid=0(root) gid=0(root) groups=0(root)";
            case "groups": return "root";
            case "tty": return "/dev/tty1";
            case "who": return "root     tty1         Dec 25 00:00";
            case "w": return " 00:00:00 up 0 min,  1 user,  load average: 0.00, 0.00, 0.00\n"
                    + "USER     TTY      FROM             LOGIN@   IDLE   JCPU   PCPU WHAT\n"
                    + "root     tty1     -                00:00    0:00   0.01s  0.00s -sh";
            case "date": return cmdDate(args);
            case "uptime": return cmdUptime();
            case "free": return cmdFree(args);
            case "ps": return cmdPs(args);
            case "top": return cmdTop();
            case "kill": return cmdKill(args, false);
            case "killall": return cmdKill(args, true);
            case "jobs": return cmdJobs();
            case "python", "python3": return runScriptSync(args, stdin, false);
            case "lua": return runScriptSync(args, stdin, true);
            case "dcllm": return "dcllm: use 'dcllm run <owner/model>', 'dcllm list' or 'dcllm clean'";
            case "pidof": return cmdPidof(args);
            case "dmesg": return readText("/var/log/dcos.log");
            case "lsmod": return "Module                  Size  Used by\n"
                    + "dcos_net               20480  0\ndcos_core              32768  1 dcos_net\nvirtio_blk             16384  0";
            case "lspci": return cmdLspci();
            case "lsusb": return "Bus 001 Device 001: ID 1d6b:0002 Linux Foundation 2.0 root hub\n"
                    + "Bus 001 Device 002: ID 0627:0001 DCOS Virtual Keyboard";
            case "mount": return cmdMount();
            case "umount": return null;
            case "sync": return null;
            case "ifconfig": return cmdIfconfig();
            case "nvidia-smi": return cmdNvidiaSmi();
            case "ip": return cmdIp(args);
            case "route": return cmdRoute();
            case "netstat": return "Active Internet connections (only servers)\n"
                    + "Proto Recv-Q Send-Q Local Address           Foreign Address         State\n"
                    + "tcp        0      0 0.0.0.0:22              0.0.0.0:*               LISTEN";
            case "nslookup": return "nslookup: pipes/redirection are not supported";
            case "ping": return "ping: pipes/redirection are not supported";
            case "ssh": return cmdSsh(args);
            case "wget": return cmdWget(args);
            case "wifi": return cmdWifi(args);
            case "iwconfig": return host.wifiStatus();
            case "env": return cmdEnv(args, false);
            case "printenv": return cmdEnv(args, true);
            case "export": return cmdExport(args);
            case "unset": return cmdUnset(args);
            case "set": return cmdEnv(Collections.emptyList(), false);
            case "which": return cmdWhich(args);
            case "type": return cmdType(args);
            case "history": return cmdHistory();
            case "sleep": return cmdSleepSync(args);
            case "true", "false", "test", "su": return null;
            case "yes": return cmdYes();
            case "seq": return cmdSeq(args);
            case "expr": return cmdExpr(args);
            case "passwd": return "passwd: password changes are managed from the Server Control GUI";
            case "reboot":
                return "Restarting system...\nDCOS is rebooting.";
            case "poweroff", "halt":
                return "The system is going down NOW!\nSystem halted.";
            case "exit", "logout": host.logout(); return null;
            default: return "sh: " + cmd + ": not found";
        }
    }

    // --- file commands ------------------------------------------------------------------------

    private String cmdHelp() {
        return "DCOS minishell - BusyBox-compatible applets:\n"
                + "  ls ll la cd pwd cat touch mkdir rmdir rm cp mv ln stat find tree du df wc\n"
                + "  head tail more less grep sort uniq cut tr sed tee md5sum sha256sum base64\n"
                + "  hexdump xxd cmp diff mktemp chmod chown dd curl\n"
                + "  nano vi vim\n"
                + "  uname hostname whoami id groups tty who w date uptime free ps top kill pidof\n"
                + "  dmesg lsmod lspci lsusb mount umount sync ifconfig ip route netstat nslookup ping wget ssh wifi iwconfig nvidia-smi\n"
                + "  env printenv export unset set which type history yes seq expr printf clear reset\n"
                + "  python python3 lua dcllm sleep jobs\n"
                + "  reboot poweroff halt exit logout busybox sh\n"
                + "Supports pipes (|), redirection (>, >>, <), background jobs (&) and quoting.";
    }

    private String cmdCd(List<String> args) {
        String target;
        if (args.size() < 2) {
            target = "/root";
        } else if (args.get(1).equals("-")) {
            target = prevCwd;
        } else {
            target = normalize(args.get(1));
        }
        if (fs.isDir(target)) {
            prevCwd = cwd;
            cwd = target;
            return null;
        }
        if (fs.isFile(target)) return "sh: cd: can't cd to " + args.get(1) + ": Not a directory";
        return "sh: cd: can't cd to " + args.get(1);
    }

    private String cmdLs(List<String> args) {
        boolean longFmt = false;
        boolean all = false;
        boolean human = false;
        boolean recursive = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("l")) longFmt = true;
                if (a.contains("a")) all = true;
                if (a.contains("h")) human = true;
                if (a.contains("R")) recursive = true;
            } else {
                paths.add(a);
            }
        }
        if (paths.isEmpty()) paths.add(".");
        List<String> out = new ArrayList<>();
        boolean multiple = paths.size() > 1;
        for (int pi = 0; pi < paths.size(); pi++) {
            String raw = paths.get(pi);
            String path = normalize(raw);
            if (multiple && recursive) out.add((pi > 0 ? "\n" : "") + raw + ":");
            if (fs.isFile(path)) {
                out.add(longFmt ? longLine(path, base(path), human) : base(path));
                continue;
            }
            if (!fs.isDir(path)) {
                out.add("ls: " + raw + ": No such file or directory");
                continue;
            }
            out.addAll(listDirectory(path, all, longFmt, human, recursive, ""));
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private List<String> listDirectory(String path, boolean all, boolean longFmt, boolean human, boolean recursive, String prefix) {
        List<String> out = new ArrayList<>();
        List<String> names = fs.list(path);
        if (!all) names.removeIf(n -> n.startsWith("."));
        if (all) {
            names.add(0, "..");
            names.add(0, ".");
        }
        if (longFmt) {
            out.add("total " + names.size());
            for (String name : names) out.add(longLine(fs.childPath(path, name), name, human));
        } else if (!names.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String name : names) {
                if (sb.length() > 0) sb.append("  ");
                String child = fs.childPath(path, name);
                sb.append(fs.isDir(child) ? name + "/" : name);
            }
            out.add(sb.toString());
        }
        if (recursive) {
            List<String> dirs = new ArrayList<>();
            for (String name : fs.list(path)) {
                if (name.startsWith(".")) continue;
                String child = fs.childPath(path, name);
                if (fs.isDir(child)) dirs.add(child);
            }
            for (String dir : dirs) {
                out.add("");
                out.add(prefix + dir + ":");
                out.addAll(listDirectory(dir, all, longFmt, human, true, prefix));
            }
        }
        return out;
    }

    private String longLine(String path, String name, boolean human) {
        if (name.equals(".") || name.equals("..")) return "drwxr-xr-x    2 root     root         4096 Dec 25 00:00 " + name;
        boolean dir = fs.isDir(path);
        String mode = longMode(fs.mode(path));
        long size = dir ? 4096 : fs.size(path);
        String sizeStr = human ? humanSize(size) : String.valueOf(size);
        String date = LS_DATE.format(Instant.now().atZone(ZoneId.systemDefault()));
        return String.format(Locale.ROOT, "%s    1 root     root %8s %s %s", mode, sizeStr, date, name);
    }

    private static String longMode(String mode) {
        if (mode.length() == 10) return mode;
        if (mode.startsWith("l")) return "lrwxrwxrwx";
        if (mode.startsWith("d")) return "drwxr-xr-x";
        return "-rw-r--r--";
    }

    private String cmdCat(List<String> args, String stdin) {
        boolean numbers = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).equals("-n")) numbers = true;
            else paths.add(args.get(i));
        }
        if (paths.isEmpty()) return numbers ? numberLines(stdin) : (stdin == null ? null : stdin);
        StringBuilder sb = new StringBuilder();
        int lineNo = 1;
        boolean first = true;
        for (String raw : paths) {
            String path = normalize(raw);
            if (fs.isDir(path)) return "cat: read error: Is a directory";
            if (!fs.isFile(path)) return "cat: can't open '" + raw + "': No such file or directory";
            String content = readText(path);
            if (numbers) {
                String numbered = content.endsWith("\n") ? content.substring(0, content.length() - 1) : content;
                for (String line : numbered.split("\n", -1)) {
                    if (!first) sb.append('\n');
                    sb.append(String.format(Locale.ROOT, "%6d  %s", lineNo++, line));
                    first = false;
                }
            } else {
                if (!first && !sb.toString().endsWith("\n")) sb.append('\n');
                sb.append(content);
                first = false;
            }
        }
        return sb.toString();
    }

    private static String numberLines(String text) {
        StringBuilder sb = new StringBuilder();
        int n = 1;
        for (String line : text.split("\n", -1)) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(String.format(Locale.ROOT, "%6d  %s", n++, line));
        }
        return sb.toString();
    }

    private String cmdEcho(List<String> args) {
        boolean newline = true;
        boolean escapes = false;
        int start = 1;
        while (start < args.size() && args.get(start).startsWith("-") && args.get(start).length() > 1) {
            String flag = args.get(start);
            if (flag.contains("n")) newline = false;
            if (flag.contains("e")) escapes = true;
            start++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < args.size(); i++) {
            if (sb.length() > 0) sb.append(' ');
            String v = expandVars(args.get(i));
            if (escapes) v = v.replace("\\n", "\n").replace("\\t", "\t").replace("\\r", "\r");
            sb.append(v);
        }
        if (newline) sb.append('\n');
        return sb.toString();
    }

    private String cmdPrintf(List<String> args) {
        if (args.size() < 2) return "printf: usage: printf FORMAT [ARG...]";
        String fmt = args.get(1).replace("\\n", "\n").replace("\\t", "\t");
        StringBuilder sb = new StringBuilder();
        int arg = 2;
        for (int i = 0; i < fmt.length(); i++) {
            char c = fmt.charAt(i);
            if (c == '%' && i + 1 < fmt.length()) {
                char f = fmt.charAt(++i);
                if (f == '%') sb.append('%');
                else if (f == 's') sb.append(arg < args.size() ? args.get(arg++) : "");
                else if (f == 'd') {
                    String val = arg < args.size() ? args.get(arg++) : "0";
                    try {
                        sb.append(Integer.parseInt(val));
                    } catch (NumberFormatException e) {
                        sb.append(0);
                    }
                } else {
                    sb.append('%').append(f);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private String cmdTouch(List<String> args) {
        if (args.size() < 2) return "touch: missing file operand";
        StringBuilder err = new StringBuilder();
        for (int i = 1; i < args.size(); i++) {
            String path = normalize(args.get(i));
            if (fs.isDir(path)) continue;
            if (fs.isFile(path)) continue;
            if (!fs.write(path, "")) {
                if (err.length() > 0) err.append('\n');
                err.append("touch: can't touch '").append(args.get(i)).append("': No such file or directory");
            }
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdMkdir(List<String> args) {
        boolean parents = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).equals("-p")) parents = true;
            else paths.add(args.get(i));
        }
        if (paths.isEmpty()) return "mkdir: missing operand";
        StringBuilder err = new StringBuilder();
        for (String raw : paths) {
            String path = normalize(raw);
            if (fs.exists(path)) {
                if (!parents) appendErr(err, "mkdir: can't create directory '" + raw + "': File exists");
                continue;
            }
            if (!fs.mkdir(path, parents)) {
                appendErr(err, "mkdir: can't create directory '" + raw + "': No such file or directory");
            }
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdRmdir(List<String> args) {
        if (args.size() < 2) return "rmdir: missing operand";
        StringBuilder err = new StringBuilder();
        for (int i = 1; i < args.size(); i++) {
            String path = normalize(args.get(i));
            if (!fs.isDir(path)) appendErr(err, "rmdir: '" + args.get(i) + "': No such file or directory");
            else if (!fs.rmdir(path)) appendErr(err, "rmdir: '" + args.get(i) + "': Directory not empty");
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdRm(List<String> args) {
        boolean recursive = false;
        boolean force = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("r") || a.contains("R")) recursive = true;
                if (a.contains("f")) force = true;
            } else {
                paths.add(a);
            }
        }
        if (paths.isEmpty()) return "rm: missing operand";
        StringBuilder err = new StringBuilder();
        for (String raw : paths) {
            String path = normalize(raw);
            if (!fs.exists(path)) {
                if (!force) appendErr(err, "rm: can't remove '" + raw + "': No such file or directory");
                continue;
            }
            if (fs.isDir(path) && !recursive) {
                appendErr(err, "rm: can't remove '" + raw + "': Is a directory");
                continue;
            }
            if (!fs.remove(path, recursive)) appendErr(err, "rm: can't remove '" + raw + "'");
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdCp(List<String> args) {
        boolean recursive = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("r") || a.contains("R")) recursive = true;
            } else {
                paths.add(a);
            }
        }
        if (paths.size() < 2) return "cp: missing destination file operand";
        String dstRaw = paths.remove(paths.size() - 1);
        String dst = normalize(dstRaw);
        StringBuilder err = new StringBuilder();
        if (paths.size() > 1 && !fs.isDir(dst)) return "cp: target '" + dstRaw + "' is not a directory";
        for (String raw : paths) {
            String src = normalize(raw);
            if (!fs.exists(src)) {
                appendErr(err, "cp: can't stat '" + raw + "': No such file or directory");
                continue;
            }
            if (fs.isDir(src) && !recursive) {
                appendErr(err, "cp: omitting directory '" + raw + "'");
                continue;
            }
            if (!fs.copy(src, dst, recursive)) appendErr(err, "cp: can't copy '" + raw + "' to '" + dstRaw + "'");
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdMv(List<String> args) {
        if (args.size() < 3) return "mv: missing destination file operand";
        List<String> paths = new ArrayList<>(args.subList(1, args.size()));
        String dstRaw = paths.remove(paths.size() - 1);
        String dst = normalize(dstRaw);
        StringBuilder err = new StringBuilder();
        if (paths.size() > 1 && !fs.isDir(dst)) return "mv: target '" + dstRaw + "' is not a directory";
        for (String raw : paths) {
            String src = normalize(raw);
            if (!fs.exists(src)) {
                appendErr(err, "mv: can't rename '" + raw + "': No such file or directory");
                continue;
            }
            if (!fs.move(src, dst)) appendErr(err, "mv: can't rename '" + raw + "' to '" + dstRaw + "'");
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdLn(List<String> args) {
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (!args.get(i).startsWith("-")) paths.add(args.get(i));
        }
        if (paths.size() == 1) paths.add(base(paths.get(0)));
        if (paths.size() < 2) return "ln: missing operand";
        String target = normalize(paths.get(0));
        String link = normalize(paths.get(1));
        if (!fs.exists(target)) return "ln: " + paths.get(0) + ": No such file or directory";
        if (fs.isDir(target)) return "ln: " + paths.get(0) + ": cannot link directory";
        if (fs.isDir(link)) link = fs.childPath(link, base(target));
        if (!fs.copy(target, link, false)) return "ln: failed to create link '" + paths.get(1) + "'";
        return null;
    }

    private String cmdStat(List<String> args) {
        if (args.size() < 2) return "stat: missing operand";
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.size(); i++) {
            if (i > 1) sb.append('\n');
            String path = normalize(args.get(i));
            if (!fs.exists(path)) {
                sb.append("stat: can't stat '").append(args.get(i)).append("': No such file or directory");
                continue;
            }
            String mode = fs.mode(path);
            sb.append("  File: ").append(path).append('\n');
            sb.append("  Size: ").append(fs.isDir(path) ? 4096 : fs.size(path)).append('\n');
            sb.append("Access: (").append(mode).append(")  Uid: (    0/    root)   Gid: (    0/    root)\n");
            sb.append("Modify: ").append(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ENGLISH)
                    .format(Instant.now().atZone(ZoneId.systemDefault())));
            if (fs.isDir(path)) sb.append("\n  Type: directory");
            else sb.append("\n  Type: regular file");
        }
        return sb.toString();
    }

    private String cmdRealpath(List<String> args) {
        if (args.size() < 2) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.size(); i++) {
            if (i > 1) sb.append('\n');
            sb.append(normalize(args.get(i)));
        }
        return sb.toString();
    }

    private String cmdBasename(List<String> args) {
        if (args.size() < 2) return "basename: missing operand";
        String name = base(args.get(1));
        if (args.size() > 2 && name.endsWith(args.get(2))) name = name.substring(0, name.length() - args.get(2).length());
        return name;
    }

    private String cmdDirname(List<String> args) {
        if (args.size() < 2) return "dirname: missing operand";
        String path = normalize(args.get(1));
        String parent = DcosFs.parent(path);
        return parent == null ? "/" : parent;
    }

    private String cmdFind(List<String> args) {
        String rootRaw = ".";
        int idx = 1;
        if (idx < args.size() && !args.get(idx).startsWith("-")) {
            rootRaw = args.get(idx++);
        }
        String namePattern = null;
        char type = 0;
        int maxDepth = Integer.MAX_VALUE;
        while (idx < args.size()) {
            String a = args.get(idx);
            if (a.equals("-name") && idx + 1 < args.size()) {
                namePattern = args.get(++idx);
            } else if (a.equals("-type") && idx + 1 < args.size()) {
                String t = args.get(++idx);
                type = t.isEmpty() ? 0 : t.charAt(0);
            } else if (a.equals("-maxdepth") && idx + 1 < args.size()) {
                try {
                    maxDepth = Integer.parseInt(args.get(++idx));
                } catch (NumberFormatException ignored) {
                }
            }
            idx++;
        }
        String root = normalize(rootRaw);
        if (!fs.exists(root)) return "find: '" + rootRaw + "': No such file or directory";
        Pattern pat = namePattern == null ? null : compileGlob(namePattern);
        List<String> out = new ArrayList<>();
        findWalk(root, 0, maxDepth, pat, type, out);
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private void findWalk(String path, int depth, int maxDepth, Pattern name, char type, List<String> out) {
        if (depth > maxDepth) return;
        boolean isDir = fs.isDir(path);
        boolean matchType = type == 0 || (type == 'f' && fs.isFile(path)) || (type == 'd' && isDir)
                || (type == 'l' && fs.mode(path).startsWith("l"));
        if (matchType && (name == null || name.matcher(DcosFs.baseName(path)).matches())) {
            out.add(path);
        }
        if (isDir && depth < maxDepth) {
            for (String child : fs.list(path)) {
                findWalk(fs.childPath(path, child), depth + 1, maxDepth, name, type, out);
            }
        }
    }

    private String cmdTree(List<String> args) {
        String raw = args.size() > 1 ? args.get(1) : ".";
        String root = normalize(raw);
        if (!fs.isDir(root)) return "tree: '" + raw + "': No such file or directory";
        List<String> out = new ArrayList<>();
        out.add(root);
        int[] counts = new int[2];
        treeWalk(root, "", out, counts);
        out.add("");
        out.add(counts[0] + " directories, " + counts[1] + " files");
        return String.join("\n", out);
    }

    private void treeWalk(String dir, String indent, List<String> out, int[] counts) {
        List<String> children = fs.list(dir);
        for (int i = 0; i < children.size(); i++) {
            String name = children.get(i);
            String child = fs.childPath(dir, name);
            boolean last = i == children.size() - 1;
            out.add(indent + (last ? "`-- " : "|-- ") + name);
            if (fs.isDir(child)) {
                counts[0]++;
                treeWalk(child, indent + (last ? "    " : "|   "), out, counts);
            } else {
                counts[1]++;
            }
        }
    }

    private String cmdDu(List<String> args) {
        boolean human = false;
        boolean summary = false;
        List<String> paths = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("h")) human = true;
                if (a.contains("s")) summary = true;
            } else {
                paths.add(a);
            }
        }
        if (paths.isEmpty()) paths.add(".");
        List<String> out = new ArrayList<>();
        for (String raw : paths) {
            String path = normalize(raw);
            if (!fs.exists(path)) {
                out.add("du: can't stat '" + raw + "': No such file or directory");
                continue;
            }
            if (summary) {
                out.add(formatSize(fs.isDir(path) ? fs.size(path) + 4096 : fs.size(path), human) + "\t" + path);
            } else {
                duWalk(path, human, out);
            }
        }
        return String.join("\n", out);
    }

    private void duWalk(String path, boolean human, List<String> out) {
        long size = fs.isDir(path) ? 4096 : fs.size(path);
        if (fs.isDir(path)) {
            for (String child : fs.list(path)) {
                duWalk(fs.childPath(path, child), human, out);
            }
        }
        out.add(formatSize(size, human) + "\t" + path);
    }

    private String cmdDf(List<String> args) {
        boolean human = args.contains("-h");
        HardwareProfile hw = host.hardware();
        long rootKb = Math.max(1, Math.max(1, hw.ssdCount())) * 3_750_000_000L;
        long usedKb = rootKb / 8;
        long availKb = rootKb - usedKb;
        String header = "Filesystem            " + (human ? "Size  Used Avail Use% Mounted on" : "1K-blocks      Used Available Use% Mounted on");
        String rootRow = "/dev/nvme0n1p1        " + (human
                ? String.format(Locale.ROOT, "%6s %5s %5s  12%% /", humanSize(rootKb * 1024L), humanSize(usedKb * 1024L), humanSize(availKb * 1024L))
                : String.format(Locale.ROOT, "%8d %8d %8d  12%% /", rootKb, usedKb, availKb));
        String tmpRow = "tmpfs                  " + (human ? "1.0G     0  1.0G   0% /tmp" : "1024000         0   1024000   0% /tmp");
        return header + "\n" + rootRow + "\n" + tmpRow + "\n"
                + "proc                       0         0         0   0% /proc\nsysfs                      0         0         0   0% /sys";
    }

    private String cmdLspci() {
        HardwareProfile hw = host.hardware();
        List<String> out = new ArrayList<>();
        out.add("00:00.0 Host bridge: DCOS Virtual Machine");
        out.add("00:01.0 Ethernet controller: DCOS VirtIO Ethernet");
        out.add("00:02.0 VGA compatible controller: DCOS Display Adapter");
        if (hw.server()) {
            for (int i = 0; i < hw.gpuCount(); i++) {
                out.add(String.format(Locale.ROOT, "%02x:00.0 3D controller: NVIDIA Corporation %s", 1 + i, hw.gpuModel()));
            }
            for (int i = 0; i < hw.ssdCount(); i++) {
                out.add(String.format(Locale.ROOT, "%02x:00.0 Non-Volatile memory controller: DCOS Enterprise NVMe SSD", 0x10 + i));
            }
        }
        return String.join("\n", out);
    }

    private String cmdWc(List<String> args, String stdin) {
        boolean l = false, w = false, c = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("l")) l = true;
                if (a.contains("w")) w = true;
                if (a.contains("c")) c = true;
            } else {
                files.add(a);
            }
        }
        boolean any = l || w || c;
        if (!any) {
            l = w = c = true;
        }
        List<String> out = new ArrayList<>();
        long totalL = 0, totalW = 0, totalC = 0;
        if (files.isEmpty()) return wcLine(stdin == null ? "" : stdin, l, w, c);
        for (String raw : files) {
            String path = normalize(raw);
            if (!fs.isFile(path)) {
                out.add("wc: " + raw + ": No such file or directory");
                continue;
            }
            String content = readText(path);
            long[] counts = wcCount(content);
            totalL += counts[0];
            totalW += counts[1];
            totalC += counts[2];
            out.add(wcLine(content, l, w, c) + " " + raw);
        }
        if (files.size() > 1) {
            StringBuilder sb = new StringBuilder();
            if (l) sb.append(String.format(Locale.ROOT, "%7d", totalL));
            if (w) sb.append(String.format(Locale.ROOT, "%8d", totalW));
            if (c) sb.append(String.format(Locale.ROOT, "%8d", totalC));
            sb.append(" total");
            out.add(sb.toString());
        }
        return String.join("\n", out);
    }

    private static long[] wcCount(String text) {
        long lines = text.isEmpty() ? 0 : text.chars().filter(ch -> ch == '\n').count() + (text.endsWith("\n") ? 0 : 1);
        String trimmed = text.trim();
        long words = trimmed.isEmpty() ? 0 : trimmed.split("\\s+").length;
        long bytes = text.getBytes(StandardCharsets.UTF_8).length;
        return new long[]{lines, words, bytes};
    }

    private static String wcLine(String text, boolean l, boolean w, boolean c) {
        long[] counts = wcCount(text);
        StringBuilder sb = new StringBuilder();
        if (l) sb.append(String.format(Locale.ROOT, "%7d", counts[0]));
        if (w) sb.append(String.format(Locale.ROOT, "%8d", counts[1]));
        if (c) sb.append(String.format(Locale.ROOT, "%8d", counts[2]));
        return sb.toString().trim();
    }

    private String cmdHeadTail(List<String> args, String stdin, boolean head) {
        int n = 10;
        boolean bytes = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("-n") && i + 1 < args.size()) {
                try {
                    n = Integer.parseInt(args.get(++i));
                } catch (NumberFormatException ignored) {
                }
            } else if (a.matches("-\\d+")) {
                try {
                    n = Integer.parseInt(a.substring(1));
                } catch (NumberFormatException ignored) {
                }
            } else if (a.equals("-c") && i + 1 < args.size()) {
                bytes = true;
                try {
                    n = Integer.parseInt(args.get(++i));
                } catch (NumberFormatException ignored) {
                }
            } else if (a.matches("-c\\d+")) {
                bytes = true;
                n = Integer.parseInt(a.substring(2));
            } else {
                files.add(a);
            }
        }
        List<String> out = new ArrayList<>();
        if (files.isEmpty()) {
            return headTailText(stdin == null ? "" : stdin, n, head, bytes);
        }
        for (int i = 0; i < files.size(); i++) {
            String raw = files.get(i);
            String path = normalize(raw);
            if (!fs.isFile(path)) {
                out.add((head ? "head" : "tail") + ": can't open '" + raw + "': No such file or directory");
                continue;
            }
            if (files.size() > 1) {
                if (i > 0) out.add("");
                out.add("==> " + raw + " <==");
            }
            String res = headTailText(readText(path), n, head, bytes);
            if (res != null) out.add(res);
        }
        return String.join("\n", out);
    }

    private static String headTailText(String text, int n, boolean head, boolean bytes) {
        if (bytes) {
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            int len = Math.min(Math.max(0, n), data.length);
            return head ? new String(data, 0, len, StandardCharsets.UTF_8)
                    : new String(data, data.length - len, len, StandardCharsets.UTF_8);
        }
        String[] lines = text.split("\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()) lines = Arrays.copyOf(lines, lines.length - 1);
        if (lines.length == 0) return "";
        int count = Math.min(Math.max(0, n), lines.length);
        if (head) return String.join("\n", Arrays.asList(lines).subList(0, count));
        return String.join("\n", Arrays.asList(lines).subList(lines.length - count, lines.length));
    }

    private String cmdPager(List<String> args, String stdin) {
        if (args.size() < 2) return stdin;
        String path = normalize(args.get(1));
        if (!fs.isFile(path)) return args.get(0) + ": " + args.get(1) + ": No such file or directory";
        return readText(path);
    }

    private String cmdGrep(List<String> args, String stdin) {
        boolean ignoreCase = false;
        boolean number = false;
        boolean invert = false;
        boolean count = false;
        boolean quiet = false;
        boolean recursive = false;
        List<String> rest = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1 && !a.equals("--")) {
                if (a.contains("i")) ignoreCase = true;
                if (a.contains("n")) number = true;
                if (a.contains("v")) invert = true;
                if (a.contains("c")) count = true;
                if (a.contains("q")) quiet = true;
                if (a.contains("r") || a.contains("R")) recursive = true;
            } else {
                rest.add(a);
            }
        }
        if (rest.isEmpty()) return "grep: missing pattern";
        String patternText = rest.remove(0);
        Pattern pattern;
        try {
            pattern = Pattern.compile(patternText, ignoreCase ? Pattern.CASE_INSENSITIVE : 0);
        } catch (PatternSyntaxException e) {
            pattern = Pattern.compile(Pattern.quote(patternText), ignoreCase ? Pattern.CASE_INSENSITIVE : 0);
        }
        List<String> out = new ArrayList<>();
        if (rest.isEmpty()) {
            if (grepText(stdin == null ? "" : stdin, "", pattern, number, invert, count, quiet, out) && quiet) return null;
            return out.isEmpty() ? null : String.join("\n", out);
        }
        for (String raw : rest) {
            String path = normalize(raw);
            if (fs.isDir(path)) {
                if (!recursive) {
                    out.add("grep: " + raw + ": Is a directory");
                    continue;
                }
                List<String> all = new ArrayList<>();
                fs.collect(path, all);
                for (String p : all) {
                    if (fs.isFile(p)) {
                        grepText(readText(p), p, pattern, number, invert, count, quiet, out);
                        if (quiet && !out.isEmpty()) return null;
                    }
                }
            } else if (fs.isFile(path)) {
                grepText(readText(path), rest.size() > 1 ? raw : "", pattern, number, invert, count, quiet, out);
                if (quiet && !out.isEmpty()) return null;
            } else {
                out.add("grep: " + raw + ": No such file or directory");
            }
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private boolean grepText(String text, String prefix, Pattern pattern, boolean number, boolean invert,
                             boolean count, boolean quiet, List<String> out) {
        String[] lines = text.split("\n", -1);
        int matches = 0;
        List<String> matched = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) {
            boolean found = pattern.matcher(lines[i]).find();
            if (invert) found = !found;
            if (found) {
                matches++;
                if (quiet) continue;
                StringBuilder sb = new StringBuilder();
                if (!prefix.isEmpty()) sb.append(prefix).append(':');
                if (number) sb.append(i + 1).append(':');
                sb.append(lines[i]);
                matched.add(sb.toString());
            }
        }
        if (quiet) {
            if (matches > 0) out.add("");
            return matches > 0;
        }
        if (count) {
            out.add((prefix.isEmpty() ? "" : prefix + ":") + matches);
        } else {
            out.addAll(matched);
        }
        return matches > 0;
    }

    private String cmdSort(List<String> args, String stdin) {
        boolean reverse = false;
        boolean numeric = false;
        boolean unique = false;
        boolean fold = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("r")) reverse = true;
                if (a.contains("n")) numeric = true;
                if (a.contains("u")) unique = true;
                if (a.contains("f")) fold = true;
            } else {
                files.add(a);
            }
        }
        List<String> lines = collectLines(files, stdin, "sort");
        if (lines == null) return "sort: can't read input";
        Comparator<String> cmp;
        if (numeric) {
            cmp = (a, b) -> {
                double da = firstNumber(a), db = firstNumber(b);
                int c = Double.compare(da, db);
                return c != 0 ? c : a.compareTo(b);
            };
        } else if (fold) {
            cmp = String.CASE_INSENSITIVE_ORDER;
        } else {
            cmp = Comparator.naturalOrder();
        }
        if (reverse) cmp = cmp.reversed();
        lines.sort(cmp);
        if (unique) {
            List<String> dedup = new ArrayList<>();
            for (String line : lines) {
                if (dedup.isEmpty() || !dedup.get(dedup.size() - 1).equals(line)) dedup.add(line);
            }
            lines = dedup;
        }
        return lines.isEmpty() ? null : String.join("\n", lines);
    }

    private static double firstNumber(String s) {
        java.util.regex.Matcher m = Pattern.compile("-?\\d+(\\.\\d+)?").matcher(s);
        return m.find() ? Double.parseDouble(m.group()) : 0.0;
    }

    private String cmdUniq(List<String> args, String stdin) {
        boolean count = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("c")) count = true;
            } else {
                files.add(a);
            }
        }
        List<String> lines = collectLines(files, stdin, "uniq");
        if (lines == null) return "uniq: can't read input";
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            int n = 1;
            while (i + n < lines.size() && lines.get(i + n).equals(line)) n++;
            out.add(count ? String.format(Locale.ROOT, "%7d %s", n, line) : line);
            i += n;
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String cmdCut(List<String> args, String stdin) {
        String delim = "\t";
        String fields = null;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("-d") && i + 1 < args.size()) delim = args.get(++i);
            else if (a.equals("-f") && i + 1 < args.size()) fields = args.get(++i);
            else if (a.startsWith("-d") && a.length() > 2) delim = a.substring(2);
            else if (a.startsWith("-f") && a.length() > 2) fields = a.substring(2);
            else files.add(a);
        }
        if (fields == null) return "cut: you must specify a list of fields";
        List<Integer> chosen = parseFieldList(fields);
        List<String> lines = collectLines(files, stdin, "cut");
        if (lines == null) return "cut: can't read input";
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            String[] parts = line.split(Pattern.quote(delim), -1);
            StringBuilder sb = new StringBuilder();
            for (int idx : chosen) {
                if (idx <= 0 || idx > parts.length) continue;
                if (sb.length() > 0) sb.append(delim);
                sb.append(parts[idx - 1]);
            }
            out.add(sb.toString());
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private static List<Integer> parseFieldList(String spec) {
        Set<Integer> out = new LinkedHashSet<>();
        for (String part : spec.split(",")) {
            String p = part.trim();
            if (p.contains("-")) {
                String[] ab = p.split("-", -1);
                try {
                    int a = ab[0].isEmpty() ? 1 : Integer.parseInt(ab[0]);
                    int b = ab.length < 2 || ab[1].isEmpty() ? 9999 : Integer.parseInt(ab[1]);
                    for (int i = a; i <= Math.min(b, 9999); i++) out.add(i);
                } catch (NumberFormatException ignored) {
                }
            } else {
                try {
                    out.add(Integer.parseInt(p));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return new ArrayList<>(out);
    }

    private String cmdTr(List<String> args, String stdin) {
        boolean delete = false;
        List<String> sets = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-") && a.length() > 1) {
                if (a.contains("d")) delete = true;
                if (a.contains("s")) {
                }
            } else {
                sets.add(a);
            }
        }
        if (sets.isEmpty()) return "tr: missing operand";
        String set1 = expandCharSet(sets.get(0));
        String set2 = sets.size() > 1 ? expandCharSet(sets.get(1)) : "";
        String input = stdin == null ? "" : stdin;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            int idx = set1.indexOf(c);
            if (idx < 0) {
                sb.append(c);
            } else if (!delete) {
                if (set2.isEmpty()) sb.append(c);
                else sb.append(set2.charAt(Math.min(idx, set2.length() - 1)));
            }
        }
        return sb.toString();
    }

    private static String expandCharSet(String s) {
        String unescaped = s.replace("\\n", "\n").replace("\\t", "\t");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < unescaped.length(); i++) {
            char c = unescaped.charAt(i);
            if (i + 2 < unescaped.length() && unescaped.charAt(i + 1) == '-') {
                char end = unescaped.charAt(i + 2);
                for (char x = c; x <= end; x++) sb.append(x);
                i += 2;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private String cmdSed(List<String> args, String stdin) {
        boolean quiet = false;
        List<String> exprs = new ArrayList<>();
        List<String> files = new ArrayList<>();
        boolean explicitExpr = false;
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("-n")) quiet = true;
            else if (a.equals("-e") && i + 1 < args.size()) {
                exprs.add(args.get(++i));
                explicitExpr = true;
            } else if (!explicitExpr && exprs.isEmpty()) {
                exprs.add(a);
            } else {
                files.add(a);
            }
        }
        if (exprs.isEmpty()) return "sed: no expression";
        List<String> lines = collectLines(files, stdin, "sed");
        if (lines == null) return "sed: can't read input";
        List<String> out = new ArrayList<>();
        for (String original : lines) {
            String result = original;
            for (String expr : exprs) result = applySed(expr, result);
            if (!quiet || !result.equals(original)) out.add(result);
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String applySed(String expr, String line) {
        if (expr.length() < 4 || expr.charAt(0) != 's') return line;
        char delim = expr.charAt(1);
        List<String> parts = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 2; i < expr.length(); i++) {
            char c = expr.charAt(i);
            if (c == '\\' && i + 1 < expr.length()) {
                char next = expr.charAt(++i);
                if (next == delim) cur.append(delim);
                else {
                    cur.append('\\').append(next);
                }
            } else if (c == delim) {
                parts.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        parts.add(cur.toString());
        if (parts.size() < 3) return line;
        String pat = parts.get(0);
        String repl = parts.get(1);
        String flags = parts.get(2);
        try {
            Pattern pattern = Pattern.compile(pat);
            String result = flags.contains("g") ? pattern.matcher(line).replaceAll(repl) : pattern.matcher(line).replaceFirst(repl);
            return result;
        } catch (Exception e) {
            return line;
        }
    }

    private String cmdTee(List<String> args, String stdin) {
        boolean append = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).equals("-a")) append = true;
            else files.add(args.get(i));
        }
        String input = stdin == null ? "" : stdin;
        for (String raw : files) {
            String path = normalize(raw);
            boolean ok = append ? fs.append(path, input) : fs.write(path, input);
            if (!ok) return "tee: " + raw + ": can't open";
        }
        return input;
    }

    private String cmdChecksum(List<String> args, String stdin, String algorithm) {
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) if (!args.get(i).startsWith("-")) files.add(args.get(i));
        List<String> out = new ArrayList<>();
        String cmd = algorithm.equals("MD5") ? "md5sum" : "sha256sum";
        if (files.isEmpty()) {
            if (stdin == null) return cmd + ": missing file";
            out.add(hash(algorithm, stdin) + "  -");
        } else {
            for (String raw : files) {
                String path = normalize(raw);
                if (!fs.isFile(path)) {
                    out.add(cmd + ": " + raw + ": No such file or directory");
                    continue;
                }
                out.add(hash(algorithm, readText(path)) + "  " + raw);
            }
        }
        return String.join("\n", out);
    }

    private static String hash(String algorithm, String text) {
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return "";
        }
    }

    private String cmdBase64(List<String> args, String stdin) {
        boolean decode = false;
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (args.get(i).equals("-d") || args.get(i).equals("--decode")) decode = true;
            else files.add(args.get(i));
        }
        String content;
        if (files.isEmpty()) {
            content = stdin == null ? "" : stdin;
        } else {
            String path = normalize(files.get(0));
            if (!fs.isFile(path)) return "base64: " + files.get(0) + ": No such file or directory";
            content = readText(path);
        }
        try {
            if (decode) {
                return new String(Base64.getMimeDecoder().decode(content), StandardCharsets.UTF_8);
            }
            return Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return "base64: invalid input";
        }
    }

    private String cmdHexdump(List<String> args, String stdin) {
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            if (!args.get(i).startsWith("-")) files.add(args.get(i));
        }
        String content;
        if (files.isEmpty()) {
            content = stdin == null ? "" : stdin;
        } else {
            String path = normalize(files.get(0));
            if (!fs.isFile(path)) return "hexdump: " + files.get(0) + ": No such file or directory";
            content = readText(path);
        }
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        for (int off = 0; off < data.length; off += 16) {
            if (off > 0) sb.append('\n');
            sb.append(String.format(Locale.ROOT, "%08x  ", off));
            StringBuilder ascii = new StringBuilder();
            for (int j = 0; j < 16; j++) {
                if (off + j < data.length) {
                    int b = data[off + j] & 0xFF;
                    sb.append(String.format("%02x ", b));
                    ascii.append(b >= 32 && b < 127 ? (char) b : '.');
                } else {
                    sb.append("   ");
                }
                if (j == 7) sb.append(' ');
            }
            sb.append(" |").append(ascii).append('|');
        }
        return sb.length() == 0 ? "" : sb.toString();
    }

    private String cmdCmp(List<String> args) {
        if (args.size() < 3) return "cmp: missing operand";
        String a = normalize(args.get(1));
        String b = normalize(args.get(2));
        if (!fs.isFile(a) || !fs.isFile(b)) return "cmp: can't open file";
        String ca = readText(a);
        String cb = readText(b);
        if (ca.equals(cb)) return null;
        int len = Math.min(ca.length(), cb.length());
        for (int i = 0; i < len; i++) {
            if (ca.charAt(i) != cb.charAt(i)) {
                return args.get(1) + " " + args.get(2) + " differ: char " + (i + 1);
            }
        }
        return args.get(1) + " " + args.get(2) + " differ: size " + ca.length() + " vs " + cb.length();
    }

    private String cmdDiff(List<String> args) {
        List<String> files = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) if (!args.get(i).startsWith("-")) files.add(args.get(i));
        if (files.size() < 2) return "diff: missing operand";
        String a = normalize(files.get(0));
        String b = normalize(files.get(1));
        if (!fs.isFile(a) || !fs.isFile(b)) return "diff: " + (fs.isFile(a) ? files.get(1) : files.get(0)) + ": No such file or directory";
        if (readText(a).equals(readText(b))) return null;
        List<String> la = splitLines(readText(a));
        List<String> lb = splitLines(readText(b));
        int n = la.size(), m = lb.size();
        int[][] lcs = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                lcs[i][j] = la.get(i).equals(lb.get(j)) ? lcs[i + 1][j + 1] + 1
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }
        List<String> out = new ArrayList<>();
        out.add("--- " + files.get(0));
        out.add("+++ " + files.get(1));
        int i = 0, j = 0;
        while (i < n && j < m) {
            if (la.get(i).equals(lb.get(j))) {
                out.add(" " + la.get(i));
                i++;
                j++;
            } else if (lcs[i + 1][j] >= lcs[i][j + 1]) {
                out.add("-" + la.get(i++));
            } else {
                out.add("+" + lb.get(j++));
            }
        }
        while (i < n) out.add("-" + la.get(i++));
        while (j < m) out.add("+" + lb.get(j++));
        return String.join("\n", out);
    }

    private String cmdMktemp(List<String> args) {
        String template = "/tmp/tmp.XXXXXX";
        for (int i = 1; i < args.size(); i++) {
            if (!args.get(i).startsWith("-")) template = args.get(i);
        }
        String path = normalize(template);
        if (path.contains("XXXXXX")) {
            String suffix = Long.toString(System.nanoTime(), 36);
            path = path.replace("XXXXXX", suffix.substring(Math.max(0, suffix.length() - 6)));
        }
        if (!fs.write(path, "")) return "mktemp: failed to create file '" + template + "'";
        return path;
    }

    private String cmdChmod(List<String> args) {
        if (args.size() < 3) return "chmod: missing operand";
        String spec = args.get(1);
        StringBuilder err = new StringBuilder();
        for (int i = 2; i < args.size(); i++) {
            String path = normalize(args.get(i));
            if (!fs.chmod(path, spec)) appendErr(err, "chmod: " + args.get(i) + ": No such file or directory");
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdDd(List<String> args, String stdin) {
        String in = null, out = null;
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("if=")) in = a.substring(3);
            else if (a.startsWith("of=")) out = a.substring(3);
        }
        String content;
        if (in == null) {
            content = stdin == null ? "" : stdin;
        } else {
            String path = normalize(in);
            if (!fs.isFile(path)) return "dd: can't open '" + in + "': No such file or directory";
            content = readText(path);
        }
        if (out == null) return content;
        String path = normalize(out);
        if (!fs.write(path, content)) return "dd: can't open '" + out + "': No such file or directory";
        return null;
    }

    private String cmdEditor(List<String> args, String cmd) {
        if (args.size() < 2) return cmd + ": missing filename";
        String path = normalize(args.get(1));
        if (fs.isDir(path)) return cmd + ": " + args.get(1) + ": Is a directory";
        String parent = DcosFs.parent(path);
        if (parent == null || !fs.isDir(parent)) return cmd + ": " + args.get(1) + ": No such file or directory";
        host.openEditor(path);
        return null;
    }

    // --- system / network ---------------------------------------------------------------------

    private String cmdUname(List<String> args) {
        if (args.size() == 1) return "Linux";
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < args.size(); i++) {
            String opt = args.get(i);
            if (!opt.startsWith("-") || opt.length() < 2) continue;
            for (int k = 1; k < opt.length(); k++) {
                HardwareProfile hw = host.hardware();
                String hn = hw == null || hw.hostname() == null || hw.hostname().isEmpty() ? "dcos" : hw.hostname();
                String token = switch (opt.charAt(k)) {
                    case 'a' -> "Linux " + hn + " " + KERNEL + " #1 SMP PREEMPT_DYNAMIC x86_64 GNU/Linux";
                    case 's' -> "Linux";
                    case 'n' -> hn;
                    case 'r' -> KERNEL;
                    case 'v' -> "#1 SMP PREEMPT_DYNAMIC";
                    case 'm', 'p' -> "x86_64";
                    case 'o' -> "GNU/Linux";
                    default -> null;
                };
                if (token == null) return "uname: invalid option -- '" + opt.charAt(k) + "'";
                if (sb.length() > 0) sb.append(' ');
                sb.append(token);
            }
        }
        return sb.length() == 0 ? "Linux" : sb.toString();
    }

    private String cmdDate(List<String> args) {
        Instant now = Instant.now();
        ZoneId zone = ZoneId.systemDefault();
        if (args.size() > 1 && args.get(1).startsWith("+")) {
            String fmt = args.get(1).substring(1)
                    .replace("%F", "yyyy-MM-dd").replace("%T", "HH:mm:ss")
                    .replace("%Y", "yyyy").replace("%m", "MM").replace("%d", "dd")
                    .replace("%H", "HH").replace("%M", "mm").replace("%S", "ss")
                    .replace("%A", "EEEE").replace("%B", "MMMM").replace("%Z", "zzz").replace("%%", "%");
            try {
                return DateTimeFormatter.ofPattern(fmt, Locale.ENGLISH).format(now.atZone(zone));
            } catch (IllegalArgumentException e) {
                return DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss zzz yyyy", Locale.ENGLISH).format(now.atZone(zone));
            }
        }
        return DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss zzz yyyy", Locale.ENGLISH).format(now.atZone(zone));
    }

    private String cmdUptime() {
        long sec = Math.max(0, (System.currentTimeMillis() - bootMillis) / 1000L);
        String clock = DateTimeFormatter.ofPattern("HH:mm:ss").format(Instant.now().atZone(ZoneId.systemDefault()));
        String up = sec >= 3600 ? (sec / 3600) + ":" + String.format("%02d", (sec % 3600) / 60) : (sec / 60) + " min";
        return " " + clock + " up " + up + ",  1 user,  load average: 0.00, 0.00, 0.00";
    }

    private String cmdFree(List<String> args) {
        HardwareProfile hw = host.hardware();
        long total = Math.max(1024L, hw.memTotalKb());
        long used = hw.memUsedKb();
        long free = hw.memFreeKb();
        long shared = 4096L;
        long buff = hw.memBuffersKb() + hw.memCachedKb();
        long avail = hw.memAvailableKb();
        String header = "              total        used        free      shared  buff/cache   available";
        if (args.contains("-h")) {
            return header + "\n"
                    + String.format(Locale.ROOT, "Mem:     %11s %11s %11s %11s %11s %11s",
                    humanSize(total * 1024L), humanSize(used * 1024L), humanSize(free * 1024L),
                    humanSize(shared * 1024L), humanSize(buff * 1024L), humanSize(avail * 1024L)) + "\n"
                    + "Swap:            0B          0B          0B";
        }
        return header + "\n"
                + String.format(Locale.ROOT, "Mem:     %11d %11d %11d %11d %11d %11d", total, used, free, shared, buff, avail) + "\n"
                + "Swap:             0           0           0";
    }

    private String cmdPs(List<String> args) {
        StringBuilder sb = new StringBuilder("PID   USER     TIME  COMMAND");
        appendPsLine(sb, 1, "/sbin/init");
        appendPsLine(sb, 77, "dcos-agent");
        appendPsLine(sb, shellPid, "/bin/sh");
        for (DcosProcessManager.Proc p : procs.list()) {
            if (p.pid == shellPid) continue;
            appendPsLine(sb, p.pid, p.command);
        }
        return sb.toString();
    }

    private static void appendPsLine(StringBuilder sb, int pid, String command) {
        sb.append('\n').append(String.format(Locale.ROOT, "%5d %-8s %5s %s", pid, "root", "0:00", command));
    }

    private String cmdTop() {
        HardwareProfile hw = host.hardware();
        long used = hw.memUsedKb();
        long free = hw.memFreeKb();
        long buff = hw.memBuffersKb() + hw.memCachedKb();
        StringBuilder sb = new StringBuilder();
        sb.append("CPU: ").append(hw.cpuSockets()).append(" x ").append(hw.cpuModel())
                .append(" (").append(hw.totalThreads()).append(" threads)\n")
                .append("Mem: ").append(humanSize(used * 1024L)).append(" used, ")
                .append(humanSize(free * 1024L)).append(" free, ").append(humanSize(buff * 1024L)).append(" buff/cache\n")
                .append("PID USER      PR  NI VIRT  RES  SHR S %CPU %MEM  TIME+ COMMAND\n");
        appendTopLine(sb, 1, "init");
        appendTopLine(sb, 77, "dcos-agent");
        appendTopLine(sb, shellPid, "sh");
        for (DcosProcessManager.Proc p : procs.list()) {
            if (p.pid == shellPid) continue;
            appendTopLine(sb, p.pid, p.command);
        }
        return sb.toString();
    }

    private static void appendTopLine(StringBuilder sb, int pid, String cmd) {
        sb.append(String.format(Locale.ROOT, "%3d root      20   0 2048  512  256 S  0.0  0.1  0:00 %s", pid, cmd));
        sb.append('\n');
    }

    private String cmdMount() {
        return "/dev/sda1 on / type ext4 (rw,relatime)\n"
                + "proc on /proc type proc (rw,nosuid,nodev,noexec,relatime)\n"
                + "sysfs on /sys type sysfs (rw,nosuid,nodev,noexec,relatime)\n"
                + "tmpfs on /tmp type tmpfs (rw,nosuid,nodev,relatime)";
    }

    private String cmdIfconfig() {
        NetConfig cfg = host.netConfig();
        if (cfg == null) {
            return "eth0      Link encap:Ethernet  HWaddr 02:DC:05:00:00:02\n"
                    + "          UP BROADCAST MULTICAST  MTU:1500  Metric:1\n"
                    + "          RX packets:0 errors:0 dropped:0 overruns:0 frame:0\n"
                    + "          TX packets:0 errors:0 dropped:0 overruns:0 carrier:0\n"
                    + "          no IPv4 address (no LAN/WiFi connection or ISP uplink down)\n\n"
                    + "lo        Link encap:Local Loopback\n"
                    + "          inet addr:127.0.0.1  Mask:255.0.0.0\n"
                    + "          UP LOOPBACK RUNNING  MTU:65536  Metric:1";
        }
        String iface = cfg.iface();
        String encap = cfg.wifi() ? "IEEE 802.11" : "Ethernet";
        String hwaddr = cfg.wifi() ? "02:DC:05:00:00:03" : "02:DC:05:00:00:02";
        return String.format(Locale.ROOT, "%-9s Link encap:%s  HWaddr %s%n", iface, encap, hwaddr)
                + "          inet addr:" + cfg.ipv4() + "  Bcast:" + cfg.broadcast() + "  Mask:" + cfg.netmask() + "\n"
                + "          UP BROADCAST RUNNING MULTICAST  MTU:1500  Metric:1\n"
                + "          RX packets:128 errors:0 dropped:0 overruns:0 frame:0\n"
                + "          TX packets:96 errors:0 dropped:0 overruns:0 carrier:0\n\n"
                + "lo        Link encap:Local Loopback\n"
                + "          inet addr:127.0.0.1  Mask:255.0.0.0\n"
                + "          UP LOOPBACK RUNNING  MTU:65536  Metric:1";
    }

    private String cmdRoute() {
        StringBuilder sb = new StringBuilder("Kernel IP routing table\n"
                + "Destination     Gateway         Genmask         Flags Metric Ref    Use Iface\n");
        NetConfig cfg = host.netConfig();
        if (cfg != null) {
            sb.append(String.format(Locale.ROOT, "%-15s %-15s %-15s UG    0      0        0 %s%n",
                    "0.0.0.0", cfg.gateway(), "0.0.0.0", cfg.iface()));
            sb.append(String.format(Locale.ROOT, "%-15s %-15s %-15s U     0      0        0 %s",
                    cfg.network(), "0.0.0.0", cfg.netmask(), cfg.iface()));
        }
        return sb.toString();
    }

    private String cmdIp(List<String> args) {
        String sub = args.size() > 1 ? args.get(1) : "addr";
        NetConfig cfg = host.netConfig();
        boolean up = cfg != null;
        String state = up ? "UP" : "DOWN";
        String flags = up ? "BROADCAST,MULTICAST,UP,LOWER_UP" : "NO-CARRIER,BROADCAST,MULTICAST,UP";
        String iface = cfg != null ? cfg.iface() : "eth0";
        String linkType = "wlan0".equals(iface) ? "ieee802.11" : "ether";
        String hwaddr = "wlan0".equals(iface) ? "02:dc:05:00:00:03" : "02:dc:05:00:00:02";
        if (sub.equals("link") || sub.equals("l")) {
            return "1: lo: <LOOPBACK,UP,LOWER_UP> mtu 65536 qdisc noqueue state UNKNOWN\n"
                    + "    link/loopback 00:00:00:00:00:00 brd 00:00:00:00:00:00\n"
                    + "2: " + iface + ": <" + flags + "> mtu 1500 qdisc pfifo_fast state " + state + "\n"
                    + "    link/" + linkType + " " + hwaddr + " brd ff:ff:ff:ff:ff:ff";
        }
        if (sub.equals("route") || sub.equals("r")) {
            if (cfg == null) return "ip: RTNETLINK answers: Network is unreachable";
            return "default via " + cfg.gateway() + " dev " + iface + "\n"
                    + cfg.network() + "/" + cfg.prefix() + " dev " + iface + " scope link src " + cfg.ipv4();
        }
        if (!up) {
            return "1: lo: <LOOPBACK,UP,LOWER_UP> mtu 65536 qdisc noqueue state UNKNOWN\n"
                    + "    inet 127.0.0.1/8 scope host lo\n"
                    + "2: eth0: <" + flags + "> mtu 1500 qdisc pfifo_fast state DOWN\n"
                    + "    link/ether 02:dc:05:00:00:02 brd ff:ff:ff:ff:ff:ff\n"
                    + "    (no IPv4 address - connect a LAN cable or use 'wifi connect')";
        }
        return "1: lo: <LOOPBACK,UP,LOWER_UP> mtu 65536 qdisc noqueue state UNKNOWN\n"
                + "    inet 127.0.0.1/8 scope host lo\n"
                + "2: " + iface + ": <" + flags + "> mtu 1500 qdisc pfifo_fast state UP\n"
                + "    link/" + linkType + " " + hwaddr + " brd ff:ff:ff:ff:ff:ff\n"
                + "    inet " + cfg.cidr() + " brd " + cfg.broadcast() + " scope global " + iface;
    }

    private String cmdWifi(List<String> args) {
        String sub = args.size() > 1 ? args.get(1).toLowerCase(Locale.ROOT) : "status";
        return switch (sub) {
            case "scan" -> host.wifiScan();
            case "connect" -> {
                String ssid = "";
                String password = "";
                if (args.size() == 3) {
                    password = args.get(2);
                } else if (args.size() >= 4) {
                    ssid = args.get(2);
                    password = args.get(3);
                }
                yield host.wifiConnect(ssid, password);
            }
            case "disconnect" -> host.wifiDisconnect();
            case "status" -> host.wifiStatus();
            default -> "usage: wifi [scan | connect <ssid> <password> | connect <password> | disconnect | status]";
        };
    }

    private String cmdSsh(List<String> args) {
        int port = 22;
        String target = null;
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if ((a.equals("-p") || a.equals("-P")) && i + 1 < args.size()) {
                try {
                    port = Integer.parseInt(args.get(++i));
                } catch (NumberFormatException e) {
                    return "ssh: invalid port";
                }
            } else if (a.startsWith("-")) {
                // ignore other options
            } else if (target == null) {
                target = a;
            }
        }
        if (target == null) return "usage: ssh [-p PORT] [user@]host";
        String user = "root";
        String hostName = target;
        int at = target.indexOf('@');
        if (at >= 0) {
            user = target.substring(0, at);
            hostName = target.substring(at + 1);
        }
        if (hostName.isEmpty()) return "ssh: hostname cannot be empty";
        if (port < 1 || port > 65535) return "ssh: invalid port";
        host.requestSsh(user, hostName, port);
        return null;
    }

    private void runNslookupAsync(List<String> tokens) {
        if (!host.hasInternet()) {
            host.print(";; connection timed out; no servers could be reached");
            return;
        }
        if (!host.hasRealInternet()) {
            host.print(";; connection timed out; no route to the real Internet (enable Internet transit on a Core Router)");
            return;
        }
        if (tokens.size() < 2) {
            host.print("nslookup: missing host");
            return;
        }
        String name = null;
        for (int i = 1; i < tokens.size(); i++) {
            if (!tokens.get(i).startsWith("-")) name = tokens.get(i);
        }
        if (name == null) {
            host.print("nslookup: missing host");
            return;
        }
        final String query = name;
        NetConfig cfg = host.netConfig();
        final String dns = cfg != null ? cfg.gateway() : "192.168.1.1";
        final long token = beginAsync();
        CompletableFuture.runAsync(() -> {
            String out;
            try {
                InetAddress[] addresses = InetAddress.getAllByName(query);
                StringBuilder sb = new StringBuilder();
                sb.append("Server:    ").append(dns).append("\nAddress:   ").append(dns).append(":53\n\nName:      ").append(query);
                for (InetAddress address : addresses) sb.append("\nAddress:   ").append(address.getHostAddress());
                out = sb.toString();
            } catch (Exception e) {
                out = "** server can't find " + query + ": NXDOMAIN";
            }
            final String result = out;
            host.runLater(() -> {
                if (!asyncCurrent(token)) return;
                try {
                    host.print(result);
                } finally {
                    finishAsync(token);
                }
            });
        });
    }

    private void runPingAsync(List<String> tokens) {
        int count = 4;
        String target = null;
        for (int i = 1; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (t.equals("-c") && i + 1 < tokens.size()) {
                try {
                    count = Math.max(1, Math.min(20, Integer.parseInt(tokens.get(++i))));
                } catch (NumberFormatException ignored) {
                }
            } else if (!t.startsWith("-")) {
                target = t;
            }
        }
        if (target == null) {
            host.print("ping: usage: ping [-c CNT] HOST");
            return;
        }
        final String query = target;
        final int packets = count;

        // Internal DCOS/ISP network: deterministic topology-based latency.
        PingResult sim = host.pingHost(query, packets);
        if (sim != null) {
            if (sim.error() != null) {
                host.print(sim.error());
            } else {
                emitSimulatedPing(query, sim);
            }
            return;
        }
        // External targets: probe the real Internet (real ping binary, TCP fallback).
        if (!host.hasInternet()) {
            host.print("ping: connect: Network is unreachable (no LAN/internet uplink)");
            return;
        }
        if (!host.hasRealInternet()) {
            host.print("ping: connect: Network is unreachable (no route to the real Internet)");
            return;
        }
        emitRealPing(query, packets);
    }

    private void emitSimulatedPing(String query, PingResult sim) {
        NetConfig cfg = host.netConfig();
        final String sourceIp = cfg != null ? cfg.ipv4() : "router";
        final String displayIp = sim.ip();
        final int ttl = sim.ttl();
        final List<Double> rtts = sim.rtts();
        final long token = beginAsync();
        host.print("PING " + query + " (" + displayIp + "): 56 data bytes");
        CompletableFuture.runAsync(() -> {
            long nextSend = System.nanoTime();
            int received = 0;
            double min = Double.POSITIVE_INFINITY, max = 0.0, sum = 0.0;
            for (int i = 0; i < rtts.size(); i++) {
                if (i > 0) sleepUntilNanos(nextSend);
                double rtt = rtts.get(i);
                int seq = i + 1;
                if (rtt >= 0.0) {
                    sleepMillis(rtt);
                    received++;
                    min = Math.min(min, rtt);
                    max = Math.max(max, rtt);
                    sum += rtt;
                    final double shown = rtt;
                    printAsync(token, String.format(Locale.ROOT,
                            "64 bytes from %s: icmp_seq=%d ttl=%d time=%.2f ms", displayIp, seq, ttl, shown));
                } else {
                    printAsync(token, sourceIp + ": icmp_seq=" + seq + " Destination Host Unreachable");
                }
                nextSend += 1_000_000_000L;
            }
            printPingSummary(token, query, rtts.size(), received, min, max, sum);
        });
    }

    private void emitRealPing(String query, int packets) {
        final long token = beginAsync();
        CompletableFuture.runAsync(() -> {
            String ip;
            try {
                InetAddress address = InetAddress.getByName(query);
                ip = address.getHostAddress();
            } catch (Exception e) {
                host.runLater(() -> {
                    if (!asyncCurrent(token)) return;
                    try {
                        host.print("ping: " + query + ": Name or service not known");
                    } finally {
                        finishAsync(token);
                    }
                });
                return;
            }
            final String displayIp = ip;
            printAsync(token, "PING " + query + " (" + displayIp + "): 56 data bytes");
            long nextSend = System.nanoTime();
            int received = 0;
            double min = Double.POSITIVE_INFINITY, max = 0.0, sum = 0.0;
            for (int i = 1; i <= packets; i++) {
                if (i > 1) sleepUntilNanos(nextSend);
                double rtt = measureRealRttMillis(displayIp);
                if (rtt >= 0.0) {
                    received++;
                    min = Math.min(min, rtt);
                    max = Math.max(max, rtt);
                    sum += rtt;
                    final int seq = i;
                    final double shown = rtt;
                    printAsync(token, String.format(Locale.ROOT,
                            "64 bytes from %s: icmp_seq=%d ttl=54 time=%.2f ms", displayIp, seq, shown));
                }
                nextSend += 1_000_000_000L;
            }
            printPingSummary(token, query, packets, received, min, max, sum);
        });
    }

    private void printPingSummary(long token, String query, int transmitted, int received, double min, double max, double sum) {
        final int recv = received;
        final double minF = min, maxF = max, sumF = sum;
        host.runLater(() -> {
            if (!asyncCurrent(token)) return;
            try {
                host.print("");
                host.print("--- " + query + " ping statistics ---");
                int loss = transmitted <= 0 ? 100 : (int) Math.round((transmitted - recv) * 100.0 / transmitted);
                host.print(transmitted + " packets transmitted, " + recv + " packets received, " + loss + "% packet loss");
                if (recv > 0) {
                    host.print(String.format(Locale.ROOT, "rtt min/avg/max/mdev = %.2f/%.2f/%.2f/%.2f ms",
                            minF, sumF / recv, maxF, Math.max(0.01, (maxF - minF) / 4.0)));
                }
            } finally {
                finishAsync(token);
            }
        });
    }

    private static void sleepUntilNanos(long deadlineNanos) {
        while (true) {
            long remaining = deadlineNanos - System.nanoTime();
            if (remaining <= 0) return;
            try {
                Thread.sleep(remaining / 1_000_000L, (int) (remaining % 1_000_000L));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (Thread.currentThread().isInterrupted()) return;
        }
    }

    private static void sleepMillis(double millis) {
        if (millis <= 0.0) return;
        try {
            Thread.sleep(Math.max(1L, Math.round(millis)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Measures one real ICMP RTT using the OS ping utility; falls back to a TCP connect probe. */
    private static double measureRealRttMillis(String ip) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        String[] cmd = windows
                ? new String[]{"ping", "-n", "1", "-w", "2000", ip}
                : new String[]{"ping", "-n", "-c", "1", "-W", "2", ip};
        try {
            Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            if (!process.waitFor(4, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return -1.0;
            }
            String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Matcher time = Pattern.compile("(?i)(?:time|время|temps|zeit|tiempo)\\s*[=<]\\s*([0-9]+(?:[.,][0-9]+)?)\\s*(?:ms|мс)").matcher(text);
            if (time.find()) {
                double v = Double.parseDouble(time.group(1).replace(',', '.'));
                String lower = text.toLowerCase(Locale.ROOT);
                if (time.group().contains("<") || text.contains("время<")) return Math.max(0.1, v * 0.5);
                return v;
            }
            Matcher summary = Pattern.compile("(?i)(?:rtt\\s+min/avg/max(?:/mdev)?\\s*=\\s*|Minimum\\s*=\\s*)([0-9]+(?:[.,][0-9]+)?)").matcher(text);
            if (summary.find()) {
                return Double.parseDouble(summary.group(1).replace(',', '.'));
            }
            return -1.0;
        } catch (Exception e) {
            return measureTcpRttMillis(ip);
        }
    }

    private static double measureTcpRttMillis(String ip) {
        for (int port : new int[]{443, 80, 53}) {
            long start = System.nanoTime();
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress(ip, port), 1200);
                return (System.nanoTime() - start) / 1_000_000.0;
            } catch (SocketTimeoutException e) {
                return -1.0;
            } catch (Exception e) {
                double ms = (System.nanoTime() - start) / 1_000_000.0;
                if (ms < 1200.0) return ms; // connection refused still proves the host RTT
            }
        }
        return -1.0;
    }

    private String cmdNvidiaSmi() {
        HardwareProfile hw = host.hardware();
        if (hw == null || hw.gpuCount() <= 0) {
            return "nvidia-smi: NVIDIA-SMI has failed because it couldn't communicate with the NVIDIA driver.\n"
                    + "Make sure that the latest NVIDIA driver is installed and running.\n\n"
                    + "No devices were found";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("+-----------------------------------------------------------------------------+\n");
        sb.append("| NVIDIA-SMI 550.54.15              Driver Version: 550.54.15     CUDA Version: 12.4     |\n");
        sb.append("|-------------------------------+----------------------+----------------------+\n");
        sb.append("| GPU  Name        Persistence-M| Bus-Id        Disp.A | Volatile Uncorr. ECC |\n");
        sb.append("| Fan  Temp  Perf  Pwr:Usage/Cap|         Memory-Usage | GPU-Util  Compute M. |\n");
        sb.append("|===============================+======================+======================|\n");
        String name = hw.gpuModel() == null || hw.gpuModel().isEmpty() ? "NVIDIA GPU" : hw.gpuModel();
        int totalMiB = 94 * 1024;
        for (int i = 0; i < hw.gpuCount(); i++) {
            int seed = (hw.hostname() + "#" + i).hashCode();
            int temp = 32 + Math.floorMod(seed, 20);
            int usedW = 55 + Math.floorMod(seed >>> 3, 150);
            int memUsed = 512 + Math.floorMod(seed >>> 5, 6144);
            int util = Math.floorMod(seed >>> 7, 65);
            sb.append(String.format(Locale.ROOT,
                    "| %3d  %-19s  Off | %08X:%02X:00.0 Off |                    0 |\n",
                    i, name, 0, i + 1));
            sb.append(String.format(Locale.ROOT,
                    "| N/A   %2dC    P0   %3dW / 350W | %5dMiB / %5dMiB |     %2d%%      Default |\n",
                    temp, usedW, memUsed, totalMiB, util));
            sb.append("+-------------------------------+----------------------+----------------------+\n");
        }
        sb.append("| Processes:                                                                  |\n");
        sb.append("|  GPU   GI   CI        PID   Type   Process name                  GPU Memory |\n");
        sb.append("|        ID   ID                                                   Usage      |\n");
        sb.append("|=============================================================================|\n");
        sb.append("|  No running processes found                                                 |\n");
        sb.append("+-----------------------------------------------------------------------------+");
        return sb.toString();
    }

    private String cmdWget(List<String> args) {
        if (!host.hasInternet()) return "wget: network is unreachable (no LAN/internet uplink)";
        if (!host.hasRealInternet()) return "wget: network is unreachable (no transit to the real Internet)";
        String outFile = null;
        String url = null;
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("-O") && i + 1 < args.size()) outFile = args.get(++i);
            else if (!a.startsWith("-")) url = a;
        }
        if (url == null) return "wget: missing URL";
        String host = url;
        int scheme = url.indexOf("://");
        if (scheme >= 0) host = url.substring(scheme + 3);
        int slash = host.indexOf('/');
        String pathPart = "";
        if (slash >= 0) {
            pathPart = host.substring(slash);
            host = host.substring(0, slash);
        }
        String ip = host.equals("dcos") || host.equals("localhost") ? "127.0.0.1" : "93.184.216.34";
        String body = "<!DOCTYPE html>\n<html><head><title>DCOS</title></head>\n<body><h1>DCOS web mirror</h1>\n"
                + "<p>" + url + "</p></body></html>\n";
        String target = outFile;
        if (target == null) {
            String name = pathPart.isEmpty() || pathPart.equals("/") ? "index.html" : base(pathPart);
            target = name;
        }
        if (target.equals("-")) return body;
        String path = normalize(target);
        if (!fs.write(path, body)) return "wget: can't open '" + target + "': No such file or directory";
        return "Connecting to " + host + " (" + ip + ")\n"
                + "saving to: '" + target + "'\n\n"
                + "'" + target + "' saved [" + body.getBytes(StandardCharsets.UTF_8).length + "/" + body.getBytes(StandardCharsets.UTF_8).length + "]";
    }

    private String cmdEnv(List<String> args, boolean printenv) {
        if (printenv && args.size() > 1) {
            String v = env.get(args.get(1));
            return v;
        }
        List<String> keys = new ArrayList<>(env.keySet());
        Collections.sort(keys);
        List<String> out = new ArrayList<>();
        for (String k : keys) out.add(k + "=" + env.get(k));
        return String.join("\n", out);
    }

    private String cmdExport(List<String> args) {
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            int eq = a.indexOf('=');
            if (eq > 0) env.put(a.substring(0, eq), a.substring(eq + 1));
        }
        return null;
    }

    private String cmdUnset(List<String> args) {
        for (int i = 1; i < args.size(); i++) env.remove(args.get(i));
        return null;
    }

    private String cmdWhich(List<String> args) {
        List<String> out = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (APPLETS.contains(a)) out.add("/bin/" + a);
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String cmdType(List<String> args) {
        if (args.size() < 2) return "type: missing operand";
        String a = args.get(1);
        if (APPLETS.contains(a)) return a + " is /bin/" + a;
        return "sh: type: " + a + ": not found";
    }

    private String cmdHistory() {
        List<String> hist = host.history();
        List<String> out = new ArrayList<>();
        for (int i = 0; i < hist.size(); i++) {
            out.add(String.format(Locale.ROOT, "%5d  %s", i + 1, hist.get(i)));
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String cmdYes() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 64; i++) {
            if (i > 0) sb.append('\n');
            sb.append("y");
        }
        return sb.toString();
    }

    private String cmdSeq(List<String> args) {
        List<Double> nums = new ArrayList<>();
        for (int i = 1; i < args.size(); i++) {
            try {
                nums.add(Double.parseDouble(args.get(i)));
            } catch (NumberFormatException ignored) {
            }
        }
        if (nums.isEmpty()) return "seq: missing operand";
        double first = 1, inc = 1, last = 1;
        if (nums.size() == 1) last = nums.get(0);
        else if (nums.size() == 2) {
            first = nums.get(0);
            last = nums.get(1);
        } else {
            first = nums.get(0);
            inc = nums.get(1);
            last = nums.get(2);
        }
        if (inc == 0) return "seq: invalid stepping";
        List<String> out = new ArrayList<>();
        for (double v = first; (inc > 0 ? v <= last + 1e-9 : v >= last - 1e-9) && out.size() < 10000; v += inc) {
            if (v == Math.rint(v)) out.add(Long.toString(Math.round(v)));
            else out.add(Double.toString(v));
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String cmdExpr(List<String> args) {
        if (args.size() < 4) return "";
        try {
            long a = Long.parseLong(args.get(1));
            String op = args.get(2);
            long b = Long.parseLong(args.get(3));
            long result = switch (op) {
                case "+" -> a + b;
                case "-" -> a - b;
                case "*" -> a * b;
                case "/" -> b == 0 ? 0 : a / b;
                case "%" -> b == 0 ? 0 : a % b;
                default -> 0;
            };
            return Long.toString(result);
        } catch (NumberFormatException e) {
            return "expr: non-integer argument";
        }
    }

    // --- dcllm: local LLM runtime -------------------------------------------------------------

    private void runDcllm(List<String> tokens) {
        String sub = tokens.size() < 2 ? "help" : tokens.get(1);
        if (sub.equals("help") || sub.equals("--help") || sub.equals("-h")) {
            host.print("Usage: dcllm run <owner/model>   download from Hugging Face and start interactive chat");
            host.print("       dcllm list                 list downloaded models");
            host.print("       dcllm clean                remove all downloaded models");
            host.print("Chat commands: /clear - reset context, /exit - close chat");
            return;
        }
        if (sub.equals("clean")) {
            if (!fs.exists(DcosLlm.CACHE_ROOT)) {
                host.print("dcllm: no cached models");
                return;
            }
            DcosLlm.clean(fs);
            host.print("dcllm: removed all cached models");
            return;
        }
        if (sub.equals("list")) {
            List<String> models = DcosLlm.listModels(fs);
            if (models.isEmpty()) {
                host.print("dcllm: no downloaded models");
            } else {
                for (String m : models) host.print(m);
            }
            return;
        }
        if (!sub.equals("run")) {
            host.print("dcllm: unknown command '" + sub + "' (try 'dcllm help')");
            return;
        }
        if (tokens.size() < 3) {
            host.print("dcllm: missing model name (usage: dcllm run <owner/model>)");
            return;
        }
        String repo = tokens.get(2);
        try {
            DcosLlm.validateRepo(repo);
        } catch (DcosLlm.LlmException e) {
            host.print("dcllm: " + e.getMessage());
            return;
        }
        boolean cached = DcosLlm.isCached(fs, repo);
        if (!cached) {
            if (!host.hasInternet()) {
                host.print("dcllm: network is unreachable (no ISP uplink)");
                return;
            }
            if (!host.hasRealInternet()) {
                host.print("dcllm: no route to the real Internet (enable Internet transit on a reachable Core Router)");
                return;
            }
        }
        if (activeChat != null) {
            host.print("dcllm: a chat is already open");
            return;
        }
        final ChatSession session = new ChatSession(repo);
        activeChat = session;
        final String commandLine = "dcllm run " + repo;
        procs.spawn(commandLine, owner, false, p -> {
            chatWorker = Thread.currentThread();
            java.util.function.Consumer<String> out = text -> {
                if (text == null) return;
                host.runLater(() -> {
                    if (!disposed) host.print(text);
                });
            };
            try {
                out.accept("dcllm: preparing " + repo + " ...");
                DcosLlm.ensureModel(fs, repo, DcosConfig.maxModelSizeB(), host.simulatedWanLimitMbps(), out);
                out.accept("dcllm: loading model into memory ...");
                DcosLlm.ChatEngine engine = DcosLlm.loadChat(fs, repo);
                if (disposed) return;
                out.accept("dcllm: ready (" + repo + ", context " + engine.maxContext() + " tokens)");
                out.accept("dcllm: type /clear to clear context, /exit to close chat");
                while (!disposed && activeChat == session) {
                    chatReady(session);
                    String line;
                    try {
                        line = session.queue.take();
                    } catch (InterruptedException e) {
                        if (disposed) break;
                        out.accept("^C");
                        continue;
                    }
                    String trimmed = line == null ? "" : line.trim();
                    if (trimmed.equals("/exit")) {
                        out.accept("dcllm: chat closed");
                        break;
                    }
                    if (trimmed.equals("/clear")) {
                        engine.clearContext();
                        out.accept("dcllm: context cleared");
                        continue;
                    }
                    if (trimmed.equals("/help")) {
                        out.accept("dcllm: /clear - clear context, /exit - close chat");
                        continue;
                    }
                    if (trimmed.isEmpty()) continue;
                    if (engine.contextTokens() + engine.countTokens(trimmed) + 80 > engine.maxContext()) {
                        engine.clearContext();
                        out.accept("dcllm: context window full - context cleared");
                    }
                    try {
                        String reply = engine.respond(trimmed);
                        out.accept("assistant> " + (reply.isEmpty() ? "(empty response)" : reply));
                    } catch (InterruptedException ie) {
                        engine.clearContext();
                        if (disposed) break;
                        out.accept("^C (generation interrupted, context cleared)");
                    }
                }
            } catch (DcosLlm.LlmException e) {
                out.accept("dcllm: " + e.getMessage());
            } catch (InterruptedException e) {
                if (!disposed) out.accept("dcllm: interrupted");
            } catch (Throwable t) {
                if (!disposed) out.accept("dcllm: error: " + t);
            } finally {
                procs.retire(p);
                final Thread workerThread = Thread.currentThread();
                host.runLater(() -> {
                    if (activeChat == session) activeChat = null;
                    if (chatWorker == workerThread) chatWorker = null;
                    host.refresh();
                });
            }
        });
    }

    // --- real HTTP curl -----------------------------------------------------------------------

    private void runCurlAsync(List<String> tokens) {
        if (!host.hasInternet()) {
            host.print("curl: (7) Failed to connect: network is unreachable (no ISP uplink)");
            return;
        }
        if (!host.hasRealInternet()) {
            host.print("curl: (7) Failed to connect: no route to the real Internet (enable Internet transit on a reachable Core Router)");
            return;
        }
        boolean head = false;
        boolean includeHeaders = false;
        boolean follow = false;
        String outFile = null;
        List<String> headers = new ArrayList<>();
        String method = null;
        String data = null;
        int timeout = 8;
        String url = null;
        for (int i = 1; i < tokens.size(); i++) {
            String t = tokens.get(i);
            switch (t) {
                case "-I" -> head = true;
                case "-i" -> includeHeaders = true;
                case "-L" -> follow = true;
                case "-s", "-S", "--compressed", "-k" -> {
                }
                case "-o" -> {
                    if (i + 1 < tokens.size()) outFile = tokens.get(++i);
                }
                case "-H" -> {
                    if (i + 1 < tokens.size()) headers.add(tokens.get(++i));
                }
                case "-X", "--request" -> {
                    if (i + 1 < tokens.size()) method = tokens.get(++i);
                }
                case "-d", "--data", "--data-raw", "--data-binary" -> {
                    if (i + 1 < tokens.size()) data = tokens.get(++i);
                }
                case "-m", "--max-time" -> {
                    if (i + 1 < tokens.size()) {
                        try {
                            timeout = Math.max(1, Math.min(30, Integer.parseInt(tokens.get(++i))));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                default -> {
                    if (!t.startsWith("-") && url == null) url = t;
                }
            }
        }
        if (url == null) {
            host.print("curl: no URL specified");
            return;
        }
        String finalUrl = url;
        if (!finalUrl.contains("://")) {
            String hostPart = finalUrl.split("/")[0];
            boolean ip = Ipv4Util.parseIp(hostPart) >= 0 || hostPart.equals("localhost") || hostPart.startsWith("[");
            finalUrl = (ip ? "http://" : "https://") + finalUrl;
        }
        final String reqUrl = finalUrl;
        final boolean fHead = head;
        final boolean fInclude = includeHeaders;
        final boolean fFollow = follow;
        final List<String> fHeaders = new ArrayList<>(headers);
        final String fMethod = method;
        final String fData = data;
        final int fTimeout = timeout;
        final String fOutFile = outFile;
        final String outPath = outFile != null && !outFile.equals("-") ? normalize(outFile) : null;
        final long token = beginAsync();
        CompletableFuture.runAsync(() -> {
            String result;
            try {
                HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(fTimeout))
                        .followRedirects(fFollow ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER)
                        .build();
                HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(reqUrl)).timeout(Duration.ofSeconds(fTimeout));
                String m = fMethod != null ? fMethod.toUpperCase(Locale.ROOT)
                        : (fData != null ? "POST" : (fHead ? "HEAD" : "GET"));
                if (fData != null) rb.method(m, HttpRequest.BodyPublishers.ofString(fData));
                else if (m.equals("GET")) rb.GET();
                else rb.method(m, HttpRequest.BodyPublishers.noBody());
                rb.header("User-Agent", "DCOS-curl/1.0");
                rb.header("Accept", "*/*");
                for (String h : fHeaders) {
                    int c = h.indexOf(':');
                    if (c > 0) rb.header(h.substring(0, c).trim(), h.substring(c + 1).trim());
                }
                HttpResponse<InputStream> resp = client.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
                StringBuilder body = new StringBuilder();
                int total = 0;
                boolean truncated = false;
                try (InputStream in = resp.body()) {
                    byte[] buf = new byte[8192];
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        if (total + r > 262144) {
                            int allow = 262144 - total;
                            if (allow > 0) body.append(new String(buf, 0, allow, StandardCharsets.UTF_8));
                            total = 262144;
                            truncated = true;
                            break;
                        }
                        body.append(new String(buf, 0, r, StandardCharsets.UTF_8));
                        total += r;
                    }
                }
                StringBuilder headOut = new StringBuilder();
                if (fHead || fInclude) {
                    headOut.append("HTTP/").append(resp.version() == HttpClient.Version.HTTP_2 ? "2" : "1.1")
                            .append(' ').append(resp.statusCode()).append('\n');
                    resp.headers().map().forEach((k, vals) -> {
                        if (k.startsWith(":")) return;
                        for (String v : vals) headOut.append(k).append(": ").append(v).append('\n');
                    });
                    if (!fHead) headOut.append('\n');
                }
                if (!fHead && outPath != null) {
                    String bodyText = body.toString();
                    if (truncated) bodyText += "\n[truncated at 256 KiB]";
                    final String saved = bodyText;
                    final int savedBytes = total;
                    host.runLater(() -> {
                        if (!asyncCurrent(token)) return;
                        try {
                            if (DcosFs.get().write(outPath, saved)) host.print("saved " + savedBytes + " bytes to " + fOutFile);
                            else host.print("curl: can't write file " + fOutFile);
                        } finally {
                            finishAsync(token);
                        }
                    });
                    return;
                }
                if (fHead) {
                    result = headOut.toString();
                } else {
                    String bodyText = body.toString();
                    if (truncated) bodyText += "\n[truncated at 256 KiB]";
                    result = headOut + bodyText;
                }
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                result = "curl: (" + e.getClass().getSimpleName() + ") " + msg;
            }
            String finalResult = result;
            host.runLater(() -> {
                if (!asyncCurrent(token)) return;
                try {
                    host.print(finalResult);
                } finally {
                    finishAsync(token);
                }
            });
        });
    }

    // --- scripts, jobs and process table -----------------------------------------------------

    private interface LineSink {
        void accept(String line, boolean newline);

        default void finish() {}

        default void text(String text) {
            if (text == null) return;
            String t = text;
            if (t.endsWith("\n")) t = t.substring(0, t.length() - 1);
            int start = 0;
            for (int i = 0; i <= t.length(); i++) {
                if (i == t.length() || t.charAt(i) == '\n') {
                    accept(t.substring(start, i), true);
                    start = i + 1;
                }
            }
        }
    }

    private final class TerminalSink implements LineSink {
        private final java.util.function.BooleanSupplier alive;

        TerminalSink(java.util.function.BooleanSupplier alive) {
            this.alive = alive;
        }

        @Override
        public void accept(String line, boolean newline) {
            if (!alive.getAsBoolean()) return;
            host.runLater(() -> {
                if (alive.getAsBoolean()) host.print(line);
            });
        }
    }

    private final class RedirectSink implements LineSink {
        private final String path;
        private final String display;
        private final boolean append;
        private final java.util.function.BooleanSupplier alive;
        private final StringBuilder sb = new StringBuilder();

        RedirectSink(String path, String display, boolean append, java.util.function.BooleanSupplier alive) {
            this.path = path;
            this.display = display;
            this.append = append;
            this.alive = alive;
        }

        @Override
        public void accept(String line, boolean newline) {
            if (!alive.getAsBoolean()) return;
            sb.append(line);
            if (newline) sb.append('\n');
        }

        @Override
        public void finish() {
            if (!alive.getAsBoolean()) return;
            String content = sb.toString();
            host.runLater(() -> {
                boolean ok = append ? fs.append(path, content) : fs.write(path, content);
                if (!ok) host.print("sh: can't create " + display + ": No such file or directory");
            });
        }
    }

    private final class ShellPyEnv implements PyEnv {
        private final LineSink outSink;
        private final LineSink errSink;
        private final Function<String, String> inputReader;
        private final boolean terminalInput;
        private final StringBuilder pendingOut = new StringBuilder();
        private final StringBuilder pendingErr = new StringBuilder();

        ShellPyEnv(LineSink outSink, LineSink errSink, Function<String, String> inputReader, boolean terminalInput) {
            this.outSink = outSink;
            this.errSink = errSink;
            this.inputReader = inputReader;
            this.terminalInput = terminalInput;
        }

        private void append(StringBuilder b, LineSink sink, String text) {
            if (text == null) return;
            b.append(text);
            int idx;
            while ((idx = b.indexOf("\n")) >= 0) {
                String line = b.substring(0, idx);
                b.delete(0, idx + 1);
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                sink.accept(line, true);
            }
        }

        private void flushPending(StringBuilder b, LineSink sink) {
            if (b.length() > 0) {
                String line = b.toString();
                b.setLength(0);
                if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                sink.accept(line, false);
            }
        }

        @Override
        public synchronized void write(String text, boolean error) {
            if (error) append(pendingErr, errSink, text);
            else append(pendingOut, outSink, text);
        }

        @Override
        public synchronized void flush() {
            flushPending(pendingOut, outSink);
            flushPending(pendingErr, errSink);
        }

        @Override
        public String readLine(String prompt) {
            String pending;
            synchronized (this) {
                pending = pendingOut.toString();
                pendingOut.setLength(0);
            }
            if (!terminalInput) {
                if (!pending.isEmpty()) outSink.accept(pending, false);
                return inputReader == null ? null : inputReader.apply(prompt);
            }
            String display = !pending.isEmpty() ? pending : (prompt == null ? "" : prompt);
            try {
                return host.readLine(display).get();
            } catch (java.util.concurrent.CancellationException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            } catch (java.util.concurrent.ExecutionException e) {
                if (e.getCause() instanceof InterruptedException) Thread.currentThread().interrupt();
                return null;
            }
        }

        @Override public String cwd() { return DcosShell.this.cwd; }

        @Override
        public void setCwd(String path) {
            prevCwd = DcosShell.this.cwd;
            DcosShell.this.cwd = path;
        }

        @Override
        public String normalize(String path) {
            return DcosFs.normalize(DcosShell.this.cwd, path);
        }

        @Override public String readFile(String absPath) { return readText(absPath); }

        @Override public boolean writeFile(String absPath, String content) { return fs.write(absPath, content); }

        @Override public boolean appendFile(String absPath, String content) { return fs.append(absPath, content); }

        @Override public boolean exists(String absPath) { return fs.exists(absPath); }

        @Override public boolean isFile(String absPath) { return fs.isFile(absPath); }

        @Override public boolean isDir(String absPath) { return fs.isDir(absPath); }

        @Override public boolean mkdir(String absPath, boolean parents) { return fs.mkdir(absPath, parents); }

        @Override public boolean remove(String absPath, boolean recursive) { return fs.remove(absPath, recursive); }

        @Override public boolean rmdir(String absPath) { return fs.rmdir(absPath); }

        @Override public boolean rename(String src, String dst) { return fs.move(src, dst); }

        @Override public List<String> listDir(String absPath) { return fs.list(absPath); }

        @Override public long fileSize(String absPath) { return fs.size(absPath); }

        @Override
        public String hostname() {
            String h = DcosShell.this.env.get("HOSTNAME");
            return h == null || h.isEmpty() ? "dcos" : h;
        }

        @Override
        public String user() {
            String u = DcosShell.this.env.get("USER");
            return u == null || u.isEmpty() ? "root" : u;
        }

        @Override
        public String home() {
            String h = DcosShell.this.env.get("HOME");
            return h == null || h.isEmpty() ? "/root" : h;
        }

        @Override public String getenv(String name) { return DcosShell.this.env.get(name); }

        @Override public void setenv(String name, String value) { DcosShell.this.env.put(name, value); }

        @Override public Map<String, String> environ() { return DcosShell.this.env; }

        @Override public boolean interactive() { return terminalInput; }
    }

    private interface ScriptSession {
        String prompt();

        void feed(String line);

        void cancel();

        boolean exited();

        default void close() {}
    }

    private static final class ScriptSpec {
        boolean python;
        boolean repl;
        String error;
        String info;
        String source;
        String filename;
        String chunkName;
        String arg0;
        boolean readStdinSource;
        final List<String> restArgs = new ArrayList<>();
    }

    private static String joinArgs(List<String> args) {
        StringBuilder sb = new StringBuilder();
        for (String a : args) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a);
        }
        return sb.toString();
    }

    private static Function<String, String> linesReader(String content) {
        List<String> lines = new ArrayList<>();
        if (content != null && !content.isEmpty()) {
            String[] parts = content.split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i == parts.length - 1 && parts[i].isEmpty()) break;
                String p = parts[i];
                if (p.endsWith("\r")) p = p.substring(0, p.length() - 1);
                lines.add(p);
            }
        }
        final int[] idx = {0};
        return prompt -> idx[0] < lines.size() ? lines.get(idx[0]++) : null;
    }

    private ScriptSpec parsePython(List<String> args) {
        ScriptSpec spec = new ScriptSpec();
        spec.python = true;
        int i = 1;
        while (i < args.size()) {
            String a = args.get(i);
            if (a.equals("-c")) {
                i++;
                if (i >= args.size()) {
                    spec.error = "python: Argument expected for the -c option";
                    return spec;
                }
                spec.source = args.get(i++);
                spec.filename = "<string>";
                spec.arg0 = "-c";
                spec.restArgs.addAll(args.subList(i, args.size()));
                return spec;
            }
            if (a.equals("-m")) {
                i++;
                if (i >= args.size()) {
                    spec.error = "python: Argument expected for the -m option";
                    return spec;
                }
                String module = args.get(i++);
                String path = resolveModuleFile(module);
                if (path == null) {
                    spec.error = "python: No module named " + module;
                    return spec;
                }
                String content = fs.read(path);
                if (content == null) {
                    spec.error = "python: No module named " + module;
                    return spec;
                }
                spec.source = content;
                spec.filename = path;
                spec.arg0 = path;
                spec.restArgs.addAll(args.subList(i, args.size()));
                return spec;
            }
            if (a.equals("-V") || a.equals("--version")) {
                spec.info = "Python 3.12.0";
                return spec;
            }
            if (a.equals("-h") || a.equals("--help")) {
                spec.info = "usage: python [-c command | -m module | script] [args]\nDCOS Python 3.12.0 (built-in interpreter)";
                return spec;
            }
            if (a.equals("-i")) {
                i++;
                continue;
            }
            if (a.equals("-W") || a.equals("-X")) {
                i += 2;
                continue;
            }
            if (a.startsWith("-") && a.length() > 1 && !a.equals("-")) {
                if (a.matches("-[quBEsSOO]+")) {
                    i++;
                    continue;
                }
                spec.error = "python: unrecognized option '" + a + "'";
                return spec;
            }
            if (a.equals("-")) {
                spec.readStdinSource = true;
                spec.filename = "<stdin>";
                spec.arg0 = "-";
                spec.restArgs.addAll(args.subList(i + 1, args.size()));
                return spec;
            }
            String raw = a;
            String path = normalize(raw);
            if (!fs.isFile(path)) {
                spec.error = fs.isDir(path)
                        ? "python: can't open file '" + raw + "': [Errno 21] Is a directory"
                        : "python: can't open file '" + raw + "': [Errno 2] No such file or directory";
                return spec;
            }
            spec.source = fs.read(path);
            if (spec.source == null) spec.source = "";
            spec.filename = path;
            spec.arg0 = raw;
            spec.restArgs.addAll(args.subList(i + 1, args.size()));
            return spec;
        }
        spec.repl = true;
        return spec;
    }

    private String resolveModuleFile(String module) {
        String rel = module.replace('.', '/');
        List<String> roots = new ArrayList<>();
        roots.add(cwd);
        roots.add("/usr/lib/python3");
        roots.add("/usr/lib/python3.12");
        roots.add("/usr/local/lib/python3.12");
        roots.add("/root");
        roots.add("/tmp");
        for (String root : roots) {
            String p = DcosFs.normalize(root, rel + ".py");
            if (fs.isFile(p)) return p;
            String pkg = DcosFs.normalize(root, rel + "/__init__.py");
            if (fs.isFile(pkg)) return pkg;
        }
        return null;
    }

    private static String luaQuote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    private ScriptSpec parseLua(List<String> args) {
        ScriptSpec spec = new ScriptSpec();
        spec.python = false;
        List<String> pre = new ArrayList<>();
        int i = 1;
        while (i < args.size()) {
            String a = args.get(i);
            if (a.equals("-v") || a.equals("-V")) {
                spec.info = "Lua 5.2 (DCOS, LuaJ)";
                return spec;
            }
            if (a.equals("-e")) {
                i++;
                if (i >= args.size()) {
                    spec.error = "lua: '-e' needs argument";
                    return spec;
                }
                pre.add(args.get(i++));
                continue;
            }
            if (a.equals("-l")) {
                i++;
                if (i >= args.size()) {
                    spec.error = "lua: '-l' needs argument";
                    return spec;
                }
                pre.add("require(" + luaQuote(args.get(i++)) + ")");
                continue;
            }
            if (a.equals("--")) {
                i++;
                break;
            }
            if (a.equals("-")) {
                spec.readStdinSource = true;
                spec.filename = "stdin";
                spec.chunkName = "=stdin";
                spec.arg0 = "stdin";
                spec.restArgs.addAll(args.subList(i + 1, args.size()));
                String prefix = String.join("\n", pre);
                if (!prefix.isEmpty()) spec.source = prefix + "\n";
                return spec;
            }
            if (a.startsWith("-") && a.length() > 1) {
                spec.error = "lua: unrecognized option '" + a + "'";
                return spec;
            }
            break;
        }
        String script = i < args.size() ? args.get(i) : null;
        List<String> rest = script == null ? new ArrayList<>(args.subList(i, args.size()))
                : new ArrayList<>(args.subList(i + 1, args.size()));
        if (script == null) {
            if (pre.isEmpty()) {
                spec.repl = true;
                return spec;
            }
            spec.source = String.join("\n", pre);
            spec.filename = "(command line)";
            spec.chunkName = "=(command line)";
            spec.arg0 = "lua";
            spec.restArgs.addAll(rest);
            return spec;
        }
        String path = normalize(script);
        if (!fs.isFile(path)) {
            spec.error = "lua: cannot open " + script + ": No such file or directory";
            return spec;
        }
        String content = fs.read(path);
        if (content == null) content = "";
        String prefix = pre.isEmpty() ? "" : String.join("\n", pre) + "\n";
        spec.source = prefix + content;
        spec.filename = script;
        spec.chunkName = "@" + script;
        spec.arg0 = script;
        spec.restArgs.addAll(rest);
        return spec;
    }

    private void startRepl(boolean lua) {
        LineSink term = new TerminalSink(() -> !disposed);
        ShellPyEnv pyEnv = new ShellPyEnv(term, term, null, true);
        if (!lua) {
            DcosPython py = new DcosPython(pyEnv);
            DcosPython.Repl repl = py.createRepl();
            activeRepl = new ScriptSession() {
                @Override public String prompt() { return repl.prompt(); }
                @Override public void feed(String line) {
                    repl.feed(line);
                    if (repl.exited() && repl.lastExitCode() != 0) {
                        // exit code is preserved for the caller; interactive exit just returns to sh
                    }
                }
                @Override public void cancel() { repl.cancel(); }
                @Override public boolean exited() { return repl.exited(); }
                @Override public void close() { repl.close(); }
            };
        } else {
            DcosLua luaEngine = new DcosLua(pyEnv);
            DcosLua.Repl repl = luaEngine.createRepl();
            activeRepl = new ScriptSession() {
                @Override public String prompt() { return repl.prompt(); }
                @Override public void feed(String line) { repl.feed(line); }
                @Override public void cancel() { repl.cancel(); }
                @Override public boolean exited() { return repl.exited(); }
                @Override public void close() { luaEngine.close(); }
            };
        }
    }

    private boolean launchScript(Command cmd, String head, boolean background) {
        ScriptSpec spec = head.equals("lua") ? parseLua(cmd.args) : parsePython(cmd.args);
        String lang = spec.python ? "python" : "lua";
        if (spec.error != null) {
            emit(spec.error);
            return true;
        }
        if (spec.info != null) {
            emit(spec.info);
            return true;
        }
        if (spec.repl) {
            if (background) {
                emit(lang + ": no script specified");
                return true;
            }
            startRepl(!spec.python);
            return true;
        }
        if (spec.readStdinSource) {
            if (cmd.inFile == null) {
                emit(lang + ": can't read program from terminal; use a file or -" + (spec.python ? "c" : "e"));
                return true;
            }
            String path = normalize(cmd.inFile);
            String content = readText(path);
            if (content == null) {
                emit("sh: " + cmd.inFile + ": No such file or directory");
                return true;
            }
            if (spec.source == null) spec.source = content;
        }
        if (spec.source == null) {
            emit(lang + ": no source");
            return true;
        }
        Function<String, String> inputReader = null;
        boolean terminalInput = false;
        if (cmd.inFile != null) {
            String path = normalize(cmd.inFile);
            String content = readText(path);
            if (content == null) {
                emit("sh: can't open " + cmd.inFile + ": No such file or directory");
                return true;
            }
            inputReader = linesReader(content);
        } else if (!background) {
            terminalInput = true;
        }
        String outPath = null;
        if (cmd.outFile != null) {
            outPath = normalize(cmd.outFile);
            String parent = DcosFs.parent(outPath);
            if (parent == null || !fs.isDir(parent)) {
                emit("sh: can't create " + cmd.outFile + ": No such file or directory");
                return true;
            }
        }
        final String redirectPath = outPath;
        final String redirectRaw = cmd.outFile;
        final boolean append = cmd.append;
        final Function<String, String> finput = inputReader;
        final boolean fterminal = terminalInput;
        final ScriptSpec fspec = spec;
        final String commandLine = joinArgs(cmd.args);
        final int jobId = background ? procs.nextJobId() : -1;
        DcosProcessManager.Proc proc = procs.spawn(commandLine, owner, background, p -> {
            LineSink term = new TerminalSink(() -> !disposed && !p.killed);
            LineSink out = redirectPath != null
                    ? new RedirectSink(redirectPath, redirectRaw, append, () -> !disposed && !p.killed)
                    : term;
            ShellPyEnv pyEnv = new ShellPyEnv(out, term, finput, fterminal);
            ScriptResourceManager.Lease lease = attachResources();
            int code = 0;
            try {
                if (fspec.python) {
                    DcosPython py = new DcosPython(pyEnv);
                    List<String> argv = new ArrayList<>();
                    argv.add(fspec.arg0 == null ? "-c" : fspec.arg0);
                    argv.addAll(fspec.restArgs);
                    code = py.runScript(fspec.source, fspec.filename == null ? "<string>" : fspec.filename, argv);
                } else {
                    DcosLua lua = new DcosLua(pyEnv);
                    code = lua.runSource(fspec.source, fspec.chunkName == null ? "=(command line)" : fspec.chunkName, fspec.restArgs);
                }
            } catch (ScriptResourceManager.ResourceLimitExceeded ignored) {
            } catch (Throwable t) {
                if (!p.killed && !disposed) {
                    pyEnv.write((fspec.python ? "python" : "lua") + ": internal error: " + t + "\n", true);
                }
            } finally {
                ScriptResourceManager.detach(lease);
                pyEnv.flush();
                out.finish();
                term.finish();
            }
            host.runLater(() -> finishJob(p, jobId, background, commandLine));
        });
        if (background) host.print("[" + jobId + "] " + proc.pid);
        else {
            busy = true;
            foregroundProc = proc;
        }
        return true;
    }

    private double parseSleepSeconds(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT);
        double mult = 1.0;
        if (s.endsWith("ms")) { mult = 0.001; s = s.substring(0, s.length() - 2); }
        else if (s.endsWith("s")) { s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("m")) { mult = 60.0; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("h")) { mult = 3600.0; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("d")) { mult = 86400.0; s = s.substring(0, s.length() - 1); }
        double v = Double.parseDouble(s) * mult;
        if (Double.isNaN(v) || Double.isInfinite(v) || v < 0) throw new NumberFormatException();
        return v;
    }

    private boolean launchSleep(Command cmd, boolean background) {
        if (cmd.args.size() < 2) {
            emit("sleep: missing operand");
            return true;
        }
        final double seconds;
        try {
            seconds = parseSleepSeconds(cmd.args.get(1));
        } catch (NumberFormatException e) {
            emit("sleep: invalid time interval '" + cmd.args.get(1) + "'");
            return true;
        }
        final String commandLine = joinArgs(cmd.args);
        final int jobId = background ? procs.nextJobId() : -1;
        DcosProcessManager.Proc proc = procs.spawn(commandLine, owner, background, p -> {
            try {
                long ms = (long) (seconds * 1000.0);
                if (ms > 0) Thread.sleep(ms);
            } catch (InterruptedException ignored) {
            }
            host.runLater(() -> finishJob(p, jobId, background, commandLine));
        });
        if (background) host.print("[" + jobId + "] " + proc.pid);
        else {
            busy = true;
            foregroundProc = proc;
        }
        return true;
    }

    private String cmdSleepSync(List<String> args) {
        if (args.size() < 2) return "sleep: missing operand";
        try {
            double seconds = parseSleepSeconds(args.get(1));
            long ms = (long) (seconds * 1000.0);
            if (ms > 0) Thread.sleep(ms);
        } catch (NumberFormatException e) {
            return "sleep: invalid time interval '" + args.get(1) + "'";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }

    private void finishJob(DcosProcessManager.Proc p, int jobId, boolean background, String cmd) {
        if (foregroundProc == p) {
            foregroundProc = null;
            busy = false;
            host.refresh();
        }
        if (background && !disposed) {
            if (p.killed) host.print("[" + jobId + "]+ Terminated  " + cmd);
            else host.print("[" + jobId + "]+ Done  " + cmd);
        }
    }

    private void launchBackgroundPipeline(List<Command> pipeline, List<String> tokens) {
        String commandLine = joinArgs(tokens);
        int jobId = procs.nextJobId();
        DcosProcessManager.Proc proc = procs.spawn(commandLine, owner, true, p -> {
            LineSink term = new TerminalSink(() -> !disposed && !p.killed);
            pipelineSink.set(term);
            try {
                executePipelineCommands(pipeline);
            } finally {
                pipelineSink.remove();
                host.runLater(() -> finishJob(p, jobId, true, commandLine));
            }
        });
        host.print("[" + jobId + "] " + proc.pid);
    }

    private String runScriptSync(List<String> args, String stdin, boolean lua) {
        ScriptSpec spec = lua ? parseLua(args) : parsePython(args);
        if (spec.error != null) return spec.error;
        if (spec.info != null) return spec.info;
        if (spec.repl) return (lua ? "lua" : "python") + ": no script specified";
        if (spec.source == null) return (lua ? "lua" : "python") + ": no source";
        StringBuilder captured = new StringBuilder();
        LineSink sink = new LineSink() {
            @Override public void accept(String line, boolean newline) {
                captured.append(line);
                if (newline) captured.append('\n');
            }
        };
        Function<String, String> inputReader = stdin == null ? null : linesReader(stdin);
        ShellPyEnv pyEnv = new ShellPyEnv(sink, sink, inputReader, false);
        ScriptResourceManager.Lease lease = attachResources();
        try {
            if (spec.python) {
                DcosPython py = new DcosPython(pyEnv);
                List<String> argv = new ArrayList<>();
                argv.add(spec.arg0 == null ? "-c" : spec.arg0);
                argv.addAll(spec.restArgs);
                py.runScript(spec.source, spec.filename == null ? "<string>" : spec.filename, argv);
            } else {
                DcosLua engine = new DcosLua(pyEnv);
                engine.runSource(spec.source, spec.chunkName == null ? "=(command line)" : spec.chunkName, spec.restArgs);
            }
        } catch (ScriptResourceManager.ResourceLimitExceeded ignored) {
        } catch (Throwable t) {
            pyEnv.write("internal error: " + t + "\n", true);
        } finally {
            ScriptResourceManager.detach(lease);
            pyEnv.flush();
        }
        String out = captured.toString();
        return out.isEmpty() ? null : out;
    }

    private void killProc(DcosProcessManager.Proc p) {
        if (p == foregroundProc) {
            foregroundProc = null;
            busy = false;
            host.refresh();
        }
        procs.kill(p);
    }

    private String cmdKill(List<String> args, boolean all) {
        if (args.size() < 2) return (all ? "killall" : "kill") + ": missing operand";
        StringBuilder err = new StringBuilder();
        if (all) {
            for (int i = 1; i < args.size(); i++) {
                String name = args.get(i);
                if (name.startsWith("-")) continue;
                boolean any = false;
                for (DcosProcessManager.Proc p : procs.list()) {
                    if (p.pid == 1 || p.pid == 77 || p.pid == shellPid) continue;
                    if (p.name().equals(name) || p.command.startsWith(name)) {
                        killProc(p);
                        any = true;
                    }
                }
                if (!any) appendErr(err, "killall: " + name + ": no process killed");
            }
            return err.length() == 0 ? null : err.toString();
        }
        for (int i = 1; i < args.size(); i++) {
            String a = args.get(i);
            if (a.startsWith("-")) continue;
            int pid;
            try {
                pid = Integer.parseInt(a);
            } catch (NumberFormatException e) {
                appendErr(err, "kill: invalid number '" + a + "'");
                continue;
            }
            if (pid == 1 || pid == 77 || pid == shellPid) {
                appendErr(err, "kill: (" + pid + ") - Operation not permitted");
                continue;
            }
            DcosProcessManager.Proc p = procs.findByPid(pid);
            if (p == null) {
                appendErr(err, "kill: (" + pid + ") - No such process");
                continue;
            }
            killProc(p);
        }
        return err.length() == 0 ? null : err.toString();
    }

    private String cmdJobs() {
        List<String> out = new ArrayList<>();
        for (DcosProcessManager.Proc p : procs.list()) {
            if (p.background) out.add("[" + p.pid + "] Running  " + p.command);
        }
        return out.isEmpty() ? null : String.join("\n", out);
    }

    private String cmdPidof(List<String> args) {
        List<String> pids = new ArrayList<>();
        if (args.size() < 2) return null;
        for (int i = 1; i < args.size(); i++) {
            String name = args.get(i);
            if (name.equals("init")) pids.add("1");
            if (name.equals("dcos-agent")) pids.add("77");
            if (name.equals("sh") || name.equals("bash") || name.equals("ash")) pids.add(String.valueOf(shellPid));
            for (DcosProcessManager.Proc p : procs.list()) {
                if (p.name().equals(name) && p.pid != shellPid) pids.add(String.valueOf(p.pid));
            }
        }
        return pids.isEmpty() ? null : String.join(" ", pids);
    }

    // --- helpers ------------------------------------------------------------------------------

    private static boolean hasShellOperators(List<String> tokens) {
        for (String t : tokens) {
            if (t.equals("|") || t.equals(">") || t.equals(">>") || t.equals("<") || t.equals(";")
                    || t.equals("&&") || t.equals("||") || t.equals("&")) {
                return true;
            }
        }
        return false;
    }

    private List<String> collectLines(List<String> files, String stdin, String cmd) {
        if (files.isEmpty()) return stdin == null ? new ArrayList<>() : splitLines(stdin);
        List<String> out = new ArrayList<>();
        for (String raw : files) {
            String path = normalize(raw);
            if (!fs.isFile(path)) return null;
            out.addAll(splitLines(readText(path)));
        }
        return out;
    }

    private static List<String> splitLines(String text) {
        if (text == null || text.isEmpty()) return new ArrayList<>();
        String t = text.endsWith("\n") ? text.substring(0, text.length() - 1) : text;
        return new ArrayList<>(Arrays.asList(t.split("\n", -1)));
    }

    private static String base(String path) {
        String norm = path;
        while (norm.length() > 1 && norm.endsWith("/")) norm = norm.substring(0, norm.length() - 1);
        return DcosFs.baseName(norm);
    }

    private String expandVars(String s) {
        String r = s;
        for (Map.Entry<String, String> e : env.entrySet()) {
            r = r.replace("${" + e.getKey() + "}", e.getValue()).replace("$" + e.getKey(), e.getValue());
        }
        return r;
    }

    private static void appendErr(StringBuilder sb, String msg) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(msg);
    }

    private static String formatSize(long size, boolean human) {
        return human ? humanSize(size) : Long.toString(size);
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        double v = bytes;
        String[] units = {"K", "M", "G", "T"};
        int i = -1;
        do {
            v /= 1024.0;
            i++;
        } while (v >= 1024.0 && i < units.length - 1);
        return (v == Math.rint(v) ? String.format(Locale.ROOT, "%.0f", v) : String.format(Locale.ROOT, "%.1f", v)) + units[i];
    }

    private static Pattern compileGlob(String glob) {
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                case '.', '\\', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|' -> sb.append('\\').append(c);
                default -> sb.append(c);
            }
        }
        sb.append('$');
        return Pattern.compile(sb.toString());
    }

    private static List<String> tokenize(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inToken = false;
        boolean single = false;
        boolean dbl = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (single) {
                if (c == '\'') single = false;
                else cur.append(c);
            } else if (dbl) {
                if (c == '"') {
                    dbl = false;
                } else if (c == '\\' && i + 1 < line.length()) {
                    char n = line.charAt(i + 1);
                    if (n == '"' || n == '\\' || n == '$' || n == '`') {
                        cur.append(n);
                        i++;
                    } else if (n == '\n') {
                        i++;
                    } else {
                        cur.append(c);
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '\'') {
                single = true;
                inToken = true;
            } else if (c == '"') {
                dbl = true;
                inToken = true;
            } else if (c == '\\' && i + 1 < line.length()) {
                cur.append(line.charAt(++i));
                inToken = true;
            } else if (Character.isWhitespace(c)) {
                if (inToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    inToken = false;
                }
            } else if (c == '|' || c == '>' || c == '<' || c == ';' || c == '&') {
                if (inToken) {
                    out.add(cur.toString());
                    cur.setLength(0);
                    inToken = false;
                }
                if (c == '>' && i + 1 < line.length() && line.charAt(i + 1) == '>') {
                    out.add(">>");
                    i++;
                } else if (c == '&' && i + 1 < line.length() && line.charAt(i + 1) == '&') {
                    out.add("&&");
                    i++;
                } else if (c == '|' && i + 1 < line.length() && line.charAt(i + 1) == '|') {
                    out.add("||");
                    i++;
                } else if (c == '&') {
                    out.add("&");
                } else {
                    out.add(String.valueOf(c));
                }
            } else {
                cur.append(c);
                inToken = true;
            }
        }
        if (inToken) out.add(cur.toString());
        return out;
    }
}
