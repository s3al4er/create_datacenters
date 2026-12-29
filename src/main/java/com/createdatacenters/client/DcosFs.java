package com.createdatacenters.client;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.io.IOException;
import java.util.UUID;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * In-memory filesystem of the DCOS laptop terminal. The same instance is shared by all terminal
 * screens in the client session, so files created in the laptop persist while the game is running.
 */
public final class DcosFs {
    private static final DcosFs INSTANCE = new DcosFs();

    public static DcosFs get() {
        return INSTANCE;
    }

    /** Creates a fresh seeded filesystem (one per simulated device on the server). */
    public static DcosFs create() {
        return new DcosFs();
    }

    private volatile Runnable changeListener;
    private boolean suppressNotify = false;

    public void setChangeListener(Runnable listener) {
        this.changeListener = listener;
    }

    private void notifyChanged() {
        if (suppressNotify) return;
        Runnable l = changeListener;
        if (l != null) l.run();
    }

    public synchronized CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("version", 1);
        ListTag dirsTag = new ListTag();
        for (String d : dirs) {
            CompoundTag c = new CompoundTag();
            c.putString("p", d);
            dirsTag.add(c);
        }
        tag.put("dirs", dirsTag);
        ListTag filesTag = new ListTag();
        for (Map.Entry<String, String> e : files.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("p", e.getKey());
            c.putByteArray("data", e.getValue().getBytes(StandardCharsets.UTF_8));
            filesTag.add(c);
        }
        tag.put("files", filesTag);
        ListTag modesTag = new ListTag();
        for (Map.Entry<String, String> e : modes.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("p", e.getKey());
            c.putString("m", e.getValue());
            modesTag.add(c);
        }
        tag.put("modes", modesTag);
        ListTag blobsTag = new ListTag();
        for (Map.Entry<String, BlobEntry> e : blobs.entrySet()) {
            CompoundTag c = new CompoundTag();
            c.putString("p", e.getKey());
            c.putString("f", e.getValue().fileName);
            c.putLong("s", e.getValue().size);
            blobsTag.add(c);
        }
        tag.put("blobs", blobsTag);
        return tag;
    }

    public synchronized void loadFromTag(CompoundTag tag) {
        suppressNotify = true;
        try {
            dirs.clear();
            files.clear();
            modes.clear();
            blobs.clear();
            ListTag dirsTag = tag.getList("dirs", Tag.TAG_COMPOUND);
            for (int i = 0; i < dirsTag.size(); i++) dirs.add(dirsTag.getCompound(i).getString("p"));
            ListTag filesTag = tag.getList("files", Tag.TAG_COMPOUND);
            for (int i = 0; i < filesTag.size(); i++) {
                CompoundTag c = filesTag.getCompound(i);
                files.put(c.getString("p"), new String(c.getByteArray("data"), StandardCharsets.UTF_8));
            }
            ListTag modesTag = tag.getList("modes", Tag.TAG_COMPOUND);
            for (int i = 0; i < modesTag.size(); i++) {
                CompoundTag c = modesTag.getCompound(i);
                modes.put(c.getString("p"), c.getString("m"));
            }
            ListTag blobsTag = tag.getList("blobs", Tag.TAG_COMPOUND);
            for (int i = 0; i < blobsTag.size(); i++) {
                CompoundTag c = blobsTag.getCompound(i);
                blobs.put(c.getString("p"), new BlobEntry(c.getString("f"), c.getLong("s")));
            }
            if (!dirs.contains("/")) {
                dirs.add("/");
                modes.put("/", "drwxr-xr-x");
            }
            for (String d : dirs) modes.putIfAbsent(d, "drwxr-xr-x");
            for (String f : files.keySet()) modes.putIfAbsent(f, "-rw-r--r--");
        } finally {
            suppressNotify = false;
        }
    }

    private static final String DISTRO = "DCOS";
    private static final String VERSION = "1.0";
    private static final String KERNEL = "6.1.0-dcos";

    private final Set<String> dirs = new TreeSet<>();
    private final Map<String, String> files = new LinkedHashMap<>();
    private final Map<String, String> modes = new HashMap<>();
    /** Binary files (e.g. LLM weights) stored in a side directory so the NBT stays small. */
    private static final class BlobEntry {
        final String fileName;
        final long size;
        BlobEntry(String fileName, long size) { this.fileName = fileName; this.size = size; }
    }
    private final Map<String, BlobEntry> blobs = new LinkedHashMap<>();
    private Path blobRoot;

    public synchronized void setBlobRoot(Path dir) {
        this.blobRoot = dir;
    }

    private Path blobDir() {
        if (blobRoot == null) {
            blobRoot = Paths.get(System.getProperty("java.io.tmpdir"), "dcos-fs-blobs", "default");
        }
        return blobRoot;
    }

    private DcosFs() {
        seed();
    }

    private void seed() {
        for (String d : List.of(
                "/", "/bin", "/dev", "/etc", "/home", "/home/user", "/proc", "/root", "/sbin",
                "/sys", "/tmp", "/usr", "/usr/bin", "/usr/lib", "/usr/sbin", "/var", "/var/log")) {
            dirs.add(d);
            modes.put(d, "drwxr-xr-x");
        }
        files.put("/etc/os-release", String.join("\n",
                "NAME=\"DCOS\"",
                "PRETTY_NAME=\"DCOS 1.0 (Minimal Linux)\"",
                "ID=dcos",
                "VERSION_ID=\"" + VERSION + "\"",
                "VERSION=\"1.0 (Minimal)\"",
                "VERSION_CODENAME=busybox",
                "HOME_URL=\"https://dcos.local\""));
        files.put("/etc/issue", "DCOS 1.0 (Minimal Linux)  tty1");
        files.put("/etc/hostname", "dcos");
        files.put("/etc/hosts", "127.0.0.1    localhost dcos\n::1    localhost ip6-localhost");
        files.put("/etc/passwd", "root:x:0:0:root:/root:/bin/sh\nnobody:x:65534:65534:nobody:/nonexistent:/sbin/nologin");
        files.put("/etc/group", "root:x:0:\nnogroup:x:65534:\nusers:x:100:");
        files.put("/etc/motd", "Welcome to DCOS 1.0 - minimal Linux with BusyBox\n");
        files.put("/etc/resolv.conf", "nameserver 10.0.0.1");
        files.put("/etc/shells", "/bin/sh\n/bin/ash");
        files.put("/etc/profile", "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\nexport PS1='\\u@\\h:\\w\\$ '");
        files.put("/proc/version", "Linux version " + KERNEL + " (root@build) #1 SMP PREEMPT_DYNAMIC x86_64 GNU/Linux");
        files.put("/proc/cpuinfo", String.join("\n",
                "processor    : 0",
                "vendor_id    : DCOS",
                "model name   : DCOS Virtual CPU @ 3.20GHz",
                "cpu MHz      : 3200.000",
                "flags        : fpu vme de pse tsc msr sse sse2 x86_64"));
        files.put("/proc/meminfo", String.join("\n",
                "MemTotal:        2048000 kB",
                "MemFree:         1512000 kB",
                "MemAvailable:    1796000 kB",
                "Buffers:           32000 kB",
                "Cached:           254000 kB",
                "SwapTotal:             0 kB"));
        files.put("/proc/uptime", "0.00 0.00");
        files.put("/var/log/dcos.log", String.join("\n",
                "[    0.000000] DCOS kernel " + KERNEL + " booting",
                "[    0.084000] Memory: 2G available",
                "[    0.124000] busybox: init started",
                "[    0.302000] dcos-agent: waiting for network",
                "[    0.418000] dcos-agent: terminal ready"));
        files.put("/root/.profile", "export PS1='\\u@\\h:\\w\\$ '");
        files.put("/home/user/.profile", "export PS1='\\u@\\h:\\w\\$ '");
        files.put("/tmp/.keep", "");
        for (String applet : new String[]{
                "sh", "ash", "busybox", "ls", "cat", "cp", "mv", "rm", "mkdir", "rmdir", "touch",
                "grep", "find", "sed", "sort", "uniq", "head", "tail", "wc", "chmod", "ln", "echo",
                "pwd", "date", "sleep", "kill", "ps", "mount", "df", "free", "uname", "hostname",
                "ifconfig", "ip", "iwconfig", "ping", "wget", "wifi", "true", "false", "test", "expr"}) {
            files.put("/bin/" + applet, "");
            modes.put("/bin/" + applet, "lrwxrwxrwx");
        }
        for (String applet : new String[]{"nano", "vi", "vim", "less", "more", "whoami", "id", "wget",
                "python", "python3", "lua", "dcllm"}) {
            files.put("/usr/bin/" + applet, "");
            modes.put("/usr/bin/" + applet, "lrwxrwxrwx");
        }
        for (String applet : new String[]{"init", "reboot", "poweroff", "halt"}) {
            files.put("/sbin/" + applet, "");
            modes.put("/sbin/" + applet, "lrwxrwxrwx");
        }
        for (Map.Entry<String, String> e : files.entrySet()) {
            modes.putIfAbsent(e.getKey(), "-rw-r--r--");
        }
    }

    public static String parent(String abs) {
        if (abs.equals("/")) return null;
        int idx = abs.lastIndexOf('/');
        return idx <= 0 ? "/" : abs.substring(0, idx);
    }

    public static String baseName(String abs) {
        if (abs.equals("/")) return "/";
        int idx = abs.lastIndexOf('/');
        return idx < 0 ? abs : abs.substring(idx + 1);
    }

    public static String normalize(String cwd, String path) {
        if (path == null || path.isEmpty()) return cwd;
        String p = path;
        if (p.equals("~") || p.startsWith("~/")) {
            p = "/root" + p.substring(1);
        } else if (!p.startsWith("/")) {
            p = (cwd.equals("/") ? "/" : cwd + "/") + p;
        }
        Deque<String> parts = new ArrayDeque<>();
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) continue;
            if (seg.equals("..")) {
                if (!parts.isEmpty()) parts.removeLast();
            } else {
                parts.addLast(seg);
            }
        }
        return "/" + String.join("/", parts);
    }

    public synchronized boolean isDir(String abs) {
        return dirs.contains(abs);
    }

    public synchronized boolean isFile(String abs) {
        return files.containsKey(abs) || blobs.containsKey(abs);
    }

    public synchronized boolean exists(String abs) {
        return dirs.contains(abs) || files.containsKey(abs) || blobs.containsKey(abs);
    }

    public synchronized boolean isBlob(String abs) {
        return blobs.containsKey(abs);
    }

    public synchronized String read(String abs) {
        return files.get(abs);
    }

    public synchronized boolean write(String abs, String content) {
        String parent = parent(abs);
        if (parent == null || !dirs.contains(parent)) return false;
        if (dirs.contains(abs)) return false;
        files.put(abs, content == null ? "" : content);
        modes.putIfAbsent(abs, "-rw-r--r--");
        notifyChanged();
        return true;
    }

    public synchronized boolean append(String abs, String content) {
        String old = files.get(abs);
        if (old == null && !write(abs, content)) return false;
        if (old != null) {
            files.put(abs, old + (content == null ? "" : content));
            notifyChanged();
        }
        return true;
    }

    /** Stores a binary file; the bytes live in a side directory and NBT only keeps the metadata. */
    public synchronized boolean writeBlob(String abs, byte[] data) {
        String parent = parent(abs);
        if (parent == null || !dirs.contains(parent)) return false;
        if (dirs.contains(abs)) return false;
        try {
            Path dir = blobDir();
            Files.createDirectories(dir);
            BlobEntry old = blobs.get(abs);
            if (old != null) {
                try { Files.deleteIfExists(dir.resolve(old.fileName)); } catch (IOException ignored) {}
            }
            String fileName = UUID.randomUUID() + ".bin";
            Files.write(dir.resolve(fileName), data == null ? new byte[0] : data);
            blobs.put(abs, new BlobEntry(fileName, data == null ? 0 : data.length));
            modes.putIfAbsent(abs, "-rw-r--r--");
            notifyChanged();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public synchronized byte[] readBlob(String abs) {
        BlobEntry e = blobs.get(abs);
        if (e == null) return null;
        try {
            return Files.readAllBytes(blobDir().resolve(e.fileName));
        } catch (IOException ex) {
            return null;
        }
    }

    /** On-disk path of a binary blob (for memory-mapped loading), or null when absent. */
    public synchronized Path blobFilePath(String abs) {
        BlobEntry e = blobs.get(abs);
        if (e == null) return null;
        return blobDir().resolve(e.fileName);
    }

    public synchronized boolean mkdir(String abs, boolean parents) {
        if (exists(abs)) return false;
        if (parents) {
            List<String> missing = new ArrayList<>();
            String p = abs;
            while (p != null && !dirs.contains(p)) {
                missing.add(p);
                p = parent(p);
            }
            if (p == null) return false;
            Collections.reverse(missing);
            for (String d : missing) {
                dirs.add(d);
                modes.put(d, "drwxr-xr-x");
            }
            notifyChanged();
            return true;
        }
        String parent = parent(abs);
        if (parent == null || !dirs.contains(parent)) return false;
        dirs.add(abs);
        modes.put(abs, "drwxr-xr-x");
        notifyChanged();
        return true;
    }

    public synchronized boolean rmdir(String abs) {
        if (!dirs.contains(abs) || abs.equals("/")) return false;
        if (!list(abs).isEmpty()) return false;
        dirs.remove(abs);
        modes.remove(abs);
        notifyChanged();
        return true;
    }

    public synchronized boolean remove(String abs, boolean recursive) {
        boolean previous = suppressNotify;
        suppressNotify = true;
        boolean removed;
        try {
            removed = removeInternal(abs, recursive);
        } finally {
            suppressNotify = previous;
        }
        if (removed) notifyChanged();
        return removed;
    }

    private boolean removeInternal(String abs, boolean recursive) {
        if (abs.equals("/")) return false;
        if (files.containsKey(abs)) {
            files.remove(abs);
            modes.remove(abs);
            return true;
        }
        BlobEntry blob = blobs.remove(abs);
        if (blob != null) {
            modes.remove(abs);
            try { Files.deleteIfExists(blobDir().resolve(blob.fileName)); } catch (IOException ignored) {}
            return true;
        }
        if (!dirs.contains(abs)) return false;
        List<String> children = list(abs);
        if (!children.isEmpty() && !recursive) return false;
        for (String child : children) {
            removeInternal(childPath(abs, child), true);
        }
        dirs.remove(abs);
        modes.remove(abs);
        return true;
    }

    public synchronized boolean copy(String src, String dst, boolean recursive) {
        if (blobs.containsKey(src)) {
            if (dirs.contains(dst)) dst = childPath(dst, baseName(src));
            if (exists(dst)) return false;
            byte[] data = readBlob(src);
            if (data == null) return false;
            return writeBlob(dst, data);
        }
        if (files.containsKey(src)) {
            if (dirs.contains(dst)) dst = childPath(dst, baseName(src));
            if (dirs.contains(dst)) return false;
            String content = files.get(src);
            if (!write(dst, content)) return false;
            if (modes.containsKey(src)) modes.put(dst, modes.get(src));
            notifyChanged();
            return true;
        }
        if (dirs.contains(src)) {
            if (!recursive) return false;
            if (dirs.contains(dst)) dst = childPath(dst, baseName(src));
            if (exists(dst)) return false;
            List<String> descendants = new ArrayList<>();
            collect(src, descendants);
            boolean previous = suppressNotify;
            suppressNotify = true;
            try {
                if (!mkdir(dst, true)) return false;
                for (String d : descendants) {
                    String rel = d.equals(src) ? "" : d.substring(src.length() + 1);
                    String target = rel.isEmpty() ? dst : childPath(dst, rel);
                    if (dirs.contains(d)) {
                        mkdir(target, true);
                    } else if (files.containsKey(d)) {
                        write(target, files.get(d));
                        if (modes.containsKey(d)) modes.put(target, modes.get(d));
                    } else if (blobs.containsKey(d)) {
                        byte[] data = readBlob(d);
                        if (data != null) {
                            writeBlob(target, data);
                            if (modes.containsKey(d)) modes.put(target, modes.get(d));
                        }
                    }
                }
            } finally {
                suppressNotify = previous;
            }
            notifyChanged();
            return true;
        }
        return false;
    }

    public synchronized boolean move(String src, String dst) {
        if (!exists(src)) return false;
        if (dirs.contains(dst)) dst = childPath(dst, baseName(src));
        if (src.equals(dst)) return true;
        String dstParent = parent(dst);
        if (dstParent == null || !dirs.contains(dstParent)) return false;
        if (src.equals("/") || (dst.equals(src) || dst.startsWith(src + "/"))) return false;
        if (files.containsKey(src)) {
            String content = files.remove(src);
            String mode = modes.remove(src);
            files.put(dst, content);
            modes.put(dst, mode == null ? "-rw-r--r--" : mode);
            notifyChanged();
            return true;
        }
        BlobEntry blob = blobs.remove(src);
        if (blob != null) {
            String mode = modes.remove(src);
            blobs.put(dst, blob);
            modes.put(dst, mode == null ? "-rw-r--r--" : mode);
            notifyChanged();
            return true;
        }
        List<String> descendants = new ArrayList<>();
        collect(src, descendants);
        for (String d : descendants) {
            String rel = d.equals(src) ? "" : d.substring(src.length() + 1);
            String target = rel.isEmpty() ? dst : childPath(dst, rel);
            if (dirs.contains(d)) {
                dirs.add(target);
                modes.put(target, modes.getOrDefault(d, "drwxr-xr-x"));
            } else {
                files.put(target, files.get(d));
                modes.put(target, modes.getOrDefault(d, "-rw-r--r--"));
            }
        }
        for (String d : descendants) {
            dirs.remove(d);
            files.remove(d);
            modes.remove(d);
        }
        notifyChanged();
        return true;
    }

    /** All direct children (names only), sorted. */
    public synchronized List<String> list(String abs) {
        List<String> out = new ArrayList<>();
        if (!dirs.contains(abs)) return out;
        String prefix = abs.equals("/") ? "/" : abs + "/";
        for (String d : dirs) {
            if (d.equals(abs) || !d.startsWith(prefix)) continue;
            String rest = d.substring(prefix.length());
            if (!rest.isEmpty() && !rest.contains("/")) out.add(rest);
        }
        for (String f : files.keySet()) {
            if (!f.startsWith(prefix)) continue;
            String rest = f.substring(prefix.length());
            if (!rest.isEmpty() && !rest.contains("/")) out.add(rest);
        }
        for (String b : blobs.keySet()) {
            if (!b.startsWith(prefix)) continue;
            String rest = b.substring(prefix.length());
            if (!rest.isEmpty() && !rest.contains("/")) out.add(rest);
        }
        Collections.sort(out);
        return out;
    }

    /** Depth-first list of every path rooted at {@code abs} (including {@code abs} itself). */
    public synchronized void collect(String abs, List<String> out) {
        out.add(abs);
        if (!dirs.contains(abs)) return;
        for (String child : list(abs)) {
            collect(childPath(abs, child), out);
        }
    }

    public static String childPath(String dir, String name) {
        if (name.equals(".") || name.equals("..")) return dir;
        if (name.startsWith("/")) return name;
        return dir.equals("/") ? "/" + name : dir + "/" + name;
    }

    public synchronized long size(String abs) {
        if (files.containsKey(abs)) return files.get(abs).getBytes(StandardCharsets.UTF_8).length;
        BlobEntry blob = blobs.get(abs);
        if (blob != null) return blob.size;
        if (!dirs.contains(abs)) return 0;
        long total = 0;
        for (String child : list(abs)) {
            total += size(childPath(abs, child));
        }
        return total;
    }

    public synchronized String mode(String abs) {
        return modes.getOrDefault(abs, dirs.contains(abs) ? "drwxr-xr-x" : "-rw-r--r--");
    }

    public synchronized boolean chmod(String abs, String spec) {
        if (!exists(abs)) return false;
        String current = mode(abs);
        boolean dir = dirs.contains(abs);
        if (spec.matches("[0-7]{3,4}")) {
            String oct = spec.length() == 4 ? spec.substring(1) : spec;
            int owner = oct.charAt(0) - '0';
            int group = oct.charAt(1) - '0';
            int other = oct.charAt(2) - '0';
            StringBuilder sb = new StringBuilder();
            sb.append(dir ? 'd' : '-');
            appendPerms(sb, owner);
            appendPerms(sb, group);
            appendPerms(sb, other);
            modes.put(abs, sb.toString());
            notifyChanged();
            return true;
        }
        // Symbolic subset: [ugoa]*[+-=][rwx]*
        String who = "a";
        int idx = 0;
        while (idx < spec.length() && "ugoa".indexOf(spec.charAt(idx)) >= 0) idx++;
        if (idx > 0) who = spec.substring(0, idx);
        if (idx >= spec.length()) return false;
        char op = spec.charAt(idx);
        String perms = spec.substring(idx + 1);
        if (op != '+' && op != '-' && op != '=') return false;
        char[] m = current.toCharArray();
        if (who.contains("a") || who.contains("u")) applyPerm(m, 1, op, perms);
        if (who.contains("a") || who.contains("g")) applyPerm(m, 4, op, perms);
        if (who.contains("a") || who.contains("o")) applyPerm(m, 7, op, perms);
        modes.put(abs, new String(m));
        notifyChanged();
        return true;
    }

    private static void applyPerm(char[] m, int base, char op, String perms) {
        if (op == '=') {
            m[base] = '-';
            m[base + 1] = '-';
            m[base + 2] = '-';
        }
        for (int i = 0; i < perms.length(); i++) {
            char p = perms.charAt(i);
            int off = p == 'r' ? 0 : p == 'w' ? 1 : p == 'x' ? 2 : -1;
            if (off < 0) continue;
            m[base + off] = op == '-' ? '-' : p;
        }
    }

    private static void appendPerms(StringBuilder sb, int bits) {
        sb.append((bits & 4) != 0 ? 'r' : '-');
        sb.append((bits & 2) != 0 ? 'w' : '-');
        sb.append((bits & 1) != 0 ? 'x' : '-');
    }
}
