package com.createdatacenters.client.python;

import com.createdatacenters.dcos.ScriptResourceManager;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Builtin types, functions, methods and constructors for the DCOS Python runtime. */
final class PyBuiltins {
    private PyBuiltins() {}

    private static final List<String> STR_TYPES = List.of(
            "object", "type", "int", "float", "complex", "bool", "str", "bytes", "list", "tuple", "dict",
            "set", "frozenset", "range", "slice", "function", "module", "NoneType", "NotImplementedType",
            "ellipsis", "generator", "method", "property", "staticmethod", "classmethod", "super", "iterator");

    static void install(PyInterpreter in) {
        for (String name : STR_TYPES) {
            PyBuiltinType t = new PyBuiltinType(name, false);
            in.types.put(name, t);
        }
        // exception hierarchy
        exc(in, "BaseException", null);
        exc(in, "Exception", "BaseException");
        exc(in, "SystemExit", "BaseException");
        exc(in, "KeyboardInterrupt", "BaseException");
        exc(in, "GeneratorExit", "BaseException");
        exc(in, "StopIteration", "Exception");
        exc(in, "ArithmeticError", "Exception");
        exc(in, "ZeroDivisionError", "ArithmeticError");
        exc(in, "OverflowError", "ArithmeticError");
        exc(in, "FloatingPointError", "ArithmeticError");
        exc(in, "AssertionError", "Exception");
        exc(in, "AttributeError", "Exception");
        exc(in, "EOFError", "Exception");
        exc(in, "ImportError", "Exception");
        exc(in, "ModuleNotFoundError", "ImportError");
        exc(in, "LookupError", "Exception");
        exc(in, "IndexError", "LookupError");
        exc(in, "KeyError", "LookupError");
        exc(in, "MemoryError", "Exception");
        exc(in, "NameError", "Exception");
        exc(in, "UnboundLocalError", "NameError");
        exc(in, "OSError", "Exception");
        exc(in, "FileNotFoundError", "OSError");
        exc(in, "FileExistsError", "OSError");
        exc(in, "PermissionError", "OSError");
        exc(in, "IsADirectoryError", "OSError");
        exc(in, "NotADirectoryError", "OSError");
        exc(in, "RuntimeError", "Exception");
        exc(in, "NotImplementedError", "RuntimeError");
        exc(in, "RecursionError", "RuntimeError");
        exc(in, "SyntaxError", "Exception");
        exc(in, "IndentationError", "SyntaxError");
        exc(in, "TypeError", "Exception");
        exc(in, "ValueError", "Exception");
        exc(in, "UnicodeError", "ValueError");
        exc(in, "UnicodeDecodeError", "UnicodeError");
        exc(in, "UnicodeEncodeError", "UnicodeError");
        exc(in, "Warning", "Exception");
        exc(in, "DeprecationWarning", "Warning");
        exc(in, "UserWarning", "Warning");

        // builtin functions / type names
        for (String n : List.of("object", "type", "int", "float", "complex", "bool", "str", "bytes",
                "list", "tuple", "dict", "set", "frozenset", "range", "slice")) {
            in.builtins.put(n, in.types.get(n));
        }
        in.builtins.put("bytearray", in.types.get("bytes"));
        in.builtins.put("property", fn("property", PyBuiltins::builtinProperty));
        in.builtins.put("staticmethod", fn("staticmethod", (i, a, k, l) -> new PyStaticMethod(a.isEmpty() ? PyNone.INSTANCE : a.get(0))));
        in.builtins.put("classmethod", fn("classmethod", (i, a, k, l) -> new PyClassMethod(a.isEmpty() ? PyNone.INSTANCE : a.get(0))));
        in.builtins.put("super", fn("super", PyBuiltins::builtinSuper));
        in.builtins.put("print", fn("print", PyBuiltins::builtinPrint));
        in.builtins.put("len", fn("len", (i, a, k, l) -> new PyInt(i.pyLen(reqArg(i, a, 0, "len")))));
        in.builtins.put("abs", fn("abs", PyBuiltins::builtinAbs));
        in.builtins.put("min", fn("min", (i, a, k, l) -> builtinMinMax(i, a, k, l, false)));
        in.builtins.put("max", fn("max", (i, a, k, l) -> builtinMinMax(i, a, k, l, true)));
        in.builtins.put("sum", fn("sum", PyBuiltins::builtinSum));
        in.builtins.put("sorted", fn("sorted", PyBuiltins::builtinSorted));
        in.builtins.put("reversed", fn("reversed", PyBuiltins::builtinReversed));
        in.builtins.put("enumerate", fn("enumerate", PyBuiltins::builtinEnumerate));
        in.builtins.put("zip", fn("zip", PyBuiltins::builtinZip));
        in.builtins.put("map", fn("map", PyBuiltins::builtinMap));
        in.builtins.put("filter", fn("filter", PyBuiltins::builtinFilter));
        in.builtins.put("any", fn("any", PyBuiltins::builtinAny));
        in.builtins.put("all", fn("all", PyBuiltins::builtinAll));
        in.builtins.put("round", fn("round", PyBuiltins::builtinRound));
        in.builtins.put("pow", fn("pow", PyBuiltins::builtinPow));
        in.builtins.put("divmod", fn("divmod", PyBuiltins::builtinDivmod));
        in.builtins.put("chr", fn("chr", PyBuiltins::builtinChr));
        in.builtins.put("ord", fn("ord", PyBuiltins::builtinOrd));
        in.builtins.put("hex", fn("hex", (i, a, k, l) -> new PyStr(signedRadix(PyRuntime.toBigInt(arg(a, 0), i), 16, "0x"))));
        in.builtins.put("oct", fn("oct", (i, a, k, l) -> new PyStr(signedRadix(PyRuntime.toBigInt(arg(a, 0), i), 8, "0o"))));
        in.builtins.put("bin", fn("bin", (i, a, k, l) -> new PyStr(signedRadix(PyRuntime.toBigInt(arg(a, 0), i), 2, "0b"))));
        in.builtins.put("repr", fn("repr", (i, a, k, l) -> new PyStr(i.repr(arg(a, 0)))));
        in.builtins.put("ascii", fn("ascii", (i, a, k, l) -> new PyStr(PyFormat.asciiString(i.repr(arg(a, 0))))));
        in.builtins.put("isinstance", fn("isinstance", (i, a, k, l) -> PyBool.of(i.isInstance(reqArg(i, a, 0, "isinstance"), reqArg(i, a, 1, "isinstance")))));
        in.builtins.put("issubclass", fn("issubclass", (i, a, k, l) -> PyBool.of(i.isSubclass(reqArg(i, a, 0, "issubclass"), reqArg(i, a, 1, "issubclass")))));
        in.builtins.put("id", fn("id", (i, a, k, l) -> new PyInt(System.identityHashCode(arg(a, 0)))));
        in.builtins.put("hash", fn("hash", (i, a, k, l) -> new PyInt(i.hash(reqArg(i, a, 0, "hash")))));
        in.builtins.put("callable", fn("callable", (i, a, k, l) -> PyBool.of(isCallable(arg(a, 0), i))));
        in.builtins.put("getattr", fn("getattr", PyBuiltins::builtinGetattr));
        in.builtins.put("setattr", fn("setattr", PyBuiltins::builtinSetattr));
        in.builtins.put("hasattr", fn("hasattr", PyBuiltins::builtinHasattr));
        in.builtins.put("delattr", fn("delattr", PyBuiltins::builtinDelattr));
        in.builtins.put("dir", fn("dir", PyBuiltins::builtinDir));
        in.builtins.put("vars", fn("vars", PyBuiltins::builtinVars));
        in.builtins.put("globals", fn("globals", (i, a, k, l) -> dictFromMap(i.mainScope.globals)));
        in.builtins.put("locals", fn("locals", (i, a, k, l) -> dictFromMap(i.currentScope == null ? i.mainScope.globals : i.currentScope.vars)));
        in.builtins.put("eval", fn("eval", PyBuiltins::builtinEval));
        in.builtins.put("exec", fn("exec", PyBuiltins::builtinExec));
        in.builtins.put("input", fn("input", PyBuiltins::builtinInput));
        in.builtins.put("open", fn("open", PyBuiltins::builtinOpen));
        in.builtins.put("iter", fn("iter", PyBuiltins::builtinIter));
        in.builtins.put("next", fn("next", PyBuiltins::builtinNext));
        in.builtins.put("format", fn("format", (i, a, k, l) -> new PyStr(PyFormat.formatValue(arg(a, 0), a.size() > 1 ? i.str(a.get(1)) : "", i))));
        in.builtins.put("help", fn("help", (i, a, k, l) -> {
            i.writeOut("DCOS Python 3 \\(o_o)/ built-in help is minimal. Use dir(), help() on objects.\n");
            return PyNone.INSTANCE;
        }));
        in.builtins.put("memoryview", in.types.get("bytes"));
        in.builtins.put("exit", fn("exit", (i, a, k, l) -> { throw systemExitRaise(i, a.isEmpty() ? PyNone.INSTANCE : a.get(0)); }));
        in.builtins.put("quit", in.builtins.get("exit"));
        in.builtins.put("__import__", fn("__import__", PyBuiltins::builtinImport));
        in.builtins.put("True", PyBool.TRUE);
        in.builtins.put("False", PyBool.FALSE);
        in.builtins.put("None", PyNone.INSTANCE);
        in.builtins.put("NotImplemented", PyNotImplemented.INSTANCE);
        in.builtins.put("Ellipsis", PyEllipsis.INSTANCE);
        in.builtins.put("__debug__", PyBool.TRUE);

        // object / BaseException __init__
        in.types.get("object").dict.put("__init__", fn("__init__", (i, a, k, l) -> {
            if (a.size() > 1) throw i.typeError("object.__init__() takes exactly one argument");
            return PyNone.INSTANCE;
        }));
        PyObj excInit = fn("__init__", (i, a, k, l) -> {
            PyObj self = reqArg(i, a, 0, "__init__");
            if (self instanceof PyInstance inst) {
                List<PyObj> rest = a.subList(1, a.size());
                inst.fields.put("args", new PyTuple(new ArrayList<>(rest)));
            }
            return PyNone.INSTANCE;
        });
        in.types.get("BaseException").dict.put("__init__", excInit);
        // register all exception classes as builtins and type names
        for (Map.Entry<String, PyTypeObj> e : new ArrayList<>(in.types.entrySet())) {
            if (e.getValue().exceptionFlag) {
                in.builtins.putIfAbsent(e.getKey(), e.getValue());
            }
        }
    }

    private static void exc(PyInterpreter in, String name, String parent) {
        PyBuiltinType t = new PyBuiltinType(name, true);
        in.types.put(name, t);
        if (parent != null && in.types.get(parent) != null) t.bases.add(in.types.get(parent));
        t.exceptionFlag = true;
    }

    private static PyRaise systemExitRaise(PyInterpreter in, PyObj code) {
        PyInstance exc = new PyInstance(in.types.get("SystemExit"));
        exc.fields.put("args", new PyTuple(List.of(code)));
        return in.newRaise(exc);
    }

    private static String signedRadix(BigInteger v, int radix, String prefix) {
        String body = v.abs().toString(radix);
        return (v.signum() < 0 ? "-" : "") + prefix + body;
    }

    private static PyObj fn(String name, PyNative fn) {
        return new PyNativeFunction(name, fn);
    }

    private static PyObj arg(List<PyObj> a, int i) {
        return i >= 0 && i < a.size() ? a.get(i) : null;
    }

    private static PyObj reqArg(PyInterpreter in, List<PyObj> a, int i, String fn) {
        if (i >= a.size()) throw in.typeError(fn + "() missing required argument");
        return a.get(i);
    }

    private static String needStr(PyInterpreter in, PyObj o, String what) {
        if (o instanceof PyStr s) return s.value;
        throw in.typeError(what + " must be str, not " + o.typeName());
    }

    private static int needInt(PyInterpreter in, PyObj o) {
        return PyRuntime.toBigInt(o, in).intValue();
    }

    private static PyDict dictFromMap(Map<String, PyObj> map) {
        PyDict d = new PyDict();
        for (Map.Entry<String, PyObj> e : map.entrySet()) d.map.put(new PyStr(e.getKey()), e.getValue());
        return d;
    }

    private static PyDict dictFromMap(PyInterpreter in, Map<String, PyObj> map) {
        return dictFromMap(map);
    }

    // --- constructor dispatch -----------------------------------------------------------------

    static PyObj construct(PyInterpreter in, PyBuiltinType bt, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (bt.exceptionFlag) {
            PyInstance inst = new PyInstance(bt);
            inst.fields.put("args", new PyTuple(new ArrayList<>(args)));
            return inst;
        }
        switch (bt.name) {
            case "object": {
                if (!args.isEmpty() || !kwargs.isEmpty()) throw in.typeError("object() takes no arguments");
                return new PyInstance(bt);
            }
            case "type": {
                if (args.size() == 1) {
                    PyTypeObj t = in.typeOf(args.get(0));
                    return t == null ? in.types.get("object") : t;
                }
                if (args.size() == 3) {
                    String name = needStr(in, args.get(0), "type() argument 1");
                    List<PyObj> bases = new ArrayList<>();
                    for (PyObj b : in.toList(args.get(1))) {
                        if (!(b instanceof PyTypeObj)) throw in.typeError("type() argument 2 must be tuple of classes");
                        bases.add(b);
                    }
                    if (bases.isEmpty()) bases.add(in.types.get("object"));
                    PyClass cls = new PyClass(name, bases);
                    if (args.get(2) instanceof PyDict d) {
                        for (Map.Entry<PyObj, PyObj> en : d.map.entrySet()) {
                            if (en.getKey() instanceof PyStr ks) cls.dict.put(ks.value, en.getValue());
                        }
                    }
                    Object mn = cls.dict.get("__module__");
                    if (mn instanceof PyStr ms) cls.moduleName = ms.value;
                    else cls.moduleName = "__main__";
                    for (PyObj b : bases) {
                        if (b instanceof PyTypeObj t && t.exceptionFlag) cls.exceptionFlag = true;
                    }
                    return cls;
                }
                throw in.typeError("type() takes 1 or 3 arguments");
            }
            case "int": return constructInt(in, args, kwargs, line);
            case "float": return constructFloat(in, args, kwargs, line);
            case "complex": return constructComplex(in, args, kwargs, line);
            case "bool": return PyBool.of(args.isEmpty() ? false : in.truthy(args.get(0)));
            case "str": return constructStr(in, args, kwargs, line);
            case "bytes": return constructBytes(in, args, kwargs, line);
            case "list": {
                if (args.isEmpty()) return new PyList();
                if (args.get(0) instanceof PyList l) return new PyList(l.items);
                if (args.get(0) instanceof PyRange range) {
                    java.math.BigInteger len = range.bigLength();
                    if (len.signum() > 0) {
                        if (len.bitLength() > 58) {
                            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
                            throw in.throwError("MemoryError", "range too large to convert to list");
                        }
                        long count = len.longValue();
                        if (count > Integer.MAX_VALUE / 8) {
                            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
                            throw in.throwError("MemoryError", "range too large to convert to list");
                        }
                        ScriptResourceManager.preAllocate(count * 64L);
                    }
                }
                return new PyList(in.toList(args.get(0)));
            }
            case "tuple": {
                if (args.isEmpty()) return new PyTuple(new ArrayList<>());
                if (args.get(0) instanceof PyTuple t) return t;
                return new PyTuple(in.toList(args.get(0)));
            }
            case "set": {
                PySet s = new PySet();
                if (!args.isEmpty()) for (PyObj o : in.toList(args.get(0))) s.add(o, in);
                return s;
            }
            case "frozenset": {
                LinkedHashSet<PyObj> s = new LinkedHashSet<>();
                if (!args.isEmpty()) for (PyObj o : in.toList(args.get(0))) { in.hash(o); s.add(o); }
                return new PyFrozenSet(s);
            }
            case "dict": {
                PyDict d = new PyDict();
                if (!args.isEmpty() && !(args.get(0) instanceof PyNone)) dictUpdate(in, d, args.get(0), line);
                for (Map.Entry<String, PyObj> e : kwargs.entrySet()) d.pySetItem(new PyStr(e.getKey()), e.getValue(), in);
                return d;
            }
            case "range": {
                BigInteger[] r = rangeArgs(in, args);
                return new PyRange(r[0], r[1], r[2]);
            }
            case "slice": {
                if (args.isEmpty()) throw in.typeError("slice expected at least 1 argument");
                if (args.size() == 1) return new PySlice(PyNone.INSTANCE, args.get(0), PyNone.INSTANCE);
                return new PySlice(args.get(0), args.size() > 1 ? args.get(1) : PyNone.INSTANCE,
                        args.size() > 2 ? args.get(2) : PyNone.INSTANCE);
            }
            default:
                throw in.typeError("cannot create '" + bt.name + "' instances");
        }
    }

    private static PyObj constructInt(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        int base = 10;
        if (kwargs.containsKey("base")) base = PyRuntime.toBigInt(kwargs.get("base"), in).intValue();
        if (args.isEmpty()) return new PyInt(0);
        if (args.size() > 1) base = PyRuntime.toBigInt(args.get(1), in).intValue();
        PyObj o = args.get(0);
        if (o instanceof PyInt i) return i;
        if (o instanceof PyBool b) return new PyInt(b.value ? 1 : 0);
        if (o instanceof PyFloat f) {
            if (Double.isNaN(f.value) || Double.isInfinite(f.value)) {
                throw in.throwError(Double.isNaN(f.value) ? "ValueError" : "OverflowError", "cannot convert float to integer");
            }
            return new PyInt(new BigDecimal(f.value).toBigInteger());
        }
        if (o instanceof PyStr || o instanceof PyBytes) {
            String s = o instanceof PyStr ps ? ps.value : new String(((PyBytes) o).value, StandardCharsets.ISO_8859_1);
            return new PyInt(parseIntString(in, s, base));
        }
        if (o instanceof PyInstance inst) {
            PyObj r = in.tryDunder(inst, "__int__", new ArrayList<>(), line);
            if (r == null) r = in.tryDunder(inst, "__index__", new ArrayList<>(), line);
            if (r != null) return new PyInt(PyRuntime.toBigInt(r, in));
        }
        if (o instanceof PyComplex) throw in.typeError("int() argument must be a string, a bytes-like object or a real number, not 'complex'");
        throw in.typeError("int() argument must be a string, a bytes-like object or a real number, not '" + o.typeName() + "'");
    }

    static BigInteger parseIntString(PyInterpreter in, String raw, int base) {
        String s = raw.trim().replace("_", "");
        if (s.isEmpty()) throw in.valueError("invalid literal for int() with base " + base + ": " + PyRuntime.strRepr(raw));
        boolean neg = false;
        if (s.startsWith("+") || s.startsWith("-")) {
            neg = s.charAt(0) == '-';
            s = s.substring(1);
        }
        int radix = base;
        if (radix == 0) {
            if (s.startsWith("0x") || s.startsWith("0X")) { radix = 16; s = s.substring(2); }
            else if (s.startsWith("0o") || s.startsWith("0O")) { radix = 8; s = s.substring(2); }
            else if (s.startsWith("0b") || s.startsWith("0B")) { radix = 2; s = s.substring(2); }
            else radix = 10;
        } else {
            if (radix == 16 && (s.startsWith("0x") || s.startsWith("0X"))) s = s.substring(2);
            else if (radix == 8 && (s.startsWith("0o") || s.startsWith("0O"))) s = s.substring(2);
            else if (radix == 2 && (s.startsWith("0b") || s.startsWith("0B"))) s = s.substring(2);
        }
        if (radix < 2 || radix > 36) throw in.valueError("int() base must be >= 2 and <= 36, or 0");
        try {
            BigInteger v = new BigInteger(s, radix);
            return neg ? v.negate() : v;
        } catch (NumberFormatException e) {
            throw in.valueError("invalid literal for int() with base " + base + ": " + PyRuntime.strRepr(raw));
        }
    }

    private static PyObj constructFloat(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) return new PyFloat(0.0);
        PyObj o = args.get(0);
        if (o instanceof PyFloat f) return f;
        if (o instanceof PyInt i) return new PyFloat(i.value.doubleValue());
        if (o instanceof PyBool b) return new PyFloat(b.value ? 1.0 : 0.0);
        if (o instanceof PyStr s) return new PyFloat(parseFloatString(in, s.value));
        if (o instanceof PyBytes b) return new PyFloat(parseFloatString(in, new String(b.value, StandardCharsets.ISO_8859_1)));
        if (o instanceof PyInstance inst) {
            PyObj r = in.tryDunder(inst, "__float__", new ArrayList<>(), line);
            if (r != null) return r;
        }
        throw in.typeError("float() argument must be a string or a real number, not '" + o.typeName() + "'");
    }

    static double parseFloatString(PyInterpreter in, String raw) {
        String s = raw.trim().replace("_", "");
        if (s.isEmpty()) throw in.valueError("could not convert string to float: " + PyRuntime.strRepr(raw));
        String low = s.toLowerCase(Locale.ROOT);
        boolean neg = low.startsWith("-");
        String body = (low.startsWith("-") || low.startsWith("+")) ? low.substring(1) : low;
        if (body.equals("inf") || body.equals("infinity")) return neg ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        if (body.equals("nan")) return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            throw in.valueError("could not convert string to float: " + PyRuntime.strRepr(raw));
        }
    }

    private static PyObj constructComplex(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) return new PyComplex(0, 0);
        PyObj o = args.get(0);
        if (o instanceof PyStr s) {
            String t = s.value.trim().replace(" ", "");
            if (t.endsWith("j") || t.endsWith("J")) {
                String body = t.substring(0, t.length() - 1);
                int split = -1;
                for (int i = 1; i < body.length(); i++) {
                    char c = body.charAt(i);
                    if ((c == '+' || c == '-') && body.charAt(i - 1) != 'e' && body.charAt(i - 1) != 'E') split = i;
                }
                try {
                    if (split < 0) return new PyComplex(0, Double.parseDouble(body));
                    double re = Double.parseDouble(body.substring(0, split));
                    String im = body.substring(split);
                    double imv = (im.equals("+") ? 1 : im.equals("-") ? -1 : Double.parseDouble(im));
                    return new PyComplex(re, imv);
                } catch (NumberFormatException e) {
                    throw in.valueError("complex() arg is a malformed string");
                }
            }
            try {
                return new PyComplex(Double.parseDouble(t), 0);
            } catch (NumberFormatException e) {
                throw in.valueError("complex() arg is a malformed string");
            }
        }
        double real = toComplexDouble(in, args.get(0), line);
        double imag = args.size() > 1 ? toComplexDouble(in, args.get(1), line) : 0;
        return new PyComplex(real, imag);
    }

    private static double toComplexDouble(PyInterpreter in, PyObj o, int line) {
        if (o instanceof PyComplex) return ((PyComplex) o).real;
        if (PyRuntime.isRealNumber(o)) return PyRuntime.toDouble(o, in);
        if (o instanceof PyInstance inst) {
            PyObj r = in.tryDunder(inst, "__complex__", new ArrayList<>(), line);
            if (r instanceof PyComplex c) return c.real;
        }
        throw in.typeError("complex() argument must be a string or a number");
    }

    private static PyObj constructStr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) return new PyStr("");
        PyObj o = args.get(0);
        if (o instanceof PyBytes b) {
            String enc = args.size() > 1 ? needStr(in, args.get(1), "encoding") : "utf-8";
            String err = args.size() > 2 ? needStr(in, args.get(2), "errors") : "strict";
            return new PyStr(decodeBytes(in, b.value, enc, err));
        }
        return new PyStr(in.str(o));
    }

    private static PyObj constructBytes(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) return new PyBytes(new byte[0]);
        PyObj o = args.get(0);
        String enc = kwargs.containsKey("encoding") ? needStr(in, kwargs.get("encoding"), "encoding")
                : args.size() > 1 ? needStr(in, args.get(1), "encoding") : "utf-8";
        String err = kwargs.containsKey("errors") ? needStr(in, kwargs.get("errors"), "errors")
                : args.size() > 2 ? needStr(in, args.get(2), "errors") : "strict";
        if (o instanceof PyInt i) {
            if (i.value.signum() < 0) throw in.valueError("negative count");
            if (i.value.compareTo(java.math.BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
                ScriptResourceManager.preAllocate(Long.MAX_VALUE);
                throw in.throwError("MemoryError", "bytes allocation too large");
            }
            int n = i.value.intValue();
            ScriptResourceManager.preAllocate(n);
            return new PyBytes(new byte[n]);
        }
        if (o instanceof PyBool b) return new PyBytes(new byte[b.value ? 1 : 0]);
        if (o instanceof PyBytes b) return new PyBytes(b.value.clone());
        if (o instanceof PyStr s) {
            ScriptResourceManager.preAllocate((long) s.value.length() * 2L);
            return new PyBytes(encodeString(in, s.value, enc, err));
        }
        List<PyObj> items = in.toList(o);
        ScriptResourceManager.preAllocate(items.size());
        byte[] out = new byte[items.size()];
        for (int k = 0; k < out.length; k++) {
            int v = PyRuntime.toBigInt(items.get(k), in).intValue();
            if (v < 0 || v > 255) throw in.valueError("bytes must be in range(0, 256)");
            out[k] = (byte) v;
        }
        return new PyBytes(out);
    }

    static String decodeBytes(PyInterpreter in, byte[] data, String enc, String err) {
        String lower = enc.toLowerCase(Locale.ROOT).replace("_", "-");
        if (lower.equals("ascii")) {
            StringBuilder sb = new StringBuilder();
            for (byte b : data) {
                int v = b & 0xFF;
                if (v >= 128) {
                    if (err.equals("ignore")) continue;
                    if (err.equals("replace")) { sb.append('\uFFFD'); continue; }
                    throw in.throwError("UnicodeDecodeError", "'ascii' codec can't decode byte 0x" + Integer.toHexString(v) + " in position");
                }
                sb.append((char) v);
            }
            return sb.toString();
        }
        if (lower.equals("latin-1") || lower.equals("latin1") || lower.equals("iso-8859-1")) {
            return new String(data, StandardCharsets.ISO_8859_1);
        }
        if (lower.equals("utf-16") || lower.equals("utf-16-le") || lower.equals("utf-16-be")) {
            return new String(data, StandardCharsets.UTF_16);
        }
        if (lower.equals("utf-8") || lower.equals("utf8") || lower.equals("cp1251") || lower.equals("utf-8-sig")) {
            try {
                Charset cs = Charset.forName(lower.equals("cp1251") ? "windows-1251" : "UTF-8");
                return new String(data, cs);
            } catch (Exception e) {
                throw in.throwError("LookupError", "unknown encoding: " + enc);
            }
        }
        try {
            return new String(data, Charset.forName(enc));
        } catch (Exception e) {
            throw in.throwError("LookupError", "unknown encoding: " + enc);
        }
    }

    static byte[] encodeString(PyInterpreter in, String s, String enc, String err) {
        String lower = enc.toLowerCase(Locale.ROOT).replace("_", "-");
        if (lower.equals("ascii")) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= 128) {
                    if (err.equals("ignore")) continue;
                    if (err.equals("replace")) { sb.append('?'); continue; }
                    throw in.throwError("UnicodeEncodeError", "'ascii' codec can't encode character U+" + String.format("%04x", (int) c));
                }
                sb.append(c);
            }
            return sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        }
        if (lower.equals("latin-1") || lower.equals("latin1")) {
            byte[] out = new byte[s.length()];
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= 256) {
                    if (err.equals("ignore")) { }
                    else if (err.equals("replace")) out[i] = '?';
                    else throw in.throwError("UnicodeEncodeError", "'latin-1' codec can't encode character");
                } else out[i] = (byte) c;
            }
            return out;
        }
        try {
            Charset cs = lower.equals("cp1251") ? Charset.forName("windows-1251") : Charset.forName(enc);
            return s.getBytes(cs);
        } catch (Exception e) {
            throw in.throwError("LookupError", "unknown encoding: " + enc);
        }
    }

    private static BigInteger[] rangeArgs(PyInterpreter in, List<PyObj> args) {
        if (args.isEmpty() || args.size() > 3) throw in.typeError("range expected 1 to 3 arguments");
        BigInteger start, stop, step = BigInteger.ONE;
        if (args.size() == 1) {
            start = BigInteger.ZERO;
            stop = PyRuntime.toBigInt(args.get(0), in);
        } else {
            start = PyRuntime.toBigInt(args.get(0), in);
            stop = PyRuntime.toBigInt(args.get(1), in);
            if (args.size() > 2) step = PyRuntime.toBigInt(args.get(2), in);
        }
        if (step.signum() == 0) throw in.valueError("range() arg 3 must not be zero");
        return new BigInteger[]{start, stop, step};
    }

    private static PyObj builtinProperty(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj fget = arg(args, 0);
        PyObj fset = arg(args, 1);
        PyObj fdel = arg(args, 2);
        PyObj doc = null;
        return new PyProperty(fget == null ? PyNone.INSTANCE : fget, fset == null ? PyNone.INSTANCE : fset,
                fdel == null ? PyNone.INSTANCE : fdel);
    }

    private static PyObj builtinSuper(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) {
            if (in.selfStack.isEmpty() || in.classStack.isEmpty()) {
                throw in.runtimeError("super(): no arguments");
            }
            return new PySuper(in.selfStack.peek(), in.classStack.peek());
        }
        if (args.size() >= 1) {
            if (!(args.get(0) instanceof PyTypeObj cls)) throw in.typeError("super() argument 1 must be type");
            PyObj self = args.size() > 1 ? args.get(1) : PyNone.INSTANCE;
            return new PySuper(self, cls);
        }
        return new PySuper(PyNone.INSTANCE, in.types.get("object"));
    }

    private static PyObj builtinPrint(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        String sep = " ";
        if (kwargs.containsKey("sep") && !(kwargs.get("sep") instanceof PyNone)) sep = needStr(in, kwargs.get("sep"), "sep");
        String end = "\n";
        if (kwargs.containsKey("end") && !(kwargs.get("end") instanceof PyNone)) end = needStr(in, kwargs.get("end"), "end");
        PyObj file = kwargs.get("file");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(in.str(args.get(i)));
        }
        sb.append(end);
        String text = sb.toString();
        if (file != null && !(file instanceof PyNone)) {
            PyObj write = in.getAttr(file, "write", line);
            in.call(write, List.of(new PyStr(text)), new LinkedHashMap<>(), line);
        } else {
            in.writeOut(text);
        }
        return PyNone.INSTANCE;
    }

    private static PyObj builtinAbs(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj o = reqArg(in, args, 0, "abs");
        if (o instanceof PyInt i) return new PyInt(i.value.abs());
        if (o instanceof PyBool b) return new PyInt(b.value ? 1 : 0);
        if (o instanceof PyFloat f) return new PyFloat(Math.abs(f.value));
        if (o instanceof PyComplex c) return new PyFloat(Math.hypot(c.real, c.imag));
        PyObj r = in.tryDunder(o, "__abs__", new ArrayList<>(), line);
        if (r != null) return r;
        throw in.typeError("bad operand type for abs(): '" + o.typeName() + "'");
    }

    private static PyObj builtinMinMax(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line, boolean max) {
        if (args.isEmpty()) throw in.typeError((max ? "max" : "min") + " expected at least 1 argument");
        List<PyObj> items;
        if (args.size() == 1) items = in.toList(args.get(0));
        else items = args;
        if (items.isEmpty()) {
            if (kwargs.containsKey("default")) return kwargs.get("default");
            throw in.valueError((max ? "max" : "min") + "() iterable argument is empty");
        }
        PyObj keyFn = kwargs.get("key");
        PyObj best = items.get(0);
        PyObj bestKey = keyFn == null || keyFn instanceof PyNone ? best : in.call(keyFn, List.of(best), new LinkedHashMap<>(), line);
        for (int i = 1; i < items.size(); i++) {
            PyObj item = items.get(i);
            PyObj k = keyFn == null || keyFn instanceof PyNone ? item : in.call(keyFn, List.of(item), new LinkedHashMap<>(), line);
            boolean better = in.compareOp(max ? ">" : "<", k, bestKey, line);
            if (better) {
                best = item;
                bestKey = k;
            }
        }
        return best;
    }

    private static PyObj builtinSum(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj total = args.size() > 1 ? args.get(1) : new PyInt(0);
        PyObj iterable = reqArg(in, args, 0, "sum");
        for (PyObj item : in.toList(iterable)) {
            total = in.binaryOp(total, "+", item, line);
        }
        return total;
    }

    private static PyObj builtinSorted(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        List<PyObj> items = new ArrayList<>(in.toList(reqArg(in, args, 0, "sorted")));
        PyObj keyFn = kwargs.get("key");
        boolean reverse = kwargs.containsKey("reverse") && in.truthy(kwargs.get("reverse"));
        List<PyObj> keys = new ArrayList<>();
        for (PyObj o : items) keys.add(keyFn == null || keyFn instanceof PyNone ? o : in.call(keyFn, List.of(o), new LinkedHashMap<>(), line));
        Integer[] order = new Integer[items.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> {
            int c = in.compareOp("<", keys.get(a), keys.get(b), line) ? -1
                    : in.compareOp("<", keys.get(b), keys.get(a), line) ? 1 : 0;
            return reverse ? -c : c;
        });
        List<PyObj> out = new ArrayList<>();
        for (Integer idx : order) out.add(items.get(idx));
        return new PyList(out);
    }

    private static PyObj builtinReversed(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        List<PyObj> items = in.toList(reqArg(in, args, 0, "reversed"));
        final int[] i = {items.size() - 1};
        return new PyIterObject("reversed", it -> {
            if (i[0] < 0) throw it.stopIteration();
            return items.get(i[0]--);
        });
    }

    private static PyObj builtinEnumerate(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyIterator inner = in.iterator(reqArg(in, args, 0, "enumerate"), line);
        BigInteger counter = args.size() > 1 ? PyRuntime.toBigInt(args.get(1), in) : BigInteger.ZERO;
        final BigInteger[] idx = {counter};
        return new PyIterObject("enumerate", it -> {
            PyObj v = inner.next(it);
            PyObj pair = new PyTuple(List.of(new PyInt(idx[0]), v));
            idx[0] = idx[0].add(BigInteger.ONE);
            return pair;
        });
    }

    private static PyObj builtinZip(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) return new PyIterObject("zip", it -> {
            throw it.stopIteration();
        });
        List<PyIterator> its = new ArrayList<>();
        for (PyObj o : args) its.add(in.iterator(o, line));
        boolean strict = kwargs.containsKey("strict") && in.truthy(kwargs.get("strict"));
        return new PyIterObject("zip", it -> {
            List<PyObj> row = new ArrayList<>();
            for (int k = 0; k < its.size(); k++) {
                try {
                    row.add(its.get(k).next(it));
                } catch (PyRaise e) {
                    if (it.isStopIteration(e.value)) {
                        if (k == 0) throw it.stopIteration();
                        if (strict) throw it.valueError("zip() argument " + (k + 1) + " is shorter than argument 1");
                        throw it.stopIteration();
                    }
                    throw e;
                }
            }
            return new PyTuple(row);
        });
    }

    private static PyObj builtinMap(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("map() must have at least two arguments");
        PyObj fn = args.get(0);
        List<PyIterator> its = new ArrayList<>();
        for (int k = 1; k < args.size(); k++) its.add(in.iterator(args.get(k), line));
        return new PyIterObject("map", it -> {
            List<PyObj> row = new ArrayList<>();
            for (PyIterator pi : its) {
                try {
                    row.add(pi.next(it));
                } catch (PyRaise e) {
                    if (it.isStopIteration(e.value)) throw it.stopIteration();
                    throw e;
                }
            }
            return it.call(fn, row, new LinkedHashMap<>(), line);
        });
    }

    private static PyObj builtinFilter(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("filter expected 2 arguments");
        PyObj fn = args.get(0);
        PyIterator inner = in.iterator(args.get(1), line);
        return new PyIterObject("filter", it -> {
            while (true) {
                PyObj v = inner.next(it);
                boolean keep = (fn instanceof PyNone) ? it.truthy(v) : it.truthy(it.call(fn, List.of(v), new LinkedHashMap<>(), line));
                if (keep) return v;
            }
        });
    }

    private static PyObj builtinAny(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        for (PyObj o : in.toList(reqArg(in, args, 0, "any"))) if (in.truthy(o)) return PyBool.TRUE;
        return PyBool.FALSE;
    }

    private static PyObj builtinAll(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        for (PyObj o : in.toList(reqArg(in, args, 0, "all"))) if (!in.truthy(o)) return PyBool.FALSE;
        return PyBool.TRUE;
    }

    private static PyObj builtinRound(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj o = reqArg(in, args, 0, "round");
        if (args.size() < 2 || args.get(1) instanceof PyNone) {
            if (o instanceof PyInt) return o;
            if (o instanceof PyBool b) return new PyInt(b.value ? 1 : 0);
            if (o instanceof PyFloat f) {
                if (Double.isNaN(f.value) || Double.isInfinite(f.value)) throw in.throwError("OverflowError", "cannot convert float to integer");
                return new PyInt(BigDecimal.valueOf(f.value).setScale(0, RoundingMode.HALF_EVEN).toBigInteger());
            }
            PyObj r = in.tryDunder(o, "__round__", new ArrayList<>(), line);
            if (r != null) return r;
            throw in.typeError("type " + o.typeName() + " doesn't define __round__ method");
        }
        int nd = PyRuntime.toBigInt(args.get(1), in).intValue();
        if (o instanceof PyInt i) return i;
        if (o instanceof PyBool b) return new PyInt(b.value ? 1 : 0);
        if (o instanceof PyFloat f) {
            if (Double.isNaN(f.value) || Double.isInfinite(f.value)) return f;
            return new PyFloat(BigDecimal.valueOf(f.value).setScale(nd, RoundingMode.HALF_EVEN).doubleValue());
        }
        throw in.typeError("type " + o.typeName() + " doesn't define __round__ method");
    }

    private static PyObj builtinPow(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("pow expected at least 2 arguments");
        if (args.size() >= 3 && !(args.get(2) instanceof PyNone)) {
            BigInteger base = PyRuntime.toBigInt(args.get(0), in);
            BigInteger exp = PyRuntime.toBigInt(args.get(1), in);
            BigInteger mod = PyRuntime.toBigInt(args.get(2), in);
            if (mod.signum() == 0) throw in.valueError("pow() 3rd argument cannot be 0");
            if (exp.signum() < 0) throw in.valueError("pow() 2nd argument cannot be negative when 3rd argument specified");
            return new PyInt(base.modPow(exp, mod));
        }
        return in.binaryOp(args.get(0), "**", args.get(1), line);
    }

    private static PyObj builtinDivmod(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("divmod expected 2 arguments");
        PyObj q = in.binaryOp(args.get(0), "//", args.get(1), line);
        PyObj r = in.binaryOp(args.get(0), "%", args.get(1), line);
        return new PyTuple(List.of(q, r));
    }

    private static PyObj builtinChr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        int cp = PyRuntime.toBigInt(reqArg(in, args, 0, "chr"), in).intValue();
        if (cp < 0 || cp > 0x10FFFF) throw in.valueError("chr() arg not in range(0x110000)");
        return new PyStr(new String(Character.toChars(cp)));
    }

    private static PyObj builtinOrd(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj o = reqArg(in, args, 0, "ord");
        if (o instanceof PyStr s) {
            if (s.value.length() != 1) throw in.typeError("ord() expected a character, but string of length " + s.value.length() + " found");
            return new PyInt(s.value.charAt(0));
        }
        if (o instanceof PyBytes b) {
            if (b.value.length != 1) throw in.typeError("ord() expected a character, but bytes of length " + b.value.length + " found");
            return new PyInt(b.value[0] & 0xFF);
        }
        throw in.typeError("ord() expected string of length 1, but " + o.typeName() + " found");
    }

    private static PyObj builtinGetattr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj obj = reqArg(in, args, 0, "getattr");
        String name = needStr(in, reqArg(in, args, 1, "getattr"), "attribute name");
        try {
            return in.getAttr(obj, name, line);
        } catch (PyRaise e) {
            if (args.size() > 2 && in.isInstance(e.value, in.types.get("AttributeError"))) return args.get(2);
            throw e;
        }
    }

    private static PyObj builtinSetattr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 3) throw in.typeError("setattr expected 3 arguments");
        in.setAttr(args.get(0), needStr(in, args.get(1), "attribute name"), args.get(2), line);
        return PyNone.INSTANCE;
    }

    private static PyObj builtinHasattr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("hasattr expected 2 arguments");
        try {
            in.getAttr(args.get(0), needStr(in, args.get(1), "attribute name"), line);
            return PyBool.TRUE;
        } catch (PyRaise e) {
            if (in.isInstance(e.value, in.types.get("AttributeError"))) return PyBool.FALSE;
            throw e;
        }
    }

    private static PyObj builtinDelattr(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.size() < 2) throw in.typeError("delattr expected 2 arguments");
        in.delAttr(args.get(0), needStr(in, args.get(1), "attribute name"), line);
        return PyNone.INSTANCE;
    }

    private static PyObj builtinDir(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        java.util.TreeSet<String> names = new java.util.TreeSet<>();
        if (!args.isEmpty()) {
            PyObj o = args.get(0);
            if (o instanceof PyInstance inst) {
                names.addAll(inst.fields.keySet());
                collectClassNames(inst.cls, names);
            } else if (o instanceof PyTypeObj t) {
                collectClassNames(t, names);
            } else if (o instanceof PyModule m) {
                names.addAll(m.attrs.keySet());
            } else {
                PyObj d = PyBuiltins.getAttr(in, o, "__dict__", line);
                if (d instanceof PyDict dd) for (PyObj k : dd.map.keySet()) names.add(in.str(k));
            }
        } else {
            Map<String, PyObj> map = in.currentScope == null ? in.mainScope.globals : in.currentScope.vars;
            names.addAll(map.keySet());
        }
        List<PyObj> out = new ArrayList<>();
        for (String n : names) out.add(new PyStr(n));
        return new PyList(out);
    }

    private static void collectClassNames(PyTypeObj t, java.util.Set<String> out) {
        out.addAll(t.dict.keySet());
        for (PyObj b : t.bases) if (b instanceof PyTypeObj bt) collectClassNames(bt, out);
    }

    private static PyObj builtinVars(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (args.isEmpty()) {
            Map<String, PyObj> map = in.currentScope == null ? in.mainScope.globals : in.currentScope.vars;
            return dictFromMap(map);
        }
        PyObj o = args.get(0);
        if (o instanceof PyInstance inst) return dictFromMap(inst.fields);
        if (o instanceof PyTypeObj t) return dictFromMap(t.dict);
        if (o instanceof PyModule m) return dictFromMap(m.attrs);
        throw in.typeError("vars() argument must have __dict__ attribute");
    }

    private static PyObj builtinEval(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        String src = needStr(in, reqArg(in, args, 0, "eval"), "eval() arg 1");
        PyScope scope = evalScope(in, args);
        PyAst.Expr expr;
        try {
            expr = PyParser.parseExpression(src);
        } catch (PyLexer.PySyntaxError e) {
            PyInstance se = in.makeException("SyntaxError", e.getMessage());
            throw in.newRaise(se);
        }
        int savedDepth = in.depth;
        in.frames().addLast(new PyInterpreter.Frame("<string>", "<eval>", 1));
        in.depth++;
        try {
            return in.evalExpr(expr, scope);
        } finally {
            in.depth--;
            in.frames().pollLast();
        }
    }

    private static PyScope evalScope(PyInterpreter in, List<PyObj> args) {
        if (args.size() < 2 || args.get(1) instanceof PyNone) return in.mainScope;
        if (!(args.get(1) instanceof PyDict gd)) throw in.typeError("eval() globals must be a dict");
        Map<String, PyObj> globalsMap = new LinkedHashMap<>();
        for (Map.Entry<PyObj, PyObj> e : gd.map.entrySet()) {
            if (e.getKey() instanceof PyStr ks) globalsMap.put(ks.value, e.getValue());
        }
        if (args.size() >= 3 && args.get(2) instanceof PyDict ld && ld != gd) {
            Map<String, PyObj> localsMap = new LinkedHashMap<>();
            for (Map.Entry<PyObj, PyObj> e : ld.map.entrySet()) {
                if (e.getKey() instanceof PyStr ks) localsMap.put(ks.value, e.getValue());
            }
            PyScope mod = PyScope.module(globalsMap);
            return new PyScope(mod, localsMap, globalsMap, true, false, false);
        }
        return PyScope.module(globalsMap);
    }

    private static PyObj builtinExec(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj first = reqArg(in, args, 0, "exec");
        String src = first instanceof PyStr s ? s.value : in.str(first);
        PyScope scope = evalScope(in, args);
        List<PyAst.Stmt> stmts;
        try {
            stmts = PyParser.parseModule(src);
        } catch (PyLexer.PySyntaxError e) {
            throw in.newRaise(in.makeException("SyntaxError", e.getMessage()));
        }
        in.frames().addLast(new PyInterpreter.Frame("<string>", "<exec>", 1));
        in.depth++;
        try {
            in.execBlock(stmts, scope);
        } finally {
            in.depth--;
            in.frames().pollLast();
        }
        return PyNone.INSTANCE;
    }

    private static PyObj builtinInput(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        String prompt = args.isEmpty() ? "" : in.str(args.get(0));
        if (!prompt.isEmpty()) in.writeOut(prompt);
        String text = in.env.readLine(prompt);
        if (text == null) {
            if (Thread.currentThread().isInterrupted()) {
                Thread.interrupted();
                throw in.throwError("KeyboardInterrupt", "");
            }
            throw in.throwError("EOFError", "EOF when reading a line");
        }
        return new PyStr(text);
    }

    private static PyObj builtinOpen(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        String raw = needStr(in, reqArg(in, args, 0, "open"), "open() path");
        String mode = args.size() > 1 ? needStr(in, args.get(1), "mode") : "r";
        if (kwargs.containsKey("mode")) mode = needStr(in, kwargs.get("mode"), "mode");
        for (char c : mode.toCharArray()) {
            if ("rwxabt+".indexOf(c) < 0) throw in.valueError("invalid mode: '" + mode + "'");
        }
        if (mode.isEmpty()) mode = "r";
        if (mode.indexOf('b') < 0 && mode.indexOf('t') < 0) mode = mode; // text is default
        String path = in.env.normalize(raw);
        if (in.env.isDir(path)) throw in.throwError("IsADirectoryError", "'" + raw + "'");
        String content;
        if (mode.contains("r")) {
            content = in.env.readFile(path);
            if (content == null) throw in.fileNotFound(raw);
        } else if (mode.contains("x")) {
            if (in.env.exists(path)) throw in.throwError("FileExistsError", "File exists: '" + raw + "'");
            content = "";
        } else if (mode.contains("w")) {
            content = "";
        } else if (mode.contains("a")) {
            content = in.env.readFile(path);
            if (content == null) content = "";
        } else {
            throw in.valueError("invalid mode: '" + mode + "'");
        }
        return new PyFile(path, mode, content);
    }

    private static PyObj builtinIter(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj o = reqArg(in, args, 0, "iter");
        if (o instanceof PyGenerator || o instanceof PyIterObject) return o;
        if (args.size() > 1) {
            PyObj sentinel = args.get(1);
            return new PyIterObject("callable_iterator", it -> {
                PyObj v = it.call(o, new ArrayList<>(), new LinkedHashMap<>(), line);
                if (it.equal(v, sentinel)) throw it.stopIteration();
                return v;
            });
        }
        return new PyIterObject("iterator", in.iterator(o, line));
    }

    private static PyObj builtinNext(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj it = reqArg(in, args, 0, "next");
        try {
            PyObj next = in.getAttr(it, "__next__", line);
            return in.call(next, new ArrayList<>(), new LinkedHashMap<>(), line);
        } catch (PyRaise e) {
            if (in.isStopIteration(e.value) && args.size() > 1) return args.get(1);
            if (in.isInstance(e.value, in.types.get("AttributeError"))) {
                throw in.typeError("'" + it.typeName() + "' object is not an iterator");
            }
            throw e;
        }
    }

    private static PyObj builtinImport(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        String name = needStr(in, reqArg(in, args, 0, "__import__"), "module name");
        PyObj mod = in.importModule(name, line);
        if (args.size() >= 4 && in.truthy(args.get(3))) {
            String first = name.contains(".") ? name.substring(0, name.indexOf('.')) : name;
            if (!name.contains(".")) return mod;
            return in.modules.getOrDefault(first, mod);
        }
        return mod;
    }

    private static boolean isCallable(PyObj o, PyInterpreter in) {
        if (o instanceof PyFunction || o instanceof PyNativeFunction || o instanceof PyBoundMethod
                || o instanceof PyClass || o instanceof PyBuiltinType || o instanceof PyTypeObj) return true;
        if (o instanceof PyInstance inst) return in.findClassAttr(inst.cls, "__call__") != null;
        return false;
    }

    private static void dictUpdate(PyInterpreter in, PyDict d, PyObj src, int line) {
        if (src instanceof PyDict other) {
            d.map.putAll(other.map);
            return;
        }
        if (src instanceof PyInstance inst && in.findClassAttr(inst.cls, "keys") != null) {
            PyObj keysObj = in.callMethod(inst, "keys", new ArrayList<>(), null, line);
            for (PyObj k : in.toList(keysObj)) {
                d.pySetItem(k, in.getItem(src, k, line), in);
            }
            return;
        }
        if (src instanceof PyModule) {
            throw in.typeError("cannot convert dictionary update sequence element");
        }
        for (PyObj item : in.toList(src)) {
            List<PyObj> pair = in.toList(item);
            if (pair.size() != 2) {
                throw in.valueError("dictionary update sequence element has length " + pair.size() + "; 2 is required");
            }
            d.pySetItem(pair.get(0), pair.get(1), in);
        }
    }

    // --- builtin type static attributes ------------------------------------------------------

    static PyObj builtinTypeAttr(PyInterpreter in, PyBuiltinType bt, String name) {
        if (bt.name.equals("dict") && name.equals("fromkeys")) {
            return fn("fromkeys", (i, a, k, l) -> {
                PyDict d = new PyDict();
                PyObj value = a.size() > 1 ? a.get(1) : PyNone.INSTANCE;
                for (PyObj key : i.toList(reqArg(i, a, 0, "fromkeys"))) d.pySetItem(key, value, i);
                return d;
            });
        }
        if (bt.name.equals("bytes") && name.equals("fromhex")) {
            return fn("fromhex", (i, a, k, l) -> {
                String s = needStr(i, reqArg(i, a, 0, "fromhex"), "fromhex").replace(" ", "");
                if (s.length() % 2 != 0) throw i.valueError("non-hexadecimal number found in fromhex() arg");
                byte[] out = new byte[s.length() / 2];
                for (int n = 0; n < out.length; n++) out[n] = (byte) Integer.parseInt(s.substring(n * 2, n * 2 + 2), 16);
                return new PyBytes(out);
            });
        }
        if (bt.name.equals("int") && name.equals("from_bytes")) {
            return fn("from_bytes", (i, a, k, l) -> {
                byte[] data = PyRuntime.toBytes(reqArg(i, a, 0, "from_bytes"), i).value;
                String order = (k.containsKey("byteorder") ? needStr(i, k.get("byteorder"), "byteorder")
                        : a.size() > 1 ? needStr(i, a.get(1), "byteorder") : "big");
                boolean signed = k.containsKey("signed") ? i.truthy(k.get("signed")) : a.size() > 2 && i.truthy(a.get(2));
                if (order.equals("little")) {
                    byte[] rev = new byte[data.length];
                    for (int n = 0; n < data.length; n++) rev[n] = data[data.length - 1 - n];
                    data = rev;
                }
                BigInteger v = new BigInteger(signed ? 1 : 0, data);
                return new PyInt(v);
            });
        }
        if (bt.name.equals("str") && name.equals("maketrans")) {
            return fn("maketrans", (i, a, k, l) -> {
                PyDict d = new PyDict();
                if (a.size() == 1 && a.get(0) instanceof PyDict src) {
                    d.map.putAll(src.map);
                } else if (a.size() >= 2) {
                    String x = needStr(i, a.get(0), "maketrans");
                    String y = needStr(i, a.get(1), "maketrans");
                    for (int n = 0; n < Math.min(x.length(), y.length()); n++) {
                        d.pySetItem(new PyInt(x.charAt(n)), new PyInt(y.charAt(n)), i);
                    }
                }
                return d;
            });
        }
        if (bt.name.equals("object") && name.equals("__init__")) {
            return fn("__init__", (i, a, k, l) -> PyNone.INSTANCE);
        }
        return null;
    }

    // --- instance method dispatch ------------------------------------------------------------

    static PyObj getAttr(PyInterpreter in, PyObj obj, String name, int line) {
        if (obj instanceof PyStr s) return strMethod(in, s, name);
        if (obj instanceof PyBytes b) return bytesMethod(in, b, name);
        if (obj instanceof PyList l) return listMethod(in, l, name);
        if (obj instanceof PyTuple t) return tupleMethod(in, t, name);
        if (obj instanceof PyCounter c) {
            PyObj cm = counterMethod(in, c, name);
            if (cm != null) return cm;
        }
        if (obj instanceof PyDefaultDict dd) {
            PyObj dm = defaultDictAttr(in, dd, name);
            if (dm != null) return dm;
        }
        if (obj instanceof PyDict d) return dictMethod(in, d, name);
        if (obj instanceof PySet s) return setMethod(in, s, name, false);
        if (obj instanceof PyFrozenSet s) return setMethod(in, s, name, true);
        if (obj instanceof PyInt i) return intMethod(in, new PyInt(i.value), name);
        if (obj instanceof PyBool b) return intMethod(in, new PyInt(b.value ? 1 : 0), name);
        if (obj instanceof PyFloat f) return floatMethod(in, f, name);
        if (obj instanceof PyComplex c) return complexMethod(in, c, name);
        if (obj instanceof PyRange r) return rangeMethod(in, r, name);
        if (obj instanceof PyFile f) return fileMethod(in, f, name, line);
        if (obj instanceof PyGenerator g) return generatorMethod(in, g, name, line);
        if (obj instanceof PyIterObject io) return iterObjectMethod(in, io, name);
        if (obj instanceof PyDeque dq) return dequeMethod(in, dq, name);
        if (obj instanceof PyView v) return viewMethod(in, v, name);
        return null;
    }

    private static PyObj m(String name, PyNative fn) {
        return new PyNativeFunction(name, fn);
    }

    // --- str methods -------------------------------------------------------------------------

    private static PyObj strMethod(PyInterpreter in, PyStr self, String name) {
        final String v = self.value;
        switch (name) {
            case "upper": return m(name, (i, a, k, l) -> new PyStr(v.toUpperCase(Locale.ROOT)));
            case "lower": case "casefold": return m(name, (i, a, k, l) -> new PyStr(v.toLowerCase(Locale.ROOT)));
            case "swapcase": return m(name, (i, a, k, l) -> {
                StringBuilder sb = new StringBuilder();
                for (char c : v.toCharArray()) sb.append(Character.isUpperCase(c) ? Character.toLowerCase(c) : Character.toUpperCase(c));
                return new PyStr(sb.toString());
            });
            case "capitalize": return m(name, (i, a, k, l) -> {
                if (v.isEmpty()) return new PyStr("");
                return new PyStr(Character.toUpperCase(v.charAt(0)) + v.substring(1).toLowerCase(Locale.ROOT));
            });
            case "title": return m(name, (i, a, k, l) -> {
                StringBuilder sb = new StringBuilder();
                boolean start = true;
                for (char c : v.toCharArray()) {
                    if (Character.isLetter(c)) {
                        sb.append(start ? Character.toUpperCase(c) : Character.toLowerCase(c));
                        start = false;
                    } else {
                        sb.append(c);
                        start = true;
                    }
                }
                return new PyStr(sb.toString());
            });
            case "strip": case "lstrip": case "rstrip": return m(name, (i, a, k, l) -> {
                String chars = a.isEmpty() || a.get(0) instanceof PyNone ? null : needStr(i, a.get(0), "strip() arg");
                int s = 0, e = v.length();
                if (!name.equals("rstrip")) {
                    while (s < e && stripChar(v.charAt(s), chars)) s++;
                }
                if (!name.equals("lstrip")) {
                    while (e > s && stripChar(v.charAt(e - 1), chars)) e--;
                }
                return new PyStr(v.substring(s, e));
            });
            case "split": case "rsplit": return m(name, (i, a, k, l) -> {
                String sep = a.isEmpty() || a.get(0) instanceof PyNone ? null : needStr(i, a.get(0), "sep");
                int maxsplit = a.size() > 1 ? needInt(i, a.get(1)) : -1;
                if (sep != null && sep.isEmpty()) throw i.valueError("empty separator");
                List<PyObj> out = new ArrayList<>();
                if (sep == null) {
                    if (maxsplit < 0 || name.equals("split")) {
                        int idx = 0;
                        int splits = 0;
                        while (idx < v.length()) {
                            while (idx < v.length() && Character.isWhitespace(v.charAt(idx))) idx++;
                            if (idx >= v.length()) break;
                            if (maxsplit >= 0 && splits >= maxsplit) {
                                out.add(new PyStr(v.substring(idx).stripTrailing()));
                                break;
                            }
                            int start = idx;
                            while (idx < v.length() && !Character.isWhitespace(v.charAt(idx))) idx++;
                            out.add(new PyStr(v.substring(start, idx)));
                            splits++;
                        }
                    } else {
                        int idx = v.length();
                        int splits = 0;
                        while (idx > 0) {
                            while (idx > 0 && Character.isWhitespace(v.charAt(idx - 1))) idx--;
                            if (idx <= 0) break;
                            if (maxsplit >= 0 && splits >= maxsplit) {
                                out.add(0, new PyStr(v.substring(0, idx).stripLeading()));
                                break;
                            }
                            int end = idx;
                            while (idx > 0 && !Character.isWhitespace(v.charAt(idx - 1))) idx--;
                            out.add(0, new PyStr(v.substring(idx, end)));
                            splits++;
                        }
                    }
                    return new PyList(out);
                }
                if (maxsplit == 0) {
                    out.add(new PyStr(v));
                    return new PyList(out);
                }
                if (name.equals("split")) {
                    int start = 0;
                    int count = 0;
                    while (true) {
                        int idx = v.indexOf(sep, start);
                        if (idx < 0 || (maxsplit >= 0 && count >= maxsplit)) {
                            out.add(new PyStr(v.substring(start)));
                            break;
                        }
                        out.add(new PyStr(v.substring(start, idx)));
                        start = idx + sep.length();
                        count++;
                    }
                } else {
                    int end = v.length();
                    int count = 0;
                    while (true) {
                        int idx = v.lastIndexOf(sep, end - sep.length());
                        if (idx < 0 || (maxsplit >= 0 && count >= maxsplit)) {
                            out.add(0, new PyStr(v.substring(0, end)));
                            break;
                        }
                        out.add(0, new PyStr(v.substring(idx + sep.length(), end)));
                        end = idx;
                        count++;
                    }
                }
                return new PyList(out);
            });
            case "splitlines": return m(name, (i, a, k, l) -> {
                boolean keep = !a.isEmpty() && i.truthy(a.get(0));
                List<PyObj> out = new ArrayList<>();
                int start = 0;
                for (int pos = 0; pos < v.length(); pos++) {
                    char c = v.charAt(pos);
                    if (c == '\n' || c == '\r') {
                        int end = pos;
                        if (c == '\r' && pos + 1 < v.length() && v.charAt(pos + 1) == '\n') pos++;
                        String item = v.substring(start, keep ? pos + 1 : end);
                        out.add(new PyStr(item));
                        start = pos + 1;
                    }
                }
                if (start < v.length()) out.add(new PyStr(v.substring(start)));
                return new PyList(out);
            });
            case "join": return m(name, (i, a, k, l) -> {
                PyObj iterable = reqArg(i, a, 0, "join");
                List<PyObj> parts = i.toList(iterable);
                long total = 0;
                for (int n = 0; n < parts.size(); n++) {
                    if (!(parts.get(n) instanceof PyStr ps)) {
                        throw i.typeError("sequence item " + n + ": expected str instance, " + parts.get(n).typeName() + " found");
                    }
                    total += ps.value.length();
                    if (n > 0) total += v.length();
                    if (total > Integer.MAX_VALUE) {
                        ScriptResourceManager.preAllocate(Long.MAX_VALUE);
                        throw i.throwError("MemoryError", "joined string too large");
                    }
                }
                ScriptResourceManager.preAllocate(total * 2L);
                StringBuilder sb = new StringBuilder();
                for (int n = 0; n < parts.size(); n++) {
                    if (n > 0) sb.append(v);
                    sb.append(((PyStr) parts.get(n)).value);
                }
                return new PyStr(sb.toString());
            });
            case "replace": return m(name, (i, a, k, l) -> {
                String old = needStr(i, reqArg(i, a, 0, "replace"), "replace() arg 1");
                String nw = needStr(i, reqArg(i, a, 1, "replace"), "replace() arg 2");
                int count = a.size() > 2 ? needInt(i, a.get(2)) : -1;
                if (old.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    int done = 0;
                    for (int pos = 0; pos <= v.length(); pos++) {
                        if (count < 0 || done < count) {
                            sb.append(nw);
                            done++;
                        }
                        if (pos < v.length()) sb.append(v.charAt(pos));
                    }
                    return new PyStr(sb.toString());
                }
                if (count < 0) return new PyStr(v.replace(old, nw));
                StringBuilder sb = new StringBuilder();
                int start = 0, done = 0;
                while (true) {
                    int idx = v.indexOf(old, start);
                    if (idx < 0 || done >= count) {
                        sb.append(v.substring(start));
                        break;
                    }
                    sb.append(v, start, idx).append(nw);
                    start = idx + old.length();
                    done++;
                }
                return new PyStr(sb.toString());
            });
            case "find": case "rfind": case "index": case "rindex": return m(name, (i, a, k, l) -> {
                String sub = needStr(i, reqArg(i, a, 0, name), name + "() arg");
                int[] bounds = startEnd(in, v.length(), a, 1);
                int idx;
                if (name.startsWith("r")) {
                    idx = -1;
                    int from = Math.min(v.length(), bounds[1]) - sub.length();
                    if (from >= bounds[0]) {
                        int pos = v.lastIndexOf(sub, from);
                        if (pos >= bounds[0] && pos + sub.length() <= bounds[1]) idx = pos;
                    }
                } else {
                    int pos = v.indexOf(sub, Math.max(0, bounds[0]));
                    if (pos >= 0 && pos + sub.length() <= bounds[1]) idx = pos;
                    else idx = -1;
                }
                if (idx < 0 && name.contains("index")) throw i.valueError("substring not found");
                return new PyInt(idx);
            });
            case "count": return m(name, (i, a, k, l) -> {
                String sub = needStr(i, reqArg(i, a, 0, "count"), "count() arg");
                int[] bounds = startEnd(in, v.length(), a, 1);
                String slice = v.substring(Math.max(0, bounds[0]), Math.max(0, Math.max(bounds[0], bounds[1])));
                if (sub.isEmpty()) return new PyInt(slice.length() + 1);
                int count = 0, from = 0;
                while (true) {
                    int idx = slice.indexOf(sub, from);
                    if (idx < 0) break;
                    count++;
                    from = idx + sub.length();
                }
                return new PyInt(count);
            });
            case "startswith": case "endswith": return m(name, (i, a, k, l) -> {
                PyObj pref = reqArg(i, a, 0, name);
                int[] bounds = startEnd(in, v.length(), a, 1);
                String slice = v.substring(Math.max(0, Math.min(v.length(), bounds[0])), Math.max(0, Math.min(v.length(), bounds[1])));
                List<PyObj> options = pref instanceof PyTuple t ? t.items : List.of(pref);
                for (PyObj o : options) {
                    String p = needStr(i, o, name + "() arg");
                    if (name.equals("startswith") ? slice.startsWith(p) : slice.endsWith(p)) return PyBool.TRUE;
                }
                return PyBool.FALSE;
            });
            case "isdigit": case "isdecimal": case "isnumeric": return m(name, (i, a, k, l) -> {
                if (v.isEmpty()) return PyBool.FALSE;
                for (char c : v.toCharArray()) if (!Character.isDigit(c)) return PyBool.FALSE;
                return PyBool.TRUE;
            });
            case "isalpha": return m(name, (i, a, k, l) -> {
                if (v.isEmpty()) return PyBool.FALSE;
                for (char c : v.toCharArray()) if (!Character.isLetter(c)) return PyBool.FALSE;
                return PyBool.TRUE;
            });
            case "isalnum": return m(name, (i, a, k, l) -> {
                if (v.isEmpty()) return PyBool.FALSE;
                for (char c : v.toCharArray()) if (!Character.isLetterOrDigit(c)) return PyBool.FALSE;
                return PyBool.TRUE;
            });
            case "isspace": return m(name, (i, a, k, l) -> {
                if (v.isEmpty()) return PyBool.FALSE;
                for (char c : v.toCharArray()) if (!Character.isWhitespace(c)) return PyBool.FALSE;
                return PyBool.TRUE;
            });
            case "islower": return m(name, (i, a, k, l) -> {
                boolean has = false;
                for (char c : v.toCharArray()) {
                    if (Character.isUpperCase(c)) return PyBool.FALSE;
                    if (Character.isLowerCase(c)) has = true;
                }
                return PyBool.of(has);
            });
            case "isupper": return m(name, (i, a, k, l) -> {
                boolean has = false;
                for (char c : v.toCharArray()) {
                    if (Character.isLowerCase(c)) return PyBool.FALSE;
                    if (Character.isUpperCase(c)) has = true;
                }
                return PyBool.of(has);
            });
            case "istitle": return m(name, (i, a, k, l) -> {
                boolean prevCased = false;
                boolean has = false;
                for (char c : v.toCharArray()) {
                    if (Character.isLetter(c)) {
                        has = true;
                        if (prevCased) {
                            if (!Character.isLowerCase(c)) return PyBool.FALSE;
                        } else if (!Character.isUpperCase(c)) return PyBool.FALSE;
                        prevCased = true;
                    } else prevCased = false;
                }
                return PyBool.of(has);
            });
            case "zfill": return m(name, (i, a, k, l) -> {
                int w = needInt(i, reqArg(i, a, 0, "zfill"));
                if (v.length() >= w) return new PyStr(v);
                String sign = (!v.isEmpty() && (v.charAt(0) == '-' || v.charAt(0) == '+')) ? v.substring(0, 1) : "";
                String body = sign.isEmpty() ? v : v.substring(1);
                return new PyStr(sign + "0".repeat(w - v.length()) + body);
            });
            case "ljust": case "rjust": case "center": return m(name, (i, a, k, l) -> {
                int w = needInt(i, reqArg(i, a, 0, name));
                String fill = a.size() > 1 ? needStr(i, a.get(1), "fillchar") : " ";
                if (fill.length() != 1) throw i.typeError("The fill character must be exactly one character long");
                if (v.length() >= w) return new PyStr(v);
                int pad = w - v.length();
                if (name.equals("ljust")) return new PyStr(v + fill.repeat(pad));
                if (name.equals("rjust")) return new PyStr(fill.repeat(pad) + v);
                int left = pad / 2, right = pad - left;
                return new PyStr(fill.repeat(left) + v + fill.repeat(right));
            });
            case "format": return m(name, (i, a, k, l) -> new PyStr(formatTemplate(i, v, a, k, true, l)));
            case "format_map": return m(name, (i, a, k, l) -> {
                PyObj mapping = reqArg(i, a, 0, "format_map");
                if (!(mapping instanceof PyDict d)) throw i.typeError("format_map() argument must be a mapping");
                Map<String, PyObj> kw = new LinkedHashMap<>();
                for (Map.Entry<PyObj, PyObj> e : d.map.entrySet()) {
                    if (!(e.getKey() instanceof PyStr ks)) throw i.typeError("format_map() keys must be strings");
                    kw.put(ks.value, e.getValue());
                }
                return new PyStr(formatTemplate(i, v, new ArrayList<>(), kw, false, l));
            });
            case "encode": return m(name, (i, a, k, l) -> {
                String enc = a.size() > 0 ? needStr(i, a.get(0), "encoding") : "utf-8";
                String err = a.size() > 1 ? needStr(i, a.get(1), "errors") : "strict";
                return new PyBytes(encodeString(i, v, enc, err));
            });
            case "partition": case "rpartition": return m(name, (i, a, k, l) -> {
                String sep = needStr(i, reqArg(i, a, 0, name), "sep");
                if (sep.isEmpty()) throw i.valueError("empty separator");
                int idx = name.equals("partition") ? v.indexOf(sep) : v.lastIndexOf(sep);
                if (idx < 0) {
                    return name.equals("partition")
                            ? new PyTuple(List.of(new PyStr(v), new PyStr(""), new PyStr("")))
                            : new PyTuple(List.of(new PyStr(""), new PyStr(""), new PyStr(v)));
                }
                return new PyTuple(List.of(new PyStr(v.substring(0, idx)), new PyStr(sep), new PyStr(v.substring(idx + sep.length()))));
            });
            case "removeprefix": return m(name, (i, a, k, l) -> {
                String p = needStr(i, reqArg(i, a, 0, name), "prefix");
                return new PyStr(v.startsWith(p) ? v.substring(p.length()) : v);
            });
            case "removesuffix": return m(name, (i, a, k, l) -> {
                String p = needStr(i, reqArg(i, a, 0, name), "suffix");
                return new PyStr(v.endsWith(p) && !p.isEmpty() ? v.substring(0, v.length() - p.length()) : v);
            });
            case "expandtabs": return m(name, (i, a, k, l) -> {
                int size = a.isEmpty() ? 8 : needInt(i, a.get(0));
                StringBuilder sb = new StringBuilder();
                int col = 0;
                for (char c : v.toCharArray()) {
                    if (c == '\t') {
                        int spaces = size - (col % size);
                        sb.append(" ".repeat(spaces));
                        col += spaces;
                    } else {
                        sb.append(c);
                        if (c == '\n' || c == '\r') col = 0;
                        else col++;
                    }
                }
                return new PyStr(sb.toString());
            });
            case "translate": return m(name, (i, a, k, l) -> {
                PyObj table = reqArg(i, a, 0, "translate");
                StringBuilder sb = new StringBuilder();
                for (int n = 0; n < v.length(); n++) {
                    char c = v.charAt(n);
                    if (table instanceof PyDict d) {
                        PyObj key = new PyInt(c);
                        if (d.map.containsKey(key)) {
                            PyObj val = d.map.get(key);
                            if (val instanceof PyInt ii) sb.append((char) ii.value.intValue());
                            else if (val instanceof PyStr ss) sb.append(ss.value);
                            else if (!(val instanceof PyNone)) throw i.typeError("character mapping must return integer, None or str");
                        } else sb.append(c);
                    }
                }
                return new PyStr(sb.toString());
            });
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(v.length()));
            case "__repr__": return m(name, (i, a, k, l) -> new PyStr(PyRuntime.strRepr(v)));
            case "__str__": return m(name, (i, a, k, l) -> new PyStr(v));
            case "__hash__": return m(name, (i, a, k, l) -> new PyInt(PyRuntime.strHash(v)));
            case "__getitem__": return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
            case "__contains__": return m(name, (i, a, k, l) -> PyBool.of(i.contains(self, reqArg(i, a, 0, "__contains__"), l)));
            default: return null;
        }
    }

    private static boolean stripChar(char c, String chars) {
        return chars == null ? Character.isWhitespace(c) : chars.indexOf(c) >= 0;
    }

    private static int[] startEnd(PyInterpreter in, int len, List<PyObj> a, int offset) {
        int start = 0, end = len;
        if (a.size() > offset && !(a.get(offset) instanceof PyNone)) {
            int s = PyRuntime.toBigInt(a.get(offset), in).intValue();
            start = s < 0 ? Math.max(0, len + s) : Math.min(len, s);
        } else {
            start = 0;
        }
        if (a.size() > offset + 1 && !(a.get(offset + 1) instanceof PyNone)) {
            int e = PyRuntime.toBigInt(a.get(offset + 1), in).intValue();
            end = e < 0 ? Math.max(0, len + e) : Math.min(len, e);
        } else {
            end = len;
        }
        if (end < start) end = start;
        return new int[]{start, end};
    }

    static String formatTemplate(PyInterpreter in, String template, List<PyObj> args,
                                 Map<String, PyObj> kwargs, boolean allowAuto, int line) {
        StringBuilder out = new StringBuilder();
        int[] auto = {0};
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '{') {
                if (i + 1 < template.length() && template.charAt(i + 1) == '{') {
                    out.append('{');
                    i += 2;
                    continue;
                }
                int depth = 1;
                int j = i + 1;
                while (j < template.length() && depth > 0) {
                    char ch = template.charAt(j);
                    if (ch == '{') depth++;
                    else if (ch == '}') depth--;
                    if (depth > 0) j++;
                }
                if (depth != 0) throw in.valueError("Single '{' encountered in format string");
                String field = template.substring(i + 1, j);
                out.append(evalFormatField(in, field, args, kwargs, allowAuto, auto, line));
                i = j + 1;
            } else if (c == '}') {
                if (i + 1 < template.length() && template.charAt(i + 1) == '}') {
                    out.append('}');
                    i += 2;
                } else {
                    throw in.valueError("Single '}' encountered in format string");
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static String evalFormatField(PyInterpreter in, String field, List<PyObj> args,
                                          Map<String, PyObj> kwargs, boolean allowAuto, int[] auto, int line) {
        String spec = "";
        int colon = topLevelIndex(field, ':');
        if (colon >= 0) {
            spec = field.substring(colon + 1);
            field = field.substring(0, colon);
        }
        char conv = 0;
        int bang = topLevelIndex(field, '!');
        if (bang >= 0) {
            if (bang + 1 < field.length()) conv = field.charAt(bang + 1);
            field = field.substring(0, bang);
        }
        String base = field;
        int extra = 0;
        for (int n = 0; n < field.length(); n++) {
            char ch = field.charAt(n);
            if (ch == '.' || ch == '[') {
                base = field.substring(0, n);
                extra = n;
                break;
            }
        }
        PyObj value;
        if (base.isEmpty()) {
            if (!allowAuto) throw in.valueError("Format string contains positional fields");
            int idx = auto[0]++;
            if (idx >= args.size()) throw in.indexError("Replacement index " + idx + " out of range for positional args tuple");
            value = args.get(idx);
        } else if (base.chars().allMatch(Character::isDigit)) {
            int idx = Integer.parseInt(base);
            if (idx >= args.size()) throw in.indexError("Replacement index " + idx + " out of range for positional args tuple");
            value = args.get(idx);
        } else {
            if (!kwargs.containsKey(base)) throw in.keyError(new PyStr(base));
            value = kwargs.get(base);
        }
        int pos = extra;
        while (pos < field.length()) {
            char ch = field.charAt(pos);
            if (ch == '.') {
                int end = pos + 1;
                while (end < field.length() && field.charAt(end) != '.' && field.charAt(end) != '[') end++;
                String attr = field.substring(pos + 1, end);
                value = in.getAttr(value, attr, line);
                pos = end;
            } else if (ch == '[') {
                int end = field.indexOf(']', pos);
                if (end < 0) throw in.valueError("Missing ']' in format string");
                String key = field.substring(pos + 1, end);
                PyObj keyObj;
                if (!key.isEmpty() && key.chars().allMatch(Character::isDigit)) keyObj = new PyInt(Long.parseLong(key));
                else {
                    PyObj nk = kwargs.get(key);
                    keyObj = nk != null ? nk : new PyStr(key);
                }
                value = in.getItem(value, keyObj, line);
                pos = end + 1;
            } else {
                break;
            }
        }
        if (conv == 'r') value = new PyStr(in.repr(value));
        else if (conv == 's') value = new PyStr(in.str(value));
        else if (conv == 'a') value = new PyStr(PyFormat.asciiString(in.repr(value)));
        if (!spec.isEmpty() && spec.contains("{")) {
            spec = formatTemplate(in, spec, args, kwargs, allowAuto, line);
        }
        return PyFormat.formatValue(value, spec, in);
    }

    private static int topLevelIndex(String s, char target) {
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == target && depth == 0) return i;
        }
        return -1;
    }

    // --- list / tuple methods ----------------------------------------------------------------

    private static PyObj listMethod(PyInterpreter in, PyList self, String name) {
        switch (name) {
            case "append": return m(name, (i, a, k, l) -> { self.items.add(reqArg(i, a, 0, "append")); return PyNone.INSTANCE; });
            case "extend": return m(name, (i, a, k, l) -> { self.items.addAll(i.toList(reqArg(i, a, 0, "extend"))); return PyNone.INSTANCE; });
            case "insert": return m(name, (i, a, k, l) -> {
                int idx = PyRuntime.toBigInt(reqArg(i, a, 0, "insert"), i).intValue();
                PyObj val = reqArg(i, a, 1, "insert");
                if (idx < 0) idx = Math.max(0, self.items.size() + idx);
                if (idx > self.items.size()) idx = self.items.size();
                self.items.add(idx, val);
                return PyNone.INSTANCE;
            });
            case "remove": return m(name, (i, a, k, l) -> {
                PyObj val = reqArg(i, a, 0, "remove");
                for (int n = 0; n < self.items.size(); n++) {
                    if (i.equal(self.items.get(n), val)) { self.items.remove(n); return PyNone.INSTANCE; }
                }
                throw i.valueError("list.remove(x): x not in list");
            });
            case "pop": return m(name, (i, a, k, l) -> {
                if (self.items.isEmpty()) throw i.indexError("pop from empty list");
                int idx = a.isEmpty() ? self.items.size() - 1 : PyRuntime.toBigInt(a.get(0), i).intValue();
                if (idx < 0) idx += self.items.size();
                if (idx < 0 || idx >= self.items.size()) throw i.indexError("pop index out of range");
                return self.items.remove(idx);
            });
            case "clear": return m(name, (i, a, k, l) -> { self.items.clear(); return PyNone.INSTANCE; });
            case "index": return m(name, (i, a, k, l) -> {
                PyObj val = reqArg(i, a, 0, "index");
                int start = a.size() > 1 ? PyRuntime.toBigInt(a.get(1), i).intValue() : 0;
                int end = a.size() > 2 ? PyRuntime.toBigInt(a.get(2), i).intValue() : self.items.size();
                if (start < 0) start += self.items.size();
                if (end < 0) end += self.items.size();
                for (int n = Math.max(0, start); n < Math.min(self.items.size(), end); n++) {
                    if (i.equal(self.items.get(n), val)) return new PyInt(n);
                }
                throw i.valueError(in.repr(val) + " is not in list");
            });
            case "count": return m(name, (i, a, k, l) -> {
                PyObj val = reqArg(i, a, 0, "count");
                int count = 0;
                for (PyObj o : self.items) if (i.equal(o, val)) count++;
                return new PyInt(count);
            });
            case "sort": return m(name, (i, a, k, l) -> {
                PyObj keyFn = k.get("key");
                boolean reverse = k.containsKey("reverse") && i.truthy(k.get("reverse"));
                List<PyObj> keys = new ArrayList<>();
                for (PyObj o : self.items) keys.add(keyFn == null || keyFn instanceof PyNone ? o : i.call(keyFn, List.of(o), new LinkedHashMap<>(), l));
                Integer[] order = new Integer[self.items.size()];
                for (int n = 0; n < order.length; n++) order[n] = n;
                Arrays.sort(order, (x, y) -> {
                    int c = i.compareOp("<", keys.get(x), keys.get(y), l) ? -1
                            : i.compareOp("<", keys.get(y), keys.get(x), l) ? 1 : 0;
                    return reverse ? -c : c;
                });
                List<PyObj> sorted = new ArrayList<>();
                for (Integer idx : order) sorted.add(self.items.get(idx));
                self.items.clear();
                self.items.addAll(sorted);
                return PyNone.INSTANCE;
            });
            case "reverse": return m(name, (i, a, k, l) -> { java.util.Collections.reverse(self.items); return PyNone.INSTANCE; });
            case "copy": return m(name, (i, a, k, l) -> new PyList(self.items));
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(self.items.size()));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
            case "__contains__": return m(name, (i, a, k, l) -> PyBool.of(i.contains(self, reqArg(i, a, 0, "__contains__"), l)));
            case "__getitem__": return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            default: return null;
        }
    }

    private static PyObj tupleMethod(PyInterpreter in, PyTuple self, String name) {
        switch (name) {
            case "count": return m(name, (i, a, k, l) -> {
                PyObj val = reqArg(i, a, 0, "count");
                int count = 0;
                for (PyObj o : self.items) if (i.equal(o, val)) count++;
                return new PyInt(count);
            });
            case "index": return m(name, (i, a, k, l) -> {
                PyObj val = reqArg(i, a, 0, "index");
                for (int n = 0; n < self.items.size(); n++) if (i.equal(self.items.get(n), val)) return new PyInt(n);
                throw i.valueError("tuple.index(x): x not in tuple");
            });
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(self.items.size()));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
            case "__getitem__": return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            default: return null;
        }
    }

    // --- dict methods ------------------------------------------------------------------------

    private static PyObj dictMethod(PyInterpreter in, PyDict self, String name) {
        switch (name) {
            case "keys": return m(name, (i, a, k, l) -> new PyView(self, 0));
            case "values": return m(name, (i, a, k, l) -> new PyView(self, 1));
            case "items": return m(name, (i, a, k, l) -> new PyView(self, 2));
            case "get": return m(name, (i, a, k, l) -> {
                PyObj key = reqArg(i, a, 0, "get");
                i.hash(key);
                PyObj v = self.map.get(key);
                return v != null ? v : (a.size() > 1 ? a.get(1) : PyNone.INSTANCE);
            });
            case "pop": return m(name, (i, a, k, l) -> {
                PyObj key = reqArg(i, a, 0, "pop");
                i.hash(key);
                if (!self.map.containsKey(key)) {
                    if (a.size() > 1) return a.get(1);
                    throw i.keyError(key);
                }
                return self.map.remove(key);
            });
            case "popitem": return m(name, (i, a, k, l) -> {
                if (self.map.isEmpty()) throw i.keyError(new PyStr("popitem(): dictionary is empty"));
                Map.Entry<PyObj, PyObj> last = null;
                for (Map.Entry<PyObj, PyObj> e : self.map.entrySet()) last = e;
                self.map.remove(last.getKey());
                return new PyTuple(List.of(last.getKey(), last.getValue()));
            });
            case "setdefault": return m(name, (i, a, k, l) -> {
                PyObj key = reqArg(i, a, 0, "setdefault");
                i.hash(key);
                if (self.map.containsKey(key)) return self.map.get(key);
                PyObj def = a.size() > 1 ? a.get(1) : PyNone.INSTANCE;
                self.map.put(key, def);
                return def;
            });
            case "update": return m(name, (i, a, k, l) -> {
                if (!a.isEmpty()) dictUpdate(i, self, a.get(0), l);
                for (Map.Entry<String, PyObj> e : k.entrySet()) self.pySetItem(new PyStr(e.getKey()), e.getValue(), i);
                return PyNone.INSTANCE;
            });
            case "clear": return m(name, (i, a, k, l) -> { self.map.clear(); return PyNone.INSTANCE; });
            case "copy": return m(name, (i, a, k, l) -> {
                PyDict d = self instanceof PyCounter ? new PyCounter() : self instanceof PyDefaultDict dd ? new PyDefaultDict(dd.defaultFactory) : new PyDict();
                d.map.putAll(self.map);
                return d;
            });
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(self.map.size()));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
            case "__contains__": return m(name, (i, a, k, l) -> PyBool.of(i.contains(self, reqArg(i, a, 0, "__contains__"), l)));
            case "__getitem__": return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            default: return null;
        }
    }

    private static PyObj defaultDictAttr(PyInterpreter in, PyDefaultDict self, String name) {
        if (name.equals("default_factory")) return self.defaultFactory == null ? PyNone.INSTANCE : self.defaultFactory;
        return null;
    }

    private static PyObj viewMethod(PyInterpreter in, PyView self, String name) {
        if (name.equals("__len__")) return m(name, (i, a, k, l) -> new PyInt(self.dict.map.size()));
        if (name.equals("__iter__")) return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
        if (name.equals("__contains__")) return m(name, (i, a, k, l) -> PyBool.of(self.pyContains(reqArg(i, a, 0, "__contains__"), i)));
        return null;
    }

    // --- set methods -------------------------------------------------------------------------

    private static PyObj setMethod(PyInterpreter in, PyObj self, String name, boolean frozen) {
        java.util.Set<PyObj> items = self instanceof PySet s ? s.items : ((PyFrozenSet) self).items;
        if (name.equals("add") && !frozen) return m(name, (i, a, k, l) -> {
            PyObj v = reqArg(i, a, 0, "add");
            i.hash(v);
            items.add(v);
            return PyNone.INSTANCE;
        });
        if (name.equals("remove") && !frozen) return m(name, (i, a, k, l) -> {
            PyObj v = reqArg(i, a, 0, "remove");
            i.hash(v);
            if (!items.remove(v)) throw i.keyError(v);
            return PyNone.INSTANCE;
        });
        if (name.equals("discard") && !frozen) return m(name, (i, a, k, l) -> {
            PyObj v = reqArg(i, a, 0, "discard");
            i.hash(v);
            items.remove(v);
            return PyNone.INSTANCE;
        });
        if (name.equals("pop") && !frozen) return m(name, (i, a, k, l) -> {
            if (items.isEmpty()) throw i.keyError(new PyStr("pop from an empty set"));
            PyObj v = items.iterator().next();
            items.remove(v);
            return v;
        });
        if (name.equals("clear") && !frozen) return m(name, (i, a, k, l) -> { items.clear(); return PyNone.INSTANCE; });
        if (name.equals("copy")) return m(name, (i, a, k, l) -> frozen ? new PyFrozenSet(items) : new PySet(items));
        if (name.equals("update") && !frozen) return m(name, (i, a, k, l) -> {
            for (PyObj iterable : a) for (PyObj v : i.toList(iterable)) { i.hash(v); items.add(v); }
            return PyNone.INSTANCE;
        });
        if (name.equals("union")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> out = new LinkedHashSet<>(items);
            for (PyObj iterable : a) for (PyObj v : i.toList(iterable)) { i.hash(v); out.add(v); }
            return frozen ? new PyFrozenSet(out) : new PySet(out);
        });
        if (name.equals("intersection")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> out = new LinkedHashSet<>(items);
            for (PyObj iterable : a) {
                LinkedHashSet<PyObj> other = new LinkedHashSet<>();
                for (PyObj v : i.toList(iterable)) { i.hash(v); other.add(v); }
                out.retainAll(other);
            }
            return frozen ? new PyFrozenSet(out) : new PySet(out);
        });
        if (name.equals("difference")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> out = new LinkedHashSet<>(items);
            for (PyObj iterable : a) for (PyObj v : i.toList(iterable)) out.remove(v);
            return frozen ? new PyFrozenSet(out) : new PySet(out);
        });
        if (name.equals("symmetric_difference")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> other = new LinkedHashSet<>();
            for (PyObj v : i.toList(reqArg(i, a, 0, name))) { i.hash(v); other.add(v); }
            LinkedHashSet<PyObj> out = new LinkedHashSet<>();
            for (PyObj v : items) if (!other.contains(v)) out.add(v);
            for (PyObj v : other) if (!items.contains(v)) out.add(v);
            return frozen ? new PyFrozenSet(out) : new PySet(out);
        });
        if (name.equals("issubset")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> other = new LinkedHashSet<>();
            for (PyObj v : i.toList(reqArg(i, a, 0, name))) { i.hash(v); other.add(v); }
            return PyBool.of(other.containsAll(items));
        });
        if (name.equals("issuperset")) return m(name, (i, a, k, l) -> {
            LinkedHashSet<PyObj> other = new LinkedHashSet<>();
            for (PyObj v : i.toList(reqArg(i, a, 0, name))) { i.hash(v); other.add(v); }
            return PyBool.of(items.containsAll(other));
        });
        if (name.equals("isdisjoint")) return m(name, (i, a, k, l) -> {
            for (PyObj v : i.toList(reqArg(i, a, 0, name))) if (items.contains(v)) return PyBool.FALSE;
            return PyBool.TRUE;
        });
        if (name.equals("__len__")) return m(name, (i, a, k, l) -> new PyInt(items.size()));
        if (name.equals("__iter__")) return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
        return null;
    }

    // --- numeric methods ---------------------------------------------------------------------

    private static PyObj intMethod(PyInterpreter in, PyInt self, String name) {
        switch (name) {
            case "bit_length": return m(name, (i, a, k, l) -> new PyInt(self.value.abs().bitLength()));
            case "bit_count": return m(name, (i, a, k, l) -> new PyInt(self.value.abs().bitCount()));
            case "conjugate": return m(name, (i, a, k, l) -> self);
            case "is_integer": return m(name, (i, a, k, l) -> PyBool.TRUE);
            case "__int__": return m(name, (i, a, k, l) -> self);
            case "__index__": return m(name, (i, a, k, l) -> self);
            case "__hash__": return m(name, (i, a, k, l) -> new PyInt(self.pyHash()));
            case "__abs__": return m(name, (i, a, k, l) -> new PyInt(self.value.abs()));
            default: return null;
        }
    }

    private static PyObj floatMethod(PyInterpreter in, PyFloat self, String name) {
        switch (name) {
            case "is_integer": return m(name, (i, a, k, l) -> PyBool.of(Double.isFinite(self.value) && self.value == Math.rint(self.value)));
            case "as_integer_ratio": return m(name, (i, a, k, l) -> {
                if (!Double.isFinite(self.value)) throw i.throwError("OverflowError", "cannot convert float to integer ratio");
                BigDecimal bd = BigDecimal.valueOf(self.value);
                BigInteger num = bd.unscaledValue();
                int scale = bd.scale();
                BigInteger den = BigInteger.ONE;
                if (scale > 0) den = BigInteger.TEN.pow(scale);
                else if (scale < 0) num = num.multiply(BigInteger.TEN.pow(-scale));
                BigInteger g = num.gcd(den);
                if (g.signum() != 0 && !g.equals(BigInteger.ONE)) {
                    num = num.divide(g);
                    den = den.divide(g);
                }
                return new PyTuple(List.of(new PyInt(num), new PyInt(den)));
            });
            case "conjugate": return m(name, (i, a, k, l) -> self);
            case "hex": return m(name, (i, a, k, l) -> new PyStr(Double.toHexString(self.value)));
            case "__float__": return m(name, (i, a, k, l) -> self);
            case "__hash__": return m(name, (i, a, k, l) -> new PyInt(self.pyHash()));
            case "__abs__": return m(name, (i, a, k, l) -> new PyFloat(Math.abs(self.value)));
            case "__int__": return m(name, (i, a, k, l) -> new PyInt(new BigDecimal(self.value).toBigInteger()));
            default: return null;
        }
    }

    private static PyObj complexMethod(PyInterpreter in, PyComplex self, String name) {
        if (name.equals("conjugate")) return m(name, (i, a, k, l) -> new PyComplex(self.real, -self.imag));
        return null;
    }

    private static PyObj rangeMethod(PyInterpreter in, PyRange self, String name) {
        if (name.equals("index")) return m(name, (i, a, k, l) -> {
            PyObj v = reqArg(i, a, 0, "index");
            if (!i.contains(self, v, l)) throw i.valueError(in.str(v) + " is not in range");
            return self.pyGetItem(new PyInt(PyRuntime.toBigInt(v, i).subtract(self.start).divide(self.step)), i);
        });
        if (name.equals("count")) return m(name, (i, a, k, l) -> PyBool.TRUE.equals(i.contains(self, reqArg(i, a, 0, "count"), l)) ? new PyInt(1) : new PyInt(0));
        if (name.equals("__len__")) return m(name, (i, a, k, l) -> new PyInt(self.pyLen(i)));
        if (name.equals("__iter__")) return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
        if (name.equals("__getitem__")) return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
        return null;
    }

    // --- bytes methods -----------------------------------------------------------------------

    private static PyObj bytesMethod(PyInterpreter in, PyBytes self, String name) {
        byte[] b = self.value;
        switch (name) {
            case "decode": return m(name, (i, a, k, l) -> {
                String enc = a.size() > 0 ? needStr(i, a.get(0), "encoding") : "utf-8";
                String err = a.size() > 1 ? needStr(i, a.get(1), "errors") : "strict";
                return new PyStr(decodeBytes(i, b, enc, err));
            });
            case "hex": return m(name, (i, a, k, l) -> {
                String sep = a.size() > 0 ? needStr(i, a.get(0), "sep") : "";
                StringBuilder sb = new StringBuilder();
                for (int n = 0; n < b.length; n++) {
                    if (n > 0) sb.append(sep);
                    sb.append(String.format(Locale.ROOT, "%02x", b[n] & 0xFF));
                }
                return new PyStr(sb.toString());
            });
            case "upper": return m(name, (i, a, k, l) -> new PyBytes(new String(b, StandardCharsets.ISO_8859_1).toUpperCase(Locale.ROOT).getBytes(StandardCharsets.ISO_8859_1)));
            case "lower": return m(name, (i, a, k, l) -> new PyBytes(new String(b, StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT).getBytes(StandardCharsets.ISO_8859_1)));
            case "strip": case "lstrip": case "rstrip": return m(name, (i, a, k, l) -> {
                String chars = a.isEmpty() ? null : (a.get(0) instanceof PyBytes cb ? new String(cb.value, StandardCharsets.ISO_8859_1) : needStr(i, a.get(0), "chars"));
                int s = 0, e = b.length;
                while (s < e && (name.startsWith("l") || name.equals("strip")) && stripChar((char) (b[s] & 0xFF), chars)) s++;
                while (e > s && (name.startsWith("r") || name.equals("strip")) && stripChar((char) (b[e - 1] & 0xFF), chars)) e--;
                return new PyBytes(Arrays.copyOfRange(b, s, e));
            });
            case "split": return m(name, (i, a, k, l) -> {
                if (a.isEmpty() || a.get(0) instanceof PyNone) {
                    List<PyObj> out = new ArrayList<>();
                    String s = new String(b, StandardCharsets.ISO_8859_1).trim();
                    if (!s.isEmpty()) for (String p : s.split("\\s+")) out.add(new PyBytes(p.getBytes(StandardCharsets.ISO_8859_1)));
                    return new PyList(out);
                }
                byte[] sep = PyRuntime.toBytes(a.get(0), i).value;
                if (sep.length == 0) throw i.valueError("empty separator");
                List<PyObj> out = new ArrayList<>();
                int start = 0;
                for (int n = 0; n + sep.length <= b.length; ) {
                    boolean match = true;
                    for (int m = 0; m < sep.length; m++) if (b[n + m] != sep[m]) { match = false; break; }
                    if (match) {
                        out.add(new PyBytes(Arrays.copyOfRange(b, start, n)));
                        start = n + sep.length;
                        n = start;
                    } else n++;
                }
                out.add(new PyBytes(Arrays.copyOfRange(b, start, b.length)));
                return new PyList(out);
            });
            case "join": return m(name, (i, a, k, l) -> {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                List<PyObj> parts = i.toList(reqArg(i, a, 0, "join"));
                for (int n = 0; n < parts.size(); n++) {
                    if (n > 0) bos.writeBytes(b);
                    bos.writeBytes(PyRuntime.toBytes(parts.get(n), i).value);
                }
                return new PyBytes(bos.toByteArray());
            });
            case "replace": return m(name, (i, a, k, l) -> {
                String s = new String(b, StandardCharsets.ISO_8859_1);
                String old = new String(PyRuntime.toBytes(reqArg(i, a, 0, "replace"), i).value, StandardCharsets.ISO_8859_1);
                String nw = new String(PyRuntime.toBytes(reqArg(i, a, 1, "replace"), i).value, StandardCharsets.ISO_8859_1);
                return new PyBytes(s.replace(old, nw).getBytes(StandardCharsets.ISO_8859_1));
            });
            case "startswith": case "endswith": return m(name, (i, a, k, l) -> {
                String s = new String(b, StandardCharsets.ISO_8859_1);
                String p = new String(PyRuntime.toBytes(reqArg(i, a, 0, name), i).value, StandardCharsets.ISO_8859_1);
                return PyBool.of(name.equals("startswith") ? s.startsWith(p) : s.endsWith(p));
            });
            case "find": return m(name, (i, a, k, l) -> new PyInt(new String(b, StandardCharsets.ISO_8859_1)
                    .indexOf(new String(PyRuntime.toBytes(reqArg(i, a, 0, "find"), i).value, StandardCharsets.ISO_8859_1))));
            case "count": return m(name, (i, a, k, l) -> {
                String s = new String(b, StandardCharsets.ISO_8859_1);
                String sub = new String(PyRuntime.toBytes(reqArg(i, a, 0, "count"), i).value, StandardCharsets.ISO_8859_1);
                int count = 0, from = 0;
                while (!sub.isEmpty()) {
                    int idx = s.indexOf(sub, from);
                    if (idx < 0) break;
                    count++;
                    from = idx + sub.length();
                }
                return new PyInt(count);
            });
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(b.length));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", self.pyIter(i)));
            case "__getitem__": return m(name, (i, a, k, l) -> self.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            default: return null;
        }
    }

    // --- file methods ------------------------------------------------------------------------

    private static void ensureOpen(PyInterpreter in, PyFile f) {
        if (f.closed) throw in.valueError("I/O operation on closed file.");
    }

    static void flushFile(PyInterpreter in, PyFile f) {
        if (!f.writable || !f.dirty) return;
        boolean ok = in.env.writeFile(f.path, f.buffer.toString());
        if (!ok) throw in.throwError("OSError", "cannot write to '" + f.path + "'");
        f.dirty = false;
    }

    private static PyObj fileMethod(PyInterpreter in, PyFile self, String name, int line) {
        switch (name) {
            case "closed": return PyBool.of(self.closed);
            case "name": return new PyStr(self.path);
            case "mode": return new PyStr(self.mode);
            case "read": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                if (!self.readable) throw i.throwError("UnsupportedOperation", "not readable");
                int size = a.isEmpty() || a.get(0) instanceof PyNone ? -1 : PyRuntime.toBigInt(a.get(0), i).intValue();
                if (self.binary && size < 0) {
                    String s = self.buffer.substring(self.pos);
                    self.pos = self.buffer.length();
                    return new PyBytes(s.getBytes(StandardCharsets.ISO_8859_1));
                }
                if (size < 0 || self.pos + size > self.buffer.length()) size = self.buffer.length() - self.pos;
                String s = self.buffer.substring(self.pos, self.pos + size);
                self.pos += size;
                return self.binary ? new PyBytes(s.getBytes(StandardCharsets.ISO_8859_1)) : new PyStr(s);
            });
            case "readline": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                if (!self.readable) throw i.throwError("UnsupportedOperation", "not readable");
                int max = a.isEmpty() || a.get(0) instanceof PyNone ? -1 : PyRuntime.toBigInt(a.get(0), i).intValue();
                return readFileLine(self, max);
            });
            case "readlines": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                List<PyObj> out = new ArrayList<>();
                int hint = a.isEmpty() || a.get(0) instanceof PyNone ? -1 : PyRuntime.toBigInt(a.get(0), i).intValue();
                int total = 0;
                while (self.pos < self.buffer.length()) {
                    PyObj lineObj = readFileLine(self, -1);
                    out.add(lineObj);
                    total += lineObj instanceof PyStr s ? s.value.length() : ((PyBytes) lineObj).value.length;
                    if (hint > 0 && total >= hint) break;
                }
                return new PyList(out);
            });
            case "write": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                if (!self.writable) throw i.throwError("UnsupportedOperation", "not writable");
                PyObj arg = reqArg(i, a, 0, "write");
                String s;
                if (self.binary) {
                    if (!(arg instanceof PyBytes b)) throw i.typeError("a bytes-like object is required, not '" + arg.typeName() + "'");
                    s = new String(b.value, StandardCharsets.ISO_8859_1);
                } else {
                    if (!(arg instanceof PyStr ps)) throw i.typeError("write() argument must be str, not " + arg.typeName());
                    s = ps.value;
                }
                if (self.append) self.pos = self.buffer.length();
                if (self.pos > self.buffer.length()) self.buffer.append(" ".repeat(self.pos - self.buffer.length()));
                self.buffer.replace(self.pos, Math.min(self.pos + s.length(), self.buffer.length()), s);
                self.pos += s.length();
                self.dirty = true;
                return new PyInt(s.length());
            });
            case "writelines": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                for (PyObj item : i.toList(reqArg(i, a, 0, "writelines"))) {
                    PyObj wr = i.getAttr(self, "write", l);
                    i.call(wr, List.of(item), new LinkedHashMap<>(), l);
                }
                return PyNone.INSTANCE;
            });
            case "flush": return m(name, (i, a, k, l) -> { ensureOpen(i, self); flushFile(i, self); return PyNone.INSTANCE; });
            case "close": return m(name, (i, a, k, l) -> {
                if (!self.closed) {
                    flushFile(i, self);
                    self.closed = true;
                }
                return PyNone.INSTANCE;
            });
            case "seek": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                int off = PyRuntime.toBigInt(reqArg(i, a, 0, "seek"), i).intValue();
                int whence = a.size() > 1 ? PyRuntime.toBigInt(a.get(1), i).intValue() : 0;
                int np = switch (whence) {
                    case 1 -> self.pos + off;
                    case 2 -> self.buffer.length() + off;
                    default -> off;
                };
                if (np < 0) throw i.valueError("negative seek position " + np);
                self.pos = np;
                return new PyInt(np);
            });
            case "tell": return m(name, (i, a, k, l) -> { ensureOpen(i, self); return new PyInt(self.pos); });
            case "readable": return m(name, (i, a, k, l) -> PyBool.of(self.readable));
            case "writable": return m(name, (i, a, k, l) -> PyBool.of(self.writable));
            case "seekable": return m(name, (i, a, k, l) -> PyBool.TRUE);
            case "isatty": return m(name, (i, a, k, l) -> PyBool.FALSE);
            case "fileno": return m(name, (i, a, k, l) -> { throw i.throwError("OSError", "unsupported operation"); });
            case "truncate": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                int size = a.isEmpty() ? self.pos : PyRuntime.toBigInt(a.get(0), i).intValue();
                if (size < self.buffer.length()) self.buffer.setLength(size);
                self.dirty = true;
                return new PyInt(size);
            });
            case "__iter__": return m(name, (i, a, k, l) -> self);
            case "__next__": return m(name, (i, a, k, l) -> {
                ensureOpen(i, self);
                PyObj lineObj = readFileLine(self, -1);
                if (lineObj instanceof PyStr s && s.value.isEmpty()) throw i.stopIteration();
                if (lineObj instanceof PyBytes b && b.value.length == 0) throw i.stopIteration();
                return lineObj;
            });
            case "__enter__": return m(name, (i, a, k, l) -> { ensureOpen(i, self); return self; });
            case "__exit__": return m(name, (i, a, k, l) -> {
                if (!self.closed) {
                    flushFile(i, self);
                    self.closed = true;
                }
                return PyNone.INSTANCE;
            });
            default: return null;
        }
    }

    private static PyObj readFileLine(PyFile f, int max) {
        if (f.pos >= f.buffer.length()) {
            return f.binary ? new PyBytes(new byte[0]) : new PyStr("");
        }
        int end = f.buffer.length();
        int nl = f.buffer.indexOf("\n", f.pos);
        if (nl >= 0) end = nl + 1;
        if (max >= 0 && f.pos + max < end) end = f.pos + max;
        String s = f.buffer.substring(f.pos, end);
        f.pos = end;
        return f.binary ? new PyBytes(s.getBytes(StandardCharsets.ISO_8859_1)) : new PyStr(s);
    }

    // --- generator / iterator methods --------------------------------------------------------

    private static PyObj generatorMethod(PyInterpreter in, PyGenerator g, String name, int line) {
        switch (name) {
            case "__iter__": return m(name, (i, a, k, l) -> g);
            case "__next__": return m(name, (i, a, k, l) -> g.nextValue(i));
            case "send": return m(name, (i, a, k, l) -> g.send(i, reqArg(i, a, 0, "send")));
            case "close": return m(name, (i, a, k, l) -> { g.close(); return PyNone.INSTANCE; });
            case "throw": return m(name, (i, a, k, l) -> {
                g.close();
                PyObj exc = reqArg(i, a, 0, "throw");
                if (exc instanceof PyTypeObj t && t.exceptionFlag) throw i.newRaise(i.makeException(t.name, ""));
                if ((exc instanceof PyInstance ei && ei.cls.exceptionFlag)) throw i.newRaise(exc);
                throw i.typeError("exceptions must derive from BaseException");
            });
            default: return null;
        }
    }

    private static PyObj iterObjectMethod(PyInterpreter in, PyIterObject io, String name) {
        switch (name) {
            case "__iter__": return m(name, (i, a, k, l) -> io);
            case "__next__": return m(name, (i, a, k, l) -> io.iterator.next(i));
            default: return null;
        }
    }

    // --- collections helpers -----------------------------------------------------------------

    private static PyObj dequeMethod(PyInterpreter in, PyDeque d, String name) {
        switch (name) {
            case "append": return m(name, (i, a, k, l) -> { addDeque(d, reqArg(i, a, 0, "append"), false); return PyNone.INSTANCE; });
            case "appendleft": return m(name, (i, a, k, l) -> { addDeque(d, reqArg(i, a, 0, "appendleft"), true); return PyNone.INSTANCE; });
            case "pop": return m(name, (i, a, k, l) -> {
                if (d.items.isEmpty()) throw i.indexError("pop from an empty deque");
                return d.items.pollLast();
            });
            case "popleft": return m(name, (i, a, k, l) -> {
                if (d.items.isEmpty()) throw i.indexError("pop from an empty deque");
                return d.items.pollFirst();
            });
            case "extend": return m(name, (i, a, k, l) -> {
                for (PyObj o : i.toList(reqArg(i, a, 0, "extend"))) addDeque(d, o, false);
                return PyNone.INSTANCE;
            });
            case "extendleft": return m(name, (i, a, k, l) -> {
                for (PyObj o : i.toList(reqArg(i, a, 0, "extendleft"))) addDeque(d, o, true);
                return PyNone.INSTANCE;
            });
            case "rotate": return m(name, (i, a, k, l) -> {
                int n = a.isEmpty() ? 1 : PyRuntime.toBigInt(a.get(0), i).intValue();
                if (!d.items.isEmpty()) {
                    n = n % d.items.size();
                    if (n < 0) n += d.items.size();
                    for (int c = 0; c < n; c++) d.items.addFirst(d.items.pollLast());
                }
                return PyNone.INSTANCE;
            });
            case "clear": return m(name, (i, a, k, l) -> { d.items.clear(); return PyNone.INSTANCE; });
            case "count": return m(name, (i, a, k, l) -> {
                PyObj v = reqArg(i, a, 0, "count");
                int c = 0;
                for (PyObj o : d.items) if (i.equal(o, v)) c++;
                return new PyInt(c);
            });
            case "remove": return m(name, (i, a, k, l) -> {
                PyObj v = reqArg(i, a, 0, "remove");
                for (PyObj o : new ArrayList<>(d.items)) if (i.equal(o, v)) { d.items.remove(o); return PyNone.INSTANCE; }
                throw i.valueError("deque.remove(x): x not in deque");
            });
            case "reverse": return m(name, (i, a, k, l) -> {
                List<PyObj> list = new ArrayList<>(d.items);
                java.util.Collections.reverse(list);
                d.items.clear();
                d.items.addAll(list);
                return PyNone.INSTANCE;
            });
            case "maxlen": return new PyInt(d.maxlen);
            case "__len__": return m(name, (i, a, k, l) -> new PyInt(d.items.size()));
            case "__iter__": return m(name, (i, a, k, l) -> new PyIterObject("iterator", d.pyIter(i)));
            case "__getitem__": return m(name, (i, a, k, l) -> d.pyGetItem(reqArg(i, a, 0, "__getitem__"), i));
            default: return null;
        }
    }

    private static void addDeque(PyDeque d, PyObj o, boolean left) {
        if (d.maxlen >= 0 && d.items.size() >= d.maxlen) {
            if (left) d.items.pollLast(); else d.items.pollFirst();
        }
        if (left) d.items.addFirst(o); else d.items.addLast(o);
    }

    private static PyObj counterMethod(PyInterpreter in, PyCounter c, String name) {
        if (name.equals("most_common")) return m(name, (i, a, k, l) -> {
            List<Map.Entry<PyObj, PyObj>> list = new ArrayList<>(c.map.entrySet());
            list.sort((x, y) -> PyRuntime.toBigInt(y.getValue(), i).compareTo(PyRuntime.toBigInt(x.getValue(), i)));
            int n = a.isEmpty() || a.get(0) instanceof PyNone ? list.size() : PyRuntime.toBigInt(a.get(0), i).intValue();
            List<PyObj> out = new ArrayList<>();
            for (int idx = 0; idx < Math.min(n, list.size()); idx++) {
                out.add(new PyTuple(List.of(list.get(idx).getKey(), list.get(idx).getValue())));
            }
            return new PyList(out);
        });
        if (name.equals("elements")) return m(name, (i, a, k, l) -> {
            List<PyObj> out = new ArrayList<>();
            for (Map.Entry<PyObj, PyObj> e : c.map.entrySet()) {
                int count = PyRuntime.toBigInt(e.getValue(), i).intValue();
                for (int n = 0; n < count; n++) out.add(e.getKey());
            }
            final java.util.Iterator<PyObj> it = out.iterator();
            return new PyIterObject("iterator", ii -> {
                if (!it.hasNext()) throw ii.stopIteration();
                return it.next();
            });
        });
        if (name.equals("total")) return m(name, (i, a, k, l) -> {
            BigInteger sum = BigInteger.ZERO;
            for (PyObj v : c.map.values()) if (PyRuntime.isInteger(v)) sum = sum.add(PyRuntime.toBigInt(v, i));
            return new PyInt(sum);
        });
        if (name.equals("update") || name.equals("subtract")) {
            int sign = name.equals("update") ? 1 : -1;
            return m(name, (i, a, k, l) -> {
                if (a.isEmpty()) return PyNone.INSTANCE;
                PyObj src = a.get(0);
                if (src instanceof PyDict d) {
                    for (Map.Entry<PyObj, PyObj> e : d.map.entrySet()) {
                        BigInteger cur = c.map.containsKey(e.getKey()) ? PyRuntime.toBigInt(c.map.get(e.getKey()), i) : BigInteger.ZERO;
                        c.map.put(e.getKey(), new PyInt(cur.add(PyRuntime.toBigInt(e.getValue(), i).multiply(BigInteger.valueOf(sign)))));
                    }
                } else {
                    for (PyObj item : i.toList(src)) {
                        BigInteger cur = c.map.containsKey(item) ? PyRuntime.toBigInt(c.map.get(item), i) : BigInteger.ZERO;
                        c.map.put(item, new PyInt(cur.add(BigInteger.valueOf(sign))));
                    }
                }
                return PyNone.INSTANCE;
            });
        }
        return null;
    }
}
