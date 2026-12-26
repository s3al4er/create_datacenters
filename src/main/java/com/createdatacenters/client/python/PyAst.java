package com.createdatacenters.client.python;

import java.util.List;

/** AST node definitions for the DCOS Python 3 interpreter. */
public final class PyAst {
    private PyAst() {}

    public static final Object NONE = new Object();
    public static final Object ELLIPSIS = new Object();

    public interface Expr {
        int line();
    }

    public interface Stmt {
        int line();
    }

    // --- expressions -------------------------------------------------------------------------

    public record Constant(Object value, int line) implements Expr {}

    public record Name(String id, int line) implements Expr {}

    public record ListExpr(List<Expr> elts, int line) implements Expr {}

    public record TupleExpr(List<Expr> elts, int line) implements Expr {}

    public record SetExpr(List<Expr> elts, int line) implements Expr {}

    /** key == null marks a {@code **mapping} unpack entry. */
    public record DictEntry(Expr key, Expr value) {}

    public record DictExpr(List<DictEntry> entries, int line) implements Expr {}

    public record UnaryOp(String op, Expr operand, int line) implements Expr {}

    public record BinOp(Expr left, String op, Expr right, int line) implements Expr {}

    public record BoolOp(String op, List<Expr> values, int line) implements Expr {}

    public record Compare(Expr left, List<String> ops, List<Expr> comparators, int line) implements Expr {}

    public record IfExp(Expr test, Expr body, Expr orelse, int line) implements Expr {}

    public record Lambda(Params params, Expr body, int line) implements Expr {}

    public record CallArg(String keyword, Expr value, int kind, int line) implements Expr {
        /** 0 = positional, 1 = keyword, 2 = *args, 3 = **kwargs */
        @Override
        public int line() {
            return line;
        }
    }

    public record Call(Expr func, List<CallArg> args, int line) implements Expr {}

    public record Attribute(Expr value, String attr, int line) implements Expr {}

    public record Subscript(Expr value, Expr slice, int line) implements Expr {}

    public record Slice(Expr lower, Expr upper, Expr step, int line) implements Expr {}

    public record Starred(Expr value, int line) implements Expr {}

    public record CompFor(Expr target, Expr iter, List<Expr> ifs, int line) {}

    public record ListComp(Expr elt, List<CompFor> clauses, int line) implements Expr {}

    public record SetComp(Expr elt, List<CompFor> clauses, int line) implements Expr {}

    public record DictComp(Expr key, Expr value, List<CompFor> clauses, int line) implements Expr {}

    public record GeneratorExp(Expr elt, List<CompFor> clauses, int line) implements Expr {}

    public record JoinedStr(List<Expr> values, int line) implements Expr {}

    public record FormattedValue(Expr value, char conversion, Expr formatSpec, int line) implements Expr {}

    public record NamedExpr(String target, Expr value, int line) implements Expr {}

    public record Yield(Expr value, int line) implements Expr {}

    public record YieldFrom(Expr value, int line) implements Expr {}

    public record Await(Expr value, int line) implements Expr {}

    // --- statements --------------------------------------------------------------------------

    public record ExprStmt(Expr value, int line) implements Stmt {}

    public record Assign(List<Expr> targets, Expr value, int line) implements Stmt {}

    public record AugAssign(Expr target, String op, Expr value, int line) implements Stmt {}

    public record AnnAssign(Expr target, Expr annotation, Expr value, int line) implements Stmt {}

    public record If(Expr test, List<Stmt> body, List<Stmt> orelse, int line) implements Stmt {}

    public record While(Expr test, List<Stmt> body, List<Stmt> orelse, int line) implements Stmt {}

    public record For(Expr target, Expr iter, List<Stmt> body, List<Stmt> orelse, int line) implements Stmt {}

    public record FunctionDef(String name, Params params, List<Stmt> body, List<Expr> decorators,
                              int line) implements Stmt {}

    public record ClassDef(String name, List<Expr> bases, List<CallArg> keywords, List<Stmt> body,
                           List<Expr> decorators, int line) implements Stmt {}

    public record Return(Expr value, int line) implements Stmt {}

    public record Break(int line) implements Stmt {}

    public record Continue(int line) implements Stmt {}

    public record Pass(int line) implements Stmt {}

    public record Raise(Expr exc, Expr cause, int line) implements Stmt {}

    public record ExceptHandler(Expr type, String name, List<Stmt> body, int line) {}

    public record Try(List<Stmt> body, List<ExceptHandler> handlers, List<Stmt> orelse,
                      List<Stmt> finalbody, int line) implements Stmt {}

    public record WithItem(Expr contextExpr, Expr optionalVars) {}

    public record With(List<WithItem> items, List<Stmt> body, int line) implements Stmt {}

    public record ImportAlias(String name, String asName) {}

    public record Import(List<ImportAlias> names, int line) implements Stmt {}

    public record ImportFrom(int level, String module, List<ImportAlias> names, boolean star,
                             int line) implements Stmt {}

    public record Global(List<String> names, int line) implements Stmt {}

    public record Nonlocal(List<String> names, int line) implements Stmt {}

    public record Delete(List<Expr> targets, int line) implements Stmt {}

    public record Assert(Expr test, Expr msg, int line) implements Stmt {}

    // --- parameters --------------------------------------------------------------------------

    public record Param(String name, int kind, Expr defaultValue) {
        public static final int POS = 0;
        public static final int KWONLY = 1;
        public static final int VARARG = 2;
        public static final int KWARG = 3;
    }

    public record Params(List<Param> params) {}
}
