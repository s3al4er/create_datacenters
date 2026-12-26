package com.createdatacenters.client.python;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** repr()/str()/format() implementation shared by the Python runtime. */
final class PyFormat {
    private PyFormat() {}

    private static final ThreadLocal<Set<PyObj>> ACTIVE =
            ThreadLocal.withInitial(() -> Collections.newSetFromMap(new IdentityHashMap<>()));

    static String repr(PyObj o, PyInterpreter in) {
        if (o == null) return "None";
        if (in != null && o instanceof PyInstance inst && hasUserMethod(inst, "__repr__")) {
            PyObj r = in.callMethod(inst, "__repr__", new ArrayList<>(), null, 0);
            if (r instanceof PyStr s) return s.value;
            throw in.typeError("__repr__ returned non-string (type " + r.typeName() + ")");
        }
        if (o instanceof PyInstance inst && inst.cls.exceptionFlag && !hasUserMethod(inst, "__repr__")) {
            return exceptionRepr(inst, in);
        }
        Set<PyObj> active = ACTIVE.get();
        boolean added = !(o instanceof PyStr || o instanceof PyBytes || PyRuntime.isRealNumber(o)
                || o instanceof PyBool || o instanceof PyNone);
        if (added && active.contains(o)) {
            if (o instanceof PyList) return "[...]";
            if (o instanceof PyTuple) return "(...)";
            if (o instanceof PyDict) return "{...}";
            if (o instanceof PySet || o instanceof PyFrozenSet) return "{...}";
            return "...";
        }
        if (added) active.add(o);
        try {
            if (o instanceof PyList l) {
                StringBuilder sb = new StringBuilder("[");
                for (int i = 0; i < l.items.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(repr(l.items.get(i), in));
                }
                return sb.append(']').toString();
            }
            if (o instanceof PyTuple t) {
                StringBuilder sb = new StringBuilder("(");
                for (int i = 0; i < t.items.size(); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(repr(t.items.get(i), in));
                }
                if (t.items.size() == 1) sb.append(',');
                return sb.append(')').toString();
            }
            if (o instanceof PyDict d) {
                StringBuilder sb = new StringBuilder("{");
                boolean first = true;
                for (Map.Entry<PyObj, PyObj> e : d.map.entrySet()) {
                    if (!first) sb.append(", ");
                    first = false;
                    sb.append(repr(e.getKey(), in)).append(": ").append(repr(e.getValue(), in));
                }
                return sb.append('}').toString();
            }
            if (o instanceof PySet s) {
                if (s.items.isEmpty()) return "set()";
                StringBuilder sb = new StringBuilder("{");
                boolean first = true;
                for (PyObj v : s.items) {
                    if (!first) sb.append(", ");
                    first = false;
                    sb.append(repr(v, in));
                }
                return sb.append('}').toString();
            }
            if (o instanceof PyFrozenSet f) {
                if (f.items.isEmpty()) return "frozenset()";
                StringBuilder sb = new StringBuilder("frozenset({");
                boolean first = true;
                for (PyObj v : f.items) {
                    if (!first) sb.append(", ");
                    first = false;
                    sb.append(repr(v, in));
                }
                return sb.append("})").toString();
            }
            if (o instanceof PyInstance inst) {
                return inst.defaultRepr();
            }
            return o.pyRepr();
        } finally {
            if (added) active.remove(o);
        }
    }

    static String str(PyObj o, PyInterpreter in) {
        if (o == null) return "None";
        if (o instanceof PyStr s) return s.value;
        if (o instanceof PyInstance inst) {
            if (hasUserMethod(inst, "__str__")) {
                PyObj r = in.callMethod(inst, "__str__", new ArrayList<>(), null, 0);
                if (r instanceof PyStr s) return s.value;
                throw in.typeError("__str__ returned non-string (type " + r.typeName() + ")");
            }
            if (inst.cls.exceptionFlag) return exceptionString(inst, in);
            if (hasUserMethod(inst, "__repr__")) {
                PyObj r = in.callMethod(inst, "__repr__", new ArrayList<>(), null, 0);
                if (r instanceof PyStr s) return s.value;
            }
            return repr(o, in);
        }
        if (o instanceof PyList || o instanceof PyTuple || o instanceof PyDict
                || o instanceof PySet || o instanceof PyFrozenSet || o instanceof PyModule) {
            return repr(o, in);
        }
        return o.pyStr();
    }

    static boolean hasUserMethod(PyInstance inst, String name) {
        return hasUserMethodIn(inst.cls, name);
    }

    private static boolean hasUserMethodIn(PyTypeObj cls, String name) {
        if (cls == null) return false;
        PyObj v = cls.dict.get(name);
        if (v != null) return v instanceof PyFunction || v instanceof PyNativeFunction;
        for (PyObj b : cls.bases) {
            if (b instanceof PyTypeObj bt && hasUserMethodIn(bt, name)) return true;
        }
        return false;
    }

    static String exceptionArgsString(PyInstance inst, PyInterpreter in) {
        PyObj argsObj = inst.fields.get("args");
        if (argsObj == null) return "";
        List<PyObj> args;
        if (argsObj instanceof PyTuple t) args = t.items;
        else if (argsObj instanceof PyList l) args = l.items;
        else return "";
        if (args.isEmpty()) return "";
        if (args.size() == 1) return str(args.get(0), in);
        return repr(new PyTuple(args), in);
    }

    static String exceptionString(PyInstance inst, PyInterpreter in) {
        return exceptionArgsString(inst, in);
    }

    static String exceptionRepr(PyInstance inst, PyInterpreter in) {
        PyObj argsObj = inst.fields.get("args");
        List<PyObj> args = new ArrayList<>();
        if (argsObj instanceof PyTuple t) args.addAll(t.items);
        else if (argsObj instanceof PyList l) args.addAll(l.items);
        StringBuilder sb = new StringBuilder(inst.cls.name).append('(');
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(repr(args.get(i), in));
        }
        return sb.append(')').toString();
    }

    // --- format() ----------------------------------------------------------------------------

    static String formatValue(PyObj value, String spec, PyInterpreter in) {
        if (in != null && value instanceof PyInstance inst) {
            PyObj fm = inst.cls.lookupInClass("__format__");
            if (fm != null) {
                PyObj r = in.call(fm, List.of(value, new PyStr(spec)), null, 0);
                if (r instanceof PyStr s) return s.value;
            }
        }
        if (spec == null || spec.isEmpty()) return str(value, in);
        int i = 0;
        char fill = ' ';
        char align = 0;
        if (spec.length() >= 2 && "<>=^".indexOf(spec.charAt(1)) >= 0) {
            fill = spec.charAt(0);
            align = spec.charAt(1);
            i = 2;
        } else if ("<>=^".indexOf(spec.charAt(0)) >= 0) {
            align = spec.charAt(0);
            i = 1;
        }
        char sign = 0;
        if (i < spec.length() && "+- ".indexOf(spec.charAt(i)) >= 0) sign = spec.charAt(i++);
        boolean alt = false;
        if (i < spec.length() && spec.charAt(i) == '#') {
            alt = true;
            i++;
        }
        boolean zeroPad = false;
        if (i < spec.length() && spec.charAt(i) == '0') {
            zeroPad = true;
            i++;
        }
        int width = -1;
        int wStart = i;
        while (i < spec.length() && Character.isDigit(spec.charAt(i))) i++;
        if (i > wStart) width = Integer.parseInt(spec.substring(wStart, i));
        char grouping = 0;
        if (i < spec.length() && (spec.charAt(i) == ',' || spec.charAt(i) == '_')) grouping = spec.charAt(i++);
        int precision = -1;
        if (i < spec.length() && spec.charAt(i) == '.') {
            i++;
            int pStart = i;
            while (i < spec.length() && Character.isDigit(spec.charAt(i))) i++;
            if (i == pStart) throw in.valueError("Format specifier missing precision");
            precision = Integer.parseInt(spec.substring(pStart, i));
        }
        char type = i < spec.length() ? spec.charAt(i++) : 0;
        if (i < spec.length()) throw in.valueError("Invalid format specifier '" + spec + "'");

        boolean isText = value instanceof PyStr;
        if (type == 0) type = isText ? 's' : (value instanceof PyInt || value instanceof PyBool ? 'd'
                : value instanceof PyFloat ? 'f' : 's');
        if (type == 's') {
            String s = str(value, in);
            if (precision >= 0) s = s.substring(0, Math.min(s.length(), precision));
            if (align == 0) align = '<';
            return pad(s, width, align, fill);
        }
        if (type == 'c') {
            String s;
            if (value instanceof PyStr str && str.value.length() == 1) s = str.value;
            else if (PyRuntime.isInteger(value)) s = String.valueOf((char) PyRuntime.toBigInt(value, in).intValue());
            else throw in.typeError("format() requires an integer or character");
            if (align == 0) align = '<';
            return pad(s, width, align, fill);
        }
        boolean isIntType = type == 'd' || type == 'b' || type == 'o' || type == 'x' || type == 'X' || type == 'n';
        if (isIntType) {
            BigInteger bi = asInt(value, in);
            boolean neg = bi.signum() < 0;
            BigInteger abs = bi.abs();
            String digits = switch (type) {
                case 'b' -> abs.toString(2);
                case 'o' -> abs.toString(8);
                case 'x' -> abs.toString(16);
                case 'X' -> abs.toString(16).toUpperCase(Locale.ROOT);
                default -> abs.toString(10);
            };
            if (precision >= 0 && digits.length() < precision && type == 'd') {
                digits = "0".repeat(precision - digits.length()) + digits;
            }
            if (grouping != 0) digits = group(digits, grouping, 3);
            String prefix = "";
            if (neg) prefix = "-";
            else if (sign == '+') prefix = "+";
            else if (sign == ' ') prefix = " ";
            if (alt) {
                prefix += switch (type) {
                    case 'b' -> "0b";
                    case 'o' -> "0o";
                    case 'x' -> "0x";
                    case 'X' -> "0X";
                    default -> "";
                };
            }
            String body = prefix + digits;
            if (zeroPad && align == 0) {
                int padCount = width > body.length() ? width - body.length() : 0;
                String z = "0".repeat(padCount);
                if (!prefix.isEmpty() && prefix.charAt(0) != '0') {
                    body = prefix.charAt(0) + z + body.substring(1);
                } else {
                    body = z + body;
                }
                return body;
            }
            if (align == 0) align = '>';
            if (align == '=') {
                int padCount = width > body.length() ? width - body.length() : 0;
                String z = String.valueOf(fill).repeat(padCount);
                if (body.startsWith("-") || body.startsWith("+") || body.startsWith(" ")) {
                    return body.charAt(0) + z + body.substring(1);
                }
                return z + body;
            }
            return pad(body, width, align, fill);
        }
        // float formats
        double d;
        if (value instanceof PyFloat f) d = f.value;
        else if (PyRuntime.isInteger(value)) d = PyRuntime.toBigInt(value, in).doubleValue();
        else throw in.typeError("Unknown format code '" + type + "' for object of type '" + value.typeName() + "'");
        String out;
        int prec = precision >= 0 ? precision : 6;
        switch (type) {
            case 'f', 'F' -> out = String.format(Locale.ROOT, "%." + prec + "f", d);
            case 'e' -> out = normalizeExponent(String.format(Locale.ROOT, "%." + prec + "e", d), false);
            case 'E' -> out = normalizeExponent(String.format(Locale.ROOT, "%." + prec + "e", d), true);
            case 'g', 'G' -> {
                out = String.format(Locale.ROOT, "%." + Math.max(1, prec) + "g", d);
                if (!out.contains("e") && !out.contains("E")) {
                    if (out.contains(".")) {
                        out = out.replaceAll("0+$", "").replaceAll("\\.$", "");
                    }
                    if (type == 'G' && out.contains("e")) out = out.toUpperCase(Locale.ROOT);
                }
                if (out.contains("E")) out = out.replace("E", "E");
            }
            case '%' -> out = String.format(Locale.ROOT, "%." + prec + "f%%", d * 100.0);
            default -> throw in.valueError("Unknown format code '" + type + "' for object of type 'float'");
        }
        boolean neg = out.startsWith("-");
        String absOut = neg ? out.substring(1) : out;
        if (Double.isNaN(d)) {
            neg = false;
            absOut = "nan";
        } else if (Double.isInfinite(d)) {
            absOut = "inf";
        }
        if (type == 'f' || type == 'F' || type == '%') {
            if (grouping != 0) absOut = groupFloat(absOut, grouping);
        }
        String prefix = neg ? "-" : (sign == '+' ? "+" : (sign == ' ' ? " " : ""));
        if (zeroPad && align == 0) {
            int total = prefix.length() + absOut.length();
            int padCount = width > total ? width - total : 0;
            return prefix + "0".repeat(padCount) + absOut;
        }
        if (align == 0) align = '>';
        String body = prefix + absOut;
        if (align == '=') {
            int padCount = width > body.length() ? width - body.length() : 0;
            return prefix + String.valueOf(fill).repeat(padCount) + absOut;
        }
        return pad(body, width, align, fill);
    }

    private static String normalizeExponent(String s, boolean upper) {
        int e = s.indexOf('e');
        if (e < 0) return upper ? s.toUpperCase(Locale.ROOT) : s;
        String mant = s.substring(0, e);
        String exp = s.substring(e + 1);
        char sign = exp.charAt(0);
        String digits = exp.substring(1);
        while (digits.length() < 2) digits = "0" + digits;
        return mant + (upper ? "E" : "e") + sign + digits;
    }

    private static BigInteger asInt(PyObj value, PyInterpreter in) {
        if (value instanceof PyInt i) return i.value;
        if (value instanceof PyBool b) return b.value ? BigInteger.ONE : BigInteger.ZERO;
        if (value instanceof PyFloat f) {
            if (f.value != Math.rint(f.value)) throw in.valueError("Unknown format code 'd' for object of type 'float'");
            return new BigDecimal(f.value).toBigInteger();
        }
        throw in.typeError("Unknown format code 'd' for object of type '" + value.typeName() + "'");
    }

    private static String group(String digits, char sep, int size) {
        StringBuilder sb = new StringBuilder();
        int first = digits.length() % size;
        if (first == 0) first = size;
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0 && (i - first) % size == 0) sb.append(sep);
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }

    private static String groupFloat(String s, char sep) {
        int dot = s.indexOf('.');
        if (dot < 0) return group(s, sep, 3);
        return group(s.substring(0, dot), sep, 3) + s.substring(dot);
    }

    private static String pad(String s, int width, char align, char fill) {
        if (width < 0 || s.length() >= width) return s;
        int count = width - s.length();
        return switch (align) {
            case '<' -> s + String.valueOf(fill).repeat(count);
            case '^' -> {
                int left = count / 2;
                int right = count - left;
                yield String.valueOf(fill).repeat(left) + s + String.valueOf(fill).repeat(right);
            }
            default -> String.valueOf(fill).repeat(count) + s;
        };
    }

    // --- %-formatting ------------------------------------------------------------------------

    static String percentFormat(String fmt, PyObj argsObj, PyInterpreter in) {
        List<PyObj> args;
        PyDict mapping = null;
        if (argsObj instanceof PyTuple t) {
            args = new ArrayList<>(t.items);
        } else if (argsObj instanceof PyDict d) {
            mapping = d;
            args = List.of(argsObj);
        } else {
            args = List.of(argsObj);
        }
        int argIndex = 0;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < fmt.length()) {
            char c = fmt.charAt(i);
            if (c != '%') {
                out.append(c);
                i++;
                continue;
            }
            if (i + 1 >= fmt.length()) throw in.valueError("incomplete format");
            i++;
            if (fmt.charAt(i) == '%') {
                out.append('%');
                i++;
                continue;
            }
            StringBuilder key = null;
            if (fmt.charAt(i) == '(') {
                int close = fmt.indexOf(')', i);
                if (close < 0) throw in.valueError("incomplete format key");
                key = new StringBuilder(fmt.substring(i + 1, close));
                i = close + 1;
            }
            boolean flagMinus = false, flagZero = false, flagPlus = false, flagSpace = false, flagAlt = false;
            while (i < fmt.length() && "#0- +".indexOf(fmt.charAt(i)) >= 0) {
                char f = fmt.charAt(i++);
                switch (f) {
                    case '-' -> flagMinus = true;
                    case '0' -> flagZero = true;
                    case '+' -> flagPlus = true;
                    case ' ' -> flagSpace = true;
                    case '#' -> flagAlt = true;
                }
            }
            int width = -1;
            if (i < fmt.length() && fmt.charAt(i) == '*') {
                i++;
                width = PyRuntime.toBigInt(nextArg(args, mapping, key, in, argIndex++, true), in).intValue();
                if (width < 0) {
                    flagMinus = true;
                    width = -width;
                }
            } else {
                int ws = i;
                while (i < fmt.length() && Character.isDigit(fmt.charAt(i))) i++;
                if (i > ws) width = Integer.parseInt(fmt.substring(ws, i));
            }
            int precision = -1;
            if (i < fmt.length() && fmt.charAt(i) == '.') {
                i++;
                if (i < fmt.length() && fmt.charAt(i) == '*') {
                    i++;
                    precision = PyRuntime.toBigInt(nextArg(args, mapping, key, in, argIndex++, true), in).intValue();
                } else {
                    int ps = i;
                    while (i < fmt.length() && Character.isDigit(fmt.charAt(i))) i++;
                    precision = i > ps ? Integer.parseInt(fmt.substring(ps, i)) : 0;
                }
            }
            while (i < fmt.length() && "hlL".indexOf(fmt.charAt(i)) >= 0) i++;
            if (i >= fmt.length()) throw in.valueError("incomplete format");
            char conv = fmt.charAt(i++);
            PyObj arg = conv == '%' ? null : nextArg(args, mapping, key, in, argIndex++, false);
            String piece;
            switch (conv) {
                case 's' -> {
                    piece = str(arg, in);
                    if (precision >= 0) piece = piece.substring(0, Math.min(piece.length(), precision));
                }
                case 'r' -> {
                    piece = repr(arg, in);
                    if (precision >= 0) piece = piece.substring(0, Math.min(piece.length(), precision));
                }
                case 'a' -> {
                    piece = asciiString(repr(arg, in));
                    if (precision >= 0) piece = piece.substring(0, Math.min(piece.length(), precision));
                }
                case 'd', 'i', 'u' -> piece = formatInt(arg, 10, false, flagPlus, flagSpace, flagAlt, precision, in);
                case 'o' -> piece = formatInt(arg, 8, false, flagPlus, flagSpace, flagAlt, precision, in);
                case 'x' -> piece = formatInt(arg, 16, false, flagPlus, flagSpace, flagAlt, precision, in);
                case 'X' -> piece = formatInt(arg, 16, true, flagPlus, flagSpace, flagAlt, precision, in);
                case 'f', 'F', 'e', 'E', 'g', 'G' -> {
                    double d = PyRuntime.toDouble(arg, in);
                    int prec = precision >= 0 ? precision : 6;
                    String outNum;
                    if (conv == 'f' || conv == 'F') outNum = String.format(Locale.ROOT, "%." + prec + "f", d);
                    else if (conv == 'e' || conv == 'E') outNum = normalizeExponent(String.format(Locale.ROOT, "%." + prec + "e", d), conv == 'E');
                    else {
                        outNum = String.format(Locale.ROOT, "%." + Math.max(1, prec) + "g", d);
                        if (!outNum.contains("e") && !outNum.contains("E") && outNum.contains(".")) {
                            outNum = outNum.replaceAll("0+$", "").replaceAll("\\.$", "");
                        }
                    }
                    if (Double.isNaN(d)) outNum = "nan";
                    else if (Double.isInfinite(d)) outNum = d > 0 ? "inf" : "-inf";
                    if (!outNum.startsWith("-") && !outNum.startsWith("+")) {
                        if (flagPlus) outNum = "+" + outNum;
                        else if (flagSpace) outNum = " " + outNum;
                    }
                    piece = outNum;
                    flagZero = flagZero && Double.isFinite(d);
                }
                case 'c' -> {
                    if (arg instanceof PyStr s && s.value.length() == 1) piece = s.value;
                    else if (PyRuntime.isInteger(arg)) {
                        int cp = PyRuntime.toBigInt(arg, in).intValue();
                        piece = new String(Character.toChars(cp));
                    } else throw in.typeError("%c requires int or char");
                }
                default -> throw in.valueError("unsupported format character '" + conv + "'");
            }
            if (width > piece.length()) {
                if (flagMinus) {
                    piece = piece + " ".repeat(width - piece.length());
                } else if (flagZero && conv != 's' && conv != 'r' && conv != 'a'
                        && !(piece.startsWith("inf") || piece.startsWith("nan") || piece.startsWith("-inf"))) {
                    if (piece.startsWith("-") || piece.startsWith("+") || piece.startsWith(" ")) {
                        piece = piece.charAt(0) + "0".repeat(width - piece.length()) + piece.substring(1);
                    } else {
                        piece = "0".repeat(width - piece.length()) + piece;
                    }
                } else {
                    piece = " ".repeat(width - piece.length()) + piece;
                }
            }
            out.append(piece);
        }
        return out.toString();
    }

    private static PyObj nextArg(List<PyObj> args, PyDict mapping, StringBuilder key, PyInterpreter in,
                                 int index, boolean allowStar) {
        if (key != null) {
            if (mapping == null) throw in.typeError("format requires a mapping");
            PyObj k = new PyStr(key.toString());
            if (!mapping.map.containsKey(k)) throw in.keyError(k);
            return mapping.map.get(k);
        }
        if (mapping != null && args.size() == 1 && args.get(0) == mapping) {
            throw in.typeError("format requires a mapping");
        }
        if (index >= args.size()) throw in.typeError("not enough arguments for format string");
        return args.get(index);
    }

    private static String formatInt(PyObj arg, int radix, boolean upper, boolean plus, boolean space,
                                    boolean alt, int precision, PyInterpreter in) {
        BigInteger bi = asInt(arg, in);
        boolean neg = bi.signum() < 0;
        String digits = bi.abs().toString(radix);
        if (upper) digits = digits.toUpperCase(Locale.ROOT);
        if (precision >= 0 && digits.length() < precision) {
            digits = "0".repeat(precision - digits.length()) + digits;
        }
        String prefix = neg ? "-" : (plus ? "+" : (space ? " " : ""));
        if (alt) {
            if (radix == 8 && !digits.startsWith("0")) prefix += "0";
            else if (radix == 16) prefix += upper ? "0X" : "0x";
        }
        return prefix + digits;
    }

    static String asciiString(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 128) sb.append(c);
            else if (c < 256) sb.append(String.format(Locale.ROOT, "\\x%02x", (int) c));
            else if (c < 65536) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
            else sb.append(String.format(Locale.ROOT, "\\U%08x", (int) c));
        }
        return sb.toString();
    }
}
