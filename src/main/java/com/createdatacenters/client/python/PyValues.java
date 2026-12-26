package com.createdatacenters.client.python;

import com.createdatacenters.client.python.PyAst.Params;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Runtime value classes for the DCOS Python interpreter (package-private). */

final class PyNone extends PyObj {
    static final PyNone INSTANCE = new PyNone();

    private PyNone() {}

    @Override public String pyRepr() { return "None"; }
    @Override public boolean truthy() { return false; }
    @Override public int pyHash() { return 0x4e6f6e65; }
    @Override public boolean pyEquals(PyObj other) { return other instanceof PyNone; }
    @Override public String typeName() { return "NoneType"; }
}

final class PyNotImplemented extends PyObj {
    static final PyNotImplemented INSTANCE = new PyNotImplemented();

    @Override public String pyRepr() { return "NotImplemented"; }
    @Override public boolean truthy() { return true; }
    @Override public boolean pyEquals(PyObj other) { return other instanceof PyNotImplemented; }
    @Override public String typeName() { return "NotImplementedType"; }
}

final class PyEllipsis extends PyObj {
    static final PyEllipsis INSTANCE = new PyEllipsis();

    @Override public String pyRepr() { return "Ellipsis"; }
    @Override public boolean pyEquals(PyObj other) { return other instanceof PyEllipsis; }
    @Override public String typeName() { return "ellipsis"; }
}

final class PyBool extends PyObj {
    static final PyBool TRUE = new PyBool(true);
    static final PyBool FALSE = new PyBool(false);
    final boolean value;

    private PyBool(boolean value) {
        this.value = value;
    }

    static PyBool of(boolean b) {
        return b ? TRUE : FALSE;
    }

    @Override public String pyRepr() { return value ? "True" : "False"; }
    @Override public boolean truthy() { return value; }
    @Override public int pyHash() { return value ? 1 : 0; }
    @Override public boolean pyEquals(PyObj other) {
        if (other instanceof PyBool b) return value == b.value;
        if (other instanceof PyInt i) return i.value.equals(value ? BigInteger.ONE : BigInteger.ZERO);
        if (other instanceof PyFloat f) return f.value == (value ? 1.0 : 0.0);
        return false;
    }
    @Override public String typeName() { return "bool"; }
}

final class PyInt extends PyObj {
    final BigInteger value;

    PyInt(BigInteger value) {
        this.value = value;
    }

    PyInt(long v) {
        this.value = BigInteger.valueOf(v);
    }

    @Override public String pyRepr() { return value.toString(); }
    @Override public boolean truthy() { return !value.equals(BigInteger.ZERO); }
    @Override public int pyHash() { return PyRuntime.intHash(value); }
    @Override public boolean pyEquals(PyObj other) {
        if (other instanceof PyInt i) return value.equals(i.value);
        if (other instanceof PyBool b) return value.equals(b.value ? BigInteger.ONE : BigInteger.ZERO);
        if (other instanceof PyFloat f) return PyRuntime.numericEquals(value, f.value);
        return false;
    }
    @Override public String typeName() { return "int"; }
    @Override public int pyLen(PyInterpreter in) { throw in.typeError("object of type 'int' has no len()"); }
}

final class PyFloat extends PyObj {
    final double value;

    PyFloat(double value) {
        this.value = value;
    }

    @Override public String pyRepr() { return PyRuntime.floatRepr(value); }
    @Override public boolean truthy() { return value != 0.0 && !Double.isNaN(value); }
    @Override public int pyHash() { return PyRuntime.floatHash(value); }
    @Override public boolean pyEquals(PyObj other) {
        if (other instanceof PyFloat f) return value == f.value;
        if (other instanceof PyInt i) return PyRuntime.numericEquals(i.value, value);
        if (other instanceof PyBool b) return value == (b.value ? 1.0 : 0.0);
        return false;
    }
    @Override public String typeName() { return "float"; }
}

final class PyComplex extends PyObj {
    final double real;
    final double imag;

    PyComplex(double real, double imag) {
        this.real = real;
        this.imag = imag;
    }

    @Override public String pyRepr() {
        if (real == 0.0) return PyRuntime.floatRepr(imag) + "j";
        String sign = imag < 0 || (imag == 0 && 1 / imag < 0) ? "" : "+";
        return "(" + PyRuntime.floatRepr(real) + sign + PyRuntime.floatRepr(imag) + "j)";
    }
    @Override public boolean truthy() { return real != 0.0 || imag != 0.0; }
    @Override public int pyHash() { return Double.hashCode(real) * 31 + Double.hashCode(imag); }
    @Override public boolean pyEquals(PyObj other) {
        if (other instanceof PyComplex c) return real == c.real && imag == c.imag;
        if (other instanceof PyInt i) return imag == 0 && PyRuntime.numericEquals(i.value, real);
        if (other instanceof PyFloat f) return imag == 0 && real == f.value;
        if (other instanceof PyBool b) return imag == 0 && real == (b.value ? 1.0 : 0.0);
        return false;
    }
    @Override public String typeName() { return "complex"; }
}

final class PyStr extends PyObj {
    final String value;

    PyStr(String value) {
        this.value = value;
    }

    @Override public String pyRepr() { return PyRuntime.strRepr(value); }
    @Override public String pyStr() { return value; }
    @Override public boolean truthy() { return !value.isEmpty(); }
    @Override public int pyHash() { return PyRuntime.strHash(value); }
    @Override public boolean pyEquals(PyObj other) { return other instanceof PyStr s && value.equals(s.value); }
    @Override public String typeName() { return "str"; }
    @Override public int pyLen(PyInterpreter in) { return value.length(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final int[] i = {0};
        return interp -> {
            if (i[0] >= value.length()) throw interp.stopIteration();
            return new PyStr(String.valueOf(value.charAt(i[0]++)));
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, value.length(), in);
            StringBuilder sb = new StringBuilder();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) sb.append(value.charAt(i));
            return new PyStr(sb.toString());
        }
        int idx = PyRuntime.normalizeIndex(key, value.length(), in);
        return new PyStr(String.valueOf(value.charAt(idx)));
    }

    @Override public boolean pyContains(PyObj item, PyInterpreter in) {
        if (item instanceof PyStr s) return value.contains(s.value);
        throw in.typeError("'in <string>' requires string as left operand, not " + item.typeName());
    }
}

final class PyBytes extends PyObj {
    final byte[] value;

    PyBytes(byte[] value) {
        this.value = value;
    }

    @Override public String pyRepr() { return PyRuntime.bytesRepr(value); }
    @Override public String pyStr() { return PyRuntime.bytesRepr(value); }
    @Override public boolean truthy() { return value.length > 0; }
    @Override public int pyHash() {
        int h = 1;
        for (byte b : value) h = 31 * h + b;
        return h;
    }
    @Override public boolean pyEquals(PyObj other) { return other instanceof PyBytes b && Arrays.equals(value, b.value); }
    @Override public String typeName() { return "bytes"; }
    @Override public int pyLen(PyInterpreter in) { return value.length; }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final int[] i = {0};
        return interp -> {
            if (i[0] >= value.length) throw interp.stopIteration();
            return new PyInt(value[i[0]++] & 0xFF);
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, value.length, in);
            List<Byte> out = new ArrayList<>();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(value[i]);
            byte[] b = new byte[out.size()];
            for (int i = 0; i < b.length; i++) b[i] = out.get(i);
            return new PyBytes(b);
        }
        int idx = PyRuntime.normalizeIndex(key, value.length, in);
        return new PyInt(value[idx] & 0xFF);
    }
}

final class PyList extends PyObj {
    final ArrayList<PyObj> items;

    PyList() {
        this.items = new ArrayList<>();
    }

    PyList(List<PyObj> items) {
        this.items = new ArrayList<>(items);
    }

    @Override public String pyRepr() { return PyFormat.repr(this, PyRuntime.current()); }
    @Override public boolean truthy() { return !items.isEmpty(); }
    @Override public String typeName() { return "list"; }
    @Override public int pyLen(PyInterpreter in) { return items.size(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final int[] i = {0};
        return interp -> {
            if (i[0] >= items.size()) throw interp.stopIteration();
            return items.get(i[0]++);
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, items.size(), in);
            List<PyObj> out = new ArrayList<>();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(items.get(i));
            return new PyList(out);
        }
        int idx = PyRuntime.normalizeIndex(key, items.size(), in);
        return items.get(idx);
    }

    @Override public void pySetItem(PyObj key, PyObj value, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, items.size(), in);
            List<PyObj> repl = new ArrayList<>(PyRuntime.iterToList(value, in));
            List<PyObj> out = new ArrayList<>();
            if (r[2] > 0) {
                for (int i = 0; i < r[0]; i++) out.add(items.get(i));
                out.addAll(repl);
                for (int i = r[1]; i < items.size(); i++) out.add(items.get(i));
            } else {
                // extended slice with negative step
                int start = r[0], stop = r[1], step = r[2];
                int count = 0;
                for (int i = start; i > stop; i += step) {
                    if (count < repl.size()) items.set(i, repl.get(count));
                    count++;
                }
                if (repl.size() != count) throw in.valueError("attempt to assign sequence of size " + repl.size() + " to extended slice of size " + count);
                return;
            }
            items.clear();
            items.addAll(out);
            return;
        }
        int idx = PyRuntime.normalizeIndex(key, items.size(), in);
        items.set(idx, value);
    }

    @Override public void pyDelItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, items.size(), in);
            List<Integer> del = new ArrayList<>();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) del.add(i);
            del.sort((a, b) -> Integer.compare(b, a));
            for (int i : del) items.remove(i);
            return;
        }
        int idx = PyRuntime.normalizeIndex(key, items.size(), in);
        items.remove(idx);
    }
}

/** Marker used when list slice assignment has an iterable helper. */
interface PyIterableHelper {
    List<PyObj> toList(PyInterpreter in);
}

final class PyTuple extends PyObj {
    final List<PyObj> items;

    PyTuple(List<PyObj> items) {
        this.items = List.copyOf(items);
    }

    @Override public String pyRepr() { return PyFormat.repr(this, PyRuntime.current()); }
    @Override public boolean truthy() { return !items.isEmpty(); }
    @Override public int pyHash() {
        int h = 0x345678;
        for (PyObj o : items) h = 1000003 * h + o.hashCode();
        return h;
    }
    @Override public boolean pyEquals(PyObj other) {
        if (!(other instanceof PyTuple t) || t.items.size() != items.size()) return false;
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).pyEquals(t.items.get(i))) return false;
        }
        return true;
    }
    @Override public String typeName() { return "tuple"; }
    @Override public int pyLen(PyInterpreter in) { return items.size(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final int[] i = {0};
        return interp -> {
            if (i[0] >= items.size()) throw interp.stopIteration();
            return items.get(i[0]++);
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, items.size(), in);
            List<PyObj> out = new ArrayList<>();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(items.get(i));
            return new PyTuple(out);
        }
        int idx = PyRuntime.normalizeIndex(key, items.size(), in);
        return items.get(idx);
    }
}

class PyDict extends PyObj {
    final LinkedHashMap<PyObj, PyObj> map = new LinkedHashMap<>();

    PyObj rawGet(PyObj key) {
        return map.get(key);
    }

    void rawPut(PyObj key, PyObj value) {
        map.put(key, value);
    }

    @Override public String pyRepr() { return PyFormat.repr(this, PyRuntime.current()); }
    @Override public boolean truthy() { return !map.isEmpty(); }
    @Override public String typeName() { return "dict"; }
    @Override public int pyLen(PyInterpreter in) { return map.size(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final java.util.Iterator<PyObj> it = map.keySet().iterator();
        return interp -> {
            if (!it.hasNext()) throw interp.stopIteration();
            return it.next();
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        in.hash(key);
        if (!map.containsKey(key)) throw in.keyError(key);
        return map.get(key);
    }

    @Override public void pySetItem(PyObj key, PyObj value, PyInterpreter in) {
        in.hash(key);
        map.put(key, value);
    }

    @Override public void pyDelItem(PyObj key, PyInterpreter in) {
        in.hash(key);
        if (!map.containsKey(key)) throw in.keyError(key);
        map.remove(key);
    }

    @Override public boolean pyContains(PyObj key, PyInterpreter in) {
        in.hash(key);
        return map.containsKey(key);
    }
}

final class PySet extends PyObj {
    final LinkedHashSet<PyObj> items = new LinkedHashSet<>();

    PySet() {}

    PySet(java.util.Collection<PyObj> c) {
        items.addAll(c);
    }

    boolean add(PyObj o, PyInterpreter in) {
        in.hash(o);
        return items.add(o);
    }

    @Override public String pyRepr() { return PyFormat.repr(this, PyRuntime.current()); }
    @Override public boolean truthy() { return !items.isEmpty(); }
    @Override public String typeName() { return "set"; }
    @Override public int pyLen(PyInterpreter in) { return items.size(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final java.util.Iterator<PyObj> it = items.iterator();
        return interp -> {
            if (!it.hasNext()) throw interp.stopIteration();
            return it.next();
        };
    }

    @Override public boolean pyContains(PyObj item, PyInterpreter in) {
        in.hash(item);
        return items.contains(item);
    }
}

final class PyFrozenSet extends PyObj {
    final Set<PyObj> items;

    PyFrozenSet(java.util.Collection<PyObj> c) {
        this.items = new LinkedHashSet<>(c);
    }

    @Override public String pyRepr() { return PyFormat.repr(this, PyRuntime.current()); }
    @Override public boolean truthy() { return !items.isEmpty(); }
    @Override public int pyHash() {
        int h = 0;
        for (PyObj o : items) h ^= o.hashCode();
        return h;
    }
    @Override public boolean pyEquals(PyObj other) {
        if (other instanceof PyFrozenSet f) return items.equals(f.items);
        if (other instanceof PySet s) return items.equals(s.items);
        return false;
    }
    @Override public String typeName() { return "frozenset"; }
    @Override public int pyLen(PyInterpreter in) { return items.size(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final java.util.Iterator<PyObj> it = items.iterator();
        return interp -> {
            if (!it.hasNext()) throw interp.stopIteration();
            return it.next();
        };
    }

    @Override public boolean pyContains(PyObj item, PyInterpreter in) {
        in.hash(item);
        return items.contains(item);
    }
}

final class PyRange extends PyObj {
    final BigInteger start;
    final BigInteger stop;
    final BigInteger step;

    PyRange(BigInteger start, BigInteger stop, BigInteger step) {
        this.start = start;
        this.stop = stop;
        this.step = step;
    }

    public BigInteger bigLength() { return lengthBig(); }

    private BigInteger lengthBig() {
        if (step.signum() > 0) {
            if (start.compareTo(stop) >= 0) return BigInteger.ZERO;
            return stop.subtract(start).add(step).subtract(BigInteger.ONE).divide(step);
        } else {
            if (start.compareTo(stop) <= 0) return BigInteger.ZERO;
            return start.subtract(stop).add(step.negate()).subtract(BigInteger.ONE).divide(step.negate());
        }
    }

    @Override public String pyRepr() {
        if (step.equals(BigInteger.ONE)) return "range(" + start + ", " + stop + ")";
        return "range(" + start + ", " + stop + ", " + step + ")";
    }
    @Override public boolean truthy() { return lengthBig().signum() > 0; }
    @Override public String typeName() { return "range"; }
    @Override public int pyLen(PyInterpreter in) {
        BigInteger n = lengthBig();
        if (n.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) throw in.throwError("OverflowError", "Python int too large to convert to C ssize_t");
        return n.intValue();
    }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final BigInteger[] cur = {start};
        return interp -> {
            boolean has = step.signum() > 0 ? cur[0].compareTo(stop) < 0 : cur[0].compareTo(stop) > 0;
            if (!has) throw interp.stopIteration();
            BigInteger v = cur[0];
            cur[0] = cur[0].add(step);
            return new PyInt(v);
        };
    }

    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        BigInteger len = lengthBig();
        if (key instanceof PySlice sl) {
            int[] r = PyRuntime.sliceIndices(sl, len.intValue(), in);
            int count = 0;
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) count++;
            if (count == 0) return new PyRange(BigInteger.ZERO, BigInteger.ZERO, BigInteger.ONE);
            BigInteger first = start.add(step.multiply(BigInteger.valueOf(r[0])));
            BigInteger newStep = step.multiply(BigInteger.valueOf(r[2]));
            return new PyRange(first, first.add(newStep.multiply(BigInteger.valueOf(count))), newStep);
        }
        BigInteger idx = PyRuntime.toBigInt(key, in);
        if (idx.signum() < 0) idx = idx.add(len);
        if (idx.signum() < 0 || idx.compareTo(len) >= 0) throw in.indexError("range object index out of range");
        return new PyInt(start.add(step.multiply(idx)));
    }

    @Override public boolean pyContains(PyObj item, PyInterpreter in) {
        if (!PyRuntime.isInteger(item)) return false;
        BigInteger v = PyRuntime.toBigInt(item, in);
        BigInteger d = v.subtract(start);
        if (step.signum() > 0) {
            if (v.compareTo(start) < 0 || v.compareTo(stop) >= 0) return false;
        } else {
            if (v.compareTo(start) > 0 || v.compareTo(stop) <= 0) return false;
        }
        return d.mod(step.abs()).signum() == 0;
    }
}

final class PySlice extends PyObj {
    final PyObj lower;
    final PyObj upper;
    final PyObj step;

    PySlice(PyObj lower, PyObj upper, PyObj step) {
        this.lower = lower;
        this.upper = upper;
        this.step = step;
    }

    @Override public String pyRepr() {
        return "slice(" + (lower == null ? "None" : lower.pyRepr()) + ", "
                + (upper == null ? "None" : upper.pyRepr()) + ", "
                + (step == null ? "None" : step.pyRepr()) + ")";
    }
    @Override public String typeName() { return "slice"; }
}

class PyTypeObj extends PyObj {
    final String name;
    final List<PyObj> bases;
    final Map<String, PyObj> dict = new LinkedHashMap<>();
    boolean exceptionFlag;
    String moduleName = "builtins";

    PyTypeObj(String name, List<PyObj> bases) {
        this.name = name;
        this.bases = bases;
    }

    PyObj lookupInClass(String attr) {
        if (dict.containsKey(attr)) return dict.get(attr);
        for (PyObj b : bases) {
            if (b instanceof PyTypeObj t) {
                PyObj v = t.lookupInClass(attr);
                if (v != null) return v;
            }
        }
        return null;
    }

    boolean isSubclassOf(PyTypeObj other) {
        if (this == other) return true;
        for (PyObj b : bases) {
            if (b instanceof PyTypeObj t && t.isSubclassOf(other)) return true;
        }
        return false;
    }

    @Override public String typeName() { return "type"; }
    @Override public boolean pyEquals(PyObj other) { return this == other; }
    @Override public int pyHash() { return System.identityHashCode(this); }
}

final class PyBuiltinType extends PyTypeObj {
    PyBuiltinType(String name, boolean exception) {
        super(name, new ArrayList<>());
        this.exceptionFlag = exception;
    }

    @Override public String pyRepr() { return "<class 'builtins." + name + "'>"; }
    @Override public String pyStr() { return pyRepr(); }
}

final class PyClass extends PyTypeObj {
    PyClass(String name, List<PyObj> bases) {
        super(name, bases);
        boolean exc = false;
        for (PyObj b : bases) {
            if (b instanceof PyTypeObj t && t.exceptionFlag) exc = true;
        }
        this.exceptionFlag = exc;
    }

    @Override public String pyRepr() { return "<class '" + moduleName + "." + name + "'>"; }
    @Override public String pyStr() { return pyRepr(); }
}

final class PyInstance extends PyObj {
    final PyTypeObj cls;
    final Map<String, PyObj> fields = new LinkedHashMap<>();

    PyInstance(PyTypeObj cls) {
        this.cls = cls;
    }

    @Override public String pyRepr() {
        PyInterpreter in = PyRuntime.current();
        if (in != null) return in.defaultRepr(this);
        return defaultRepr();
    }

    String defaultRepr() {
        return "<" + cls.moduleName + "." + cls.name + " object at 0x" + Integer.toHexString(System.identityHashCode(this)) + ">";
    }

    @Override public boolean truthy() {
        PyInterpreter in = PyRuntime.current();
        if (in != null) return in.truthy(this);
        return true;
    }

    @Override public String typeName() { return cls.name; }

    @Override
    public boolean pyEquals(PyObj other) {
        if (this == other) return true;
        PyInterpreter in = PyRuntime.current();
        if (in != null) {
            PyInterpreter.Found f = in.findClassAttr(cls, "__eq__");
            if (f != null) {
                PyObj res = in.call(in.bindDescriptor(f, this, cls), java.util.List.of(other), new LinkedHashMap<>(), 0);
                if (!(res instanceof PyNotImplemented)) return in.truthy(res);
                return false;
            }
        }
        return false;
    }

    @Override
    public int pyHash() {
        PyInterpreter in = PyRuntime.current();
        if (in != null) {
            PyInterpreter.Found f = in.findClassAttr(cls, "__hash__");
            if (f != null) {
                if (f.value() instanceof PyNone) throw in.typeError("unhashable type: '" + cls.name + "'");
                PyObj res = in.call(in.bindDescriptor(f, this, cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
                return PyRuntime.toBigInt(res, in).intValue();
            }
            if (in.findClassAttr(cls, "__eq__") != null) {
                throw in.typeError("unhashable type: '" + cls.name + "'");
            }
        }
        return System.identityHashCode(this);
    }
}

final class PyModule extends PyObj {
    final String name;
    final Map<String, PyObj> attrs = new LinkedHashMap<>();

    PyModule(String name) {
        this.name = name;
    }

    @Override public String pyRepr() { return "<module '" + name + "'>"; }
    @Override public boolean truthy() { return true; }
    @Override public String typeName() { return "module"; }
}

final class PyFunction extends PyObj {
    final String name;
    final String file;
    final Params params;
    final List<PyAst.Stmt> body;
    final PyAst.Expr lambdaBody;
    final PyScope closure;
    final List<PyObj> defaults;
    final Map<String, PyObj> kwDefaults;
    final boolean generator;
    final String docstring;
    final String moduleName;

    PyFunction(String name, String file, Params params, List<PyAst.Stmt> body, PyAst.Expr lambdaBody,
               PyScope closure, List<PyObj> defaults, Map<String, PyObj> kwDefaults, boolean generator,
               String docstring, String moduleName) {
        this.name = name;
        this.file = file;
        this.params = params;
        this.body = body;
        this.lambdaBody = lambdaBody;
        this.closure = closure;
        this.defaults = defaults;
        this.kwDefaults = kwDefaults;
        this.generator = generator;
        this.docstring = docstring;
        this.moduleName = moduleName;
    }

    @Override public String pyRepr() {
        return "<function " + name + " at 0x" + Integer.toHexString(System.identityHashCode(this)) + ">";
    }
    @Override public String typeName() { return "function"; }
}

@FunctionalInterface
interface PyNative {
    PyObj call(PyInterpreter in, List<PyObj> args, Map<String, PyObj> kwargs, int line);
}

final class PyNativeFunction extends PyObj {
    final String name;
    final PyNative fn;

    PyNativeFunction(String name, PyNative fn) {
        this.name = name;
        this.fn = fn;
    }

    @Override public String pyRepr() { return "<built-in function " + name + ">"; }
    @Override public String typeName() { return "builtin_function_or_method"; }
}

final class PyBoundMethod extends PyObj {
    final PyObj self;
    final PyObj func;
    final PyTypeObj ownerClass;

    PyBoundMethod(PyObj self, PyObj func) {
        this(self, func, self instanceof PyInstance inst ? inst.cls : null);
    }

    PyBoundMethod(PyObj self, PyObj func, PyTypeObj ownerClass) {
        this.self = self;
        this.func = func;
        this.ownerClass = ownerClass;
    }

    @Override public String pyRepr() {
        String fname = func instanceof PyFunction f ? f.name : (func instanceof PyNativeFunction n ? n.name : "method");
        String cname = self instanceof PyInstance inst ? inst.cls.name : self.typeName();
        return "<bound method " + cname + "." + fname + " of " + self.pyRepr() + ">";
    }
    @Override public String typeName() { return "method"; }
}

final class PyProperty extends PyObj {
    final PyObj fget;
    final PyObj fset;
    final PyObj fdel;

    PyProperty(PyObj fget, PyObj fset, PyObj fdel) {
        this.fget = fget;
        this.fset = fset;
        this.fdel = fdel;
    }

    @Override public String typeName() { return "property"; }
    @Override public String pyRepr() { return "<property object at 0x" + Integer.toHexString(System.identityHashCode(this)) + ">"; }
}

final class PyStaticMethod extends PyObj {
    final PyObj func;

    PyStaticMethod(PyObj func) {
        this.func = func;
    }

    @Override public String typeName() { return "staticmethod"; }
}

final class PyClassMethod extends PyObj {
    final PyObj func;

    PyClassMethod(PyObj func) {
        this.func = func;
    }

    @Override public String typeName() { return "classmethod"; }
}

final class PySuper extends PyObj {
    final PyObj self;
    final PyTypeObj startClass;

    PySuper(PyObj self, PyTypeObj startClass) {
        this.self = self;
        this.startClass = startClass;
    }

    @Override public String typeName() { return "super"; }
}

final class PyView extends PyObj {
    final PyDict dict;
    final int kind; // 0 keys, 1 values, 2 items

    PyView(PyDict dict, int kind) {
        this.dict = dict;
        this.kind = kind;
    }

    @Override public int pyLen(PyInterpreter in) { return dict.map.size(); }
    @Override public boolean truthy() { return !dict.map.isEmpty(); }

    @Override public PyIterator pyIter(PyInterpreter in) {
        final java.util.Iterator<Map.Entry<PyObj, PyObj>> it = dict.map.entrySet().iterator();
        return interp -> {
            if (!it.hasNext()) throw interp.stopIteration();
            Map.Entry<PyObj, PyObj> e = it.next();
            return switch (kind) {
                case 0 -> e.getKey();
                case 1 -> e.getValue();
                default -> new PyTuple(List.of(e.getKey(), e.getValue()));
            };
        };
    }

    @Override public boolean pyContains(PyObj item, PyInterpreter in) {
        if (kind == 0) return dict.map.containsKey(item);
        if (kind == 1) return dict.map.containsValue(item);
        if (item instanceof PyTuple t && t.items.size() == 2) {
            PyObj v = dict.map.get(t.items.get(0));
            return v != null && v.equals(t.items.get(1));
        }
        return false;
    }

    @Override public String pyRepr() {
        String n = kind == 0 ? "dict_keys" : kind == 1 ? "dict_values" : "dict_items";
        StringBuilder sb = new StringBuilder(n).append("([");
        boolean first = true;
        for (Map.Entry<PyObj, PyObj> e : dict.map.entrySet()) {
            if (!first) sb.append(", ");
            first = false;
            if (kind == 0) sb.append(e.getKey().pyRepr());
            else if (kind == 1) sb.append(e.getValue().pyRepr());
            else sb.append('(').append(e.getKey().pyRepr()).append(", ").append(e.getValue().pyRepr()).append(')');
        }
        return sb.append("])").toString();
    }

    @Override public String typeName() {
        return kind == 0 ? "dict_keys" : kind == 1 ? "dict_values" : "dict_items";
    }
}

/** Text/binary file object backed by the DCOS in-memory filesystem. */
final class PyFile extends PyObj {
    final String path;
    final String mode;
    final boolean binary;
    final boolean readable;
    final boolean writable;
    final boolean append;
    final StringBuilder buffer;
    int pos;
    boolean closed;
    boolean dirty;

    PyFile(String path, String mode, String initialContent) {
        this.path = path;
        this.mode = mode;
        this.binary = mode.contains("b");
        this.readable = mode.contains("r") || mode.contains("+");
        this.writable = mode.contains("w") || mode.contains("a") || mode.contains("x") || mode.contains("+");
        this.append = mode.contains("a");
        if (mode.contains("w")) {
            this.buffer = new StringBuilder();
            this.dirty = true;
        } else {
            this.buffer = new StringBuilder(initialContent == null ? "" : initialContent);
        }
        this.pos = this.append ? this.buffer.length() : 0;
    }

    @Override public String pyRepr() {
        return "<" + (binary ? "binary" : "text") + " file " + path + ">";
    }
    @Override public String typeName() { return "TextIOWrapper"; }
    @Override public boolean truthy() { return true; }
    @Override public int pyLen(PyInterpreter in) { throw in.typeError("object of type 'TextIOWrapper' has no len()"); }
}

final class PyGenerator extends PyObj implements PyIterableHelper {
    private static final Object RESUME = new Object();
    private static final Object CLOSE = new Object();
    private static final Object INIT = new Object();

    private static final class Yielded {
        final PyObj value;
        Yielded(PyObj value) { this.value = value; }
    }

    private static final class Done {
        final PyObj value;
        Done(PyObj value) { this.value = value; }
    }

    private static final class Failed {
        final PyRaise error;
        Failed(PyRaise error) { this.error = error; }
    }

    private final PyInterpreter in;
    private final String name;
    private final Runnable body;
    private final java.util.concurrent.BlockingQueue<Object> toGen = new java.util.concurrent.LinkedBlockingQueue<>();
    private final java.util.concurrent.BlockingQueue<Object> fromGen = new java.util.concurrent.LinkedBlockingQueue<>();
    private Thread thread;
    private boolean started;
    private boolean finished;
    private PyObj stopValue;
    private boolean closedRequested;

    PyGenerator(PyInterpreter in, String name, Runnable body) {
        this.in = in;
        this.name = name;
        this.body = body;
    }

    static final class GeneratorExitSignal extends RuntimeException {}

    PyObj sendFromGenerator(PyObj value) {
        fromGen.offer(new Yielded(value == null ? PyNone.INSTANCE : value));
        Object msg = null;
        try {
            msg = toGen.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GeneratorExitSignal();
        }
        if (msg == CLOSE) throw new GeneratorExitSignal();
        if (msg instanceof PyRaise r) throw r;
        if (msg instanceof PyObj o) return o;
        return PyNone.INSTANCE;
    }

    private void producerRun() {
        PyInterpreter prev = PyRuntime.current();
        PyRuntime.setCurrent(in);
        in.pushGenerator(this);
        try {
            body.run();
            fromGen.offer(new Done(PyNone.INSTANCE));
        } catch (GeneratorExitSignal | PyInterpreter.GeneratorCloseSignal close) {
            fromGen.offer(new Done(PyNone.INSTANCE));
        } catch (PyInterpreter.ReturnSignal ret) {
            fromGen.offer(new Done(ret.value == null ? PyNone.INSTANCE : ret.value));
        } catch (PyRaise e) {
            fromGen.offer(new Failed(e));
        } catch (Throwable t) {
            fromGen.offer(new Failed(in.throwError("RuntimeError", String.valueOf(t))));
        } finally {
            in.popGenerator();
            in.unregisterGenerator(this);
            PyRuntime.setCurrent(prev);
            finished = true;
        }
    }

    private Object exchange(Object msg) {
        if (closedRequested) {
            return new Done(PyNone.INSTANCE);
        }
        if (!started) {
            started = true;
            thread = new Thread(() -> {
                Object init = takeQuiet();
                if (init == CLOSE) {
                    fromGen.offer(new Done(PyNone.INSTANCE));
                    finished = true;
                    return;
                }
                producerRun();
            }, "dcos-generator");
            thread.setDaemon(true);
            thread.start();
            toGen.offer(msg);
        } else {
            toGen.offer(msg);
        }
        try {
            return fromGen.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close();
            throw in.throwError("KeyboardInterrupt", "");
        }
    }

    private Object takeQuiet() {
        try {
            return toGen.take();
        } catch (InterruptedException e) {
            return CLOSE;
        }
    }

    PyObj nextValue(PyInterpreter caller) {
        if (finished) throw caller.stopIteration();
        Object r = exchange(RESUME);
        if (r instanceof Yielded y) return y.value;
        if (r instanceof Done d) {
            finished = true;
            stopValue = d.value;
            throw caller.stopIteration();
        }
        if (r instanceof Failed f) {
            finished = true;
            throw f.error;
        }
        finished = true;
        throw caller.stopIteration();
    }

    PyObj send(PyInterpreter caller, PyObj value) {
        if (finished) throw caller.stopIteration();
        Object r = exchange(value == null ? PyNone.INSTANCE : value);
        if (r instanceof Yielded y) return y.value;
        if (r instanceof Done d) {
            finished = true;
            stopValue = d.value;
            throw caller.stopIteration();
        }
        if (r instanceof Failed f) {
            finished = true;
            throw f.error;
        }
        finished = true;
        throw caller.stopIteration();
    }

    void close() {
        if (closedRequested) return;
        closedRequested = true;
        if (started && !finished) {
            toGen.offer(CLOSE);
            if (thread != null) {
                thread.interrupt();
                try {
                    thread.join(200);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        finished = true;
    }

    @Override public List<PyObj> toList(PyInterpreter interp) {
        List<PyObj> out = new ArrayList<>();
        while (true) {
            try {
                out.add(nextValue(interp));
            } catch (PyRaise e) {
                if (interp.isStopIteration(e.value)) break;
                throw e;
            }
        }
        return out;
    }

    @Override public PyIterator pyIter(PyInterpreter interp) {
        return this::nextValue;
    }

    @Override public String pyRepr() {
        return "<generator object " + name + " at 0x" + Integer.toHexString(System.identityHashCode(this)) + ">";
    }
    @Override public String typeName() { return "generator"; }
}

/** One-shot iterator object returned by iter(), enumerate(), zip(), map(), filter(), reversed(). */
final class PyIterObject extends PyObj {
    final String name;
    final PyIterator iterator;

    PyIterObject(String name, PyIterator iterator) {
        this.name = name;
        this.iterator = iterator;
    }

    @Override public PyIterator pyIter(PyInterpreter in) { return iterator; }
    @Override public String pyRepr() { return "<" + name + " object at 0x" + Integer.toHexString(System.identityHashCode(this)) + ">"; }
    @Override public String typeName() { return name; }
}

/** Result of a range-like lazy iterable used by itertools.count/repeat/cycle. */
final class PyLazyIterable extends PyObj {
    final String name;
    final java.util.function.Supplier<PyIterator> iteratorSupplier;

    PyLazyIterable(String name, java.util.function.Supplier<PyIterator> iteratorSupplier) {
        this.name = name;
        this.iteratorSupplier = iteratorSupplier;
    }

    @Override public PyIterator pyIter(PyInterpreter in) { return iteratorSupplier.get(); }
    @Override public String pyRepr() { return "<" + name + " object>"; }
    @Override public String typeName() { return name; }
}

final class PyCounter extends PyDict {
    @Override public String pyRepr() { return "Counter(" + super.pyRepr() + ")"; }
}

final class PyDefaultDict extends PyDict {
    final PyObj defaultFactory;
    PyDefaultDict(PyObj defaultFactory) { this.defaultFactory = defaultFactory; }
    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        in.hash(key);
        if (map.containsKey(key)) return map.get(key);
        if (defaultFactory == null || defaultFactory instanceof PyNone) throw in.keyError(key);
        PyObj v = in.call(defaultFactory, new ArrayList<>(), new LinkedHashMap<>(), 0);
        map.put(key, v);
        return v;
    }
    @Override public String pyRepr() { return "defaultdict(" + (defaultFactory == null ? "None" : defaultFactory.pyRepr()) + ", " + super.pyRepr() + ")"; }
}

final class PyDeque extends PyObj {
    final java.util.ArrayDeque<PyObj> items = new java.util.ArrayDeque<>();
    final int maxlen;

    PyDeque(int maxlen) { this.maxlen = maxlen; }

    @Override public String pyRepr() { return "deque(" + PyFormat.repr(new PyList(new ArrayList<>(items)), PyRuntime.current()) + ")"; }
    @Override public boolean truthy() { return !items.isEmpty(); }
    @Override public int pyLen(PyInterpreter in) { return items.size(); }
    @Override public String typeName() { return "deque"; }
    @Override public PyIterator pyIter(PyInterpreter in) {
        final java.util.Iterator<PyObj> it = items.iterator();
        return interp -> {
            if (!it.hasNext()) throw interp.stopIteration();
            return it.next();
        };
    }
    @Override public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        if (key instanceof PySlice sl) {
            List<PyObj> list = new ArrayList<>(items);
            int[] r = PyRuntime.sliceIndices(sl, list.size(), in);
            List<PyObj> out = new ArrayList<>();
            for (int i = r[0]; r[2] > 0 ? i < r[1] : i > r[1]; i += r[2]) out.add(list.get(i));
            return new PyList(out);
        }
        List<PyObj> list = new ArrayList<>(items);
        int idx = PyRuntime.normalizeIndex(key, list.size(), in);
        return list.get(idx);
    }
    @Override public void pySetItem(PyObj key, PyObj value, PyInterpreter in) {
        int idx = PyRuntime.normalizeIndex(key, items.size(), in);
        List<PyObj> list = new ArrayList<>(items);
        list.set(idx, value);
        items.clear();
        items.addAll(list);
    }
}

final class PyNamedTupleType extends PyTypeObj {
    final List<String> fields;
    final List<String> defaults;

    PyNamedTupleType(String name, List<String> fields, List<String> defaults) {
        super(name, new ArrayList<>());
        this.fields = fields;
        this.defaults = defaults;
    }

    @Override public String pyRepr() { return "<class 'tuple'>"; }
}

/** Lightweight wrapper used when a builtin module method needs an attribute-like table. */
final class PySimpleObject extends PyObj {
    final String name;
    final Map<String, PyObj> attrs = new LinkedHashMap<>();

    PySimpleObject(String name) {
        this.name = name;
    }

    @Override public String pyRepr() { return "<" + name + ">"; }
    @Override public String typeName() { return name; }
    @Override public PyObj pyGetAttr(String attr, PyInterpreter in) {
        if (attrs.containsKey(attr)) return attrs.get(attr);
        throw in.attributeError(this, attr);
    }
}
