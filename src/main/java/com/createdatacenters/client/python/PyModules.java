package com.createdatacenters.client.python;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Standard library modules for the DCOS Python runtime. */
final class PyModules {
    private PyModules() {}

    static PyModule create(PyInterpreter in, String name) {
        switch (name) {
            case "sys": return sys(in);
            case "builtins": return builtins(in);
            case "os": return os(in);
            case "os.path": case "posixpath": return osPath(in);
            case "math": return math(in);
            case "random": return random(in);
            case "time": return time(in);
            case "json": return json(in);
            case "re": return re(in);
            case "string": return string(in);
            case "collections": return collections(in);
            case "itertools": return itertools(in);
            case "functools": return functools(in);
            case "copy": return copy(in);
            case "hashlib": return hashlib(in);
            case "base64": return base64(in);
            case "platform": return platform(in);
            case "shutil": return shutil(in);
            case "statistics": return statistics(in);
            case "datetime": return datetime(in);
            case "io": return io(in);
            case "typing": return typing(in);
            default: return null;
        }
    }

    private static PyModule mod(String name) {
        PyModule m = new PyModule(name);
        m.attrs.put("__name__", new PyStr(name));
        return m;
    }

    private static PyObj fn(String name, PyNative nativeFn) {
        return new PyNativeFunction(name, nativeFn);
    }

    private static PyNativeFunction put(PyModule m, String name, PyNative nativeFn) {
        PyNativeFunction f = new PyNativeFunction(name, nativeFn);
        m.attrs.put(name, f);
        return f;
    }

    private static void put(PyModule m, String name, PyObj value) {
        m.attrs.put(name, value);
    }

    private static PyObj g(List<PyObj> args, int i) {
        return i >= 0 && i < args.size() ? args.get(i) : null;
    }

    private static String s(PyInterpreter in, PyObj o) {
        return PyFormat.str(o, in);
    }

    // --- sys ---------------------------------------------------------------------------------

    private static PyModule sys(PyInterpreter in) {
        PyModule m = mod("sys");
        put(m, "argv", new PyList(new ArrayList<>(List.of(new PyStr("")))));
        List<PyObj> path = new ArrayList<>();
        for (String p : List.of("/usr/lib/python3", "/usr/lib/python3.12", "/root", "/tmp", "/usr/local/lib/python3.12")) {
            path.add(new PyStr(p));
        }
        put(m, "path", new PyList(path));
        PyDict modulesDict = new PyDict();
        for (Map.Entry<String, PyObj> e : in.modules.entrySet()) modulesDict.map.put(new PyStr(e.getKey()), e.getValue());
        put(m, "modules", modulesDict);
        put(m, "version", new PyStr("3.12.0 (DCOS Python, Built-in)"));
        put(m, "version_info", new PyTuple(List.of(new PyInt(3), new PyInt(12), new PyInt(0), new PyStr("final"), new PyInt(0))));
        put(m, "platform", new PyStr("linux"));
        put(m, "maxsize", new PyInt(Long.MAX_VALUE));
        put(m, "byteorder", new PyStr("little"));
        put(m, "executable", new PyStr("/usr/bin/python3"));
        put(m, "prefix", new PyStr("/usr"));
        put(m, "hexversion", new PyInt(0x030c00f0));
        put(m, "version_info", new PyTuple(List.of(new PyInt(3), new PyInt(12), new PyInt(0), new PyStr("final"), new PyInt(0))));
        put(m, "getrecursionlimit", fn("getrecursionlimit", (i, args, kw, l) -> new PyInt(i.recursionLimit)));
        put(m, "setrecursionlimit", fn("setrecursionlimit", (i, args, kw, l) -> {
            i.recursionLimit = PyRuntime.toBigInt(g(args, 0), i).intValue();
            return PyNone.INSTANCE;
        }));
        put(m, "exit", fn("exit", (i, args, kw, l) -> {
            PyInstance exc = new PyInstance(i.types.get("SystemExit"));
            exc.fields.put("args", new PyTuple(g(args, 0) == null ? List.of() : List.of(g(args, 0))));
            throw i.newRaise(exc);
        }));
        put(m, "getdefaultencoding", fn("getdefaultencoding", (i, args, kw, l) -> new PyStr("utf-8")));
        put(m, "getfilesystemencoding", fn("getfilesystemencoding", (i, args, kw, l) -> new PyStr("utf-8")));
        put(m, "getsizeof", fn("getsizeof", (i, args, kw, l) -> new PyInt(64)));
        put(m, "settrace", fn("settrace", (i, args, kw, l) -> PyNone.INSTANCE));
        put(m, "setprofile", fn("setprofile", (i, args, kw, l) -> PyNone.INSTANCE));
        put(m, "intern", fn("intern", (i, args, kw, l) -> g(args, 0)));
        put(m, "getrefcount", fn("getrefcount", (i, args, kw, l) -> new PyInt(2)));
        put(m, "getswitchinterval", fn("getswitchinterval", (i, args, kw, l) -> new PyFloat(0.005)));
        put(m, "setswitchinterval", fn("setswitchinterval", (i, args, kw, l) -> PyNone.INSTANCE));
        put(m, "get_int_max_str_digits", fn("get_int_max_str_digits", (i, args, kw, l) -> new PyInt(4300)));
        put(m, "set_int_max_str_digits", fn("set_int_max_str_digits", (i, args, kw, l) -> PyNone.INSTANCE));
        put(m, "getwindowsversion", fn("getwindowsversion", (i, args, kw, l) -> { throw i.throwError("AttributeError", "module 'sys' has no attribute 'getwindowsversion'"); }));
        put(m, "float_info", new PySimpleObject("sys.float_info"));
        put(m, "implementation", new PySimpleObject("sys.implementation"));

        PySimpleObject stdout = new PySimpleObject("TextIOWrapper");
        stdout.attrs.put("write", fn("write", (i, args, kw, l) -> {
            String text = s(i, g(args, 0));
            i.writeOut(text);
            return new PyInt(text.length());
        }));
        stdout.attrs.put("flush", fn("flush", (i, args, kw, l) -> PyNone.INSTANCE));
        stdout.attrs.put("isatty", fn("isatty", (i, args, kw, l) -> PyBool.FALSE));
        stdout.attrs.put("encoding", new PyStr("utf-8"));
        PySimpleObject stderr = new PySimpleObject("TextIOWrapper");
        stderr.attrs.put("write", fn("write", (i, args, kw, l) -> {
            String text = s(i, g(args, 0));
            i.writeErr(text);
            return new PyInt(text.length());
        }));
        stderr.attrs.put("flush", fn("flush", (i, args, kw, l) -> PyNone.INSTANCE));
        stderr.attrs.put("isatty", fn("isatty", (i, args, kw, l) -> PyBool.FALSE));
        stderr.attrs.put("encoding", new PyStr("utf-8"));
        PySimpleObject stdin = new PySimpleObject("TextIOWrapper");
        stdin.attrs.put("readline", fn("readline", (i, args, kw, l) -> {
            String line = i.env.readLine("");
            return line == null ? new PyStr("") : new PyStr(line + "\n");
        }));
        stdin.attrs.put("read", fn("read", (i, args, kw, l) -> {
            String line = i.env.readLine("");
            return line == null ? new PyStr("") : new PyStr(line);
        }));
        put(m, "stdout", stdout);
        put(m, "stderr", stderr);
        put(m, "stdin", stdin);
        put(m, "exc_info", fn("exc_info", (i, args, kw, l) -> {
            PyObj cur = i.currentExceptions.isEmpty() ? PyNone.INSTANCE : i.currentExceptions.peek();
            return new PyTuple(List.of(i.typeOf(cur), cur, PyNone.INSTANCE));
        }));
        return m;
    }

    private static PyModule builtins(PyInterpreter in) {
        PyModule m = mod("builtins");
        m.attrs.putAll(in.builtins);
        return m;
    }

    // --- os / os.path ------------------------------------------------------------------------

    private static PyModule os(PyInterpreter in) {
        PyModule m = mod("os");
        m.attrs.put("name", new PyStr("posix"));
        m.attrs.put("sep", new PyStr("/"));
        m.attrs.put("pathsep", new PyStr(":"));
        m.attrs.put("linesep", new PyStr("\n"));
        m.attrs.put("curdir", new PyStr("."));
        m.attrs.put("pardir", new PyStr(".."));
        m.attrs.put("defpath", new PyStr("/bin:/usr/bin"));
        m.attrs.put("getcwd", fn("getcwd", (i, args, kw, l) -> new PyStr(i.env.cwd())));
        m.attrs.put("getcwdb", fn("getcwdb", (i, args, kw, l) -> new PyBytes(i.env.cwd().getBytes(StandardCharsets.UTF_8))));
        m.attrs.put("chdir", fn("chdir", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (!i.env.isDir(path)) {
                if (i.env.exists(path)) throw i.throwError("NotADirectoryError", "Not a directory: '" + raw + "'");
                throw i.fileNotFound(raw);
            }
            i.env.setCwd(path);
            return PyNone.INSTANCE;
        }));
        m.attrs.put("listdir", fn("listdir", (i, args, kw, l) -> {
            String raw = args.isEmpty() || args.get(0) instanceof PyNone ? "." : s(i, args.get(0));
            String path = i.env.normalize(raw);
            if (!i.env.exists(path)) throw i.fileNotFound(raw);
            if (!i.env.isDir(path)) throw i.throwError("NotADirectoryError", "Not a directory: '" + raw + "'");
            List<PyObj> out = new ArrayList<>();
            for (String n : i.env.listDir(path)) out.add(new PyStr(n));
            return new PyList(out);
        }));
        m.attrs.put("scandir", fn("scandir", (i, args, kw, l) -> {
            String raw = args.isEmpty() ? "." : s(i, args.get(0));
            String path = i.env.normalize(raw);
            if (!i.env.isDir(path)) throw i.fileNotFound(raw);
            List<PyObj> out = new ArrayList<>();
            for (String n : i.env.listDir(path)) {
                String child = DcosPath.join(path, n);
                PySimpleObject entry = new PySimpleObject("DirEntry");
                entry.attrs.put("name", new PyStr(n));
                entry.attrs.put("path", new PyStr(child));
                entry.attrs.put("is_dir", fn("is_dir", (ii, aa, kk, ll) -> PyBool.of(ii.env.isDir(child))));
                entry.attrs.put("is_file", fn("is_file", (ii, aa, kk, ll) -> PyBool.of(ii.env.isFile(child))));
                entry.attrs.put("__fspath__", fn("__fspath__", (ii, aa, kk, ll) -> new PyStr(child)));
                out.add(entry);
            }
            final java.util.Iterator<PyObj> it = out.iterator();
            return new PyIterObject("ScandirIterator", ii -> {
                if (!it.hasNext()) throw ii.stopIteration();
                return it.next();
            });
        }));
        m.attrs.put("mkdir", fn("mkdir", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (i.env.exists(path)) throw i.throwError("FileExistsError", "File exists: '" + raw + "'");
            if (!i.env.mkdir(path, false)) throw i.fileNotFound(raw);
            return PyNone.INSTANCE;
        }));
        m.attrs.put("makedirs", fn("makedirs", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            boolean existOk = kw.containsKey("exist_ok") && i.truthy(kw.get("exist_ok"));
            String path = i.env.normalize(raw);
            if (i.env.isDir(path)) {
                if (existOk) return PyNone.INSTANCE;
                throw i.throwError("FileExistsError", "File exists: '" + raw + "'");
            }
            if (!i.env.mkdir(path, true)) throw i.fileNotFound(raw);
            return PyNone.INSTANCE;
        }));
        m.attrs.put("remove", fn("remove", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (i.env.isDir(path)) throw i.throwError("IsADirectoryError", "'" + raw + "'");
            if (!i.env.isFile(path)) throw i.fileNotFound(raw);
            if (!i.env.remove(path, false)) throw i.throwError("OSError", "cannot remove '" + raw + "'");
            return PyNone.INSTANCE;
        }));
        m.attrs.put("unlink", m.attrs.get("remove"));
        m.attrs.put("rmdir", fn("rmdir", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (!i.env.isDir(path)) throw i.fileNotFound(raw);
            if (!i.env.rmdir(path)) throw i.throwError("OSError", "Directory not empty: '" + raw + "'");
            return PyNone.INSTANCE;
        }));
        m.attrs.put("remove", m.attrs.get("remove"));
        m.attrs.put("rename", fn("rename", (i, args, kw, l) -> {
            String src = i.env.normalize(s(i, g(args, 0)));
            String dst = i.env.normalize(s(i, g(args, 1)));
            if (!i.env.exists(src)) throw i.fileNotFound(s(i, g(args, 0)));
            if (!i.env.rename(src, dst)) throw i.throwError("OSError", "cannot rename");
            return PyNone.INSTANCE;
        }));
        m.attrs.put("replace", m.attrs.get("rename"));
        m.attrs.put("getenv", fn("getenv", (i, args, kw, l) -> {
            String v = i.env.getenv(s(i, g(args, 0)));
            if (v == null) return args.size() > 1 ? args.get(1) : PyNone.INSTANCE;
            return new PyStr(v);
        }));
        m.attrs.put("getpid", fn("getpid", (i, args, kw, l) -> new PyInt(100)));
        m.attrs.put("getppid", fn("getppid", (i, args, kw, l) -> new PyInt(1)));
        m.attrs.put("getuid", fn("getuid", (i, args, kw, l) -> new PyInt(0)));
        m.attrs.put("geteuid", fn("geteuid", (i, args, kw, l) -> new PyInt(0)));
        m.attrs.put("getgid", fn("getgid", (i, args, kw, l) -> new PyInt(0)));
        m.attrs.put("cpu_count", fn("cpu_count", (i, args, kw, l) -> new PyInt(4)));
        m.attrs.put("urandom", fn("urandom", (i, args, kw, l) -> {
            int n = PyRuntime.toBigInt(g(args, 0), i).intValue();
            byte[] b = new byte[Math.max(0, n)];
            i.random.nextBytes(b);
            return new PyBytes(b);
        }));
        m.attrs.put("system", fn("system", (i, args, kw, l) -> new PyInt(0)));
        m.attrs.put("uname", fn("uname", (i, args, kw, l) -> {
            PySimpleObject u = new PySimpleObject("posix.uname_result");
            u.attrs.put("sysname", new PyStr("Linux"));
            u.attrs.put("nodename", new PyStr(i.env.hostname()));
            u.attrs.put("release", new PyStr("6.1.0-dcos"));
            u.attrs.put("version", new PyStr("#1 SMP PREEMPT_DYNAMIC"));
            u.attrs.put("machine", new PyStr("x86_64"));
            return u;
        }));
        PyDict environ = new PyDict();
        for (Map.Entry<String, String> e : in.env.environ().entrySet()) {
            environ.map.put(new PyStr(e.getKey()), new PyStr(e.getValue()));
        }
        m.attrs.put("environ", environ);
        m.attrs.put("path", osPath(in));
        return m;
    }

    private static PyModule osPath(PyInterpreter in) {
        PyModule m = mod("os.path");
        m.attrs.put("sep", new PyStr("/"));
        m.attrs.put("altsep", PyNone.INSTANCE);
        m.attrs.put("pathsep", new PyStr(":"));
        m.attrs.put("extsep", new PyStr("."));
        m.attrs.put("curdir", new PyStr("."));
        m.attrs.put("pardir", new PyStr(".."));
        m.attrs.put("join", fn("join", (i, args, kw, l) -> {
            String out = "";
            for (PyObj o : args) {
                String p = s(i, o);
                if (p.startsWith("/")) out = p;
                else if (out.isEmpty()) out = p;
                else out = out.endsWith("/") ? out + p : out + "/" + p;
            }
            return new PyStr(out.isEmpty() ? "" : out);
        }));
        m.attrs.put("dirname", fn("dirname", (i, args, kw, l) -> {
            String p = s(i, g(args, 0));
            int idx = p.lastIndexOf('/');
            if (idx < 0) return new PyStr("");
            if (idx == 0) return new PyStr("/");
            return new PyStr(p.substring(0, idx));
        }));
        m.attrs.put("basename", fn("basename", (i, args, kw, l) -> {
            String p = s(i, g(args, 0));
            int idx = p.lastIndexOf('/');
            return new PyStr(idx < 0 ? p : p.substring(idx + 1));
        }));
        m.attrs.put("split", fn("split", (i, args, kw, l) -> {
            String p = s(i, g(args, 0));
            int idx = p.lastIndexOf('/');
            if (idx < 0) return new PyTuple(List.of(new PyStr(""), new PyStr(p)));
            if (idx == 0) return new PyTuple(List.of(new PyStr("/"), new PyStr(p.substring(1))));
            return new PyTuple(List.of(new PyStr(p.substring(0, idx)), new PyStr(p.substring(idx + 1))));
        }));
        m.attrs.put("splitext", fn("splitext", (i, args, kw, l) -> {
            String p = s(i, g(args, 0));
            int slash = p.lastIndexOf('/');
            int dot = p.lastIndexOf('.');
            if (dot <= slash + 1) return new PyTuple(List.of(new PyStr(p), new PyStr("")));
            return new PyTuple(List.of(new PyStr(p.substring(0, dot)), new PyStr(p.substring(dot))));
        }));
        m.attrs.put("isabs", fn("isabs", (i, args, kw, l) -> PyBool.of(s(i, g(args, 0)).startsWith("/"))));
        m.attrs.put("exists", fn("exists", (i, args, kw, l) -> PyBool.of(i.env.exists(i.env.normalize(s(i, g(args, 0)))))));
        m.attrs.put("isfile", fn("isfile", (i, args, kw, l) -> PyBool.of(i.env.isFile(i.env.normalize(s(i, g(args, 0)))))));
        m.attrs.put("isdir", fn("isdir", (i, args, kw, l) -> PyBool.of(i.env.isDir(i.env.normalize(s(i, g(args, 0)))))));
        m.attrs.put("lexists", m.attrs.get("exists"));
        m.attrs.put("abspath", fn("abspath", (i, args, kw, l) -> new PyStr(i.env.normalize(s(i, g(args, 0))))));
        m.attrs.put("realpath", m.attrs.get("abspath"));
        m.attrs.put("normpath", fn("normpath", (i, args, kw, l) -> new PyStr(i.env.normalize(s(i, g(args, 0))))));
        m.attrs.put("getsize", fn("getsize", (i, args, kw, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (!i.env.exists(path)) throw i.fileNotFound(raw);
            return new PyInt(i.env.fileSize(path));
        }));
        m.attrs.put("expanduser", fn("expanduser", (i, args, kw, l) -> {
            String p = s(i, g(args, 0));
            if (p.equals("~") || p.startsWith("~/")) return new PyStr(i.env.home() + p.substring(1));
            return new PyStr(p);
        }));
        m.attrs.put("commonprefix", fn("commonprefix", (i, args, kw, l) -> {
            List<PyObj> list = i.toList(g(args, 0));
            if (list.isEmpty()) return new PyStr("");
            String pre = s(i, list.get(0));
            for (PyObj o : list) {
                String cur = s(i, o);
                int n = 0;
                while (n < pre.length() && n < cur.length() && pre.charAt(n) == cur.charAt(n)) n++;
                pre = pre.substring(0, n);
            }
            return new PyStr(pre);
        }));
        return m;
    }

    // --- math --------------------------------------------------------------------------------

    private static PyModule math(PyInterpreter in) {
        PyModule m = mod("math");
        put(m, "pi", new PyFloat(Math.PI));
        put(m, "e", new PyFloat(Math.E));
        put(m, "tau", new PyFloat(Math.PI * 2));
        put(m, "inf", new PyFloat(Double.POSITIVE_INFINITY));
        put(m, "nan", new PyFloat(Double.NaN));
        m.attrs.put("sqrt", fn("sqrt", (i, a, k, l) -> {
            double x = PyRuntime.toDouble(g(a, 0), i);
            if (x < 0) throw i.valueError("math domain error");
            return new PyFloat(Math.sqrt(x));
        }));
        m.attrs.put("isqrt", fn("isqrt", (i, a, k, l) -> {
            BigInteger x = PyRuntime.toBigInt(g(a, 0), i);
            if (x.signum() < 0) throw i.valueError("isqrt() argument must be nonnegative");
            return new PyInt(x.sqrt());
        }));
        m.attrs.put("floor", fn("floor", (i, a, k, l) -> new PyInt(new java.math.BigDecimal(PyRuntime.toDouble(g(a, 0), i)).setScale(0, java.math.RoundingMode.FLOOR).toBigInteger())));
        m.attrs.put("ceil", fn("ceil", (i, a, k, l) -> new PyInt(new java.math.BigDecimal(PyRuntime.toDouble(g(a, 0), i)).setScale(0, java.math.RoundingMode.CEILING).toBigInteger())));
        m.attrs.put("trunc", fn("trunc", (i, a, k, l) -> {
            if (PyRuntime.isInteger(g(a, 0))) return g(a, 0);
            return new PyInt(new java.math.BigDecimal(PyRuntime.toDouble(g(a, 0), i)).toBigInteger());
        }));
        m.attrs.put("fabs", fn("fabs", (i, a, k, l) -> new PyFloat(Math.abs(PyRuntime.toDouble(g(a, 0), i)))));
        m.attrs.put("pow", fn("pow", (i, a, k, l) -> new PyFloat(Math.pow(PyRuntime.toDouble(g(a, 0), i), PyRuntime.toDouble(g(a, 1), i)))));
        m.attrs.put("exp", fn("exp", (i, a, k, l) -> new PyFloat(Math.exp(PyRuntime.toDouble(g(a, 0), i)))));
        m.attrs.put("expm1", fn("expm1", (i, a, k, l) -> new PyFloat(Math.expm1(PyRuntime.toDouble(g(a, 0), i)))));
        m.attrs.put("log", fn("log", (i, a, k, l) -> {
            double x = PyRuntime.toDouble(g(a, 0), i);
            if (a.size() > 1) {
                double base = PyRuntime.toDouble(a.get(1), i);
                if (x <= 0 || base <= 0 || base == 1) throw i.valueError("math domain error");
                return new PyFloat(Math.log(x) / Math.log(base));
            }
            if (x <= 0) throw i.valueError("math domain error");
            return new PyFloat(Math.log(x));
        }));
        m.attrs.put("log2", fn("log2", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            if (x <= 0) throw i.valueError("math domain error");
            return new PyFloat(Math.log(x) / Math.log(2));
        }));
        m.attrs.put("log10", fn("log10", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            if (x <= 0) throw i.valueError("math domain error");
            return new PyFloat(Math.log10(x));
        }));
        m.attrs.put("log1p", fn("log1p", (i, args, k, l) -> new PyFloat(Math.log1p(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("sin", fn("sin", (i, args, k, l) -> new PyFloat(Math.sin(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("cos", fn("cos", (i, args, k, l) -> new PyFloat(Math.cos(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("tan", fn("tan", (i, args, k, l) -> new PyFloat(Math.tan(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("asin", fn("asin", (i, args, k, l) -> new PyFloat(Math.asin(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("acos", fn("acos", (i, args, k, l) -> new PyFloat(Math.acos(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("atan", fn("atan", (i, args, k, l) -> new PyFloat(Math.atan(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("atan2", fn("atan2", (i, args, k, l) -> new PyFloat(Math.atan2(PyRuntime.toDouble(g(args, 0), i), PyRuntime.toDouble(g(args, 1), i)))));
        m.attrs.put("sinh", fn("sinh", (i, args, k, l) -> new PyFloat(Math.sinh(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("cosh", fn("cosh", (i, args, k, l) -> new PyFloat(Math.cosh(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("tanh", fn("tanh", (i, args, k, l) -> new PyFloat(Math.tanh(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("asinh", fn("asinh", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            return new PyFloat(Math.log(x + Math.sqrt(x * x + 1)));
        }));
        m.attrs.put("acosh", fn("acosh", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            if (x < 1) throw i.valueError("math domain error");
            return new PyFloat(Math.log(x + Math.sqrt(x * x - 1)));
        }));
        m.attrs.put("atanh", fn("atanh", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            if (x <= -1 || x >= 1) throw i.valueError("math domain error");
            return new PyFloat(0.5 * Math.log((1 + x) / (1 - x)));
        }));
        m.attrs.put("degrees", fn("degrees", (i, args, k, l) -> new PyFloat(Math.toDegrees(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("radians", fn("radians", (i, args, k, l) -> new PyFloat(Math.toRadians(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("hypot", fn("hypot", (i, args, k, l) -> {
            double sum = 0;
            for (PyObj o : args) {
                double d = PyRuntime.toDouble(o, i);
                sum += d * d;
            }
            return new PyFloat(Math.sqrt(sum));
        }));
        m.attrs.put("dist", fn("dist", (i, args, k, l) -> {
            List<PyObj> p = i.toList(g(args, 0));
            List<PyObj> q = i.toList(g(args, 1));
            if (p.size() != q.size()) throw i.valueError("both points must have the same number of dimensions");
            double sum = 0;
            for (int n = 0; n < p.size(); n++) {
                double d = PyRuntime.toDouble(p.get(n), i) - PyRuntime.toDouble(q.get(n), i);
                sum += d * d;
            }
            return new PyFloat(Math.sqrt(sum));
        }));
        m.attrs.put("factorial", fn("factorial", (i, args, k, l) -> {
            BigInteger n = PyRuntime.toBigInt(g(args, 0), i);
            if (n.signum() < 0) throw i.valueError("factorial() not defined for negative values");
            if (n.compareTo(BigInteger.valueOf(10000)) > 0) throw i.overflowError("factorial() argument too large");
            BigInteger out = BigInteger.ONE;
            for (int c = 2; c <= n.intValue(); c++) out = out.multiply(BigInteger.valueOf(c));
            return new PyInt(out);
        }));
        m.attrs.put("gcd", fn("gcd", (i, args, k, l) -> {
            BigInteger g = BigInteger.ZERO;
            for (PyObj o : args) g = g.gcd(PyRuntime.toBigInt(o, i));
            return new PyInt(g);
        }));
        m.attrs.put("lcm", fn("lcm", (i, args, k, l) -> {
            if (args.isEmpty()) return new PyInt(1);
            BigInteger v = PyRuntime.toBigInt(args.get(0), i);
            for (int n = 1; n < args.size(); n++) {
                BigInteger b = PyRuntime.toBigInt(args.get(n), i);
                if (v.signum() == 0 || b.signum() == 0) { v = BigInteger.ZERO; continue; }
                v = v.divide(v.gcd(b)).multiply(b).abs();
            }
            return new PyInt(v);
        }));
        m.attrs.put("comb", fn("comb", (i, args, k, l) -> {
            BigInteger n = PyRuntime.toBigInt(g(args, 0), i), r = PyRuntime.toBigInt(g(args, 1), i);
            if (r.signum() < 0 || r.compareTo(n) > 0) throw i.valueError("invalid arguments for comb");
            return new PyInt(binomial(n.intValue(), r.intValue()));
        }));
        m.attrs.put("perm", fn("perm", (i, args, k, l) -> {
            int n = PyRuntime.toBigInt(g(args, 0), i).intValue();
            int r = args.size() > 1 && !(args.get(1) instanceof PyNone) ? PyRuntime.toBigInt(args.get(1), i).intValue() : n;
            if (r < 0 || r > n) throw i.valueError("invalid arguments for perm");
            BigInteger out = BigInteger.ONE;
            for (int c = n - r + 1; c <= n; c++) out = out.multiply(BigInteger.valueOf(c));
            return new PyInt(out);
        }));
        m.attrs.put("prod", fn("prod", (i, args, k, l) -> {
            BigInteger total = args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i) : BigInteger.ONE;
            for (PyObj o : i.toList(g(args, 0))) total = total.multiply(PyRuntime.toBigInt(o, i));
            return new PyInt(total);
        }));
        m.attrs.put("isclose", fn("isclose", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i), y = PyRuntime.toDouble(g(args, 1), i);
            double rel = k.containsKey("rel_tol") ? PyRuntime.toDouble(k.get("rel_tol"), i) : 1e-9;
            double abs = k.containsKey("abs_tol") ? PyRuntime.toDouble(k.get("abs_tol"), i) : 0.0;
            return PyBool.of(Math.abs(x - y) <= Math.max(rel * Math.max(Math.abs(x), Math.abs(y)), abs));
        }));
        m.attrs.put("isnan", fn("isnan", (i, args, k, l) -> PyBool.of(Double.isNaN(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("isinf", fn("isinf", (i, args, k, l) -> PyBool.of(Double.isInfinite(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("isfinite", fn("isfinite", (i, args, k, l) -> PyBool.of(Double.isFinite(PyRuntime.toDouble(g(args, 0), i)))));
        m.attrs.put("fmod", fn("fmod", (i, args, k, l) -> new PyFloat(Math.IEEEremainder(PyRuntime.toDouble(g(args, 0), i), PyRuntime.toDouble(g(args, 1), i)))));
        m.attrs.put("copysign", fn("copysign", (i, args, k, l) -> new PyFloat(Math.copySign(PyRuntime.toDouble(g(args, 0), i), PyRuntime.toDouble(g(args, 1), i)))));
        m.attrs.put("frexp", fn("frexp", (i, args, k, l) -> {
            double x = PyRuntime.toDouble(g(args, 0), i);
            if (x == 0 || !Double.isFinite(x)) return new PyTuple(List.of(new PyFloat(x), new PyInt(0)));
            int exp = Math.getExponent(x) + 1;
            double mant = Math.scalb(x, -exp);
            return new PyTuple(List.of(new PyFloat(mant), new PyInt(exp)));
        }));
        m.attrs.put("ldexp", fn("ldexp", (i, args, k, l) -> new PyFloat(Math.scalb(PyRuntime.toDouble(g(args, 0), i), PyRuntime.toBigInt(g(args, 1), i).intValue()))));
        return m;
    }

    private static BigInteger binomial(int n, int r) {
        if (r < 0 || r > n) return BigInteger.ZERO;
        r = Math.min(r, n - r);
        BigInteger out = BigInteger.ONE;
        for (int i = 0; i < r; i++) {
            out = out.multiply(BigInteger.valueOf(n - i)).divide(BigInteger.valueOf(i + 1));
        }
        return out;
    }

    // --- random ------------------------------------------------------------------------------

    private static PyModule random(PyInterpreter in) {
        PyModule m = mod("random");
        m.attrs.put("seed", fn("seed", (i, args, k, l) -> {
            if (args.isEmpty() || args.get(0) instanceof PyNone) i.random.setSeed(System.nanoTime());
            else if (args.get(0) instanceof PyStr st) i.random.setSeed(st.value.hashCode());
            else i.random.setSeed(PyRuntime.toBigInt(args.get(0), i).longValue());
            return PyNone.INSTANCE;
        }));
        m.attrs.put("random", fn("random", (i, args, k, l) -> new PyFloat(i.random.nextDouble())));
        m.attrs.put("uniform", fn("uniform", (i, args, k, l) -> {
            double a = PyRuntime.toDouble(g(args, 0), i), b = PyRuntime.toDouble(g(args, 1), i);
            return new PyFloat(a + (b - a) * i.random.nextDouble());
        }));
        m.attrs.put("randint", fn("randint", (i, args, k, l) -> {
            BigInteger lo = PyRuntime.toBigInt(g(args, 0), i), hi = PyRuntime.toBigInt(g(args, 1), i);
            return new PyInt(randomRange(i, lo, hi.add(BigInteger.ONE), BigInteger.ONE));
        }));
        m.attrs.put("randrange", fn("randrange", (i, args, k, l) -> {
            BigInteger start = BigInteger.ZERO, stop, step = BigInteger.ONE;
            if (args.size() == 1) stop = PyRuntime.toBigInt(args.get(0), i);
            else if (args.size() == 2) {
                start = PyRuntime.toBigInt(args.get(0), i);
                stop = PyRuntime.toBigInt(args.get(1), i);
            } else {
                start = PyRuntime.toBigInt(args.get(0), i);
                stop = PyRuntime.toBigInt(args.get(1), i);
                step = PyRuntime.toBigInt(args.get(2), i);
            }
            if (step.signum() == 0) throw i.valueError("zero step for randrange()");
            BigInteger n = stop.subtract(start).add(step).subtract(BigInteger.ONE).divide(step);
            if (n.signum() <= 0) throw i.valueError("empty range for randrange()");
            return new PyInt(start.add(step.multiply(randomRange(i, BigInteger.ZERO, n, BigInteger.ONE))));
        }));
        m.attrs.put("choice", fn("choice", (i, args, k, l) -> {
            List<PyObj> seq = i.toList(g(args, 0));
            if (seq.isEmpty()) throw i.indexError("Cannot choose from an empty sequence");
            return seq.get(i.random.nextInt(seq.size()));
        }));
        m.attrs.put("choices", fn("choices", (i, args, k, l) -> {
            List<PyObj> pop = i.toList(g(args, 0));
            List<PyObj> weights = k.containsKey("weights") && !(k.get("weights") instanceof PyNone) ? i.toList(k.get("weights")) : null;
            int count = k.containsKey("k") ? PyRuntime.toBigInt(k.get("k"), i).intValue() : 1;
            int[] idxs = new int[count];
            if (weights == null) {
                for (int n = 0; n < count; n++) idxs[n] = i.random.nextInt(pop.size());
            } else {
                double total = 0;
                for (PyObj w : weights) total += PyRuntime.toDouble(w, i);
                for (int n = 0; n < count; n++) {
                    double r = i.random.nextDouble() * total;
                    double acc = 0;
                    int idx = 0;
                    for (int j = 0; j < weights.size(); j++) {
                        acc += PyRuntime.toDouble(weights.get(j), i);
                        if (r <= acc) { idx = j; break; }
                        idx = j;
                    }
                    idxs[n] = idx;
                }
            }
            List<PyObj> out = new ArrayList<>();
            for (int idx : idxs) out.add(pop.get(idx));
            return new PyList(out);
        }));
        m.attrs.put("shuffle", fn("shuffle", (i, args, k, l) -> {
            PyList list = (PyList) g(args, 0);
            for (int n = list.items.size() - 1; n > 0; n--) {
                int j = i.random.nextInt(n + 1);
                PyObj tmp = list.items.get(n);
                list.items.set(n, list.items.get(j));
                list.items.set(j, tmp);
            }
            return PyNone.INSTANCE;
        }));
        m.attrs.put("sample", fn("sample", (i, args, k, l) -> {
            List<PyObj> pop = new ArrayList<>(i.toList(g(args, 0)));
            int kk = PyRuntime.toBigInt(g(args, 1), i).intValue();
            if (kk < 0 || kk > pop.size()) throw i.valueError("Sample larger than population or is negative");
            List<PyObj> out = new ArrayList<>();
            for (int n = 0; n < kk; n++) out.add(pop.remove(i.random.nextInt(pop.size())));
            return new PyList(out);
        }));
        m.attrs.put("gauss", fn("gauss", (i, args, k, l) -> {
            double mu = PyRuntime.toDouble(g(args, 0), i), sigma = PyRuntime.toDouble(g(args, 1), i);
            return new PyFloat(mu + sigma * i.random.nextGaussian());
        }));
        m.attrs.put("normalvariate", m.attrs.get("gauss"));
        m.attrs.put("getrandbits", fn("getrandbits", (i, args, k, l) -> new PyInt(new BigInteger(PyRuntime.toBigInt(g(args, 0), i).intValue() + 1, i.random).shiftRight(1))));
        m.attrs.put("randbytes", fn("randbytes", (i, args, k, l) -> {
            int n = PyRuntime.toBigInt(g(args, 0), i).intValue();
            byte[] b = new byte[Math.max(0, n)];
            i.random.nextBytes(b);
            return new PyBytes(b);
        }));
        m.attrs.put("randrange", m.attrs.get("randrange"));
        m.attrs.put("triangular", fn("triangular", (i, args, k, l) -> new PyFloat(PyRuntime.toDouble(g(args, 0), i) + i.random.nextDouble() * (PyRuntime.toDouble(g(args, 1), i) - PyRuntime.toDouble(g(args, 0), i)))));
        return m;
    }

    private static BigInteger randomRange(PyInterpreter in, BigInteger lo, BigInteger hi, BigInteger step) {
        BigInteger span = hi.subtract(lo).divide(step);
        if (span.signum() <= 0) return lo;
        for (int tries = 0; tries < 1000; tries++) {
            BigInteger r = new BigInteger(span.bitLength() + 1, in.random);
            if (r.compareTo(span) < 0) return lo.add(r.multiply(step));
        }
        return lo;
    }

    // --- time --------------------------------------------------------------------------------

    private static PyModule time(PyInterpreter in) {
        PyModule m = mod("time");
        m.attrs.put("time", fn("time", (i, args, k, l) -> new PyFloat(System.currentTimeMillis() / 1000.0)));
        m.attrs.put("time_ns", fn("time_ns", (i, args, k, l) -> new PyInt(System.currentTimeMillis() * 1_000_000L)));
        m.attrs.put("monotonic", fn("monotonic", (i, args, k, l) -> new PyFloat(System.nanoTime() / 1_000_000_000.0)));
        m.attrs.put("perf_counter", fn("perf_counter", (i, args, k, l) -> new PyFloat(1_000_000_000.0 / 1_000_000_000.0 * 0 + System.nanoTime() / 1_000_000_000.0)));
        m.attrs.put("process_time", m.attrs.get("perf_counter"));
        m.attrs.put("thread_time", m.attrs.get("perf_counter"));
        m.attrs.put("sleep", fn("sleep", (i, args, k, l) -> {
            double sec = PyRuntime.toDouble(g(args, 0), i);
            if (sec < 0) throw i.valueError("sleep length must be non-negative");
            try {
                Thread.sleep((long) (sec * 1000));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw i.throwError("KeyboardInterrupt", "");
            }
            return PyNone.INSTANCE;
        }));
        m.attrs.put("localtime", fn("localtime", (i, args, k, l) -> {
            Instant inst = args.isEmpty() ? Instant.now() : Instant.ofEpochMilli((long) (PyRuntime.toDouble(args.get(0), i) * 1000));
            return structTime(inst.atZone(ZoneId.systemDefault()));
        }));
        m.attrs.put("gmtime", fn("gmtime", (i, args, k, l) -> {
            Instant inst = args.isEmpty() ? Instant.now() : Instant.ofEpochMilli((long) (PyRuntime.toDouble(args.get(0), i) * 1000));
            return structTime(inst.atZone(ZoneId.of("UTC")));
        }));
        m.attrs.put("mktime", fn("mktime", (i, args, k, l) -> {
            ZonedDateTime t = fromStruct(i, g(args, 0));
            return new PyFloat(t.toInstant().toEpochMilli() / 1000.0);
        }));
        m.attrs.put("strftime", fn("strftime", (i, args, k, l) -> {
            String fmt = s(i, g(args, 0));
            ZonedDateTime t = args.size() > 1 && !(args.get(1) instanceof PyNone)
                    ? fromStruct(i, args.get(1)) : ZonedDateTime.now();
            return new PyStr(strftime(i, fmt, t));
        }));
        m.attrs.put("asctime", fn("asctime", (i, args, k, l) -> {
            ZonedDateTime t = args.isEmpty() || args.get(0) instanceof PyNone ? ZonedDateTime.now() : fromStruct(i, args.get(0));
            return new PyStr(strftime(i, "%a %b %e %H:%M:%S %Y", t));
        }));
        m.attrs.put("ctime", fn("ctime", (i, args, k, l) -> {
            ZonedDateTime t = args.isEmpty() || args.get(0) instanceof PyNone ? ZonedDateTime.now()
                    : Instant.ofEpochMilli((long) (PyRuntime.toDouble(args.get(0), i) * 1000)).atZone(ZoneId.systemDefault());
            return new PyStr(strftime(i, "%a %b %e %H:%M:%S %Y", t));
        }));
        return m;
    }

    private static PyStructTime structTime(ZonedDateTime t) {
        return new PyStructTime(t);
    }

    private static ZonedDateTime fromStruct(PyInterpreter in, PyObj o) {
        if (o instanceof PyStructTime st) return st.value;
        List<PyObj> items = in.toList(o);
        if (items.size() < 6) throw in.typeError("time tuple must have at least 6 elements");
        int year = PyRuntime.toBigInt(items.get(0), in).intValue();
        int month = PyRuntime.toBigInt(items.get(1), in).intValue();
        int day = PyRuntime.toBigInt(items.get(2), in).intValue();
        int hour = PyRuntime.toBigInt(items.get(3), in).intValue();
        int minute = PyRuntime.toBigInt(items.get(4), in).intValue();
        int second = PyRuntime.toBigInt(items.get(5), in).intValue();
        return ZonedDateTime.of(year, month, day, hour, minute, second, 0, ZoneId.systemDefault());
    }

    private static String strftime(PyInterpreter in, String fmt, ZonedDateTime t) {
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
                case 'f' -> sb.append(String.format("%06d", t.getNano() / 1000));
                case 'j' -> sb.append(String.format("%03d", t.getDayOfYear()));
                case 'a' -> sb.append(DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH).format(t));
                case 'A' -> sb.append(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH).format(t));
                case 'b', 'h' -> sb.append(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH).format(t));
                case 'B' -> sb.append(DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH).format(t));
                case 'p' -> sb.append(t.getHour() < 12 ? "AM" : "PM");
                case 'Z' -> sb.append(t.getZone().getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH));
                case 'z' -> sb.append(t.getOffset().getId().replace(":", ""));
                case 'w' -> sb.append(t.getDayOfWeek().getValue() % 7);
                case 'u' -> sb.append(t.getDayOfWeek().getValue());
                case 'e' -> sb.append(String.format("%2d", t.getDayOfMonth()));
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'c' -> sb.append(strftime(in, "%a %b %e %H:%M:%S %Y", t));
                case 'x' -> sb.append(strftime(in, "%m/%d/%y", t));
                case 'X' -> sb.append(strftime(in, "%H:%M:%S", t));
                case '%' -> sb.append('%');
                default -> sb.append('%').append(d);
            }
        }
        return sb.toString();
    }

    // --- json --------------------------------------------------------------------------------

    private static PyModule json(PyInterpreter in) {
        PyModule m = mod("json");
        m.attrs.put("loads", fn("loads", (i, args, k, l) -> {
            String text = s(i, g(args, 0));
            return new JsonParser(i, text).parse();
        }));
        m.attrs.put("load", fn("load", (i, args, k, l) -> {
            PyObj fp = g(args, 0);
            PyObj read = i.getAttr(fp, "read", l);
            String text = s(i, i.call(read, new ArrayList<>(), new LinkedHashMap<>(), l));
            return new JsonParser(i, text).parse();
        }));
        m.attrs.put("dumps", fn("dumps", (i, args, k, l) -> new PyStr(jsonDumps(i, g(args, 0), k, l))));
        m.attrs.put("dump", fn("dump", (i, args, k, l) -> {
            PyObj fp = g(args, 1);
            PyObj write = i.getAttr(fp, "write", l);
            i.call(write, List.of(new PyStr(jsonDumps(i, g(args, 0), k, l))), new LinkedHashMap<>(), l);
            return PyNone.INSTANCE;
        }));
        m.attrs.put("loads", m.attrs.get("loads"));
        m.attrs.put("load", m.attrs.get("load"));
        m.attrs.put("dumps", m.attrs.get("dumps"));
        m.attrs.put("dump", m.attrs.get("dump"));
        return m;
    }

    static final class JsonParser {
        final PyInterpreter in;
        final String s;
        int pos;

        JsonParser(PyInterpreter in, String s) {
            this.in = in;
            this.s = s;
        }

        PyObj parse() {
            skipWs();
            PyObj v = value();
            skipWs();
            if (pos < s.length()) throw in.valueError("Extra data: char " + pos);
            return v;
        }

        private void skipWs() {
            while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        }

        private PyObj value() {
            skipWs();
            if (pos >= s.length()) throw in.valueError("Expecting value");
            char c = s.charAt(pos);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return new PyStr(string());
            if (c == 't') { expect("true"); return PyBool.TRUE; }
            if (c == 'f') { expect("false"); return PyBool.FALSE; }
            if (c == 'n') { expect("null"); return PyNone.INSTANCE; }
            return number();
        }

        private void expect(String w) {
            if (!s.startsWith(w, pos)) throw in.valueError("Expecting value at char " + pos);
            pos += w.length();
        }

        private PyObj object() {
            pos++;
            PyDict d = new PyDict();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return d; }
            while (true) {
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != '"') throw in.valueError("Expecting property name enclosed in double quotes");
                String key = string();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') throw in.valueError("Expecting ':' delimiter");
                pos++;
                PyObj val = value();
                d.map.put(new PyStr(key), val);
                skipWs();
                if (pos >= s.length()) throw in.valueError("Expecting ',' delimiter");
                char c = s.charAt(pos++);
                if (c == '}') break;
                if (c != ',') throw in.valueError("Expecting ',' delimiter");
            }
            return d;
        }

        private PyObj array() {
            pos++;
            PyList list = new PyList();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.items.add(value());
                skipWs();
                if (pos >= s.length()) throw in.valueError("Expecting ',' delimiter");
                char c = s.charAt(pos++);
                if (c == ']') break;
                if (c != ',') throw in.valueError("Expecting ',' delimiter");
            }
            return list;
        }

        private String string() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) break;
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > s.length()) throw in.valueError("Invalid \\uXXXX escape");
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw in.valueError("Invalid \\escape");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw in.valueError("Unterminated string starting at");
        }

        private PyObj number() {
            int start = pos;
            if (pos < s.length() && s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            boolean flt = false;
            if (pos < s.length() && s.charAt(pos) == '.') {
                flt = true;
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                flt = true;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos == start) throw in.valueError("Expecting value at char " + pos);
            String raw = s.substring(start, pos);
            try {
                return flt ? new PyFloat(Double.parseDouble(raw)) : new PyInt(new BigInteger(raw));
            } catch (NumberFormatException e) {
                throw in.valueError("Invalid number: " + raw);
            }
        }
    }

    static String jsonDumps(PyInterpreter in, PyObj value, Map<String, PyObj> kwargs, int line) {
        String indent = null;
        if (kwargs.containsKey("indent") && !(kwargs.get("indent") instanceof PyNone)) {
            PyObj ind = kwargs.get("indent");
            if (ind instanceof PyStr ps) indent = ps.value;
            else indent = " ".repeat(Math.max(0, PyRuntime.toBigInt(ind, in).intValue()));
        }
        boolean sortKeys = kwargs.containsKey("sort_keys") && in.truthy(kwargs.get("sort_keys"));
        boolean ensureAscii = !kwargs.containsKey("ensure_ascii") || in.truthy(kwargs.get("ensure_ascii"));
        PyObj defaultFn = kwargs.get("default");
        String sepItem = indent != null ? "," : ", ";
        String sepKey = ": ";
        if (kwargs.containsKey("separators") && kwargs.get("separators") != null) {
            List<PyObj> sep = in.toList(kwargs.get("separators"));
            if (sep.size() == 2) {
                sepItem = s(in, sep.get(0));
                sepKey = s(in, sep.get(1));
            }
        }
        StringBuilder sb = new StringBuilder();
        jsonWrite(in, sb, value, indent, 0, sortKeys, ensureAscii, sepItem, sepKey, defaultFn, line, new LinkedHashSet<>());
        return sb.toString();
    }

    private static void jsonWrite(PyInterpreter in, StringBuilder sb, PyObj v, String indent, int level,
                                  boolean sortKeys, boolean ensureAscii, String sepItem, String sepKey,
                                  PyObj defaultFn, int line, java.util.Set<PyObj> active) {
        if (v instanceof PyNone) { sb.append("null"); return; }
        if (v instanceof PyBool b) { sb.append(b.value ? "true" : "false"); return; }
        if (v instanceof PyInt i) { sb.append(i.value); return; }
        if (v instanceof PyFloat f) {
            if (Double.isNaN(f.value) || Double.isInfinite(f.value)) sb.append("NaN");
            else sb.append(PyRuntime.floatRepr(f.value));
            return;
        }
        if (v instanceof PyStr st) { jsonString(sb, st.value, ensureAscii); return; }
        if (v instanceof PyBytes by) { jsonString(sb, new String(by.value, StandardCharsets.UTF_8), ensureAscii); return; }
        if (v instanceof PyList || v instanceof PyTuple || v instanceof PySet || v instanceof PyFrozenSet) {
            if (!active.add(v)) throw in.valueError("Circular reference detected");
            List<PyObj> items = v instanceof PyList l ? l.items
                    : v instanceof PyTuple t ? t.items
                    : new ArrayList<>(v instanceof PySet ps ? ps.items : ((PyFrozenSet) v).items);
            if (items.isEmpty()) { sb.append("[]"); active.remove(v); return; }
            sb.append('[');
            for (int n = 0; n < items.size(); n++) {
                if (n > 0) sb.append(sepItem);
                if (indent != null) { sb.append('\n'); sb.append(indent.repeat(level + 1)); }
                jsonWrite(in, sb, items.get(n), indent, level + 1, sortKeys, ensureAscii, sepItem, sepKey, defaultFn, line, active);
            }
            if (indent != null) { sb.append('\n'); sb.append(indent.repeat(level)); }
            sb.append(']');
            active.remove(v);
            return;
        }
        if (v instanceof PyDict d) {
            if (!active.add(v)) throw in.valueError("Circular reference detected");
            List<Map.Entry<PyObj, PyObj>> entries = new ArrayList<>(d.map.entrySet());
            if (sortKeys) entries.sort(Comparator.comparing(e -> keyString(e.getKey())));
            if (entries.isEmpty()) { sb.append("{}"); active.remove(v); return; }
            sb.append('{');
            for (int n = 0; n < entries.size(); n++) {
                if (n > 0) sb.append(sepItem);
                if (indent != null) { sb.append('\n'); sb.append(indent.repeat(level + 1)); }
                jsonString(sb, keyString(entries.get(n).getKey()), ensureAscii);
                sb.append(sepKey);
                jsonWrite(in, sb, entries.get(n).getValue(), indent, level + 1, sortKeys, ensureAscii, sepItem, sepKey, defaultFn, line, active);
            }
            if (indent != null) { sb.append('\n'); sb.append(indent.repeat(level)); }
            sb.append('}');
            active.remove(v);
            return;
        }
        if (defaultFn != null && !(defaultFn instanceof PyNone)) {
            PyObj res = in.call(defaultFn, List.of(v), new LinkedHashMap<>(), line);
            jsonWrite(in, sb, res, indent, level, sortKeys, ensureAscii, sepItem, sepKey, null, line, active);
            return;
        }
        if (v instanceof PyInstance inst && in.findClassAttr(inst.cls, "__dict__") != null) {
            jsonWrite(in, sb, new PyDict(), indent, level, sortKeys, ensureAscii, sepItem, sepKey, defaultFn, line, active);
            return;
        }
        throw in.typeError("Object of type " + v.typeName() + " is not JSON serializable");
    }

    private static String keyString(PyObj key) {
        if (key instanceof PyStr s) return s.value;
        if (key instanceof PyInt i) return i.value.toString();
        if (key instanceof PyBool b) return b.value ? "true" : "false";
        if (key instanceof PyFloat f) return PyRuntime.floatRepr(f.value);
        if (key instanceof PyNone) return "null";
        return key.pyStr();
    }

    private static void jsonString(StringBuilder sb, String s, boolean ensureAscii) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else if (ensureAscii && c > 127) {
                        if (Character.isHighSurrogate(c) && i + 1 < s.length()) {
                            char lo = s.charAt(++i);
                            sb.append(String.format("\\u%04x\\u%04x", (int) c, (int) lo));
                        } else {
                            sb.append(String.format("\\u%04x", (int) c));
                        }
                    } else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // --- re ----------------------------------------------------------------------------------

    private static PyModule re(PyInterpreter in) {
        PyModule m = mod("re");
        m.attrs.put("I", new PyInt(2));
        m.attrs.put("IGNORECASE", new PyInt(2));
        m.attrs.put("M", new PyInt(8));
        m.attrs.put("MULTILINE", new PyInt(8));
        m.attrs.put("S", new PyInt(16));
        m.attrs.put("DOTALL", new PyInt(16));
        m.attrs.put("X", new PyInt(64));
        m.attrs.put("VERBOSE", new PyInt(64));
        m.attrs.put("A", new PyInt(256));
        m.attrs.put("ASCII", new PyInt(256));
        m.attrs.put("U", new PyInt(32));
        m.attrs.put("UNICODE", new PyInt(32));
        put(m, "NOFLAG", new PyInt(0));
        m.attrs.put("compile", fn("compile", (i, args, k, l) -> {
            String pat = s(i, g(args, 0));
            int flags = args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 0;
            return new PyPattern(i, pat, flags);
        }));
        m.attrs.put("match", fn("match", (i, args, k, l) -> new PyPattern(i, s(i, g(args, 0)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0).rematch(i, s(i, g(args, 1)), 0, true)));
        m.attrs.put("fullmatch", fn("fullmatch", (i, args, k, l) -> new PyPattern(i, s(i, g(args, 0)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0).rematch(i, s(i, g(args, 1)), 0, true, true)));
        m.attrs.put("search", fn("search", (i, args, k, l) -> new PyPattern(i, s(i, g(args, 0)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0).rematch(i, s(i, g(args, 1)), 0, false)));
        m.attrs.put("findall", fn("findall", (i, args, k, l) -> new PyPattern(i, s(i, g(args, 0)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0).findall(i, s(i, g(args, 1)))));
        m.attrs.put("finditer", fn("finditer", (i, args, k, l) -> new PyPattern(i, s(i, g(args, 0)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0).finditer(i, s(i, g(args, 1)))));
        m.attrs.put("sub", fn("sub", (i, args, k, l) -> {
            String pat = s(i, g(args, 0));
            int count = args.size() > 3 ? PyRuntime.toBigInt(args.get(3), i).intValue() : 0;
            int flags = args.size() > 4 ? PyRuntime.toBigInt(args.get(4), i).intValue() : 0;
            PyPattern p = new PyPattern(i, pat, flags);
            return new PyStr(p.sub(i, args.get(1), s(i, args.get(2)), count, l));
        }));
        m.attrs.put("subn", fn("subn", (i, args, k, l) -> {
            String pat = s(i, g(args, 0));
            int count = args.size() > 3 ? PyRuntime.toBigInt(args.get(3), i).intValue() : 0;
            int flags = args.size() > 4 ? PyRuntime.toBigInt(args.get(4), i).intValue() : 0;
            return new PyPattern(i, pat, flags).subn(i, args.get(1), s(i, args.get(2)), count, l);
        }));
        m.attrs.put("split", fn("split", (i, args, k, l) -> {
            String pat = s(i, g(args, 0));
            int flags = args.size() > 3 ? PyRuntime.toBigInt(args.get(3), i).intValue() : 0;
            int maxsplit = args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0;
            return new PyPattern(i, pat, flags).split(i, s(i, args.get(1)), maxsplit);
        }));
        m.attrs.put("escape", fn("escape", (i, args, k, l) -> new PyStr(Pattern.quote(s(i, g(args, 0))))));
        m.attrs.put("purge", fn("purge", (i, args, k, l) -> PyNone.INSTANCE));
        return m;
    }

    static String translateRegex(String pat, int flags) {
        String out = pat.replace("(?P<", "(?<").replace("(?P=", "\\k<");
        out = out.replace("\\Z", "\\z");
        return out;
    }

    static int javaFlags(int flags) {
        int jf = 0;
        if ((flags & 2) != 0) jf |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        if ((flags & 8) != 0) jf |= Pattern.MULTILINE;
        if ((flags & 16) != 0) jf |= Pattern.DOTALL;
        if ((flags & 64) != 0) jf |= Pattern.COMMENTS;
        if ((flags & 256) != 0) jf &= ~Pattern.UNICODE_CHARACTER_CLASS;
        return jf;
    }

    // --- string ------------------------------------------------------------------------------

    private static PyModule string(PyInterpreter in) {
        PyModule m = mod("string");
        m.attrs.put("ascii_lowercase", new PyStr("abcdefghijklmnopqrstuvwxyz"));
        m.attrs.put("ascii_uppercase", new PyStr("ABCDEFGHIJKLMNOPQRSTUVWXYZ"));
        m.attrs.put("ascii_letters", new PyStr("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"));
        m.attrs.put("digits", new PyStr("0123456789"));
        m.attrs.put("hexdigits", new PyStr("0123456789abcdefABCDEF"));
        m.attrs.put("octdigits", new PyStr("01234567"));
        m.attrs.put("punctuation", new PyStr("!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"));
        m.attrs.put("whitespace", new PyStr(" \t\n\r\u000b\u000c"));
        m.attrs.put("printable", new PyStr("0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~ \t\n\r\u000b\u000c"));
        m.attrs.put("capwords", fn("capwords", (i, args, k, l) -> {
            String text = s(i, g(args, 0));
            String sep = args.size() > 1 ? s(i, args.get(1)) : null;
            if (sep == null) {
                List<PyObj> words = new ArrayList<>();
                for (String w : text.trim().split("\\s+")) {
                    if (w.isEmpty()) continue;
                    words.add(new PyStr(Character.toUpperCase(w.charAt(0)) + w.substring(1).toLowerCase(Locale.ROOT)));
                }
                StringBuilder sb = new StringBuilder();
                for (int n = 0; n < words.size(); n++) { if (n > 0) sb.append(' '); sb.append(s(i, words.get(n))); }
                return new PyStr(sb.toString());
            }
            String[] parts = text.split(Pattern.quote(sep), -1);
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < parts.length; n++) {
                if (n > 0) sb.append(sep);
                String w = parts[n];
                if (!w.isEmpty()) sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase(Locale.ROOT));
            }
            return new PyStr(sb.toString());
        }));
        return m;
    }

    // --- collections -------------------------------------------------------------------------

    private static PyModule collections(PyInterpreter in) {
        PyModule m = mod("collections");
        m.attrs.put("OrderedDict", in.types.get("dict"));
        m.attrs.put("Counter", fn("Counter", (i, args, k, l) -> {
            PyCounter c = new PyCounter();
            if (!args.isEmpty() && !(args.get(0) instanceof PyNone)) {
                PyObj src = args.get(0);
                if (src instanceof PyDict d) {
                    for (Map.Entry<PyObj, PyObj> e : d.map.entrySet()) c.map.put(e.getKey(), e.getValue());
                } else {
                    for (PyObj item : i.toList(src)) {
                        PyObj cur = c.map.get(item);
                        c.map.put(item, new PyInt(cur == null ? BigInteger.ONE : PyRuntime.toBigInt(cur, i).add(BigInteger.ONE)));
                    }
                }
            }
            for (Map.Entry<String, PyObj> e : k.entrySet()) c.map.put(new PyStr(e.getKey()), e.getValue());
            return c;
        }));
        m.attrs.put("defaultdict", fn("defaultdict", (i, args, k, l) -> {
            PyObj factory = args.isEmpty() ? PyNone.INSTANCE : args.get(0);
            PyDefaultDict d = new PyDefaultDict(factory);
            if (args.size() > 1) {
                PyObj src = args.get(1);
                if (src instanceof PyDict od) d.map.putAll(od.map);
                else for (PyObj item : i.toList(src)) {
                    List<PyObj> pair = i.toList(item);
                    if (pair.size() == 2) d.pySetItem(pair.get(0), pair.get(1), i);
                }
            }
            for (Map.Entry<String, PyObj> e : k.entrySet()) d.pySetItem(new PyStr(e.getKey()), e.getValue(), i);
            return d;
        }));
        m.attrs.put("deque", fn("deque", (i, args, k, l) -> {
            int maxlen = -1;
            if (k.containsKey("maxlen") && !(k.get("maxlen") instanceof PyNone)) maxlen = PyRuntime.toBigInt(k.get("maxlen"), i).intValue();
            else if (args.size() > 1 && !(args.get(1) instanceof PyNone)) maxlen = PyRuntime.toBigInt(args.get(1), i).intValue();
            PyDeque d = new PyDeque(maxlen);
            if (!args.isEmpty() && !(args.get(0) instanceof PyNone)) {
                for (PyObj o : i.toList(args.get(0))) {
                    if (maxlen >= 0 && d.items.size() >= maxlen) d.items.pollFirst();
                    d.items.addLast(o);
                }
            }
            return d;
        }));
        m.attrs.put("namedtuple", fn("namedtuple", (i, args, k, l) -> {
            String typename = s(i, g(args, 0));
            List<String> fields = new ArrayList<>();
            PyObj fieldSpec = g(args, 1);
            if (fieldSpec instanceof PyStr fs) {
                for (String f : fs.value.replace(",", " ").split("\\s+")) if (!f.isEmpty()) fields.add(f);
            } else {
                for (PyObj o : i.toList(fieldSpec)) fields.add(s(i, o));
            }
            List<PyObj> defaults = k.containsKey("defaults") && !(k.get("defaults") instanceof PyNone)
                    ? new ArrayList<>(i.toList(k.get("defaults"))) : new ArrayList<>();
            if (args.size() > 2 && !(args.get(2) instanceof PyNone)) {
                defaults = new ArrayList<>(i.toList(args.get(2)));
            }
            final List<String> fnames = List.copyOf(fields);
            final List<PyObj> defs = new ArrayList<>(defaults);
            PyNativeFunction ctor = new PyNativeFunction(typename, (ii, cargs, ckwargs, cl) -> {
                List<PyObj> values = new ArrayList<>();
                for (int n = 0; n < fnames.size(); n++) {
                    String fname = fnames.get(n);
                    PyObj val = null;
                    if (n < cargs.size()) val = cargs.get(n);
                    if (ckwargs.containsKey(fname)) {
                        if (val != null) throw ii.typeError(typename + "() got multiple values for argument '" + fname + "'");
                        val = ckwargs.get(fname);
                    }
                    if (val == null) {
                        int defIdx = n - (fnames.size() - defs.size());
                        if (defIdx >= 0 && defIdx < defs.size()) val = defs.get(defIdx);
                        else throw ii.typeError(typename + "() missing required argument: '" + fname + "'");
                    }
                    values.add(val);
                }
                return new PyNamedTupleValue(typename, fnames, values);
            });
            return ctor;
        }));
        return m;
    }

    // --- itertools ---------------------------------------------------------------------------

    private static PyModule itertools(PyInterpreter in) {
        PyModule m = mod("itertools");
        m.attrs.put("count", fn("count", (i, args, k, l) -> {
            BigInteger start = args.isEmpty() ? BigInteger.ZERO : (PyRuntime.isRealNumber(g(args, 0)) && g(args, 0) instanceof PyFloat ? null : PyRuntime.toBigInt(args.get(0), i));
            double startD = start == null ? PyRuntime.toDouble(g(args, 0), i) : start.doubleValue();
            double stepD = args.size() > 1 ? PyRuntime.toDouble(args.get(1), i) : 1.0;
            final double[] cur = {startD};
            return new PyIterObject("count", ii -> {
                double v = cur[0];
                cur[0] += stepD;
                if (start != null && stepD == Math.rint(stepD) && Math.abs(stepD) < 1e15) {
                    BigInteger bv = start.add(BigInteger.valueOf((long) stepD).multiply(BigInteger.valueOf((long) Math.round((v - startD) / stepD))));
                    return new PyInt(bv);
                }
                return new PyFloat(v);
            });
        }));
        m.attrs.put("repeat", fn("repeat", (i, args, k, l) -> {
            PyObj obj = g(args, 0);
            boolean infinite = args.size() < 2 || args.get(1) instanceof PyNone;
            int times = infinite ? -1 : PyRuntime.toBigInt(args.get(1), i).intValue();
            final int[] count = {0};
            return new PyIterObject("repeat", ii -> {
                if (!infinite && count[0] >= times) throw ii.stopIteration();
                count[0]++;
                return obj;
            });
        }));
        m.attrs.put("cycle", fn("cycle", (i, args, k, l) -> {
            List<PyObj> items = i.toList(g(args, 0));
            if (items.isEmpty()) return new PyIterObject("cycle", ii -> { throw ii.stopIteration(); });
            final int[] idx = {0};
            return new PyIterObject("cycle", ii -> {
                PyObj v = items.get(idx[0]);
                idx[0] = (idx[0] + 1) % items.size();
                return v;
            });
        }));
        m.attrs.put("chain", fn("chain", (i, args, k, l) -> {
            List<PyIterator> its = new ArrayList<>();
            for (PyObj o : args) its.add(i.iterator(o, l));
            final int[] cur = {0};
            return new PyIterObject("chain", ii -> {
                while (cur[0] < its.size()) {
                    try {
                        return its.get(cur[0]).next(ii);
                    } catch (PyRaise e) {
                        if (ii.isStopIteration(e.value)) cur[0]++;
                        else throw e;
                    }
                }
                throw ii.stopIteration();
            });
        }));
        m.attrs.put("chain_from_iterable", fn("chain_from_iterable", (i, args, k, l) -> {
            PyIterator outer = i.iterator(g(args, 0), l);
            final PyIterator[] inner = {null};
            return new PyIterObject("chain", ii -> {
                while (true) {
                    if (inner[0] == null) {
                        PyObj nxt;
                        try {
                            nxt = outer.next(ii);
                        } catch (PyRaise e) {
                            if (ii.isStopIteration(e.value)) throw ii.stopIteration();
                            throw e;
                        }
                        inner[0] = ii.iterator(nxt, l);
                    }
                    try {
                        return inner[0].next(ii);
                    } catch (PyRaise e) {
                        if (ii.isStopIteration(e.value)) inner[0] = null;
                        else throw e;
                    }
                }
            });
        }));
        m.attrs.put("islice", fn("islice", (i, args, k, l) -> {
            PyIterator it = i.iterator(g(args, 0), l);
            int start, stop, step;
            if (args.size() == 2) {
                start = 0; stop = PyRuntime.toBigInt(args.get(1), i).intValue(); step = 1;
            } else if (args.size() == 3) {
                start = PyRuntime.toBigInt(args.get(1), i).intValue(); stop = PyRuntime.toBigInt(args.get(2), i).intValue(); step = 1;
            } else {
                start = PyRuntime.toBigInt(args.get(1), i).intValue();
                stop = PyRuntime.toBigInt(args.get(2), i).intValue();
                step = PyRuntime.toBigInt(args.get(3), i).intValue();
            }
            final int[] nextIdx = {start};
            final int[] served = {0};
            final boolean[] done = {false};
            while (served[0] < nextIdx[0] && !done[0]) {
                try { it.next(i); served[0]++; } catch (PyRaise e) { if (i.isStopIteration(e.value)) done[0] = true; else throw e; }
            }
            return new PyIterObject("islice", ii -> {
                if (done[0]) throw ii.stopIteration();
                PyObj val;
                try { val = it.next(ii); } catch (PyRaise e) { if (ii.isStopIteration(e.value)) { done[0] = true; throw ii.stopIteration(); } throw e; }
                served[0]++;
                int skip = step - 1;
                while (skip > 0 && !done[0]) {
                    try { it.next(ii); served[0]++; serveSkip: { } } catch (PyRaise e) { if (ii.isStopIteration(e.value)) done[0] = true; else throw e; }
                    skip--;
                }
                if (stop >= 0 && nextIdx[0] >= stop) { done[0] = true; throw ii.stopIteration(); }
                nextIdx[0] += step;
                return val;
            });
        }));
        m.attrs.put("product", fn("product", (i, args, k, l) -> {
            List<List<PyObj>> pools = new ArrayList<>();
            for (PyObj o : args) pools.add(i.toList(o));
            int repeat = k.containsKey("repeat") ? PyRuntime.toBigInt(k.get("repeat"), i).intValue() : 1;
            List<List<PyObj>> allPools = new ArrayList<>();
            for (int r = 0; r < repeat; r++) allPools.addAll(pools);
            List<PyObj> out = new ArrayList<>();
            buildProduct(i, allPools, 0, new ArrayList<>(), out);
            return new PyIterObject("iterator", listIter(out));
        }));
        m.attrs.put("permutations", fn("permutations", (i, args, k, l) -> {
            List<PyObj> items = i.toList(g(args, 0));
            int r = args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : items.size();
            List<PyObj> out = new ArrayList<>();
            permute(items, new boolean[items.size()], new ArrayList<>(), r, out);
            return new PyIterObject("iterator", listIter(out));
        }));
        m.attrs.put("combinations", fn("combinations", (i, args, k, l) -> {
            List<PyObj> items = i.toList(g(args, 0));
            int r = PyRuntime.toBigInt(g(args, 1), i).intValue();
            List<PyObj> out = new ArrayList<>();
            combine(items, 0, r, new ArrayList<>(), out);
            return new PyIterObject("iterator", listIter(out));
        }));
        m.attrs.put("combinations_with_replacement", fn("combinations_with_replacement", (i, args, k, l) -> {
            List<PyObj> items = i.toList(g(args, 0));
            int r = PyRuntime.toBigInt(g(args, 1), i).intValue();
            List<PyObj> out = new ArrayList<>();
            combineRep(items, 0, r, new ArrayList<>(), out);
            return new PyIterObject("iterator", listIter(out));
        }));
        m.attrs.put("zip_longest", fn("zip_longest", (i, args, k, l) -> {
            PyObj fill = k.containsKey("fillvalue") ? k.get("fillvalue") : PyNone.INSTANCE;
            List<PyIterator> its = new ArrayList<>();
            for (PyObj o : args) its.add(i.iterator(o, l));
            boolean[] alive = new boolean[its.size()];
            java.util.Arrays.fill(alive, true);
            return new PyIterObject("zip_longest", ii -> {
                boolean anyAlive = false;
                List<PyObj> row = new ArrayList<>();
                for (int n = 0; n < its.size(); n++) {
                    if (!alive[n]) { row.add(fill); continue; }
                    try {
                        row.add(its.get(n).next(ii));
                        anyAlive = true;
                    } catch (PyRaise e) {
                        if (ii.isStopIteration(e.value)) { alive[n] = false; row.add(fill); }
                        else throw e;
                    }
                }
                if (!anyAlive) throw ii.stopIteration();
                return new PyTuple(row);
            });
        }));
        m.attrs.put("filterfalse", fn("filterfalse", (i, args, k, l) -> {
            PyObj pred = g(args, 0);
            PyIterator inner = i.iterator(g(args, 1), l);
            return new PyIterObject("filterfalse", ii -> {
                while (true) {
                    PyObj v = inner.next(ii);
                    boolean keep = (pred instanceof PyNone) ? !ii.truthy(v) : !ii.truthy(ii.call(pred, List.of(v), new LinkedHashMap<>(), l));
                    if (keep) return v;
                }
            });
        }));
        m.attrs.put("accumulate", fn("accumulate", (i, args, k, l) -> {
            PyIterator inner = i.iterator(g(args, 0), l);
            PyObj fn = k.get("func");
            final PyObj[] acc = {null};
            return new PyIterObject("accumulate", ii -> {
                PyObj v = inner.next(ii);
                if (acc[0] == null) acc[0] = v;
                else if (fn != null && !(fn instanceof PyNone)) acc[0] = ii.call(fn, List.of(acc[0], v), new LinkedHashMap<>(), l);
                else acc[0] = ii.binaryOp(acc[0], "+", v, l);
                return acc[0];
            });
        }));
        m.attrs.put("compress", fn("compress", (i, args, k, l) -> {
            PyIterator data = i.iterator(g(args, 0), l);
            PyIterator sel = i.iterator(g(args, 1), l);
            return new PyIterObject("compress", ii -> {
                while (true) {
                    PyObj d = data.next(ii);
                    PyObj s = sel.next(ii);
                    if (ii.truthy(s)) return d;
                }
            });
        }));
        m.attrs.put("tee", fn("tee", (i, args, k, l) -> {
            List<PyObj> all = i.toList(g(args, 0));
            int n = args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 2;
            List<PyObj> out = new ArrayList<>();
            for (int c = 0; c < n; c++) out.add(new PyIterObject("iterator", listIter(new ArrayList<>(all))));
            return new PyTuple(out);
        }));
        return m;
    }

    private static PyIterator listIter(List<PyObj> list) {
        final int[] i = {0};
        return ii -> {
            if (i[0] >= list.size()) throw ii.stopIteration();
            return list.get(i[0]++);
        };
    }

    private static void buildProduct(PyInterpreter in, List<List<PyObj>> pools, int depth, List<PyObj> cur, List<PyObj> out) {
        if (depth == pools.size()) {
            out.add(new PyTuple(new ArrayList<>(cur)));
            return;
        }
        for (PyObj o : pools.get(depth)) {
            cur.add(o);
            buildProduct(in, pools, depth + 1, cur, out);
            cur.remove(cur.size() - 1);
        }
    }

    private static void permute(List<PyObj> items, boolean[] used, List<PyObj> cur, int r, List<PyObj> out) {
        if (cur.size() == r) {
            out.add(new PyTuple(new ArrayList<>(cur)));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            if (used[i]) continue;
            used[i] = true;
            cur.add(items.get(i));
            permute(items, used, cur, r, out);
            cur.remove(cur.size() - 1);
            used[i] = false;
        }
    }

    private static void combine(List<PyObj> items, int start, int r, List<PyObj> cur, List<PyObj> out) {
        if (cur.size() == r) {
            out.add(new PyTuple(new ArrayList<>(cur)));
            return;
        }
        for (int i = start; i < items.size(); i++) {
            cur.add(items.get(i));
            combine(items, i + 1, r, cur, out);
            cur.remove(cur.size() - 1);
        }
    }

    private static void combineRep(List<PyObj> items, int start, int r, List<PyObj> cur, List<PyObj> out) {
        if (cur.size() == r) {
            out.add(new PyTuple(new ArrayList<>(cur)));
            return;
        }
        for (int i = start; i < items.size(); i++) {
            cur.add(items.get(i));
            combineRep(items, i, r, cur, out);
            cur.remove(cur.size() - 1);
        }
    }

    // --- functools / copy --------------------------------------------------------------------

    private static PyModule functools(PyInterpreter in) {
        PyModule m = mod("functools");
        m.attrs.put("reduce", fn("reduce", (i, args, k, l) -> {
            PyObj fn = g(args, 0);
            PyIterator it = i.iterator(g(args, 1), l);
            PyObj acc;
            if (args.size() > 2) acc = args.get(2);
            else {
                try {
                    acc = it.next(i);
                } catch (PyRaise e) {
                    if (i.isStopIteration(e.value)) throw i.typeError("reduce() of empty iterable with no initial value");
                    throw e;
                }
            }
            while (true) {
                PyObj v;
                try {
                    v = it.next(i);
                } catch (PyRaise e) {
                    if (i.isStopIteration(e.value)) break;
                    throw e;
                }
                acc = i.call(fn, List.of(acc, v), new LinkedHashMap<>(), l);
            }
            return acc;
        }));
        m.attrs.put("partial", fn("partial", (i, args, k, l) -> {
            PyObj func = g(args, 0);
            List<PyObj> bound = new ArrayList<>(args.subList(1, args.size()));
            Map<String, PyObj> boundKw = new LinkedHashMap<>(k);
            return new PyNativeFunction("partial", (ii, cargs, ckwargs, cl) -> {
                List<PyObj> all = new ArrayList<>(bound);
                all.addAll(cargs);
                Map<String, PyObj> merged = new LinkedHashMap<>(boundKw);
                merged.putAll(ckwargs);
                return ii.call(func, all, merged, cl);
            });
        }));
        m.attrs.put("lru_cache", fn("lru_cache", (i, args, k, l) -> {
            if (!args.isEmpty() && (args.get(0) instanceof PyFunction || args.get(0) instanceof PyNativeFunction)) return args.get(0);
            return new PyNativeFunction("decorator", (ii, a2, k2, l2) -> {
                if (a2.isEmpty()) return argOrNull(a2);
                PyObj fn = a2.get(0);
                return fn;
            });
        }));
        m.attrs.put("cache", m.attrs.get("lru_cache"));
        m.attrs.put("wraps", fn("wraps", (i, args, k, l) -> new PyNativeFunction("decorator", (ii, a2, k2, l2) -> a2.isEmpty() ? PyNone.INSTANCE : a2.get(0))));
        m.attrs.put("cmp_to_key", fn("cmp_to_key", (i, args, k, l) -> {
            PyObj fn = g(args, 0);
            return new PyNativeFunction("K", (ii, a2, k2, l2) -> {
                PyObj obj = a2.get(0);
                PySimpleObject key = new PySimpleObject("KeyWrapper");
                key.attrs.put("obj", obj);
                key.attrs.put("__lt__", new PyNativeFunction("__lt__", (iii, a3, k3, l3) -> {
                    PyObj other = a3.get(0);
                    PyObj otherObj = other instanceof PySimpleObject so ? so.attrs.get("obj") : other;
                    return PyBool.of(ii.truthy(iii.call(fn, List.of(obj, otherObj), new LinkedHashMap<>(), l3)));
                }));
                return key;
            });
        }));
        m.attrs.put("total_ordering", fn("total_ordering", (i, args, k, l) -> g(args, 0)));
        return m;
    }

    private static PyObj argOrNull(List<PyObj> a) {
        return a.isEmpty() ? PyNone.INSTANCE : a.get(0);
    }

    private static PyModule copy(PyInterpreter in) {
        PyModule m = mod("copy");
        m.attrs.put("copy", fn("copy", (i, args, k, l) -> shallowCopy(g(args, 0))));
        m.attrs.put("deepcopy", fn("deepcopy", (i, args, k, l) -> deepCopy(g(args, 0), new java.util.IdentityHashMap<>(), 0)));
        return m;
    }

    private static PyObj shallowCopy(PyObj o) {
        if (o instanceof PyList l) return new PyList(l.items);
        if (o instanceof PyDict d) {
            PyDict c = new PyDict();
            c.map.putAll(d.map);
            return c;
        }
        if (o instanceof PySet s) return new PySet(s.items);
        if (o instanceof PyFrozenSet s) return new PyFrozenSet(s.items);
        return o;
    }

    private static PyObj deepCopy(PyObj o, java.util.IdentityHashMap<PyObj, PyObj> seen, int depth) {
        if (depth > 64) return o;
        if (o instanceof PyList l) {
            if (seen.containsKey(o)) return seen.get(o);
            PyList c = new PyList();
            seen.put(o, c);
            for (PyObj it : l.items) c.items.add(deepCopy(it, seen, depth + 1));
            return c;
        }
        if (o instanceof PyTuple t) {
            if (seen.containsKey(o)) return seen.get(o);
            List<PyObj> items = new ArrayList<>();
            for (PyObj it : t.items) items.add(deepCopy(it, seen, depth + 1));
            PyTuple c = new PyTuple(items);
            seen.put(o, c);
            return c;
        }
        if (o instanceof PyDict d) {
            if (seen.containsKey(o)) return seen.get(o);
            PyDict c = new PyDict();
            seen.put(o, c);
            for (Map.Entry<PyObj, PyObj> e : d.map.entrySet()) c.map.put(deepCopy(e.getKey(), seen, depth + 1), deepCopy(e.getValue(), seen, depth + 1));
            return c;
        }
        if (o instanceof PySet s) {
            if (seen.containsKey(o)) return seen.get(o);
            PySet c = new PySet();
            seen.put(o, c);
            for (PyObj it : s.items) c.items.add(deepCopy(it, seen, depth + 1));
            return c;
        }
        return o;
    }

    // --- hashlib / base64 --------------------------------------------------------------------

    private static PyModule hashlib(PyInterpreter in) {
        PyModule m = mod("hashlib");
        for (String alg : new String[]{"md5", "sha1", "sha224", "sha256", "sha384", "sha512"}) {
            m.attrs.put(alg, fn(alg, (i, args, k, l) -> {
                PyHashObject h = new PyHashObject(alg);
                if (!args.isEmpty()) h.update(PyRuntime.toBytes(args.get(0), i).value);
                return h;
            }));
        }
        m.attrs.put("algorithms_available", new PySet(new ArrayList<>(List.of(
                new PyStr("md5"), new PyStr("sha1"), new PyStr("sha224"), new PyStr("sha256"), new PyStr("sha384"), new PyStr("sha512")))));
        return m;
    }

    private static PyModule base64(PyInterpreter in) {
        PyModule m = mod("base64");
        m.attrs.put("b64encode", fn("b64encode", (i, args, k, l) -> new PyBytes(Base64.getEncoder().encode(PyRuntime.toBytes(g(args, 0), i).value))));
        m.attrs.put("b64decode", fn("b64decode", (i, args, k, l) -> {
            PyObj o = g(args, 0);
            byte[] data = o instanceof PyStr s ? s.value.getBytes(StandardCharsets.ISO_8859_1) : PyRuntime.toBytes(o, i).value;
            try {
                return new PyBytes(Base64.getMimeDecoder().decode(data));
            } catch (IllegalArgumentException e) {
                throw i.throwError("binascii.Error", "Invalid base64-encoded string");
            }
        }));
        m.attrs.put("urlsafe_b64encode", fn("urlsafe_b64encode", (i, args, k, l) -> new PyBytes(Base64.getUrlEncoder().withoutPadding().encode(PyRuntime.toBytes(g(args, 0), i).value))));
        m.attrs.put("urlsafe_b64decode", fn("urlsafe_b64decode", (i, args, k, l) -> {
            PyObj o = g(args, 0);
            byte[] data = o instanceof PyStr s ? s.value.getBytes(StandardCharsets.ISO_8859_1) : PyRuntime.toBytes(o, i).value;
            return new PyBytes(Base64.getUrlDecoder().decode(data));
        }));
        m.attrs.put("b16encode", fn("b16encode", (i, args, k, l) -> {
            byte[] b = PyRuntime.toBytes(g(args, 0), i).value;
            StringBuilder sb = new StringBuilder();
            for (byte v : b) sb.append(String.format("%02X", v & 0xFF));
            return new PyBytes(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
        }));
        m.attrs.put("b16decode", fn("b16decode", (i, args, k, l) -> {
            String s = new String(PyRuntime.toBytes(g(args, 0), i).value, StandardCharsets.ISO_8859_1);
            byte[] out = new byte[s.length() / 2];
            for (int n = 0; n < out.length; n++) out[n] = (byte) Integer.parseInt(s.substring(n * 2, n * 2 + 2), 16);
            return new PyBytes(out);
        }));
        m.attrs.put("b32encode", fn("b32encode", (i, args, k, l) -> new PyBytes(Base64.getEncoder().encode(PyRuntime.toBytes(g(args, 0), i).value))));
        m.attrs.put("b32decode", m.attrs.get("b64decode"));
        return m;
    }

    // --- platform / shutil / statistics / datetime / io / typing -----------------------------

    private static PyModule platform(PyInterpreter in) {
        PyModule m = mod("platform");
        m.attrs.put("system", fn("system", (i, args, k, l) -> new PyStr("Linux")));
        m.attrs.put("release", fn("release", (i, args, k, l) -> new PyStr("6.1.0-dcos")));
        m.attrs.put("version", fn("version", (i, args, k, l) -> new PyStr("#1 SMP PREEMPT_DYNAMIC")));
        m.attrs.put("machine", fn("machine", (i, args, k, l) -> new PyStr("x86_64")));
        m.attrs.put("processor", fn("processor", (i, args, k, l) -> new PyStr("x86_64")));
        m.attrs.put("node", fn("node", (i, args, k, l) -> new PyStr(i.env.hostname())));
        m.attrs.put("platform", fn("platform", (i, args, k, l) -> new PyStr("Linux-6.1.0-dcos-x86_64-with-DCOS")));
        m.attrs.put("python_version", fn("python_version", (i, args, k, l) -> new PyStr("3.12.0")));
        m.attrs.put("python_build", fn("python_build", (i, args, k, l) -> new PyTuple(List.of(new PyStr("DCOS"), new PyStr("build")))));
        m.attrs.put("python_implementation", fn("python_implementation", (i, args, k, l) -> new PyStr("DCOS-Python")));
        m.attrs.put("python_revision", fn("python_revision", (i, args, k, l) -> PyNone.INSTANCE));
        m.attrs.put("uname", fn("uname", (i, args, k, l) -> {
            PySimpleObject u = new PySimpleObject("uname_result");
            u.attrs.put("system", new PyStr("Linux"));
            u.attrs.put("node", new PyStr(i.env.hostname()));
            u.attrs.put("release", new PyStr("6.1.0-dcos"));
            u.attrs.put("version", new PyStr("#1"));
            u.attrs.put("machine", new PyStr("x86_64"));
            return u;
        }));
        m.attrs.put("freedesktop_os_release", fn("freedesktop_os_release", (i, args, k, l) -> {
            PyDict d = new PyDict();
            d.map.put(new PyStr("NAME"), new PyStr("DCOS"));
            d.map.put(new PyStr("ID"), new PyStr("dcos"));
            d.map.put(new PyStr("VERSION_ID"), new PyStr("1.0"));
            return d;
        }));
        return m;
    }

    private static PyModule shutil(PyInterpreter in) {
        PyModule m = mod("shutil");
        m.attrs.put("copyfile", fn("copyfile", (i, args, k, l) -> {
            String srcRaw = s(i, g(args, 0)), dstRaw = s(i, g(args, 1));
            String src = i.env.normalize(srcRaw), dst = i.env.normalize(dstRaw);
            String content = i.env.readFile(src);
            if (content == null) throw i.fileNotFound(srcRaw);
            if (i.env.isDir(dst)) throw i.throwError("IsADirectoryError", "'" + dstRaw + "'");
            if (!i.env.writeFile(dst, content)) throw i.throwError("FileNotFoundError", "No such file or directory: '" + dstRaw + "'");
            return new PyStr(dst);
        }));
        m.attrs.put("copy", fn("copy", (i, args, k, l) -> {
            String srcRaw = s(i, g(args, 0)), dstRaw = s(i, g(args, 1));
            return new PyStr(copyTreeEntry(i, i.env.normalize(srcRaw), srcRaw, i.env.normalize(dstRaw), dstRaw, false));
        }));
        m.attrs.put("copy2", m.attrs.get("copy"));
        m.attrs.put("copytree", fn("copytree", (i, args, k, l) -> {
            String srcRaw = s(i, g(args, 0)), dstRaw = s(i, g(args, 1));
            return new PyStr(copyTreeEntry(i, i.env.normalize(srcRaw), srcRaw, i.env.normalize(dstRaw), dstRaw, true));
        }));
        m.attrs.put("move", fn("move", (i, args, k, l) -> {
            String srcRaw = s(i, g(args, 0)), dstRaw = s(i, g(args, 1));
            String src = i.env.normalize(srcRaw), dst = i.env.normalize(dstRaw);
            if (!i.env.exists(src)) throw i.fileNotFound(srcRaw);
            if (!i.env.rename(src, dst)) throw i.throwError("OSError", "cannot move");
            return new PyStr(dst);
        }));
        m.attrs.put("rmtree", fn("rmtree", (i, args, k, l) -> {
            String raw = s(i, g(args, 0));
            String path = i.env.normalize(raw);
            if (!i.env.exists(path)) throw i.fileNotFound(raw);
            if (!i.env.remove(path, true)) throw i.throwError("OSError", "cannot remove tree");
            return PyNone.INSTANCE;
        }));
        m.attrs.put("which", fn("which", (i, args, k, l) -> {
            String cmd = s(i, g(args, 0));
            for (String d : List.of("/usr/local/bin", "/usr/bin", "/bin", "/usr/local/sbin", "/usr/sbin", "/sbin")) {
                if (i.env.isFile(d + "/" + cmd)) return new PyStr(d + "/" + cmd);
            }
            return PyNone.INSTANCE;
        }));
        return m;
    }

    private static String copyTreeEntry(PyInterpreter in, String src, String srcRaw, String dst, String dstRaw, boolean recursive) {
        if (!in.env.exists(src)) throw in.fileNotFound(srcRaw);
        if (in.env.isFile(src)) {
            if (in.env.isDir(dst)) dst = DcosPath.join(dst, DcosPath.base(src));
            String content = in.env.readFile(src);
            if (content == null) throw in.fileNotFound(srcRaw);
            if (!in.env.writeFile(dst, content)) throw in.fileNotFound(dstRaw);
            return dst;
        }
        if (!recursive) throw in.throwError("IsADirectoryError", "'" + srcRaw + "' is a directory");
        if (in.env.exists(dst)) throw in.throwError("FileExistsError", "File exists: '" + dstRaw + "'");
        if (!in.env.mkdir(dst, true)) throw in.fileNotFound(dstRaw);
        for (String name : in.env.listDir(src)) {
            copyTreeEntry(in, DcosPath.join(src, name), srcRaw + "/" + name, DcosPath.join(dst, name), dstRaw + "/" + name, true);
        }
        return dst;
    }

    private static PyModule statistics(PyInterpreter in) {
        PyModule m = mod("statistics");
        m.attrs.put("mean", fn("mean", (i, args, k, l) -> {
            List<PyObj> data = i.toList(g(args, 0));
            if (data.isEmpty()) throw i.throwError("StatisticsError", "mean requires at least one data point");
            double sum = 0;
            for (PyObj o : data) sum += PyRuntime.toDouble(o, i);
            return new PyFloat(sum / data.size());
        }));
        m.attrs.put("fmean", m.attrs.get("mean"));
        m.attrs.put("median", fn("median", (i, args, k, l) -> {
            List<Double> data = new ArrayList<>();
            for (PyObj o : i.toList(g(args, 0))) data.add(PyRuntime.toDouble(o, i));
            if (data.isEmpty()) throw i.throwError("StatisticsError", "no median for empty data");
            Collections.sort(data);
            int n = data.size();
            if (n % 2 == 1) return new PyFloat(data.get(n / 2));
            return new PyFloat((data.get(n / 2 - 1) + data.get(n / 2)) / 2.0);
        }));
        m.attrs.put("mode", fn("mode", (i, args, k, l) -> {
            List<PyObj> data = i.toList(g(args, 0));
            if (data.isEmpty()) throw i.throwError("StatisticsError", "no mode for empty data");
            Map<PyObj, Integer> counts = new LinkedHashMap<>();
            for (PyObj o : data) counts.merge(o, 1, Integer::sum);
            PyObj best = data.get(0);
            int bc = 0;
            for (Map.Entry<PyObj, Integer> e : counts.entrySet()) if (e.getValue() > bc) { bc = e.getValue(); best = e.getKey(); }
            return best;
        }));
        m.attrs.put("variance", fn("variance", (i, args, k, l) -> {
            List<Double> data = new ArrayList<>();
            for (PyObj o : i.toList(g(args, 0))) data.add(PyRuntime.toDouble(o, i));
            if (data.size() < 2) throw i.throwError("StatisticsError", "variance requires at least two data points");
            double mean = 0;
            for (double d : data) mean += d;
            mean /= data.size();
            double sum = 0;
            for (double d : data) sum += (d - mean) * (d - mean);
            return new PyFloat(sum / (data.size() - 1));
        }));
        m.attrs.put("pvariance", fn("pvariance", (i, args, k, l) -> {
            List<Double> data = new ArrayList<>();
            for (PyObj o : i.toList(g(args, 0))) data.add(PyRuntime.toDouble(o, i));
            if (data.isEmpty()) throw i.throwError("StatisticsError", "pvariance requires at least one data point");
            double mean = 0;
            for (double d : data) mean += d;
            mean /= data.size();
            double sum = 0;
            for (double d : data) sum += (d - mean) * (d - mean);
            return new PyFloat(sum / data.size());
        }));
        m.attrs.put("stdev", fn("stdev", (i, args, k, l) -> {
            PyObj var = i.call(in.modules.get("statistics") instanceof PyModule sm ? sm.attrs.get("variance") : null,
                    List.of(g(args, 0)), new LinkedHashMap<>(), l);
            return new PyFloat(Math.sqrt(PyRuntime.toDouble(var, i)));
        }));
        m.attrs.put("pstdev", fn("pstdev", (i, args, k, l) -> {
            List<Double> data = new ArrayList<>();
            for (PyObj o : i.toList(g(args, 0))) data.add(PyRuntime.toDouble(o, i));
            if (data.isEmpty()) throw i.throwError("StatisticsError", "pstdev requires at least one data point");
            double mean = 0;
            for (double d : data) mean += d;
            mean /= data.size();
            double sum = 0;
            for (double d : data) sum += (d - mean) * (d - mean);
            return new PyFloat(Math.sqrt(sum / data.size()));
        }));
        m.attrs.put("sumprod", fn("sumprod", (i, args, k, l) -> {
            List<PyObj> p = i.toList(g(args, 0)), q = i.toList(g(args, 1));
            if (p.size() != q.size()) throw i.valueError("Inputs are not the same length");
            double sum = 0;
            for (int n = 0; n < p.size(); n++) sum += PyRuntime.toDouble(p.get(n), i) * PyRuntime.toDouble(q.get(n), i);
            return new PyFloat(sum);
        }));
        return m;
    }

    private static PyModule datetime(PyInterpreter in) {
        PyModule m = mod("datetime");
        PyObj nowFn = fn("now", (i, args, k, l) -> new PyDateTime(ZonedDateTime.now()));
        PyObj utcnowFn = fn("utcnow", (i, args, k, l) -> new PyDateTime(ZonedDateTime.now(ZoneId.of("UTC"))));
        m.attrs.put("datetime", new PyNativeFunction("datetime", (i, args, k, l) -> {
            if (args.isEmpty()) return new PyDateTime(ZonedDateTime.now());
            List<PyObj> vals = args;
            if (args.size() == 1 && args.get(0) instanceof PyStr s) {
                try {
                    if (s.value.length() == 10) {
                        return new PyDateTime(java.time.LocalDate.parse(s.value).atStartOfDay(ZoneId.systemDefault()));
                    }
                    return new PyDateTime(ZonedDateTime.parse(s.value));
                } catch (Exception e) {
                    throw i.valueError("Invalid isoformat string: '" + s.value + "'");
                }
            }
            int y = PyRuntime.toBigInt(vals.get(0), i).intValue();
            int mo = PyRuntime.toBigInt(vals.get(1), i).intValue();
            int d = PyRuntime.toBigInt(vals.get(2), i).intValue();
            int h = vals.size() > 3 ? PyRuntime.toBigInt(vals.get(3), i).intValue() : 0;
            int mi = vals.size() > 4 ? PyRuntime.toBigInt(vals.get(4), i).intValue() : 0;
            int se = vals.size() > 5 ? PyRuntime.toBigInt(vals.get(5), i).intValue() : 0;
            int us = vals.size() > 6 ? PyRuntime.toBigInt(vals.get(6), i).intValue() : 0;
            return new PyDateTime(ZonedDateTime.of(y, mo, d, h, mi, se, us * 1000, ZoneId.systemDefault()));
        }));
        PySimpleObject dtClass = new PySimpleObject("datetime.datetime");
        dtClass.attrs.put("now", nowFn);
        dtClass.attrs.put("utcnow", utcnowFn);
        dtClass.attrs.put("__call__", m.attrs.get("datetime"));
        m.attrs.put("datetime", dtClass);
        m.attrs.put("date", m.attrs.get("datetime"));
        PyObj timedeltaCtor = fn("timedelta", (i, args, k, l) -> {
            double days = k.containsKey("days") ? PyRuntime.toDouble(k.get("days"), i) : 0;
            double seconds = k.containsKey("seconds") ? PyRuntime.toDouble(k.get("seconds"), i) : 0;
            double micros = k.containsKey("microseconds") ? PyRuntime.toDouble(k.get("microseconds"), i) : 0;
            double millis = k.containsKey("milliseconds") ? PyRuntime.toDouble(k.get("milliseconds"), i) : 0;
            double minutes = k.containsKey("minutes") ? PyRuntime.toDouble(k.get("minutes"), i) : 0;
            double hours = k.containsKey("hours") ? PyRuntime.toDouble(k.get("hours"), i) : 0;
            double weeks = k.containsKey("weeks") ? PyRuntime.toDouble(k.get("weeks"), i) : 0;
            double totalSeconds = days * 86400 + seconds + micros / 1e6 + millis / 1e3 + minutes * 60 + hours * 3600 + weeks * 604800;
            return new PyTimeDelta(totalSeconds);
        });
        m.attrs.put("timedelta", timedeltaCtor);
        m.attrs.put("timezone", new PySimpleObject("timezone"));
        return m;
    }

    private static PyModule io(PyInterpreter in) {
        PyModule m = mod("io");
        m.attrs.put("StringIO", fn("StringIO", (i, args, k, l) -> new PyFile("/tmp/.stringio", "r+", args.isEmpty() ? "" : s(i, args.get(0)))));
        m.attrs.put("BytesIO", fn("BytesIO", (i, args, k, l) -> {
            byte[] data = args.isEmpty() ? new byte[0] : PyRuntime.toBytes(args.get(0), i).value;
            return new PyFile("/tmp/.bytesio", "r+b", new String(data, StandardCharsets.ISO_8859_1));
        }));
        m.attrs.put("StringIO", m.attrs.get("StringIO"));
        return m;
    }

    private static PyModule typing(PyInterpreter in) {
        PyModule m = mod("typing");
        m.attrs.put("Any", new PySimpleObject("typing.Any"));
        m.attrs.put("Optional", fn("Optional", (i, args, k, l) -> g(args, 0)));
        m.attrs.put("Union", fn("Union", (i, args, k, l) -> g(args, 0)));
        m.attrs.put("List", in.types.get("list"));
        m.attrs.put("Dict", in.types.get("dict"));
        m.attrs.put("Tuple", in.types.get("tuple"));
        m.attrs.put("Set", in.types.get("set"));
        m.attrs.put("Iterable", new PySimpleObject("typing.Iterable"));
        m.attrs.put("Iterator", new PySimpleObject("typing.Iterator"));
        m.attrs.put("Callable", new PySimpleObject("typing.Callable"));
        m.attrs.put("TypeVar", fn("TypeVar", (i, args, k, l) -> g(args, 0)));
        m.attrs.put("cast", fn("cast", (i, args, k, l) -> g(args, 1)));
        m.attrs.put("TYPE_CHECKING", PyBool.FALSE);
        return m;
    }

    // --- pattern / match / hash / time / namedtuple objects ----------------------------------

    static final class PyPattern extends PyObj {
        final PyInterpreter in;
        final String pattern;
        final int flags;
        final Pattern compiled;
        final Map<String, Integer> names = new LinkedHashMap<>();

        PyPattern(PyInterpreter in, String pattern, int flags) {
            this.in = in;
            this.pattern = pattern;
            this.flags = flags;
            try {
                this.compiled = Pattern.compile(translateRegex(pattern, flags), javaFlags(flags));
            } catch (Exception e) {
                throw in.throwError("error", "unbalanced parenthesis or bad pattern: " + e.getMessage());
            }
            int idx = 1;
            for (int i = 0; i < pattern.length(); i++) {
                if (pattern.charAt(i) == '\\') { i++; continue; }
                if (pattern.charAt(i) == '(') {
                    if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '?') {
                        if (i + 2 < pattern.length() && pattern.charAt(i + 2) == 'P' && i + 3 < pattern.length() && pattern.charAt(i + 3) == '<') {
                            int end = pattern.indexOf('>', i + 4);
                            if (end > 0) {
                                names.put(pattern.substring(i + 4, end), idx);
                                idx++;
                                i = end;
                            }
                        }
                    } else {
                        idx++;
                    }
                }
            }
        }

        @Override public String pyRepr() { return "re.compile(" + PyRuntime.strRepr(pattern) + ")"; }
        @Override public String typeName() { return "re.Pattern"; }

        @Override public PyObj pyGetAttr(String name, PyInterpreter interp) {
            switch (name) {
                case "pattern": return new PyStr(pattern);
                case "flags": return new PyInt(flags);
                case "groupindex": {
                    PyDict d = new PyDict();
                    for (Map.Entry<String, Integer> e : names.entrySet()) d.map.put(new PyStr(e.getKey()), new PyInt(e.getValue()));
                    return d;
                }
                case "match": return fn(name, (i, args, k, l) -> rematch(i, s(i, g(args, 0)), args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 0, true));
                case "fullmatch": return fn(name, (i, args, k, l) -> rematch(i, s(i, g(args, 0)), args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 0, true, true));
                case "search": return fn(name, (i, args, k, l) -> rematch(i, s(i, g(args, 0)), args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 0, false));
                case "findall": return fn(name, (i, args, k, l) -> findall(i, s(i, g(args, 0))));
                case "finditer": return fn(name, (i, args, k, l) -> finditer(i, s(i, g(args, 0))));
                case "sub": return fn(name, (i, args, k, l) -> new PyStr(sub(i, g(args, 0), s(i, args.get(1)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0, l)));
                case "subn": return fn(name, (i, args, k, l) -> subn(i, g(args, 0), s(i, args.get(1)), args.size() > 2 ? PyRuntime.toBigInt(args.get(2), i).intValue() : 0, l));
                case "split": return fn(name, (i, args, k, l) -> split(i, s(i, g(args, 0)), args.size() > 1 ? PyRuntime.toBigInt(args.get(1), i).intValue() : 0));
                default: return null;
            }
        }

        Matcher matcher(String input, int pos) {
            Matcher mm = compiled.matcher(input);
            mm.region(pos, input.length());
            return mm;
        }

        PyObj rematch(PyInterpreter i, String input, int pos, boolean anchor) {
            return rematch(i, input, pos, anchor, false);
        }

        PyObj rematch(PyInterpreter i, String input, int pos, boolean anchor, boolean full) {
            Matcher mm = compiled.matcher(input);
            if (pos > 0) mm.region(pos, input.length());
            boolean ok = full ? mm.matches() : (anchor ? mm.lookingAt() : mm.find());
            return ok ? new PyMatch(this, mm, input) : PyNone.INSTANCE;
        }

        PyObj findall(PyInterpreter i, String input) {
            Matcher mm = compiled.matcher(input);
            List<PyObj> out = new ArrayList<>();
            int groups = mm.groupCount();
            while (mm.find()) {
                if (groups == 0) out.add(new PyStr(mm.group()));
                else if (groups == 1) out.add(mm.group(1) == null ? new PyStr("") : new PyStr(mm.group(1)));
                else {
                    List<PyObj> row = new ArrayList<>();
                    for (int g = 1; g <= groups; g++) row.add(mm.group(g) == null ? new PyStr("") : new PyStr(mm.group(g)));
                    out.add(new PyTuple(row));
                }
            }
            return new PyList(out);
        }

        PyObj finditer(PyInterpreter i, String input) {
            Matcher mm = compiled.matcher(input);
            return new PyIterObject("callable_iterator", it -> {
                if (!mm.find()) throw it.stopIteration();
                return new PyMatch(this, mm, input);
            });
        }

        String sub(PyInterpreter i, PyObj repl, String input, int count, int line) {
            return (String) subnObj(i, repl, input, count, line)[0];
        }

        PyObj subn(PyInterpreter i, PyObj repl, String input, int count, int line) {
            Object[] res = subnObj(i, repl, input, count, line);
            return new PyTuple(List.of(new PyStr((String) res[0]), new PyInt((Integer) res[1])));
        }

        private Object[] subnObj(PyInterpreter i, PyObj repl, String input, int count, int line) {
            Matcher mm = compiled.matcher(input);
            StringBuilder sb = new StringBuilder();
            int last = 0;
            int done = 0;
            while (mm.find()) {
                if (count > 0 && done >= count) break;
                sb.append(input, last, mm.start());
                sb.append(expandRepl(i, repl, mm, input, line));
                last = mm.end();
                done++;
            }
            sb.append(input, last, input.length());
            return new Object[]{sb.toString(), done};
        }

        private String expandRepl(PyInterpreter i, PyObj repl, Matcher mm, String input, int line) {
            if (repl instanceof PyInstance || repl instanceof PyFunction || repl instanceof PyNativeFunction || repl instanceof PyBoundMethod) {
                PyMatch match = new PyMatch(this, mm, input);
                return s(i, i.call(repl, List.of(match), new LinkedHashMap<>(), line));
            }
            String r = s(i, repl);
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < r.length(); n++) {
                char c = r.charAt(n);
                if (c != '\\' || n + 1 >= r.length()) {
                    sb.append(c);
                    continue;
                }
                char e = r.charAt(++n);
                if (e == 'n') sb.append('\n');
                else if (e == 't') sb.append('\t');
                else if (e == 'r') sb.append('\r');
                else if (e == '\\') sb.append('\\');
                else if (e >= '1' && e <= '9') {
                    int g = e - '0';
                    String val = mm.group(g);
                    if (val != null) sb.append(val);
                } else if (e == 'g' && n + 1 < r.length() && r.charAt(n + 1) == '<') {
                    int end = r.indexOf('>', n + 2);
                    if (end > 0) {
                        String key = r.substring(n + 2, end);
                        String val;
                        if (!key.isEmpty() && key.chars().allMatch(Character::isDigit)) val = mm.group(Integer.parseInt(key));
                        else val = mm.group(key);
                        if (val != null) sb.append(val);
                        n = end;
                    }
                } else if (e == '0') {
                    String val = mm.group(0);
                    if (val != null) sb.append(val);
                } else {
                    sb.append('\\').append(e);
                }
            }
            return sb.toString();
        }

        PyObj split(PyInterpreter i, String input, int maxsplit) {
            Matcher mm = compiled.matcher(input);
            List<PyObj> out = new ArrayList<>();
            int last = 0;
            int done = 0;
            while (mm.find()) {
                if (maxsplit > 0 && done >= maxsplit) break;
                out.add(new PyStr(input.substring(last, mm.start())));
                for (int g = 1; g <= mm.groupCount(); g++) {
                    String v = mm.group(g);
                    if (v != null) out.add(new PyStr(v));
                }
                last = mm.end();
                done++;
                if (mm.start() == mm.end()) {
                    if (last < input.length()) last++;
                }
            }
            out.add(new PyStr(input.substring(last)));
            return new PyList(out);
        }
    }

    static final class PyMatch extends PyObj {
        final PyPattern pattern;
        final Matcher matcher;
        final String string;

        PyMatch(PyPattern pattern, Matcher matcher, String string) {
            this.pattern = pattern;
            this.matcher = matcher;
            this.string = string;
        }

        @Override public String pyRepr() {
            return "<re.Match object; span=(" + matcher.start() + ", " + matcher.end() + "), match=" + PyRuntime.strRepr(matcher.group()) + ">";
        }
        @Override public String typeName() { return "re.Match"; }
        @Override public boolean truthy() { return true; }

        private PyObj groupValue(PyObj spec) {
            if (spec == null) return matcher.group() == null ? PyNone.INSTANCE : new PyStr(matcher.group());
            if (spec instanceof PyStr s) {
                String v = matcher.group(s.value);
                return v == null ? PyNone.INSTANCE : new PyStr(v);
            }
            int g = PyRuntime.toBigInt(spec, pattern.in).intValue();
            if (g < 0 || g > matcher.groupCount()) throw pattern.in.indexError("no such group");
            String v = matcher.group(g);
            return v == null ? PyNone.INSTANCE : new PyStr(v);
        }

        @Override public PyObj pyGetAttr(String name, PyInterpreter in) {
            switch (name) {
                case "string": return new PyStr(string);
                case "re": return pattern;
                case "pos": return new PyInt(0);
                case "endpos": return new PyInt(string.length());
                case "lastindex": return PyNone.INSTANCE;
                case "lastgroup": return PyNone.INSTANCE;
                case "group": return fn(name, (i, args, k, l) -> {
                    if (args.isEmpty()) return groupValue(null);
                    if (args.size() == 1) return groupValue(args.get(0));
                    List<PyObj> out = new ArrayList<>();
                    for (PyObj o : args) out.add(groupValue(o));
                    return new PyTuple(out);
                });
                case "groups": return fn(name, (i, args, k, l) -> {
                    PyObj def = args.isEmpty() ? PyNone.INSTANCE : args.get(0);
                    List<PyObj> out = new ArrayList<>();
                    for (int g = 1; g <= matcher.groupCount(); g++) {
                        String v = matcher.group(g);
                        out.add(v == null ? def : new PyStr(v));
                    }
                    return new PyTuple(out);
                });
                case "groupdict": return fn(name, (i, args, k, l) -> {
                    PyObj def = args.isEmpty() ? PyNone.INSTANCE : args.get(0);
                    PyDict d = new PyDict();
                    for (Map.Entry<String, Integer> e : pattern.names.entrySet()) {
                        String v = matcher.group(e.getValue());
                        d.map.put(new PyStr(e.getKey()), v == null ? def : new PyStr(v));
                    }
                    return d;
                });
                case "span": return fn(name, (i, args, k, l) -> {
                    int g = args.isEmpty() ? 0 : (args.get(0) instanceof PyStr ? pattern.names.getOrDefault(((PyStr) args.get(0)).value, -1) : PyRuntime.toBigInt(args.get(0), i).intValue());
                    if (g < 0 || g > matcher.groupCount()) throw i.indexError("no such group");
                    return new PyTuple(List.of(new PyInt(matcher.start(g)), new PyInt(matcher.end(g))));
                });
                case "start": return fn(name, (i, args, k, l) -> {
                    int g = args.isEmpty() ? 0 : (args.get(0) instanceof PyStr ? pattern.names.getOrDefault(((PyStr) args.get(0)).value, -1) : PyRuntime.toBigInt(args.get(0), i).intValue());
                    if (g < 0 || g > matcher.groupCount()) throw i.indexError("no such group");
                    return new PyInt(matcher.start(g));
                });
                case "end": return fn(name, (i, args, k, l) -> {
                    int g = args.isEmpty() ? 0 : (args.get(0) instanceof PyStr ? pattern.names.getOrDefault(((PyStr) args.get(0)).value, -1) : PyRuntime.toBigInt(args.get(0), i).intValue());
                    if (g < 0 || g > matcher.groupCount()) throw i.indexError("no such group");
                    return new PyInt(matcher.end(g));
                });
                case "expand": return fn(name, (i, args, k, l) -> new PyStr(pattern.expandRepl(i, args.get(0), matcher, string, l)));
                default: return null;
            }
        }
    }

    static final class PyHashObject extends PyObj {
        final String alg;
        final java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();

        PyHashObject(String alg) {
            this.alg = alg;
        }

        void update(byte[] data) {
            buf.writeBytes(data);
        }

        byte[] digest() {
            try {
                String jname = switch (alg) {
                    case "md5" -> "MD5";
                    case "sha1" -> "SHA-1";
                    case "sha224" -> "SHA-224";
                    case "sha256" -> "SHA-256";
                    case "sha384" -> "SHA-384";
                    case "sha512" -> "SHA-512";
                    default -> alg;
                };
                return MessageDigest.getInstance(jname).digest(buf.toByteArray());
            } catch (Exception ex) {
                return new byte[0];
            }
        }

        @Override public String pyRepr() { return "<" + alg + " _hashlib.HASH object>"; }
        @Override public String typeName() { return "HASH"; }

        @Override public PyObj pyGetAttr(String name, PyInterpreter in) {
            if (name.equals("name")) return new PyStr(alg);
            if (name.equals("digest_size")) return new PyInt(digest().length);
            if (name.equals("update")) return fn(name, (i, args, k, l) -> {
                update(PyRuntime.toBytes(g(args, 0), i).value);
                return PyNone.INSTANCE;
            });
            if (name.equals("digest")) return fn(name, (i, args, k, l) -> new PyBytes(digest()));
            if (name.equals("hexdigest")) return fn(name, (i, args, k, l) -> {
                StringBuilder sb = new StringBuilder();
                for (byte b : digest()) sb.append(String.format("%02x", b & 0xFF));
                return new PyStr(sb.toString());
            });
            if (name.equals("copy")) return fn(name, (i, args, k, l) -> {
                PyHashObject c = new PyHashObject(alg);
                c.update(buf.toByteArray());
                return c;
            });
            return null;
        }
    }

    static final class PyStructTime extends PyObj {
        static final List<String> NAMES = List.of("tm_year", "tm_mon", "tm_mday", "tm_hour", "tm_min", "tm_sec",
                "tm_wday", "tm_yday", "tm_isdst");
        final ZonedDateTime value;
        final List<PyObj> fields;

        PyStructTime(ZonedDateTime value) {
            this.value = value;
            this.fields = List.of(
                    new PyInt(value.getYear()), new PyInt(value.getMonthValue() - 1), new PyInt(value.getDayOfMonth()),
                    new PyInt(value.getHour()), new PyInt(value.getMinute()), new PyInt(value.getSecond()),
                    new PyInt(value.getDayOfWeek().getValue() % 7), new PyInt(value.getDayOfYear() - 1), new PyInt(-1));
        }

        @Override public String pyRepr() {
            return "time.struct_time(tm_year=" + value.getYear() + ", tm_mon=" + (value.getMonthValue() - 1)
                    + ", tm_mday=" + value.getDayOfMonth() + ", tm_hour=" + value.getHour()
                    + ", tm_min=" + value.getMinute() + ", tm_sec=" + value.getSecond()
                    + ", tm_wday=" + (value.getDayOfWeek().getValue() % 7) + ", tm_yday=" + (value.getDayOfYear() - 1)
                    + ", tm_isdst=-1)";
        }
        @Override public String typeName() { return "time.struct_time"; }
        @Override public int pyLen(PyInterpreter in) { return 9; }
        @Override public PyIterator pyIter(PyInterpreter in) {
            final java.util.Iterator<PyObj> it = fields.iterator();
            return ii -> { if (!it.hasNext()) throw ii.stopIteration(); return it.next(); };
        }
        @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
            if (key instanceof PySlice sl) {
                int[] r = PyRuntime.sliceIndices(sl, fields.size(), in);
                List<PyObj> out = new ArrayList<>();
                for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(fields.get(i));
                return new PyTuple(out);
            }
            return fields.get(PyRuntime.normalizeIndex(key, fields.size(), in));
        }
        @Override public PyObj pyGetAttr(String name, PyInterpreter in) {
            int idx = NAMES.indexOf(name);
            if (idx < 0) throw in.attributeError(this, name);
            return fields.get(idx);
        }
    }

    static final class PyNamedTupleValue extends PyObj {
        final String name;
        final List<String> fields;
        final List<PyObj> values;

        PyNamedTupleValue(String name, List<String> fields, List<PyObj> values) {
            this.name = name;
            this.fields = fields;
            this.values = List.copyOf(values);
        }

        @Override public String pyRepr() {
            StringBuilder sb = new StringBuilder(name).append('(');
            for (int i = 0; i < values.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(fields.get(i)).append('=').append(PyFormat.repr(values.get(i), PyRuntime.current()));
            }
            return sb.append(')').toString();
        }
        @Override public String typeName() { return name; }
        @Override public boolean truthy() { return !values.isEmpty(); }
        @Override public int pyLen(PyInterpreter in) { return values.size(); }
        @Override public int pyHash() { return new PyTuple(values).hashCode(); }
        @Override public boolean pyEquals(PyObj other) {
            if (other instanceof PyNamedTupleValue nt) {
                return name.equals(nt.name) && new PyTuple(values).pyEquals(new PyTuple(nt.values));
            }
            return false;
        }
        @Override public PyIterator pyIter(PyInterpreter in) {
            final java.util.Iterator<PyObj> it = values.iterator();
            return ii -> { if (!it.hasNext()) throw ii.stopIteration(); return it.next(); };
        }
        @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
            if (key instanceof PySlice sl) {
                int[] r = PyRuntime.sliceIndices(sl, values.size(), in);
                List<PyObj> out = new ArrayList<>();
                for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(values.get(i));
                return new PyTuple(out);
            }
            if (key instanceof PyStr s) {
                int idx = fields.indexOf(s.value);
                if (idx < 0) throw in.indexError("no field '" + s.value + "'");
                return values.get(idx);
            }
            return values.get(PyRuntime.normalizeIndex(key, values.size(), in));
        }
        @Override public PyObj pyGetAttr(String attr, PyInterpreter in) {
            int idx = fields.indexOf(attr);
            if (idx >= 0) return values.get(idx);
            switch (attr) {
                case "_fields": {
                    List<PyObj> out = new ArrayList<>();
                    for (String f : fields) out.add(new PyStr(f));
                    return new PyTuple(out);
                }
                case "_asdict": return fn(attr, (i, args, k, l) -> {
                    PyDict d = new PyDict();
                    for (int n = 0; n < fields.size(); n++) d.map.put(new PyStr(fields.get(n)), values.get(n));
                    return d;
                });
                case "_replace": return fn(attr, (i, args, k, l) -> {
                    List<PyObj> copy = new ArrayList<>(values);
                    for (int n = 0; n < fields.size(); n++) {
                        String f = fields.get(n);
                        if (k.containsKey(f)) copy.set(n, k.get(f));
                    }
                    return new PyNamedTupleValue(name, fields, copy);
                });
                case "__name__": return new PyStr(name);
                default: throw in.attributeError(this, attr);
            }
        }
    }

    static final class PyDateTime extends PyObj {
        final ZonedDateTime value;

        PyDateTime(ZonedDateTime value) {
            this.value = value;
        }

        @Override public String pyRepr() { return "datetime.datetime(" + year() + ", " + month() + ", " + day() + ", " + hour() + ", " + minute() + ", " + second() + ")"; }
        @Override public String pyStr() { return strftime(null, "%Y-%m-%d %H:%M:%S", value); }

        private int year() { return value.getYear(); }
        private int month() { return value.getMonthValue(); }
        private int day() { return value.getDayOfMonth(); }
        private int hour() { return value.getHour(); }
        private int minute() { return value.getMinute(); }
        private int second() { return value.getSecond(); }
        private int micro() { return value.getNano() / 1000; }

        @Override public String typeName() { return "datetime.datetime"; }
        @Override public boolean truthy() { return true; }
        @Override public int pyHash() { return value.toInstant().hashCode(); }
        @Override public boolean pyEquals(PyObj other) {
            return other instanceof PyDateTime d && value.toInstant().equals(d.value.toInstant());
        }
        @Override public PyObj pyGetAttr(String name, PyInterpreter in) {
            switch (name) {
                case "year": return new PyInt(year());
                case "month": return new PyInt(month());
                case "day": return new PyInt(day());
                case "hour": return new PyInt(hour());
                case "minute": return new PyInt(minute());
                case "second": return new PyInt(second());
                case "microsecond": return new PyInt(micro());
                case "strftime": return fn(name, (i, args, k, l) -> new PyStr(strftime(null, s(i, g(args, 0)), value)));
                case "isoformat": return fn(name, (i, args, k, l) -> new PyStr(
                        String.format("%04d-%02d-%02dT%02d:%02d:%02d", year(), month(), day(), hour(), minute(), second())));
                case "timestamp": return fn(name, (i, args, k, l) -> new PyFloat(value.toInstant().toEpochMilli() / 1000.0));
                case "weekday": return fn(name, (i, args, k, l) -> new PyInt(value.getDayOfWeek().getValue() - 1));
                case "isoweekday": return fn(name, (i, args, k, l) -> new PyInt(value.getDayOfWeek().getValue()));
                case "date": return fn(name, (i, args, k, l) -> new PyDateTime(value.withHour(0).withMinute(0).withSecond(0).withNano(0)));
                case "replace": return fn(name, (i, args, k, l) -> {
                    int y = k.containsKey("year") ? PyRuntime.toBigInt(k.get("year"), i).intValue() : year();
                    int mo = k.containsKey("month") ? PyRuntime.toBigInt(k.get("month"), i).intValue() : month();
                    int d = k.containsKey("day") ? PyRuntime.toBigInt(k.get("day"), i).intValue() : day();
                    int h = k.containsKey("hour") ? PyRuntime.toBigInt(k.get("hour"), i).intValue() : hour();
                    int mi = k.containsKey("minute") ? PyRuntime.toBigInt(k.get("minute"), i).intValue() : minute();
                    int se = k.containsKey("second") ? PyRuntime.toBigInt(k.get("second"), i).intValue() : second();
                    return new PyDateTime(ZonedDateTime.of(y, mo, d, h, mi, se, 0, value.getZone()));
                });
                default: return null;
            }
        }
    }

    static final class PyTimeDelta extends PyObj {
        final double totalSeconds;

        PyTimeDelta(double totalSeconds) {
            this.totalSeconds = totalSeconds;
        }

        @Override public String pyRepr() { return "datetime.timedelta(seconds=" + PyRuntime.floatRepr(totalSeconds) + ")"; }
        @Override public String typeName() { return "datetime.timedelta"; }
        @Override public boolean truthy() { return totalSeconds != 0; }
        @Override public int pyHash() { return Double.hashCode(totalSeconds); }
        @Override public boolean pyEquals(PyObj other) { return other instanceof PyTimeDelta t && t.totalSeconds == totalSeconds; }
        @Override public PyObj pyGetAttr(String name, PyInterpreter in) {
            if (name.equals("total_seconds")) return fn(name, (i, args, k, l) -> new PyFloat(totalSeconds));
            if (name.equals("days")) return new PyInt((long) Math.floor(totalSeconds / 86400));
            if (name.equals("seconds")) return new PyInt((long) (totalSeconds % 86400));
            if (name.equals("microseconds")) return new PyInt((long) ((totalSeconds - Math.floor(totalSeconds)) * 1_000_000));
            return null;
        }
    }

    /** Simple static helpers for module helpers that need path joining. */
    static final class DcosPath {
        private DcosPath() {}

        static String join(String a, String b) {
            if (b.startsWith("/")) return b;
            if (a == null || a.isEmpty() || a.equals("/")) return "/" + b;
            return a.endsWith("/") ? a + b : a + "/" + b;
        }

        static String base(String p) {
            int idx = p.lastIndexOf('/');
            return idx < 0 ? p : p.substring(idx + 1);
        }
    }
}
