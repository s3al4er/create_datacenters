package com.createdatacenters.client.python;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Lexer for the DCOS Python 3 subset: significant indentation, bracket continuation, implicit
 * string concatenation is handled by the parser, string prefixes (r/b/f/u) and f-strings.
 */
public final class PyLexer {
    public enum Kind { NAME, NUMBER, STRING, FSTRING, OP, NEWLINE, INDENT, DEDENT, EOF }

    public static final int FLAG_RAW = 1;
    public static final int FLAG_BYTES = 2;
    public static final int FLAG_TRIPLE = 4;
    public static final int FLAG_FSTRING = 8;

    public static final class Token {
        public final Kind kind;
        public final String text;
        public final int line;
        public final String value;
        public final int flags;

        public Token(Kind kind, String text, int line, String value, int flags) {
            this.kind = kind;
            this.text = text;
            this.line = line;
            this.value = value;
            this.flags = flags;
        }

        public boolean is(Kind k, String t) {
            return kind == k && text.equals(t);
        }

        public String describe() {
            return switch (kind) {
                case NEWLINE -> "newline";
                case INDENT -> "indent";
                case DEDENT -> "dedent";
                case EOF -> "end of file";
                default -> "'" + text + "'";
            };
        }
    }

    public static final class PySyntaxError extends RuntimeException {
        public final int line;
        public final boolean incomplete;

        public PySyntaxError(String message, int line, boolean incomplete) {
            super(message);
            this.line = line;
            this.incomplete = incomplete;
        }
    }

    private static final String[] OPS = {
            "**=", "//=", ">>=", "<<=", "...", ":=", "->", "==", "!=", "<=", ">=", "<<", ">>",
            "**", "//", "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "@=",
            "+", "-", "*", "/", "%", "@", "&", "|", "^", "~", "<", ">", "=", "(", ")", "[", "]",
            "{", "}", ",", ":", ".", ";"
    };

    private static final String[] STRING_PREFIXES = {
            "r", "b", "f", "u", "rb", "br", "fr", "rf", "ur", "ru"
    };

    private final String src;
    private final int len;
    private int pos = 0;
    private int line = 1;
    private final List<Token> out = new ArrayList<>();
    private final Deque<Integer> indents = new ArrayDeque<>();
    private boolean atLineStart = true;
    private int parenDepth = 0;
    private Token last = null;

    private PyLexer(String src) {
        this.src = src == null ? "" : src.replace("\r\n", "\n").replace('\r', '\n');
        this.len = this.src.length();
        this.indents.push(0);
    }

    public static List<Token> tokenize(String source) {
        return new PyLexer(source).run();
    }

    private void emit(Kind kind, String text, String value, int flags) {
        Token t = new Token(kind, text, line, value, flags);
        out.add(t);
        last = t;
    }

    private List<Token> run() {
        while (pos < len) {
            if (atLineStart && parenDepth == 0) {
                if (handleLineStart()) continue;
            }
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\f') {
                pos++;
                continue;
            }
            if (c == '\\') {
                if (pos + 1 < len && src.charAt(pos + 1) == '\n') {
                    pos += 2;
                    line++;
                    continue;
                }
                throw new PySyntaxError("unexpected character after line continuation character", line, false);
            }
            if (c == '#') {
                while (pos < len && src.charAt(pos) != '\n') pos++;
                continue;
            }
            if (c == '\n') {
                pos++;
                if (parenDepth == 0) {
                    if (last != null && last.kind != Kind.NEWLINE && last.kind != Kind.INDENT
                            && last.kind != Kind.DEDENT) {
                        emit(Kind.NEWLINE, "\\n", null, 0);
                    }
                    atLineStart = true;
                }
                line++;
                continue;
            }
            if (isStringStart()) {
                scanString();
                continue;
            }
            if (Character.isDigit(c) || (c == '.' && pos + 1 < len && Character.isDigit(src.charAt(pos + 1)))) {
                scanNumber();
                continue;
            }
            if (isNameStart(c)) {
                int start = pos;
                while (pos < len && isNamePart(src.charAt(pos))) pos++;
                emit(Kind.NAME, src.substring(start, pos), null, 0);
                continue;
            }
            String op = matchOp();
            if (op != null) {
                if (op.equals("(") || op.equals("[") || op.equals("{")) parenDepth++;
                else if (op.equals(")") || op.equals("]") || op.equals("}")) {
                    if (parenDepth > 0) parenDepth--;
                    else if (op.equals(")")) throw new PySyntaxError("unmatched ')'", line, false);
                }
                emit(Kind.OP, op, null, 0);
                continue;
            }
            throw new PySyntaxError("invalid character '" + c + "'", line, false);
        }
        if (last != null && last.kind != Kind.NEWLINE && last.kind != Kind.DEDENT && last.kind != Kind.INDENT) {
            emit(Kind.NEWLINE, "\\n", null, 0);
        }
        while (indents.size() > 1) {
            indents.pop();
            emit(Kind.DEDENT, "", null, 0);
        }
        emit(Kind.EOF, "", null, 0);
        return out;
    }

    private boolean handleLineStart() {
        int col = 0;
        int p = pos;
        while (p < len) {
            char c = src.charAt(p);
            if (c == ' ') {
                col++;
            } else if (c == '\t') {
                col = (col / 8 + 1) * 8;
            } else if (c == '\f') {
                col = 0;
            } else {
                break;
            }
            p++;
        }
        if (p >= len) {
            pos = p;
            return false;
        }
        char c = src.charAt(p);
        if (c == '\n') {
            pos = p + 1;
            line++;
            return true;
        }
        if (c == '#') {
            pos = p;
            while (pos < len && src.charAt(pos) != '\n') pos++;
            if (pos < len) {
                pos++;
                line++;
            }
            return true;
        }
        pos = p;
        int top = indents.peek();
        if (col > top) {
            indents.push(col);
            emit(Kind.INDENT, "", null, 0);
        } else if (col < top) {
            while (indents.size() > 1 && col < indents.peek()) {
                indents.pop();
                emit(Kind.DEDENT, "", null, 0);
            }
            if (col != indents.peek()) {
                throw new PySyntaxError("unindent does not match any outer indentation level", line, false);
            }
        }
        atLineStart = false;
        return false;
    }

    private static boolean isNameStart(char c) {
        return c == '_' || Character.isLetter(c) || c >= 128;
    }

    private static boolean isNamePart(char c) {
        return c == '_' || Character.isLetterOrDigit(c) || c >= 128;
    }

    private String matchOp() {
        for (String op : OPS) {
            if (src.startsWith(op, pos)) {
                pos += op.length();
                return op;
            }
        }
        return null;
    }

    private boolean isStringStart() {
        char c = src.charAt(pos);
        if (c == '\'' || c == '"') return true;
        for (String prefix : STRING_PREFIXES) {
            int n = prefix.length();
            if (pos + n < len && src.charAt(pos + n) == '\'' || pos + n < len && src.charAt(pos + n) == '"') {
                if (pos + n < len) {
                    boolean match = true;
                    for (int i = 0; i < n; i++) {
                        if (Character.toLowerCase(src.charAt(pos + i)) != prefix.charAt(i)) {
                            match = false;
                            break;
                        }
                    }
                    if (match) return true;
                }
            }
        }
        return false;
    }

    private void scanString() {
        int startPos = pos;
        StringBuilder prefix = new StringBuilder();
        while (pos < len && src.charAt(pos) != '\'' && src.charAt(pos) != '"') {
            prefix.append(Character.toLowerCase(src.charAt(pos)));
            pos++;
        }
        if (pos >= len) throw new PySyntaxError("unterminated string literal", line, true);
        char quote = src.charAt(pos);
        boolean triple = pos + 2 < len && src.charAt(pos + 1) == quote && src.charAt(pos + 2) == quote;
        pos += triple ? 3 : 1;
        String pfx = prefix.toString();
        int flags = 0;
        if (pfx.contains("r")) flags |= FLAG_RAW;
        if (pfx.contains("b")) flags |= FLAG_BYTES;
        boolean fstring = pfx.contains("f");
        if (fstring) flags |= FLAG_FSTRING;
        if (triple) flags |= FLAG_TRIPLE;
        if (fstring && (flags & FLAG_BYTES) != 0) {
            throw new PySyntaxError("cannot combine bytes and f-string", line, false);
        }
        StringBuilder content = new StringBuilder();
        boolean closed = false;
        while (pos < len) {
            char c = src.charAt(pos);
            if (triple) {
                if (c == quote && pos + 2 < len && src.charAt(pos + 1) == quote && src.charAt(pos + 2) == quote) {
                    pos += 3;
                    closed = true;
                    break;
                }
            } else if (c == quote) {
                pos++;
                closed = true;
                break;
            }
            if (c == '\n' && !triple) {
                throw new PySyntaxError("EOL while scanning string literal", line, false);
            }
            if (c == '\\') {
                content.append(c);
                pos++;
                if (pos < len) {
                    char n = src.charAt(pos);
                    if (n == '\n') {
                        line++;
                        content.append('\n');
                        pos++;
                    } else {
                        content.append(n);
                        pos++;
                    }
                }
                continue;
            }
            if (c == '\n') line++;
            content.append(c);
            pos++;
        }
        if (!closed) {
            throw new PySyntaxError("unterminated string literal", line, true);
        }
        String text = src.substring(startPos, pos);
        if (fstring) {
            Token t = new Token(Kind.FSTRING, text, line, content.toString(), flags);
            out.add(t);
            last = t;
        } else if ((flags & FLAG_BYTES) != 0) {
            String decoded = (flags & FLAG_RAW) != 0 ? content.toString() : decodeEscapes(content.toString(), true);
            Token t = new Token(Kind.STRING, text, line, decoded, flags);
            out.add(t);
            last = t;
        } else {
            String decoded = (flags & FLAG_RAW) != 0 ? content.toString() : decodeEscapes(content.toString(), false);
            Token t = new Token(Kind.STRING, text, line, decoded, flags);
            out.add(t);
            last = t;
        }
    }

    private void scanNumber() {
        int start = pos;
        boolean isFloat = false;
        if (src.charAt(pos) == '0' && pos + 1 < len) {
            char n = Character.toLowerCase(src.charAt(pos + 1));
            if (n == 'x' || n == 'o' || n == 'b') {
                pos += 2;
                while (pos < len && (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
                emitNumber(start);
                return;
            }
        }
        while (pos < len && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
        if (pos < len && src.charAt(pos) == '.' && !(pos + 1 < len && src.charAt(pos + 1) == '.')) {
            isFloat = true;
            pos++;
            while (pos < len && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
        }
        if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            int save = pos;
            pos++;
            if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            if (pos < len && Character.isDigit(src.charAt(pos))) {
                isFloat = true;
                while (pos < len && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '_')) pos++;
            } else {
                pos = save;
            }
        }
        if (pos < len && (src.charAt(pos) == 'j' || src.charAt(pos) == 'J')) {
            pos++;
            emit(Kind.NUMBER, src.substring(start, pos), null, 4);
            return;
        }
        emit(Kind.NUMBER, src.substring(start, pos), null, isFloat ? 1 : 0);
    }

    private void emitNumber(int start) {
        emit(Kind.NUMBER, src.substring(start, pos), null, 0);
    }

    public static String decodeEscapes(String s, boolean bytes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                sb.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> sb.append('\n');
                case 'r' -> sb.append('\r');
                case 't' -> sb.append('\t');
                case 'b' -> sb.append('\b');
                case 'f' -> sb.append('\f');
                case 'a' -> sb.append('\u0007');
                case 'v' -> sb.append('\u000b');
                case '\\' -> sb.append('\\');
                case '\'' -> sb.append('\'');
                case '"' -> sb.append('"');
                case '\n' -> {
                }
                case '0', '1', '2', '3', '4', '5', '6', '7' -> {
                    int val = n - '0';
                    int digits = 1;
                    while (digits < 3 && i + 1 < s.length() && s.charAt(i + 1) >= '0' && s.charAt(i + 1) <= '7') {
                        val = val * 8 + (s.charAt(++i) - '0');
                        digits++;
                    }
                    if (bytes) sb.append((char) (val & 0xFF));
                    else sb.append((char) val);
                }
                case 'x' -> {
                    if (i + 2 < s.length()) {
                        int val = hexPair(s, i + 1);
                        if (val >= 0) {
                            sb.append((char) val);
                            i += 2;
                            break;
                        }
                    }
                    sb.append('\\').append('x');
                }
                case 'u' -> {
                    if (!bytes && i + 4 < s.length()) {
                        int val = Integer.parseInt(s.substring(i + 1, i + 5), 16);
                        sb.append((char) val);
                        i += 4;
                    } else {
                        sb.append('\\').append('u');
                    }
                }
                case 'U' -> {
                    if (!bytes && i + 8 < s.length()) {
                        int val = Integer.parseInt(s.substring(i + 1, i + 9), 16);
                        sb.appendCodePoint(val);
                        i += 8;
                    } else {
                        sb.append('\\').append('U');
                    }
                }
                default -> sb.append('\\').append(n);
            }
        }
        return sb.toString();
    }

    private static int hexPair(String s, int from) {
        int h = Character.digit(s.charAt(from), 16);
        int l = Character.digit(s.charAt(from + 1), 16);
        if (h < 0 || l < 0) return -1;
        return h * 16 + l;
    }
}
