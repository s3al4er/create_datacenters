package com.createdatacenters.client.python;

import com.createdatacenters.client.python.PyAst.*;
import com.createdatacenters.client.python.PyLexer.Kind;
import com.createdatacenters.client.python.PyLexer.PySyntaxError;
import com.createdatacenters.client.python.PyLexer.Token;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

/** Recursive-descent parser for the DCOS Python 3 subset. */
public final class PyParser {
    private final List<Token> tokens;
    private int pos = 0;

    private PyParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static List<Stmt> parseModule(String source) {
        PyParser p = new PyParser(PyLexer.tokenize(source));
        return p.parseModuleBody();
    }

    public static Expr parseExpression(String source) {
        PyParser p = new PyParser(PyLexer.tokenize(source));
        p.skipNewlines();
        Expr e = p.parseTest();
        p.skipNewlines();
        if (p.cur().kind != Kind.EOF) {
            throw p.error("invalid syntax", p.cur());
        }
        return e;
    }

    public static List<Stmt> parseInteractiveLine(String source) {
        PyParser p = new PyParser(PyLexer.tokenize(source));
        List<Stmt> out = new ArrayList<>();
        p.skipNewlines();
        while (p.cur().kind != Kind.EOF) {
            p.parseStatementInto(out);
            p.skipNewlines();
        }
        return out;
    }

    private List<Stmt> parseModuleBody() {
        List<Stmt> out = new ArrayList<>();
        skipNewlines();
        while (cur().kind != Kind.EOF) {
            if (cur().kind == Kind.DEDENT) {
                throw error("unexpected indent", cur());
            }
            parseStatementInto(out);
            skipNewlines();
        }
        return out;
    }

    // --- token helpers -----------------------------------------------------------------------

    private Token cur() {
        return peek(0);
    }

    private Token peek(int off) {
        int idx = pos + off;
        if (idx >= tokens.size()) return tokens.get(tokens.size() - 1);
        return tokens.get(idx);
    }

    private Token advance() {
        Token t = cur();
        if (pos < tokens.size() - 1) pos++;
        return t;
    }

    private boolean isName(String s) {
        Token t = cur();
        return t.kind == Kind.NAME && t.text.equals(s);
    }

    private boolean isNameAt(int off, String s) {
        Token t = peek(off);
        return t.kind == Kind.NAME && t.text.equals(s);
    }

    private boolean matchName(String s) {
        if (isName(s)) {
            advance();
            return true;
        }
        return false;
    }

    private boolean atOp(String s) {
        Token t = cur();
        return t.kind == Kind.OP && t.text.equals(s);
    }

    private boolean matchOp(String s) {
        if (atOp(s)) {
            advance();
            return true;
        }
        return false;
    }

    private void expectOp(String s) {
        if (!matchOp(s)) throw error("invalid syntax", cur());
    }

    private String expectName() {
        Token t = cur();
        if (t.kind != Kind.NAME) throw error("invalid syntax", t);
        advance();
        return t.text;
    }

    private void expectName(String s) {
        if (!matchName(s)) throw error("invalid syntax", cur());
    }

    private void expectKind(Kind k) {
        if (cur().kind != k) throw error("invalid syntax", cur());
        advance();
    }

    private PySyntaxError error(String msg, Token t) {
        boolean incomplete = t.kind == Kind.EOF;
        if (incomplete) {
            return new PySyntaxError("unexpected EOF while parsing", t.line, true);
        }
        return new PySyntaxError(msg + " (" + t.describe() + ")", t.line, false);
    }

    private void skipNewlines() {
        while (cur().kind == Kind.NEWLINE) advance();
    }

    private boolean atStmtEnd() {
        Token t = cur();
        return t.kind == Kind.NEWLINE || t.kind == Kind.EOF || (t.kind == Kind.OP && t.text.equals(";"));
    }

    // --- statements --------------------------------------------------------------------------

    private void parseStatementInto(List<Stmt> out) {
        List<Expr> decorators = new ArrayList<>();
        while (atOp("@")) {
            advance();
            decorators.add(parseNamedTest());
            if (cur().kind != Kind.NEWLINE && cur().kind != Kind.EOF) {
                throw error("invalid syntax", cur());
            }
            skipNewlines();
        }
        int line = cur().line;
        if (isName("if")) {
            out.add(parseIf());
            return;
        }
        if (isName("while")) {
            out.add(parseWhile());
            return;
        }
        if (isName("for")) {
            out.add(parseFor());
            return;
        }
        if (isName("def")) {
            out.add(parseDef(decorators));
            return;
        }
        if (isName("class")) {
            out.add(parseClass(decorators));
            return;
        }
        if (isName("try")) {
            out.add(parseTry());
            return;
        }
        if (isName("with")) {
            out.add(parseWith());
            return;
        }
        if (isName("async")) {
            throw error("async/await is not supported", cur());
        }
        if (!decorators.isEmpty()) {
            throw error("invalid syntax", cur());
        }
        parseSimpleStmtLine(out);
    }

    private void parseSimpleStmtLine(List<Stmt> out) {
        while (true) {
            if (cur().kind == Kind.NEWLINE || cur().kind == Kind.EOF) break;
            out.add(parseSmallStmt());
            if (matchOp(";")) {
                if (cur().kind == Kind.NEWLINE || cur().kind == Kind.EOF) break;
                continue;
            }
            break;
        }
        if (cur().kind != Kind.NEWLINE && cur().kind != Kind.EOF) {
            throw error("invalid syntax", cur());
        }
        if (cur().kind == Kind.NEWLINE) advance();
    }

    private Stmt parseSmallStmt() {
        int line = cur().line;
        if (matchName("pass")) return new Pass(line);
        if (matchName("break")) return new Break(line);
        if (matchName("continue")) return new Continue(line);
        if (matchName("return")) {
            Expr value = null;
            if (!atStmtEnd()) value = parseTestListStar();
            return new Return(value, line);
        }
        if (matchName("raise")) {
            Expr exc = null;
            Expr cause = null;
            if (!atStmtEnd()) {
                exc = parseTest();
                if (matchName("from")) cause = parseTest();
            }
            return new Raise(exc, cause, line);
        }
        if (matchName("global")) {
            List<String> names = new ArrayList<>();
            names.add(expectName());
            while (matchOp(",")) names.add(expectName());
            return new Global(names, line);
        }
        if (matchName("nonlocal")) {
            List<String> names = new ArrayList<>();
            names.add(expectName());
            while (matchOp(",")) names.add(expectName());
            return new Nonlocal(names, line);
        }
        if (matchName("del")) {
            List<Expr> targets = new ArrayList<>();
            targets.add(parseStarTarget());
            while (matchOp(",")) {
                if (atStmtEnd()) break;
                targets.add(parseStarTarget());
            }
            return new Delete(targets, line);
        }
        if (matchName("assert")) {
            Expr test = parseTest();
            Expr msg = null;
            if (matchOp(",")) msg = parseTest();
            return new Assert(test, msg, line);
        }
        if (isName("import")) return parseImport();
        if (isName("from")) return parseImportFrom();
        if (isName("yield")) {
            return new ExprStmt(parseYield(), line);
        }
        // assignment / expression
        Expr first = parseTestListStar();
        String aug = augAssignOp();
        if (aug != null) {
            Expr value = parseTestListStar();
            return new AugAssign(first, aug, value, line);
        }
        if (matchOp(":")) {
            Expr annotation = parseTest();
            Expr value = null;
            if (matchOp("=")) value = parseTestListStar();
            return new AnnAssign(first, annotation, value, line);
        }
        if (matchOp("=")) {
            List<Expr> targets = new ArrayList<>();
            targets.add(first);
            while (true) {
                Expr rhs = parseTestListStar();
                if (matchOp("=")) {
                    targets.add(rhs);
                } else {
                    return new Assign(targets, rhs, line);
                }
            }
        }
        return new ExprStmt(first, line);
    }

    private String augAssignOp() {
        Token t = cur();
        if (t.kind == Kind.OP && t.text.length() >= 2 && t.text.endsWith("=")) {
            switch (t.text) {
                case "+=", "-=", "*=", "/=", "//=", "%=", "**=", "&=", "|=", "^=", ">>=", "<<=", "@=" -> {
                    advance();
                    return t.text.substring(0, t.text.length() - 1);
                }
                default -> {
                    return null;
                }
            }
        }
        return null;
    }

    private Stmt parseImport() {
        int line = cur().line;
        expectName("import");
        List<ImportAlias> aliases = new ArrayList<>();
        do {
            String name = parseDottedName();
            String as = null;
            if (matchName("as")) as = expectName();
            aliases.add(new ImportAlias(name, as));
        } while (matchOp(","));
        return new Import(aliases, line);
    }

    private Stmt parseImportFrom() {
        int line = cur().line;
        expectName("from");
        int level = 0;
        while (atOp(".") || atOp("...")) {
            if (matchOp(".")) level++;
            else {
                advance();
                level += 3;
            }
        }
        String module = null;
        if (cur().kind == Kind.NAME && !isName("import")) {
            module = parseDottedName();
        }
        expectName("import");
        if (matchOp("*")) {
            return new ImportFrom(level, module, new ArrayList<>(), true, line);
        }
        boolean paren = matchOp("(");
        List<ImportAlias> aliases = new ArrayList<>();
        do {
            String name = expectName();
            String as = null;
            if (matchName("as")) as = expectName();
            aliases.add(new ImportAlias(name, as));
            if (paren && cur().kind == Kind.NEWLINE) skipNewlines();
            if (paren && atOp(")")) break;
        } while (matchOp(","));
        if (paren) expectOp(")");
        return new ImportFrom(level, module, aliases, false, line);
    }

    private String parseDottedName() {
        StringBuilder sb = new StringBuilder(expectName());
        while (matchOp(".")) {
            sb.append('.').append(expectName());
        }
        return sb.toString();
    }

    private Stmt parseIf() {
        int line = cur().line;
        expectName("if");
        Expr test = parseNamedTest();
        List<Stmt> body = parseSuite();
        return finishIf(test, body, line);
    }

    private Stmt finishIf(Expr test, List<Stmt> body, int line) {
        if (matchName("elif")) {
            Expr t = parseNamedTest();
            List<Stmt> b = parseSuite();
            return new If(test, body, List.of(finishIf(t, b, line)), line);
        }
        if (matchName("else")) {
            return new If(test, body, parseSuite(), line);
        }
        return new If(test, body, List.of(), line);
    }

    private Stmt parseWhile() {
        int line = cur().line;
        expectName("while");
        Expr test = parseNamedTest();
        List<Stmt> body = parseSuite();
        List<Stmt> orelse = new ArrayList<>();
        if (matchName("else")) orelse.addAll(parseSuite());
        return new While(test, body, orelse, line);
    }

    private Stmt parseFor() {
        int line = cur().line;
        expectName("for");
        Expr target = parseTargetList();
        expectName("in");
        Expr iter = parseTestListStar();
        List<Stmt> body = parseSuite();
        List<Stmt> orelse = new ArrayList<>();
        if (matchName("else")) orelse.addAll(parseSuite());
        return new For(target, iter, body, orelse, line);
    }

    private Stmt parseDef(List<Expr> decorators) {
        int line = cur().line;
        expectName("def");
        String name = expectName();
        expectOp("(");
        Params params = parseParams(true, false);
        expectOp(")");
        if (matchOp("->")) {
            parseTest();
        }
        List<Stmt> body = parseSuite();
        String doc = extractDoc(body);
        if (doc != null) {
            // docstring is kept as a normal expression statement; runtime reads it
        }
        return new FunctionDef(name, params, body, decorators, line);
    }

    private Stmt parseClass(List<Expr> decorators) {
        int line = cur().line;
        expectName("class");
        String name = expectName();
        List<Expr> bases = new ArrayList<>();
        List<CallArg> keywords = new ArrayList<>();
        if (matchOp("(")) {
            if (!matchOp(")")) {
                while (true) {
                    if (atOp("**")) {
                        int l = cur().line;
                        advance();
                        Expr v = parseTest();
                        keywords.add(new CallArg(null, v, 3, l));
                    } else if (cur().kind == Kind.NAME && peek(1).kind == Kind.OP && peek(1).text.equals("=")) {
                        String kw = expectName();
                        expectOp("=");
                        Expr v = parseTest();
                        keywords.add(new CallArg(kw, v, 1, line));
                    } else {
                        bases.add(parseTest());
                    }
                    if (!matchOp(",")) break;
                    if (atOp(")")) break;
                }
                expectOp(")");
            }
        }
        List<Stmt> body = parseSuite();
        extractDoc(body);
        return new ClassDef(name, bases, keywords, body, decorators, line);
    }

    private static String extractDoc(List<Stmt> body) {
        if (body.isEmpty()) return null;
        if (body.get(0) instanceof ExprStmt es && es.value() instanceof Constant c && c.value() instanceof String s) {
            return s;
        }
        return null;
    }

    private Stmt parseTry() {
        int line = cur().line;
        expectName("try");
        List<Stmt> body = parseSuite();
        List<ExceptHandler> handlers = new ArrayList<>();
        List<Stmt> orelse = new ArrayList<>();
        List<Stmt> finalbody = new ArrayList<>();
        while (matchName("except")) {
            int hline = cur().line;
            Expr type = null;
            String name = null;
            if (!atOp(":")) {
                type = parseTest();
                if (matchName("as")) name = expectName();
            }
            List<Stmt> hbody = parseSuite();
            handlers.add(new ExceptHandler(type, name, hbody, hline));
        }
        if (matchName("else")) orelse.addAll(parseSuite());
        if (matchName("finally")) finalbody.addAll(parseSuite());
        if (handlers.isEmpty() && finalbody.isEmpty()) {
            throw error("expected 'except' or 'finally' block", cur());
        }
        return new Try(body, handlers, orelse, finalbody, line);
    }

    private Stmt parseWith() {
        int line = cur().line;
        expectName("with");
        List<WithItem> items = new ArrayList<>();
        while (true) {
            Expr ctx = parseTest();
            Expr vars = null;
            if (matchName("as")) vars = parseStarTarget();
            items.add(new WithItem(ctx, vars));
            if (!matchOp(",")) break;
        }
        List<Stmt> body = parseSuite();
        return new With(items, body, line);
    }

    private List<Stmt> parseSuite() {
        expectOp(":");
        List<Stmt> out = new ArrayList<>();
        if (cur().kind == Kind.NEWLINE) {
            advance();
            skipNewlines();
            if (cur().kind != Kind.INDENT) {
                throw error("expected an indented block", cur());
            }
            advance();
            while (cur().kind != Kind.DEDENT && cur().kind != Kind.EOF) {
                if (cur().kind == Kind.NEWLINE) {
                    advance();
                    continue;
                }
                parseStatementInto(out);
            }
            if (cur().kind == Kind.DEDENT) advance();
            return out;
        }
        parseSimpleStmtLine(out);
        return out;
    }

    // --- parameters --------------------------------------------------------------------------

    private Params parseParams(boolean parenthesized, boolean lambda) {
        List<Param> params = new ArrayList<>();
        boolean kwOnly = false;
        while (true) {
            if (parenthesized && atOp(")")) break;
            if (!parenthesized && atOp(":")) break;
            if (cur().kind == Kind.EOF || cur().kind == Kind.NEWLINE) {
                throw error("invalid syntax", cur());
            }
            if (matchOp("/")) {
                matchOp(",");
                continue;
            }
            if (matchOp("*")) {
                if (atOp(",") || (parenthesized && atOp(")"))) {
                    kwOnly = true;
                    matchOp(",");
                    continue;
                }
                String name = expectName();
                params.add(new Param(name, Param.VARARG, null));
                kwOnly = true;
            } else if (matchOp("**")) {
                String name = expectName();
                params.add(new Param(name, Param.KWARG, null));
            } else {
                String name = expectName();
                if (parenthesized && matchOp(":")) {
                    parseTest(); // annotation (ignored at runtime)
                }
                Expr def = null;
                if (matchOp("=")) def = parseTest();
                params.add(new Param(name, kwOnly ? Param.KWONLY : Param.POS, def));
            }
            if (!matchOp(",")) break;
            if (parenthesized && atOp(")")) break;
            if (!parenthesized && atOp(":")) break;
        }
        return new Params(params);
    }

    // --- expressions -------------------------------------------------------------------------

    private Expr parseTestListStar() {
        List<Expr> elts = new ArrayList<>();
        int line = cur().line;
        elts.add(parseStarTest());
        boolean comma = false;
        while (matchOp(",")) {
            comma = true;
            if (atStmtEnd() || atOp(")") || atOp("]") || atOp("}") || atOp(":") || atOp("=")) break;
            elts.add(parseStarTest());
        }
        if (elts.size() == 1 && !comma) return elts.get(0);
        return new TupleExpr(elts, line);
    }

    private Expr parseStarTarget() {
        int line = cur().line;
        if (matchOp("*")) {
            return new Starred(parseStarTarget(), line);
        }
        return parseTargetAtomPostfix();
    }

    /** Targets may be names, attributes, subscripts or parenthesised/[] target tuples. */
    private Expr parseTargetAtomPostfix() {
        Expr e;
        int line = cur().line;
        if (matchOp("(")) {
            List<Expr> elts = new ArrayList<>();
            boolean comma = false;
            if (!atOp(")")) {
                elts.add(parseStarTarget());
                while (matchOp(",")) {
                    comma = true;
                    if (atOp(")")) break;
                    elts.add(parseStarTarget());
                }
            }
            expectOp(")");
            e = (elts.isEmpty() || elts.size() > 1 || comma) ? new TupleExpr(elts, line) : elts.get(0);
        } else if (matchOp("[")) {
            List<Expr> elts = new ArrayList<>();
            if (!atOp("]")) {
                elts.add(parseStarTarget());
                while (matchOp(",")) {
                    if (atOp("]")) break;
                    elts.add(parseStarTarget());
                }
            }
            expectOp("]");
            e = new ListExpr(elts, line);
        } else if (cur().kind == Kind.NAME) {
            e = new Name(expectName(), line);
        } else {
            throw error("invalid syntax", cur());
        }
        while (true) {
            if (matchOp(".")) {
                e = new Attribute(e, expectName(), line);
            } else if (matchOp("[")) {
                Expr slice = parseSubscript();
                expectOp("]");
                e = new Subscript(e, slice, line);
            } else {
                break;
            }
        }
        return e;
    }

    private Expr parseTargetList() {
        int line = cur().line;
        List<Expr> elts = new ArrayList<>();
        elts.add(parseStarTarget());
        boolean comma = false;
        while (matchOp(",")) {
            comma = true;
            if (isName("in") || atOp(":") || atOp("=")) break;
            elts.add(parseStarTarget());
        }
        if (elts.size() == 1 && !comma) return elts.get(0);
        return new TupleExpr(elts, line);
    }

    private Expr parseStarTest() {
        int line = cur().line;
        if (matchOp("*")) return new Starred(parseBitOr(), line);
        return parseNamedTest();
    }

    private Expr parseNamedTest() {
        return parseTest();
    }

    private Expr parseTest() {
        if (isName("yield")) return parseYield();
        if (isName("lambda")) return parseLambda();
        int line = cur().line;
        Expr body = parseOrTest();
        if (matchName("if")) {
            Expr test = parseOrTest();
            expectName("else");
            Expr orelse = parseTest();
            return new IfExp(test, body, orelse, line);
        }
        if (matchOp(":=")) {
            if (!(body instanceof Name n)) throw error("invalid syntax", cur());
            Expr value = parseTest();
            return new NamedExpr(n.id(), value, line);
        }
        return body;
    }

    private Expr parseLambda() {
        int line = cur().line;
        expectName("lambda");
        Params params = parseParams(false, true);
        expectOp(":");
        Expr body = parseTest();
        return new Lambda(params, body, line);
    }

    private Expr parseYield() {
        int line = cur().line;
        expectName("yield");
        if (matchName("from")) {
            return new YieldFrom(parseTest(), line);
        }
        if (atStmtEnd() || atOp(")") || atOp("]") || atOp("}") || atOp(",")) {
            return new Yield(null, line);
        }
        return new Yield(parseTestListStar(), line);
    }

    private Expr parseOrTest() {
        int line = cur().line;
        Expr first = parseAndTest();
        if (!isName("or")) return first;
        List<Expr> values = new ArrayList<>();
        values.add(first);
        while (matchName("or")) values.add(parseAndTest());
        return new BoolOp("or", values, line);
    }

    private Expr parseAndTest() {
        int line = cur().line;
        Expr first = parseNotTest();
        if (!isName("and")) return first;
        List<Expr> values = new ArrayList<>();
        values.add(first);
        while (matchName("and")) values.add(parseNotTest());
        return new BoolOp("and", values, line);
    }

    private Expr parseNotTest() {
        int line = cur().line;
        if (matchName("not")) {
            return new UnaryOp("not", parseNotTest(), line);
        }
        return parseComparison();
    }

    private Expr parseComparison() {
        int line = cur().line;
        Expr left = parseBitOr();
        List<String> ops = new ArrayList<>();
        List<Expr> comparators = new ArrayList<>();
        while (true) {
            String op = null;
            if (matchOp("==")) op = "==";
            else if (matchOp("!=")) op = "!=";
            else if (matchOp("<=")) op = "<=";
            else if (matchOp(">=")) op = ">=";
            else if (matchOp("<")) op = "<";
            else if (matchOp(">")) op = ">";
            else if (isName("in")) {
                advance();
                op = "in";
            } else if (isName("not") && isNameAt(1, "in")) {
                advance();
                advance();
                op = "not in";
            } else if (isName("is")) {
                advance();
                if (matchName("not")) op = "is not";
                else op = "is";
            }
            if (op == null) break;
            ops.add(op);
            comparators.add(parseBitOr());
        }
        if (ops.isEmpty()) return left;
        return new Compare(left, ops, comparators, line);
    }

    private Expr parseBitOr() {
        int line = cur().line;
        Expr left = parseBitXor();
        while (atOp("|")) {
            advance();
            left = new BinOp(left, "|", parseBitXor(), line);
        }
        return left;
    }

    private Expr parseBitXor() {
        int line = cur().line;
        Expr left = parseBitAnd();
        while (atOp("^")) {
            advance();
            left = new BinOp(left, "^", parseBitAnd(), line);
        }
        return left;
    }

    private Expr parseBitAnd() {
        int line = cur().line;
        Expr left = parseShift();
        while (atOp("&")) {
            advance();
            left = new BinOp(left, "&", parseShift(), line);
        }
        return left;
    }

    private Expr parseShift() {
        int line = cur().line;
        Expr left = parseArith();
        while (atOp("<<") || atOp(">>")) {
            String op = advance().text;
            left = new BinOp(left, op, parseArith(), line);
        }
        return left;
    }

    private Expr parseArith() {
        int line = cur().line;
        Expr left = parseTerm();
        while (atOp("+") || atOp("-")) {
            String op = advance().text;
            left = new BinOp(left, op, parseTerm(), line);
        }
        return left;
    }

    private Expr parseTerm() {
        int line = cur().line;
        Expr left = parseFactor();
        while (atOp("*") || atOp("/") || atOp("//") || atOp("%") || atOp("@")) {
            String op = advance().text;
            left = new BinOp(left, op, parseFactor(), line);
        }
        return left;
    }

    private Expr parseFactor() {
        int line = cur().line;
        if (atOp("+") || atOp("-") || atOp("~")) {
            String op = advance().text;
            return new UnaryOp(op, parseFactor(), line);
        }
        if (matchName("await")) {
            return new Await(parseFactor(), line);
        }
        return parsePower();
    }

    private Expr parsePower() {
        int line = cur().line;
        Expr base = parsePrimary();
        if (matchOp("**")) {
            Expr exp = parseFactor();
            return new BinOp(base, "**", exp, line);
        }
        return base;
    }

    private Expr parsePrimary() {
        int line = cur().line;
        Expr e = parseAtom();
        while (true) {
            if (matchOp(".")) {
                e = new Attribute(e, expectName(), line);
            } else if (matchOp("(")) {
                List<CallArg> args = parseCallArgs();
                expectOp(")");
                e = new Call(e, args, line);
            } else if (matchOp("[")) {
                Expr slice = parseSubscript();
                expectOp("]");
                e = new Subscript(e, slice, line);
            } else {
                break;
            }
        }
        return e;
    }

    private List<CallArg> parseCallArgs() {
        List<CallArg> args = new ArrayList<>();
        if (atOp(")")) return args;
        while (true) {
            int line = cur().line;
            if (atOp("**")) {
                advance();
                args.add(new CallArg(null, parseTest(), 3, line));
            } else if (atOp("*")) {
                advance();
                args.add(new CallArg(null, parseTest(), 2, line));
            } else if (cur().kind == Kind.NAME && peek(1).kind == Kind.OP && peek(1).text.equals("=")) {
                String kw = expectName();
                expectOp("=");
                args.add(new CallArg(kw, parseTest(), 1, line));
            } else {
                Expr e = parseTest();
                if (isName("for")) {
                    List<CompFor> clauses = parseCompClauses();
                    e = new GeneratorExp(e, clauses, line);
                }
                args.add(new CallArg(null, e, 0, line));
            }
            if (!matchOp(",")) break;
            if (atOp(")")) break;
        }
        return args;
    }

    private Expr parseSubscript() {
        int line = cur().line;
        List<Expr> items = new ArrayList<>();
        boolean comma = false;
        while (true) {
            items.add(parseSubscriptItem());
            if (matchOp(",")) {
                comma = true;
                if (atOp("]")) break;
            } else {
                break;
            }
        }
        if (items.size() == 1 && !comma) return items.get(0);
        return new TupleExpr(items, line);
    }

    private Expr parseSubscriptItem() {
        int line = cur().line;
        Expr lower = null;
        if (!atOp(":")) {
            if (atOp("*")) {
                advance();
                return new Starred(parseTest(), line);
            }
            lower = parseTest();
            if (!atOp(":")) return lower;
        }
        Expr upper = null;
        Expr step = null;
        if (matchOp(":")) {
            if (!atOp(":") && !atOp("]") && !atOp(",")) upper = parseTest();
            if (matchOp(":")) {
                if (!atOp("]") && !atOp(",")) step = parseTest();
            }
        }
        return new Slice(lower, upper, step, line);
    }

    private Expr parseAtom() {
        Token t = cur();
        int line = t.line;
        if (t.kind == Kind.NUMBER) {
            advance();
            return new Constant(parseNumber(t), line);
        }
        if (t.kind == Kind.STRING || t.kind == Kind.FSTRING) {
            return parseStringSequence();
        }
        if (t.kind == Kind.OP) {
            if (t.text.equals("...")) {
                advance();
                return new Constant(PyAst.ELLIPSIS, line);
            }
            if (t.text.equals("(")) {
                advance();
                if (matchOp(")")) return new TupleExpr(new ArrayList<>(), line);
                Expr first = parseStarTest();
                if (isName("for")) {
                    List<CompFor> clauses = parseCompClauses();
                    expectOp(")");
                    return new GeneratorExp(first, clauses, line);
                }
                List<Expr> elts = new ArrayList<>();
                elts.add(first);
                boolean comma = false;
                while (matchOp(",")) {
                    comma = true;
                    if (atOp(")")) break;
                    elts.add(parseStarTest());
                }
                expectOp(")");
                if (elts.size() == 1 && !comma) return elts.get(0);
                return new TupleExpr(elts, line);
            }
            if (t.text.equals("[")) {
                advance();
                if (matchOp("]")) return new ListExpr(new ArrayList<>(), line);
                Expr first = parseStarTest();
                if (isName("for") && !(first instanceof Starred)) {
                    List<CompFor> clauses = parseCompClauses();
                    expectOp("]");
                    return new ListComp(first, clauses, line);
                }
                List<Expr> elts = new ArrayList<>();
                elts.add(first);
                while (matchOp(",")) {
                    if (atOp("]")) break;
                    elts.add(parseStarTest());
                }
                expectOp("]");
                return new ListExpr(elts, line);
            }
            if (t.text.equals("{")) {
                return parseDictOrSet();
            }
        }
        if (t.kind == Kind.NAME) {
            advance();
            switch (t.text) {
                case "True": return new Constant(Boolean.TRUE, line);
                case "False": return new Constant(Boolean.FALSE, line);
                case "None": return new Constant(PyAst.NONE, line);
                default: return new Name(t.text, line);
            }
        }
        throw error("invalid syntax", t);
    }

    private Expr parseDictOrSet() {
        int line = cur().line;
        expectOp("{");
        if (matchOp("}")) return new DictExpr(new ArrayList<>(), line);
        List<DictEntry> entries = new ArrayList<>();
        boolean dict = false;
        boolean setCompPossible = true;
        while (true) {
            if (atOp("**")) {
                advance();
                dict = true;
                entries.add(new DictEntry(null, parseBitOr()));
            } else {
                Expr first = parseStarTest();
                if (matchOp(":")) {
                    dict = true;
                    Expr value = parseTest();
                    if (isName("for") && entries.isEmpty()) {
                        List<CompFor> clauses = parseCompClauses();
                        expectOp("}");
                        return new DictComp(first, value, clauses, line);
                    }
                    entries.add(new DictEntry(first, value));
                } else {
                    setCompPossible = false;
                    if (isName("for") && entries.isEmpty() && entries.isEmpty()) {
                        List<CompFor> clauses = parseCompClauses();
                        expectOp("}");
                        return new SetComp(first, clauses, line);
                    }
                    if (dict) throw error("invalid syntax", cur());
                    entries.add(new DictEntry(null, first));
                    // Mark as set entry via a separate list below
                }
            }
            if (!matchOp(",")) break;
            if (atOp("}")) break;
        }
        expectOp("}");
        if (dict) {
            return new DictExpr(entries, line);
        }
        List<Expr> elts = new ArrayList<>();
        for (DictEntry e : entries) {
            if (e.key() != null) {
                // set literal with unhashable? key kept for value
                elts.add(e.key());
            } else {
                elts.add(e.value());
            }
        }
        return new SetExpr(elts, line);
    }

    private List<CompFor> parseCompClauses() {
        List<CompFor> clauses = new ArrayList<>();
        while (isName("for")) {
            int line = cur().line;
            expectName("for");
            Expr target = parseTargetList();
            expectName("in");
            Expr iter = parseOrTest();
            List<Expr> ifs = new ArrayList<>();
            while (isName("if")) {
                advance();
                ifs.add(parseOrTest());
            }
            clauses.add(new CompFor(target, iter, ifs, line));
        }
        return clauses;
    }

    private Expr parseStringSequence() {
        int line = cur().line;
        List<Expr> parts = new ArrayList<>();
        boolean sawF = false;
        boolean sawBytes = false;
        boolean sawStr = false;
        while (cur().kind == Kind.STRING || cur().kind == Kind.FSTRING) {
            Token t = advance();
            if (t.kind == Kind.STRING) {
                if ((t.flags & PyLexer.FLAG_BYTES) != 0) {
                    sawBytes = true;
                    if (sawF || sawStr) throw error("cannot mix bytes and nonbytes literals", t);
                    if ((t.flags & PyLexer.FLAG_RAW) != 0) {
                        // raw bytes already kept raw by lexer
                    }
                    parts.add(new Constant(t.value.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), t.line));
                } else {
                    sawStr = true;
                    if (sawBytes || sawF) {
                        if (sawBytes) throw error("cannot mix bytes and nonbytes literals", t);
                    }
                    parts.add(new Constant(t.value, t.line));
                }
            } else {
                sawF = true;
                if (sawBytes) throw error("cannot mix bytes and nonbytes literals", t);
                parts.add(parseFString(t));
            }
        }
        if (parts.size() == 1) return parts.get(0);
        if (sawF) {
            List<Expr> values = new ArrayList<>();
            for (Expr p : parts) {
                if (p instanceof JoinedStr js) values.addAll(js.values());
                else values.add(p);
            }
            return new JoinedStr(values, line);
        }
        StringBuilder sb = new StringBuilder();
        for (Expr p : parts) {
            if (p instanceof Constant c) {
                if (c.value() instanceof String s) sb.append(s);
                else if (c.value() instanceof byte[] b) {
                    sb.append(new String(b, java.nio.charset.StandardCharsets.ISO_8859_1));
                }
            }
        }
        if (sawBytes) {
            return new Constant(sb.toString().getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), line);
        }
        return new Constant(sb.toString(), line);
    }

    private static boolean endsWithComparison(String s) {
        String t = s.trim();
        return t.endsWith("==") || t.endsWith("!=") || t.endsWith("<=") || t.endsWith(">=") || t.endsWith(":=");
    }

    private Expr parseFString(Token t) {
        int line = t.line;
        String content = t.value;
        boolean raw = (t.flags & PyLexer.FLAG_RAW) != 0;
        List<Expr> values = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int i = 0;
        while (i < content.length()) {
            char c = content.charAt(i);
            if (c == '{') {
                if (i + 1 < content.length() && content.charAt(i + 1) == '{') {
                    literal.append('{');
                    i += 2;
                    continue;
                }
                if (literal.length() > 0) {
                    values.add(new Constant(raw ? literal.toString()
                            : PyLexer.decodeEscapes(literal.toString(), false), line));
                    literal.setLength(0);
                }
                int start = i + 1;
                int j = start;
                int depth = 0;
                char quote = 0;
                int specStart = -1;
                char conv = 0;
                int exprEnd = -1;
                int closePos = -1;
                while (j < content.length()) {
                    char ch = content.charAt(j);
                    if (quote != 0) {
                        if (ch == '\\') {
                            j += 2;
                            continue;
                        }
                        if (ch == quote) quote = 0;
                        j++;
                        continue;
                    }
                    if (ch == '\'' || ch == '"') {
                        quote = ch;
                        j++;
                        continue;
                    }
                    if (ch == '(' || ch == '[' || ch == '{') {
                        depth++;
                        j++;
                        continue;
                    }
                    if (ch == ')' || ch == ']') {
                        depth--;
                        j++;
                        continue;
                    }
                    if (ch == '}') {
                        if (depth == 0) {
                            closePos = j;
                            if (exprEnd < 0) exprEnd = j;
                            break;
                        }
                        depth--;
                        j++;
                        continue;
                    }
                    if (depth == 0) {
                        if (ch == '!' && exprEnd < 0 && j + 1 < content.length() && content.charAt(j + 1) != '=') {
                            exprEnd = j;
                            char cc = content.charAt(j + 1);
                            if (cc == 'r' || cc == 's' || cc == 'a') {
                                conv = cc;
                                j += 2;
                                continue;
                            }
                            j++;
                            continue;
                        }
                        if (ch == ':' && specStart < 0) {
                            if (exprEnd < 0) exprEnd = j;
                            specStart = j + 1;
                            int k = j + 1;
                            int sdepth = 0;
                            char sq = 0;
                            while (k < content.length()) {
                                char sc = content.charAt(k);
                                if (sq != 0) {
                                    if (sc == '\\') {
                                        k += 2;
                                        continue;
                                    }
                                    if (sc == sq) sq = 0;
                                    k++;
                                    continue;
                                }
                                if (sc == '\'' || sc == '"') {
                                    sq = sc;
                                    k++;
                                    continue;
                                }
                                if (sc == '{') sdepth++;
                                else if (sc == '}') {
                                    if (sdepth == 0) break;
                                    sdepth--;
                                }
                                k++;
                            }
                            closePos = k;
                            j = k;
                            break;
                        }
                    }
                    j++;
                }
                if (closePos < 0 || closePos >= content.length()) {
                    throw new PySyntaxError("f-string: expecting '}'", line, true);
                }
                if (exprEnd < 0) exprEnd = closePos;
                String exprText = content.substring(start, exprEnd).trim();
                if (exprText.isEmpty()) throw new PySyntaxError("f-string: empty expression", line, false);
                boolean debug = false;
                if (exprText.endsWith("=") && !endsWithComparison(exprText)) {
                    debug = true;
                    exprText = exprText.substring(0, exprText.length() - 1).trim();
                    if (exprText.isEmpty()) throw new PySyntaxError("f-string: empty expression", line, false);
                }
                Expr valueExpr;
                try {
                    valueExpr = PyParser.parseExpression(exprText);
                } catch (PySyntaxError e) {
                    throw new PySyntaxError("f-string: " + e.getMessage(), line, e.incomplete);
                }
                Expr specExpr = null;
                if (specStart >= 0) {
                    String specText = content.substring(specStart, closePos);
                    Token fake = new Token(Kind.FSTRING, specText, line, specText, raw ? PyLexer.FLAG_RAW : 0);
                    specExpr = parseFString(fake);
                }
                if (debug) {
                    values.add(new Constant(exprText + "=", line));
                    if (conv == 0 && specExpr == null) conv = 'r';
                }
                values.add(new FormattedValue(valueExpr, conv, specExpr, line));
                i = closePos + 1;
            } else if (c == '}') {
                if (i + 1 < content.length() && content.charAt(i + 1) == '}') {
                    literal.append('}');
                    i += 2;
                } else {
                    throw new PySyntaxError("f-string: single '}' is not allowed", line, false);
                }
            } else {
                literal.append(c);
                i++;
            }
        }
        if (literal.length() > 0) {
            values.add(new Constant(raw ? literal.toString() : PyLexer.decodeEscapes(literal.toString(), false), line));
        }
        return new JoinedStr(values, line);
    }

    private static Object parseNumber(Token t) {
        String raw = t.text.replace("_", "");
        if ((t.flags & 4) != 0) {
            // complex numbers are represented as a pair through PyRuntime; keep raw marker string
            return new ComplexLiteral(raw.substring(0, raw.length() - 1));
        }
        boolean isFloat = (t.flags & 1) != 0;
        try {
            if (isFloat) return Double.parseDouble(raw);
            if (raw.startsWith("0x") || raw.startsWith("0X")) return new BigInteger(raw.substring(2), 16);
            if (raw.startsWith("0o") || raw.startsWith("0O")) return new BigInteger(raw.substring(2), 8);
            if (raw.startsWith("0b") || raw.startsWith("0B")) return new BigInteger(raw.substring(2), 2);
            return new BigInteger(raw);
        } catch (NumberFormatException e) {
            throw new PySyntaxError("invalid number literal", t.line, false);
        }
    }

    public static final class ComplexLiteral {
        public final String raw;

        public ComplexLiteral(String raw) {
            this.raw = raw;
        }
    }
}
