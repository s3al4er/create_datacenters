package com.createdatacenters.client.lua;

import com.createdatacenters.client.python.PyEnv;
import com.createdatacenters.dcos.ScriptResourceManager;
import org.luaj.vm2.Globals;
import org.luaj.vm2.LoadState;
import org.luaj.vm2.LuaError;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaThread;
import org.luaj.vm2.LuaValue;
import org.luaj.vm2.Varargs;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.BaseLib;
import org.luaj.vm2.lib.Bit32Lib;
import org.luaj.vm2.lib.CoroutineLib;
import org.luaj.vm2.lib.DebugLib;
import org.luaj.vm2.lib.ResourceFinder;
import org.luaj.vm2.lib.StringLib;
import org.luaj.vm2.lib.TableLib;
import org.luaj.vm2.lib.VarArgFunction;
import org.luaj.vm2.lib.jse.JseMathLib;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * DCOS Lua 5.2 runtime built on LuaJ. Exposes complete Lua base/string/table/math/bit32/coroutine
 * libraries plus io/os/package bridges backed by the DCOS in-memory filesystem.
 */
public final class DcosLua {
    private final PyEnv env;
    private final Globals globals;
    private final List<LuaFileState> openFiles = new ArrayList<>();
    private final java.util.Set<Long> baselineCoroutineThreads = new java.util.HashSet<>();
    private LuaFileState inputState;
    private LuaFileState outputState;
    private Repl activeRepl;

    public static final class LuaExitSignal extends LuaError {
        final int code;

        LuaExitSignal(int code) {
            super("");
            this.code = code;
        }

        @Override public String getMessage() {
            return "exit";
        }
    }

    public DcosLua(PyEnv env) {
        this.env = env;
        try {
            LuaThread.thread_orphan_check_interval = 500;
        } catch (Throwable ignored) {
        }
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("Coroutine-")) baselineCoroutineThreads.add(t.getId());
        }
        this.globals = new Globals();
        globals.finder = new DcosFinder();
        this.globals.load(new BaseLib());
        this.globals.load(new org.luaj.vm2.lib.PackageLib());
        this.globals.load(new Bit32Lib());
        this.globals.load(new TableLib());
        this.globals.load(new StringLib());
        this.globals.load(new CoroutineLib());
        this.globals.load(new JseMathLib());
        LoadState.install(globals);
        LuaC.install(globals);
        installInterruptHook();
        globals.STDOUT = new PrintStream(new EnvOutputStream(false), true, StandardCharsets.UTF_8);
        globals.STDERR = new PrintStream(new EnvOutputStream(true), true, StandardCharsets.UTF_8);
        installIo();
        installOs();
        installPackageAndLoad();
        globals.set("_VERSION", LuaValue.valueOf("Lua 5.2"));
        globals.set("arg", new LuaTable());
    }

    private void installStringRepGuard() {
        try {
            LuaValue stringTable = globals.get("string");
            if (!stringTable.istable()) return;
            LuaValue original = stringTable.get("rep");
            if (!original.isfunction()) return;
            stringTable.set("rep", new VarArgFunction() {
                @Override public Varargs invoke(Varargs args) {
                    String text = args.checkjstring(1);
                    long n = args.checklong(2);
                    if (n < 0) n = 0;
                    String sep = args.optjstring(3, "");
                    long total;
                    try {
                        total = Math.addExact(Math.multiplyExact((long) text.length(), n),
                                sep.length() * Math.max(0L, n - 1));
                    } catch (ArithmeticException e) {
                        total = Long.MAX_VALUE;
                    }
                    if (total > Integer.MAX_VALUE) {
                        ScriptResourceManager.preAllocate(Long.MAX_VALUE);
                        throw new LuaError("not enough memory");
                    }
                    if (total > 0) ScriptResourceManager.preAllocate(total);
                    return original.invoke(args);
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private void installInterruptHook() {
        try {
            InterruptDebugLib dbg = new InterruptDebugLib();
            globals.load(dbg);
            globals.debuglib = dbg;
            globals.set("debug", LuaValue.NIL);
        } catch (Throwable ignored) {
            // hooks are optional; if the runtime does not support them, execution still works
        }
    }

    // --- script execution --------------------------------------------------------------------

    public int runFile(String absPath, String displayName, List<String> argv) {
        String source = env.readFile(absPath);
        if (source == null) {
            env.write("lua: cannot open " + displayName + ": No such file or directory\n", true);
            env.flush();
            return 1;
        }
        return runSource(source, "@" + displayName, argv);
    }

    public int runSource(String source, String chunkName, List<String> argv) {
        setArg(argv, chunkName.startsWith("@") ? chunkName.substring(1) : (chunkName.startsWith("=") ? chunkName.substring(1) : chunkName));
        try {
            LuaValue chunk = globals.load(source, chunkName);
            if (argv != null && !argv.isEmpty()) {
                LuaValue[] args = new LuaValue[argv.size()];
                for (int i = 0; i < argv.size(); i++) args[i] = LuaValue.valueOf(argv.get(i));
                chunk.invoke(LuaValue.varargsOf(args));
            } else {
                chunk.call();
            }
            env.flush();
            return 0;
        } catch (LuaExitSignal exit) {
            env.flush();
            return exit.code;
        } catch (LuaError e) {
            reportError(e);
            return 1;
        } catch (StackOverflowError so) {
            env.write("lua: stack overflow\n", true);
            env.flush();
            return 1;
        } finally {
            cleanupCoroutines();
        }
    }

    /** Interrupt suspended LuaJ coroutine threads belonging to finished scripts/REPLs. */
    public void close() {
        cleanupCoroutines();
    }

    private void cleanupCoroutines() {
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t == Thread.currentThread()) continue;
            if (!t.getName().startsWith("Coroutine-")) continue;
            if (baselineCoroutineThreads.contains(t.getId())) continue;
            if (!t.isAlive()) continue;
            t.interrupt();
        }
        baselineCoroutineThreads.clear();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().startsWith("Coroutine-") && t.isAlive()) baselineCoroutineThreads.add(t.getId());
        }
    }

    private void reportError(LuaError e) {
        String msg = e.getMessage();
        if (msg == null) msg = "unknown error";
        if (msg.startsWith("@")) msg = msg.substring(1);
        if (msg.equals("interrupted")) msg = "interrupted!";
        env.write("lua: " + msg + "\n", true);
        env.flush();
    }

    private void setArg(List<String> argv, String name) {
        LuaTable arg = new LuaTable();
        arg.set(0, LuaValue.valueOf(name == null ? "" : name));
        if (argv != null) {
            for (int i = 0; i < argv.size(); i++) arg.set(i + 1, LuaValue.valueOf(argv.get(i)));
        }
        globals.set("arg", arg);
    }

    // --- terminal output ---------------------------------------------------------------------

    private final class EnvOutputStream extends OutputStream {
        private final boolean err;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();

        EnvOutputStream(boolean err) {
            this.err = err;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                String line = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                buf.reset();
                env.write(line + "\n", err);
            } else {
                buf.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            for (int i = 0; i < len; i++) write(b[off + i]);
        }

        @Override
        public synchronized void flush() {
            if (buf.size() > 0) {
                String text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                buf.reset();
                env.write(text, err);
            }
        }
    }

    // --- helpers for native Lua functions ----------------------------------------------------

    private LuaTable table() {
        return new LuaTable();
    }

    private static LuaValue[] values(Varargs args, int skip) {
        int n = args.narg() - skip;
        if (n <= 0) return new LuaValue[0];
        LuaValue[] out = new LuaValue[n];
        for (int i = 0; i < n; i++) out[i] = args.arg(skip + 1 + i);
        return out;
    }

    private static String toDisplayString(LuaValue v) {
        if (v.isstring() || v.isnumber() || v.isboolean() || v.isnil()) return v.tojstring();
        return v.tojstring();
    }

    private static String readString(LuaValue v) {
        if (!v.isstring()) {
            // Lua's io.write accepts numbers too
            if (v.isnumber()) return v.tojstring();
            throw new LuaError("bad argument (string expected, got " + v.typename() + ")");
        }
        return v.tojstring();
    }

    // --- custom io library -------------------------------------------------------------------

    private void installIo() {
        LuaTable io = table();
        io.set("write", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                LuaFileState st = outputState;
                StringBuilder sb = new StringBuilder();
                for (int i = 1; i <= args.narg(); i++) sb.append(readString(args.arg(i)));
                String text = sb.toString();
                if (st == null) {
                    env.write(text, false);
                } else {
                    if (st.closed) throw new LuaError("attempt to use a closed file");
                    st.write(text);
                }
                return io;
            }
        });
        io.set("read", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                LuaFileState st = inputState;
                LuaValue[] formats = values(args, 0);
                if (st == null) {
                    return LuaValue.varargsOf(readStdin(formats));
                }
                return st.read(formats);
            }
        });
        io.set("flush", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (outputState != null) outputState.flush();
                env.flush();
                return LuaValue.TRUE;
            }
        });
        io.set("open", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.checkjstring(1);
                String mode = args.optjstring(2, "r");
                LuaValue[] res = openFile(raw, mode);
                return LuaValue.varargsOf(res);
            }
        });
        io.set("close", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                LuaFileState st = args.narg() >= 1 && args.arg(1).istable() ? stateOf(args.arg(1)) : (outputState != null ? outputState : null);
                if (st == null) return LuaValue.TRUE;
                LuaValue[] res = closeState(st);
                return LuaValue.varargsOf(res);
            }
        });
        io.set("type", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (!args.arg(1).istable()) return LuaValue.NIL;
                LuaFileState st = stateOf(args.arg(1));
                if (st == null) return LuaValue.NIL;
                return LuaValue.valueOf(st.closed ? "closed file" : "file");
            }
        });
        io.set("lines", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.checkjstring(1);
                LuaValue[] formats = new LuaValue[Math.max(0, args.narg() - 1)];
                for (int i = 0; i < formats.length; i++) formats[i] = args.arg(i + 2);
                LuaValue[] opened = openFile(raw, "r");
                if (opened[0].isnil()) {
                    throw new LuaError(opened[0].isnil() && opened.length > 1 ? opened[1].tojstring() : "cannot open file");
                }
                LuaFileState st = stateOf(opened[0]);
                return linesIterator(st, formats, true);
            }
        });
        io.set("input", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (args.narg() == 0 || args.arg(1).isnil()) return inputState == null ? LuaValue.NIL : inputState.table;
                if (args.arg(1).isstring()) {
                    LuaValue[] opened = openFile(args.arg(1).tojstring(), "r");
                    if (opened[0].isnil()) throw new LuaError(opened.length > 1 ? opened[1].tojstring() : "cannot open file");
                    inputState = stateOf(opened[0]);
                } else {
                    LuaFileState st = stateOf(args.arg(1));
                    if (st == null) throw new LuaError("bad argument #1 to 'input' (FILE* expected)");
                    inputState = st;
                }
                return inputState.table;
            }
        });
        io.set("output", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (args.narg() == 0 || args.arg(1).isnil()) return outputState == null ? LuaValue.NIL : outputState.table;
                if (args.arg(1).isstring()) {
                    LuaValue[] opened = openFile(args.arg(1).tojstring(), "w");
                    if (opened[0].isnil()) throw new LuaError(opened.length > 1 ? opened[1].tojstring() : "cannot open file");
                    outputState = stateOf(opened[0]);
                } else {
                    LuaFileState st = stateOf(args.arg(1));
                    if (st == null) throw new LuaError("bad argument #1 to 'output' (FILE* expected)");
                    outputState = st;
                }
                return outputState.table;
            }
        });
        io.set("tmpfile", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String path = env.normalize("/tmp/lua_tmp_" + Long.toString(System.nanoTime(), 36));
                LuaValue[] opened = openState(path, "w+", true);
                return LuaValue.varargsOf(opened);
            }
        });
        io.set("popen", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("popen is not supported in DCOS")});
            }
        });
        globals.set("io", io);
    }

    private LuaValue[] readStdin(LuaValue[] formats) {
        if (formats.length == 0) formats = new LuaValue[]{LuaValue.valueOf("l")};
        List<LuaValue> out = new ArrayList<>();
        for (LuaValue f : formats) {
            String fmt = f.isnumber() ? f.tojstring() : f.tojstring();
            if (fmt.equals("l") || fmt.equals("*l") || fmt.equals("L") || fmt.equals("*L")) {
                String line = env.readLine("");
                if (line == null) {
                    out.add(LuaValue.NIL);
                    break;
                }
                out.add(LuaValue.valueOf(fmt.endsWith("L") ? line + "\n" : line));
            } else if (fmt.equals("a") || fmt.equals("*a")) {
                StringBuilder sb = new StringBuilder();
                String line;
                boolean first = true;
                while ((line = env.readLine("")) != null) {
                    if (!first) sb.append('\n');
                    sb.append(line);
                    first = false;
                }
                out.add(LuaValue.valueOf(sb.toString()));
            } else if (fmt.equals("n") || fmt.equals("*n")) {
                String line = env.readLine("");
                if (line == null) { out.add(LuaValue.NIL); break; }
                try {
                    out.add(LuaValue.valueOf(Double.parseDouble(line.trim())));
                } catch (NumberFormatException e) {
                    out.add(LuaValue.NIL);
                    break;
                }
            }
        }
        return out.toArray(new LuaValue[0]);
    }

    private LuaValue[] openFile(String raw, String mode) {
        if (mode == null || mode.isEmpty()) mode = "r";
        for (char c : mode.toCharArray()) {
            if ("rwab+".indexOf(c) < 0) return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("invalid mode: " + mode)};
        }
        String path = env.normalize(raw);
        if (env.isDir(path)) return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("Is a directory: '" + raw + "'")};
        boolean exists = env.isFile(path);
        if (mode.contains("r") && !exists) return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("No such file or directory: '" + raw + "'")};
        if (mode.contains("x") && exists) return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("File exists: '" + raw + "'")};
        if ((mode.contains("w") || mode.contains("x")) && !env.writeFile(path, "")) {
            return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("cannot open '" + raw + "' for writing")};
        }
        return openState(path, mode, false);
    }

    private LuaValue[] openState(String path, String mode, boolean tmp) {
        String initial = "";
        if (!mode.contains("w") && !mode.contains("x")) {
            String existing = env.readFile(path);
            if (existing != null) initial = existing;
        }
        LuaFileState st = new LuaFileState(path, mode, initial);
        openFiles.add(st);
        st.table = makeFileTable(st);
        return new LuaValue[]{st.table};
    }

    private final class LuaFileState {
        final String path;
        final String mode;
        final boolean readable;
        final boolean writable;
        final boolean append;
        final StringBuilder buffer;
        int pos;
        boolean closed;
        boolean dirty;
        LuaTable table;

        LuaFileState(String path, String mode, String initial) {
            this.path = path;
            this.mode = mode;
            this.readable = mode.contains("r") || mode.contains("+");
            this.writable = mode.contains("w") || mode.contains("a") || mode.contains("x") || mode.contains("+");
            this.append = mode.contains("a");
            this.buffer = new StringBuilder(initial == null ? "" : initial);
            this.pos = append ? buffer.length() : 0;
        }

        void write(String s) {
            if (!writable) throw new LuaError("file is not writable");
            if (append) pos = buffer.length();
            buffer.replace(pos, Math.min(pos + s.length(), buffer.length()), s);
            pos += s.length();
            dirty = true;
        }

        void flush() {
            if (!writable || !dirty) return;
            if (!env.writeFile(path, buffer.toString())) throw new LuaError("cannot write to '" + path + "'");
            dirty = false;
        }

        Varargs read(LuaValue[] formats) {
            if (closed) throw new LuaError("attempt to use a closed file");
            if (!readable) throw new LuaError("file is not readable");
            if (formats.length == 0) formats = new LuaValue[]{LuaValue.valueOf("l")};
            List<LuaValue> out = new ArrayList<>();
            for (LuaValue f : formats) {
                if (f.isnumber()) {
                    int n = f.toint();
                    if (n == 0) {
                        if (pos >= buffer.length()) return LuaValue.NIL;
                        out.add(LuaValue.valueOf(""));
                        continue;
                    }
                    if (pos >= buffer.length()) {
                        if (out.isEmpty()) return LuaValue.NIL;
                        out.add(LuaValue.NIL);
                        break;
                    }
                    int end = Math.min(buffer.length(), pos + n);
                    String part = buffer.substring(pos, end);
                    pos = end;
                    out.add(LuaValue.valueOf(part));
                    continue;
                }
                String fmt = f.tojstring();
                switch (fmt) {
                    case "l", "*l", "L", "*L" -> {
                        if (pos >= buffer.length()) {
                            if (out.isEmpty()) return LuaValue.NIL;
                            out.add(LuaValue.NIL);
                            return LuaValue.varargsOf(out.toArray(new LuaValue[0]));
                        }
                        int nl = buffer.indexOf("\n", pos);
                        int end = nl < 0 ? buffer.length() : nl + 1;
                        String line = buffer.substring(pos, end);
                        pos = end;
                        boolean keep = fmt.equals("L") || fmt.equals("*L");
                        if (!keep && line.endsWith("\n")) {
                            line = line.substring(0, line.length() - 1);
                            if (line.endsWith("\r")) line = line.substring(0, line.length() - 1);
                        }
                        out.add(LuaValue.valueOf(line));
                    }
                    case "a", "*a" -> {
                        String rest = buffer.substring(Math.min(pos, buffer.length()));
                        pos = buffer.length();
                        out.add(LuaValue.valueOf(rest));
                    }
                    case "n", "*n" -> {
                        int start = pos;
                        while (pos < buffer.length() && Character.isWhitespace(buffer.charAt(pos))) pos++;
                        int numStart = pos;
                        if (pos < buffer.length() && (buffer.charAt(pos) == '+' || buffer.charAt(pos) == '-')) pos++;
                        while (pos < buffer.length() && (Character.isDigit(buffer.charAt(pos)) || buffer.charAt(pos) == '.')) pos++;
                        if (pos < buffer.length() && (buffer.charAt(pos) == 'e' || buffer.charAt(pos) == 'E')) {
                            int save = pos;
                            pos++;
                            if (pos < buffer.length() && (buffer.charAt(pos) == '+' || buffer.charAt(pos) == '-')) pos++;
                            int digits = pos;
                            while (pos < buffer.length() && Character.isDigit(buffer.charAt(pos))) pos++;
                            if (pos == digits) pos = save;
                        }
                        if (pos == numStart) {
                            pos = start;
                            if (out.isEmpty()) return LuaValue.NIL;
                            out.add(LuaValue.NIL);
                            return LuaValue.varargsOf(out.toArray(new LuaValue[0]));
                        }
                        try {
                            out.add(LuaValue.valueOf(Double.parseDouble(buffer.substring(numStart, pos))));
                        } catch (NumberFormatException e) {
                            pos = start;
                            if (out.isEmpty()) return LuaValue.NIL;
                            out.add(LuaValue.NIL);
                            return LuaValue.varargsOf(out.toArray(new LuaValue[0]));
                        }
                    }
                    default -> throw new LuaError("bad argument to 'read' (invalid format)");
                }
            }
            return LuaValue.varargsOf(out.toArray(new LuaValue[0]));
        }
    }

    private LuaFileState stateOf(LuaValue table) {
        for (LuaFileState st : openFiles) {
            if (st.table == table) return st;
        }
        return null;
    }

    private LuaTable makeFileTable(LuaFileState st) {
        final LuaTable self = table();
        LuaTable methods = table();
        methods.set("read", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return st.read(values(args, 1));
            }
        });
        methods.set("write", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (st.closed) throw new LuaError("attempt to use a closed file");
                for (int i = 2; i <= args.narg(); i++) st.write(readString(args.arg(i)));
                return self;
            }
        });
        methods.set("close", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                LuaValue[] res = closeState(st);
                return LuaValue.varargsOf(res);
            }
        });
        methods.set("flush", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (st.closed) return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("attempt to use a closed file")});
                st.flush();
                return LuaValue.TRUE;
            }
        });
        methods.set("seek", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (st.closed) throw new LuaError("attempt to use a closed file");
                String whence = args.optjstring(2, "cur");
                int offset = args.optint(3, 0);
                int np = switch (whence) {
                    case "set" -> offset;
                    case "end" -> st.buffer.length() + offset;
                    default -> st.pos + offset;
                };
                if (np < 0) return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("Invalid argument")});
                st.pos = np;
                return LuaValue.valueOf(np);
            }
        });
        methods.set("lines", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return linesIterator(st, values(args, 1), false);
            }
        });
        methods.set("setvbuf", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.TRUE;
            }
        });
        methods.set("isopen", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf(!st.closed);
            }
        });
        LuaTable mt = table();
        mt.set("__index", methods);
        mt.set("__tostring", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf("file (" + st.path + ")");
            }
        });
        mt.set("__close", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                closeState(st);
                return LuaValue.NONE;
            }
        });
        self.setmetatable(mt);
        self.set("__dcos_file", LuaValue.TRUE);
        return self;
    }

    private LuaValue[] closeState(LuaFileState st) {
        if (st.closed) return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("attempt to use a closed file")};
        try {
            st.flush();
        } catch (LuaError e) {
            st.closed = true;
            return new LuaValue[]{LuaValue.NIL, LuaValue.valueOf(e.getMessage())};
        }
        st.closed = true;
        openFiles.remove(st);
        if (inputState == st) inputState = null;
        if (outputState == st) outputState = null;
        return new LuaValue[]{LuaValue.TRUE};
    }

    private LuaValue linesIterator(LuaFileState st, LuaValue[] formats, boolean closeAtEof) {
        return new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (st.closed) return LuaValue.NIL;
                Varargs r = st.read(formats);
                if (r.narg() == 0 || r.arg1().isnil()) {
                    if (closeAtEof && !st.closed) closeState(st);
                    return LuaValue.NIL;
                }
                return r;
            }
        };
    }

    // --- custom os library -------------------------------------------------------------------

    private void installOs() {
        LuaTable os = table();
        os.set("clock", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf(System.nanoTime() / 1e9);
            }
        });
        os.set("time", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                if (args.narg() == 0 || args.arg(1).isnil()) {
                    return LuaValue.valueOf(System.currentTimeMillis() / 1000.0);
                }
                LuaTable t = args.checktable(1);
                int year = t.get("year").optint(1970);
                int month = t.get("month").optint(1);
                int day = t.get("day").optint(1);
                int hour = t.get("hour").optint(12);
                int min = t.get("min").optint(0);
                int sec = t.get("sec").optint(0);
                ZonedDateTime zdt = ZonedDateTime.of(year, month, day, hour, min, sec, 0, ZoneId.systemDefault());
                return LuaValue.valueOf(zdt.toEpochSecond());
            }
        });
        os.set("date", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String fmt = args.optjstring(1, "%c");
                double time = args.narg() > 1 ? args.checkdouble(2) : System.currentTimeMillis() / 1000.0;
                boolean utc = false;
                if (fmt.startsWith("!")) {
                    utc = true;
                    fmt = fmt.substring(1);
                }
                if (fmt.startsWith("*t")) {
                    ZonedDateTime t = Instant.ofEpochMilli((long) (time * 1000)).atZone(utc ? ZoneId.of("UTC") : ZoneId.systemDefault());
                    LuaTable r = table();
                    r.set("year", t.getYear());
                    r.set("month", t.getMonthValue());
                    r.set("day", t.getDayOfMonth());
                    r.set("hour", t.getHour());
                    r.set("min", t.getMinute());
                    r.set("sec", t.getSecond());
                    r.set("wday", t.getDayOfWeek().getValue() % 7 + 1);
                    r.set("yday", t.getDayOfYear());
                    r.set("isdst", LuaValue.FALSE);
                    return r;
                }
                ZonedDateTime t = Instant.ofEpochMilli((long) (time * 1000)).atZone(utc ? ZoneId.of("UTC") : ZoneId.systemDefault());
                return LuaValue.valueOf(strftime(fmt, t));
            }
        });
        os.set("difftime", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf(args.checkdouble(1) - args.checkdouble(2));
            }
        });
        os.set("getenv", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String v = env.getenv(args.checkjstring(1));
                return v == null ? LuaValue.NIL : LuaValue.valueOf(v);
            }
        });
        os.set("exit", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                int code = 0;
                if (args.narg() >= 1) {
                    if (args.arg(1).isboolean()) code = args.arg(1).toboolean() ? 0 : 1;
                    else code = args.optint(1, 0);
                }
                throw new LuaExitSignal(code);
            }
        });
        os.set("remove", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.checkjstring(1);
                String path = env.normalize(raw);
                if (!env.exists(path)) return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("No such file or directory: '" + raw + "'")});
                boolean ok = env.isDir(path) ? env.rmdir(path) : env.remove(path, true);
                return ok ? LuaValue.TRUE : LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("cannot remove '" + raw + "'")});
            }
        });
        os.set("rename", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String src = env.normalize(args.checkjstring(1));
                String dst = env.normalize(args.checkjstring(2));
                boolean ok = env.rename(src, dst);
                return ok ? LuaValue.TRUE : LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("cannot rename file")});
            }
        });
        os.set("tmpname", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf("/tmp/lua_" + Long.toString(System.nanoTime(), 36));
            }
        });
        os.set("execute", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.TRUE;
            }
        });
        os.set("setlocale", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf("C");
            }
        });
        os.set("getcwd", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                return LuaValue.valueOf(env.cwd());
            }
        });
        os.set("chdir", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.checkjstring(1);
                String path = env.normalize(raw);
                if (!env.isDir(path)) return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("No such directory: '" + raw + "'")});
                env.setCwd(path);
                return LuaValue.TRUE;
            }
        });
        globals.set("os", os);
    }

    private static String strftime(String fmt, ZonedDateTime t) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fmt.length(); i++) {
            char c = fmt.charAt(i);
            if (c != '%' || i + 1 >= fmt.length()) {
                sb.append(c);
                continue;
            }
            char d = fmt.charAt(++i);
            switch (d) {
                case 'Y' -> sb.append(t.getYear());
                case 'y' -> sb.append(String.format("%02d", t.getYear() % 100));
                case 'm' -> sb.append(String.format("%02d", t.getMonthValue()));
                case 'd' -> sb.append(String.format("%02d", t.getDayOfMonth()));
                case 'H' -> sb.append(String.format("%02d", t.getHour()));
                case 'I' -> sb.append(String.format("%02d", t.getHour() % 12 == 0 ? 12 : t.getHour() % 12));
                case 'M' -> sb.append(String.format("%02d", t.getMinute()));
                case 'S' -> sb.append(String.format("%02d", t.getSecond()));
                case 'a' -> sb.append(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH).format(t));
                case 'A' -> sb.append(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH).format(t));
                case 'b', 'h' -> sb.append(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH).format(t));
                case 'B' -> sb.append(DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH).format(t));
                case 'p' -> sb.append(t.getHour() < 12 ? "AM" : "PM");
                case 'c' -> sb.append(strftime("%a %b %d %H:%M:%S %Y", t));
                case 'x' -> sb.append(strftime("%m/%d/%y", t));
                case 'X' -> sb.append(strftime("%H:%M:%S", t));
                case '%' -> sb.append('%');
                default -> sb.append('%').append(d);
            }
        }
        return sb.toString();
    }

    // --- package / require / loadfile / dofile -----------------------------------------------

    private final class DcosFinder implements ResourceFinder {
        @Override
        public InputStream findResource(String filename) {
            if (filename == null) return null;
            String path = env.normalize(filename);
            String content = env.readFile(path);
            if (content == null) return null;
            return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void installPackageAndLoad() {
        LuaValue existingPkg = globals.get("package");
        LuaTable pkg = existingPkg.istable() ? existingPkg.checktable() : table();
        LuaValue existingLoaded = pkg.get("loaded");
        LuaTable loaded = existingLoaded.istable() ? existingLoaded.checktable() : table();
        LuaTable preload = table();
        LuaTable emptySearchers = table();
        pkg.set("loaded", loaded);
        pkg.set("preload", preload);
        pkg.set("path", LuaValue.valueOf("./?.lua;./?/init.lua;/usr/lib/lua/?.lua;/tmp/?.lua"));
        pkg.set("cpath", LuaValue.valueOf(""));
        pkg.set("config", LuaValue.valueOf("/\n;\n?\n!\n-\n"));
        pkg.set("searchers", emptySearchers);
        pkg.set("loaders", emptySearchers);
        pkg.set("searchpath", LuaValue.NIL);
        pkg.set("loadlib", LuaValue.NIL);
        globals.set("package", pkg);

        for (String name : new String[]{"_G", "string", "table", "math", "bit32", "coroutine", "io", "os", "package"}) {
            LuaValue v = "package".equals(name) ? pkg : globals.get(name);
            if (!v.isnil()) loaded.set(name, v);
        }
        loaded.set("_G", globals);

        globals.set("require", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String name = args.checkjstring(1);
                LuaValue existing = loaded.get(name);
                if (!existing.isnil()) return existing;
                LuaValue loader = preload.get(name);
                if (!loader.isnil()) {
                    LuaValue res = loader.call(name);
                    if (res.isnil()) res = LuaValue.TRUE;
                    loaded.set(name, res);
                    return res;
                }
                String modPath = name.replace('.', '/');
                String pathTemplate = pkg.get("path").tojstring();
                String found = null;
                for (String tmpl : pathTemplate.split(";")) {
                    String candidate = tmpl.replace("?", modPath);
                    String abs = env.normalize(candidate);
                    if (env.isFile(abs)) {
                        found = abs;
                        break;
                    }
                }
                if (found == null) {
                    throw new LuaError("module '" + name + "' not found:\n\tno file in " + pathTemplate);
                }
                String src = env.readFile(found);
                LuaValue chunk = globals.load(src == null ? "" : src, "@" + found);
                LuaValue res = chunk.call(name);
                if (res.isnil()) res = LuaValue.TRUE;
                loaded.set(name, res);
                return res;
            }
        });
        globals.set("loadfile", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.checkjstring(1);
                String path = env.normalize(raw);
                String src = env.readFile(path);
                if (src == null) return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf("cannot open " + raw + ": No such file or directory")});
                try {
                    LuaValue chunk = globals.load(src, "@" + raw);
                    return chunk;
                } catch (LuaError e) {
                    return LuaValue.varargsOf(new LuaValue[]{LuaValue.NIL, LuaValue.valueOf(e.getMessage())});
                }
            }
        });
        globals.set("dofile", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                String raw = args.narg() >= 1 ? args.checkjstring(1) : null;
                if (raw == null) throw new LuaError("dofile needs a filename in DCOS");
                String path = env.normalize(raw);
                String src = env.readFile(path);
                if (src == null) throw new LuaError("cannot open " + raw + ": No such file or directory");
                LuaValue chunk = globals.load(src, "@" + raw);
                return chunk.call();
            }
        });
    }

    // --- interruptible instruction hook ------------------------------------------------------

    private static final class InterruptDebugLib extends DebugLib {
        private int ticks = 0;

        @Override
        public void onInstruction(int pc, Varargs v, int top) {
            if ((++ticks & 255) == 0) ScriptResourceManager.heartbeat();
            if (Thread.currentThread().isInterrupted()) {
                Thread.interrupted();
                throw new LuaError("interrupted");
            }
            super.onInstruction(pc, v, top);
        }
    }

    // --- interactive REPL --------------------------------------------------------------------

    public Repl createRepl() {
        Repl r = new Repl();
        activeRepl = r;
        return r;
    }

    public final class Repl {
        private final StringBuilder buffer = new StringBuilder();
        private boolean exited;
        private int lastExitCode;
        private int lastStatus;

        public String prompt() {
            return buffer.length() > 0 ? ">> " : "> ";
        }

        public boolean isIncomplete() {
            return buffer.length() > 0;
        }

        public boolean exited() {
            return exited;
        }

        public int lastExitCode() {
            return lastExitCode;
        }

        public int lastStatus() {
            return lastStatus;
        }

        public void cancel() {
            buffer.setLength(0);
        }

        public void feed(String line) {
            if (exited) return;
            if (line == null) {
                env.write("\n", false);
                exited = true;
                cleanupCoroutines();
                env.flush();
                return;
            }
            if (buffer.length() == 0 && line.trim().isEmpty()) {
                lastStatus = 0;
                return;
            }
            if (buffer.length() == 0 && line.startsWith("=")) {
                buffer.append("return ").append(line.substring(1)).append('\n');
            } else {
                buffer.append(line).append('\n');
            }
            String text = buffer.toString();
            LuaValue chunk = tryLoadInteractive(text);
            if (chunk == null) {
                if (isIncompleteError()) return; // keep buffering
                buffer.setLength(0);
                lastStatus = 1;
                env.flush();
                return;
            }
            buffer.setLength(0);
            try {
                Varargs res = chunk.invoke();
                if (res.narg() > 0) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i <= res.narg(); i++) {
                        if (i > 1) sb.append('\t');
                        sb.append(res.arg(i).tojstring());
                    }
                    env.write(sb.append('\n').toString(), false);
                }
                lastStatus = 0;
            } catch (LuaExitSignal exit) {
                exited = true;
                lastExitCode = exit.code;
                lastStatus = 2;
                cleanupCoroutines();
            } catch (LuaError e) {
                reportError(e);
                lastStatus = 1;
            } finally {
                env.flush();
            }
        }

        private String lastError;

        private LuaValue tryLoadInteractive(String text) {
            String trimmed = text.trim();
            boolean isReturn = trimmed.startsWith("return ");
            if (!isReturn && !trimmed.contains("\n") && !trimmed.isEmpty()) {
                try {
                    LuaValue chunk = globals.load("return " + trimmed, "=stdin");
                    lastError = null;
                    return chunk;
                } catch (LuaError ignored) {
                    // fall through to statement compilation
                }
            }
            try {
                LuaValue chunk = globals.load(text, "=stdin");
                lastError = null;
                return chunk;
            } catch (LuaError e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                lastError = msg;
                if (isIncompleteMessage(msg)) return null;
                env.write("lua: " + msg + "\n", true);
                return null;
            }
        }

        private boolean isIncompleteMessage(String msg) {
            if (msg == null) return false;
            return msg.contains("<eof>") || msg.contains("near '<eof>'") || msg.contains("expected (to close")
                    || msg.contains("'end' expected") || msg.contains("'until' expected");
        }

        private boolean isIncompleteError() {
            return isIncompleteMessage(lastError);
        }
    }
}
