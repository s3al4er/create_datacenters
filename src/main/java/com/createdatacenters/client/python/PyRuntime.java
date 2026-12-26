package com.createdatacenters.client.python;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/** Static runtime helpers shared by value classes and the interpreter. */
public final class PyRuntime {
    private static final ThreadLocal<PyInterpreter> CURRENT = new ThreadLocal<>();

    private PyRuntime() {}

    public static PyInterpreter current() {
        return CURRENT.get();
    }

    static void setCurrent(PyInterpreter in) {
        if (in == null) CURRENT.remove();
        else CURRENT.set(in);
    }

    // --- numeric helpers ---------------------------------------------------------------------

    public static boolean isInteger(PyObj o) {
        return o instanceof PyInt || o instanceof PyBool;
    }

    public static boolean isRealNumber(PyObj o) {
        return o instanceof PyInt || o instanceof PyBool || o instanceof PyFloat;
    }

    public static BigInteger toBigInt(PyObj o, PyInterpreter in) {
        if (o instanceof PyInt i) return i.value;
        if (o instanceof PyBool b) return b.value ? BigInteger.ONE : BigInteger.ZERO;
        throw in.typeError("'" + o.typeName() + "' object cannot be interpreted as an integer");
    }

    public static double toDouble(PyObj o, PyInterpreter in) {
        if (o instanceof PyFloat f) return f.value;
        if (o instanceof PyInt i) return i.value.doubleValue();
        if (o instanceof PyBool b) return b.value ? 1.0 : 0.0;
        throw in.typeError("must be real number, not " + o.typeName());
    }

    public static int intHash(BigInteger value) {
        if (value.bitLength() <= 63) return Long.hashCode(value.longValue());
        BigInteger mod = value.mod(BigInteger.valueOf(2305843009213693951L));
        return Long.hashCode(mod.longValue());
    }

    public static int floatHash(double d) {
        if (Double.isFinite(d) && d == Math.rint(d) && Math.abs(d) <= 9.007199254740992E15) {
            return intHash(BigInteger.valueOf((long) d));
        }
        return Double.hashCode(d);
    }

    public static int strHash(String s) {
        int h = s.hashCode();
        return h == -1 ? -2 : h;
    }

    public static boolean numericEquals(BigInteger i, double d) {
        if (Double.isNaN(d) || Double.isInfinite(d)) return false;
        if (d != Math.rint(d)) return false;
        if (d >= -9.223372036854776E18 && d <= 9.223372036854776E18) {
            return i.equals(BigInteger.valueOf((long) d));
        }
        try {
            return new BigDecimal(d).toBigIntegerExact().equals(i);
        } catch (ArithmeticException e) {
            return false;
        }
    }

    // --- repr helpers ------------------------------------------------------------------------

    public static String floatRepr(double d) {
        if (Double.isNaN(d)) return "nan";
        if (d == Double.POSITIVE_INFINITY) return "inf";
        if (d == Double.NEGATIVE_INFINITY) return "-inf";
        if (d == 0.0) return (1.0 / d < 0) ? "-0.0" : "0.0";
        String js = Double.toString(d);
        boolean neg = js.startsWith("-");
        String body = neg ? js.substring(1) : js;
        String digits;
        int pointPos;
        int ei = body.indexOf('E');
        if (ei >= 0) {
            String mant = body.substring(0, ei);
            int exp = Integer.parseInt(body.substring(ei + 1));
            int dot = mant.indexOf('.');
            String raw = dot >= 0 ? mant.substring(0, dot) + mant.substring(dot + 1) : mant;
            int intDigits = dot >= 0 ? dot : mant.length();
            digits = stripLeadingZeros(raw);
            int leading = raw.length() - digits.length();
            pointPos = intDigits + exp - leading;
        } else {
            int dot = body.indexOf('.');
            String raw = dot >= 0 ? body.substring(0, dot) + body.substring(dot + 1) : body;
            digits = stripLeadingZeros(raw);
            int leading = raw.length() - digits.length();
            pointPos = (dot >= 0 ? dot : body.length()) - leading;
        }
        digits = stripTrailingZeros(digits);
        if (digits.isEmpty()) digits = "0";
        double abs = Math.abs(d);
        boolean scientific = abs < 1e-4 || abs >= 1e16;
        String out;
        if (scientific) {
            String first = digits.substring(0, 1);
            String rest = digits.substring(1);
            out = first + (rest.isEmpty() ? "" : "." + rest);
            int exp = pointPos - 1;
            String sign = exp < 0 ? "-" : "+";
            String es = Integer.toString(Math.abs(exp));
            if (es.length() < 2) es = "0" + es;
            out = out + "e" + sign + es;
        } else {
            if (pointPos <= 0) {
                StringBuilder sb = new StringBuilder("0.");
                for (int i = 0; i < -pointPos; i++) sb.append('0');
                sb.append(digits);
                out = sb.toString();
            } else if (pointPos >= digits.length()) {
                StringBuilder sb = new StringBuilder(digits);
                for (int i = digits.length(); i < pointPos; i++) sb.append('0');
                sb.append(".0");
                out = sb.toString();
            } else {
                out = digits.substring(0, pointPos) + "." + digits.substring(pointPos);
            }
        }
        return (neg ? "-" : "") + out;
    }

    private static String stripLeadingZeros(String s) {
        int i = 0;
        while (i < s.length() - 1 && s.charAt(i) == '0') i++;
        return s.substring(i);
    }

    private static String stripTrailingZeros(String s) {
        int i = s.length();
        while (i > 1 && s.charAt(i - 1) == '0') i--;
        return s.substring(0, i);
    }

    public static String strRepr(String s) {
        boolean hasSingle = s.indexOf('\'') >= 0;
        boolean hasDouble = s.indexOf('"') >= 0;
        char quote = (hasSingle && !hasDouble) ? '"' : '\'';
        StringBuilder sb = new StringBuilder().append(quote);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\u0007' -> sb.append("\\x07");
                case '\u000b' -> sb.append("\\x0b");
                default -> {
                    if (c == quote) sb.append('\\').append(c);
                    else if (c < 32 || c == 127) sb.append(String.format(Locale.ROOT, "\\x%02x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append(quote).toString();
    }

    public static String bytesRepr(byte[] bytes) {
        boolean hasSingle = false, hasDouble = false;
        for (byte b : bytes) {
            if (b == '\'') hasSingle = true;
            if (b == '"') hasDouble = true;
        }
        char quote = (hasSingle && !hasDouble) ? '"' : '\'';
        StringBuilder sb = new StringBuilder("b").append(quote);
        for (byte raw : bytes) {
            int b = raw & 0xFF;
            switch (b) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (b == quote) sb.append('\\').append((char) b);
                    else if (b < 32 || b == 127) sb.append(String.format(Locale.ROOT, "\\x%02x", b));
                    else sb.append((char) b);
                }
            }
        }
        return sb.append(quote).toString();
    }

    // --- indexing / slicing ------------------------------------------------------------------

    public static int normalizeIndex(PyObj key, int len, PyInterpreter in) {
        BigInteger bi = toBigInt(key, in);
        if (bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0
                || bi.compareTo(BigInteger.valueOf(Integer.MIN_VALUE)) < 0) {
            throw in.indexError("cannot fit 'int' into an index-sized integer");
        }
        int idx = bi.intValue();
        if (idx < 0) idx += len;
        if (idx < 0 || idx >= len) throw in.indexError("index out of range");
        return idx;
    }

    public static int[] sliceIndices(PySlice sl, int len, PyInterpreter in) {
        int step = 1;
        if (sl.step != null && !(sl.step instanceof PyNone)) {
            BigInteger s = toBigInt(sl.step, in);
            if (s.signum() == 0) throw in.valueError("slice step cannot be zero");
            if (s.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) step = Integer.MAX_VALUE;
            else if (s.compareTo(BigInteger.valueOf(Integer.MIN_VALUE)) < 0) step = Integer.MIN_VALUE;
            else step = s.intValue();
        }
        int start, stop;
        if (step > 0) {
            start = sl.lower == null || sl.lower instanceof PyNone ? 0 : clampSliceIndex(sliceIndex(sl.lower, len, in), 0, len);
            stop = sl.upper == null || sl.upper instanceof PyNone ? len : clampSliceIndex(sliceIndex(sl.upper, len, in), 0, len);
            if (start > len) start = len;
        } else {
            start = sl.lower == null || sl.lower instanceof PyNone ? len - 1 : clampSliceIndex(sliceIndex(sl.lower, len, in), -1, len - 1);
            stop = sl.upper == null || sl.upper instanceof PyNone ? -1 : clampSliceIndex(sliceIndex(sl.upper, len, in), -1, len - 1);
        }
        return new int[]{start, stop, step};
    }

    private static int sliceIndex(PyObj obj, int len, PyInterpreter in) {
        BigInteger bi = toBigInt(obj, in);
        if (bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) return Integer.MAX_VALUE;
        if (bi.compareTo(BigInteger.valueOf(Integer.MIN_VALUE)) < 0) return Integer.MIN_VALUE;
        int i = bi.intValue();
        if (i < 0) i += len;
        return i;
    }

    private static int clampSliceIndex(int i, int min, int max) {
        if (i < min) return min;
        if (i > max) return max;
        return i;
    }

    public static List<PyObj> iterToList(PyObj obj, PyInterpreter in) {
        return in.toList(obj);
    }

    public static PyBytes toBytes(PyObj o, PyInterpreter in) {
        if (o instanceof PyBytes b) return b;
        if (o instanceof PyStr s) return new PyBytes(s.value.getBytes(StandardCharsets.UTF_8));
        throw in.typeError("a bytes-like object is required, not '" + o.typeName() + "'");
    }
}
