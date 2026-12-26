package com.createdatacenters.client.python;

import com.createdatacenters.client.python.PyAst.*;
import com.createdatacenters.client.python.PyLexer.PySyntaxError;
import com.createdatacenters.dcos.ScriptResourceManager;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Tree-walking interpreter for the DCOS Python 3 subset. One interpreter instance represents one
 * Python process; it owns global state, imported modules and the active call stack.
 */
public final class PyInterpreter {
    final PyEnv env;
    final Map<String, PyObj> builtins = new LinkedHashMap<>();
    final Map<String, PyTypeObj> types = new LinkedHashMap<>();
    final Map<String, PyObj> modules = new LinkedHashMap<>();
    final PyModule mainModule;
    final PyScope mainScope;
    final Random random = new Random();
    final ThreadLocal<Deque<Frame>> framesTL = ThreadLocal.withInitial(ArrayDeque::new);
    final Deque<PyObj> currentExceptions = new ArrayDeque<>();
    final Deque<PyGenerator> generatorStack = new ArrayDeque<>();
    final List<PyGenerator> allGenerators = new java.util.concurrent.CopyOnWriteArrayList<>();
    final Deque<PyInstance> selfStack = new ArrayDeque<>();
    final Deque<PyTypeObj> classStack = new ArrayDeque<>();
    final Deque<String> moduleNameStack = new ArrayDeque<>();
    String currentFile = "<stdin>";
    PyScope currentScope = null;
    int depth = 0;
    int recursionLimit = 400;
    int lastSystemExitCode = 0;
    boolean suppressOutput = false;
    int resourceTickCounter = 0;

    static final class Frame {
        final String file;
        final String func;
        int line;

        Frame(String file, String func, int line) {
            this.file = file;
            this.func = func;
            this.line = line;
        }
    }

    static final class ReturnSignal extends RuntimeException {
        final PyObj value;

        ReturnSignal(PyObj value) {
            super(null, null, false, false);
            this.value = value;
        }
    }

    static final class BreakSignal extends RuntimeException {
        BreakSignal() {
            super(null, null, false, false);
        }
    }

    static final class ContinueSignal extends RuntimeException {
        ContinueSignal() {
            super(null, null, false, false);
        }
    }

    static final class GeneratorCloseSignal extends RuntimeException {
        GeneratorCloseSignal() {
            super(null, null, false, false);
        }
    }

    public PyInterpreter(PyEnv env) {
        this.env = env;
        mainModule = new PyModule("__main__");
        mainModule.attrs.put("__name__", new PyStr("__main__"));
        modules.put("__main__", mainModule);
        mainScope = PyScope.module(mainModule.attrs);
        moduleNameStack.push("__main__");
        PyBuiltins.install(this);
        mainModule.attrs.put("__builtins__", new PyDict());
        PyObj sysMod = PyModules.create(this, "sys");
        if (sysMod != null) {
            modules.put("sys", sysMod);
            syncSysModules("sys", sysMod);
        }
    }

    // --- public entry points -----------------------------------------------------------------

    public void setArgv(List<String> argv) {
        PyObj sys = modules.get("sys");
        if (sys instanceof PyModule m) {
            PyObj old = m.attrs.get("argv");
            if (old instanceof PyList list) {
                list.items.clear();
                for (String a : argv) list.items.add(new PyStr(a));
            }
        }
    }

    public void setFileName(String file) {
        currentFile = file;
    }

    public void setMainFileName(String file) {
        mainModule.attrs.put("__file__", new PyStr(file));
    }

    /** Execute a module. Returns process exit code (0 success). */
    public int execute(String source, String filename, List<String> argv, boolean isMain) {
        PyRuntime.setCurrent(this);
        if (argv != null) setArgv(argv);
        String prevFile = currentFile;
        currentFile = filename;
        if (isMain) mainModule.attrs.put("__file__", new PyStr(filename));
        List<Stmt> stmts;
        try {
            stmts = PyParser.parseModule(source);
        } catch (PySyntaxError e) {
            printSyntaxError(e, filename);
            currentFile = prevFile;
            return 1;
        }
        frames().addLast(new Frame(filename, "<module>", 1));
        depth++;
        try {
            if (depth > recursionLimit) throw throwError("RecursionError", "maximum recursion depth exceeded");
            execBlock(stmts, mainScope);
            flushBuiltinsOut();
            return 0;
        } catch (PyRaise e) {
            if (isInstance(e.value, types.get("SystemExit"))) {
                lastSystemExitCode = systemExitCode(e.value);
                return lastSystemExitCode;
            }
            printPyException(e);
            return 1;
        } catch (StackOverflowError so) {
            PyRaise e = throwError("RecursionError", "maximum recursion depth exceeded");
            printPyException(e);
            return 1;
        } finally {
            flushBuiltinsOut();
            closeGenerators();
            frames().pollLast();
            depth--;
            currentFile = prevFile;
        }
    }

    void registerGenerator(PyGenerator g) {
        allGenerators.add(g);
    }

    void unregisterGenerator(PyGenerator g) {
        allGenerators.remove(g);
    }

    void closeGenerators() {
        for (PyGenerator g : new ArrayList<>(allGenerators)) {
            try { g.close(); } catch (Throwable ignored) { }
        }
        allGenerators.clear();
    }

    public List<Stmt> parse(String source) {
        return PyParser.parseModule(source);
    }

    public void printSyntaxError(PySyntaxError e, String filename) {
        writeErr("  File \"" + filename + "\", line " + e.line + "\n");
        writeErr("SyntaxError: " + e.getMessage() + "\n");
    }

    /** Execute REPL input already parsed. Returns 0 ok, 1 error, 2 SystemExit. */
    public int executeInteractive(List<Stmt> stmts, String filename) {
        PyRuntime.setCurrent(this);
        String prevFile = currentFile;
        currentFile = filename;
        frames().addLast(new Frame(filename, "<module>", 1));
        depth++;
        try {
            if (stmts.size() == 1 && stmts.get(0) instanceof ExprStmt es) {
                frames().peekLast().line = es.line();
                PyObj value = evalExpr(es.value(), mainScope);
                if (!(value instanceof PyNone)) {
                    builtins.put("_", value);
                    writeOut(repr(value) + "\n");
                }
            } else {
                execBlock(stmts, mainScope);
            }
            return 0;
        } catch (PyRaise e) {
            if (isInstance(e.value, types.get("SystemExit"))) {
                lastSystemExitCode = systemExitCode(e.value);
                return 2;
            }
            printPyException(e);
            return 1;
        } catch (StackOverflowError so) {
            printPyException(throwError("RecursionError", "maximum recursion depth exceeded"));
            return 1;
        } finally {
            frames().pollLast();
            depth--;
            currentFile = prevFile;
        }
    }

    int systemExitCode(PyObj exc) {
        if (exc instanceof PyInstance inst) {
            PyObj args = inst.fields.get("args");
            if (args instanceof PyTuple t) {
                if (t.items.isEmpty()) return 0;
                PyObj first = t.items.get(0);
                if (first instanceof PyNone) return 0;
                if (first instanceof PyInt i) return i.value.intValue();
                if (first instanceof PyBool b) return b.value ? 1 : 0;
                writeErr(PyFormat.str(first, this) + "\n");
                return 1;
            }
        }
        return 0;
    }

    private void flushBuiltinsOut() {
        env.flush();
    }

    void writeOut(String s) {
        env.write(s, false);
    }

    void writeErr(String s) {
        env.write(s, true);
    }

    String formatException(PyRaise e) {
        StringBuilder sb = new StringBuilder();
        if (e.frames != null && !e.frames.isEmpty()) {
            sb.append("Traceback (most recent call last):\n");
            for (PyRaise.Frame f : e.frames) {
                sb.append("  File \"").append(f.file()).append("\", line ").append(f.line())
                        .append(", in ").append(f.func()).append('\n');
            }
        }
        String s = PyFormat.str(e.value, this);
        String name = exceptionName(e.value);
        sb.append(name);
        if (!s.isEmpty()) sb.append(": ").append(s);
        sb.append('\n');
        return sb.toString();
    }

    private String exceptionName(PyObj value) {
        if (value instanceof PyInstance inst) return inst.cls.name;
        return value.typeName();
    }

    void printPyException(PyRaise e) {
        String text = formatException(e);
        for (String line : text.split("\n", -1)) {
            if (!line.isEmpty()) writeErr(line + "\n");
        }
        if (text.endsWith("\n") && text.length() == 1) writeErr("\n");
    }

    // --- exceptions --------------------------------------------------------------------------

    Deque<Frame> frames() {
        return framesTL.get();
    }

    List<PyRaise.Frame> snapshotFrames() {
        List<PyRaise.Frame> out = new ArrayList<>();
        for (Frame f : frames()) out.add(new PyRaise.Frame(f.file, f.func, f.line));
        return out;
    }

    PyRaise newRaise(PyObj value) {
        return new PyRaise(value, snapshotFrames());
    }

    PyRaise throwError(String typeName, String message) {
        return newRaise(makeException(typeName, message));
    }

    PyInstance makeException(String typeName, String message) {
        PyTypeObj t = types.get(typeName);
        if (t == null) t = types.get("RuntimeError");
        if (t == null) t = new PyBuiltinType(typeName, true);
        PyInstance inst = new PyInstance(t);
        List<PyObj> args = new ArrayList<>();
        if (message != null && !message.isEmpty()) args.add(new PyStr(message));
        inst.fields.put("args", new PyTuple(args));
        return inst;
    }

    PyRaise typeError(String msg) { return throwError("TypeError", msg); }
    PyRaise valueError(String msg) { return throwError("ValueError", msg); }
    PyRaise nameError(String msg) { return throwError("NameError", msg); }
    PyRaise indexError(String msg) { return throwError("IndexError", msg); }
    PyRaise keyError(PyObj key) { return throwError("KeyError", PyFormat.repr(key, this)); }
    PyRaise zeroDivision(String msg) { return throwError("ZeroDivisionError", msg); }
    PyRaise stopIteration() { return newRaise(new PyInstance(types.get("StopIteration"))); }
    PyRaise attributeError(PyObj obj, String name) {
        return throwError("AttributeError", "'" + obj.typeName() + "' object has no attribute '" + name + "'");
    }
    PyRaise runtimeError(String msg) { return throwError("RuntimeError", msg); }
    PyRaise overflowError(String msg) { return throwError("OverflowError", msg); }
    PyRaise fileNotFound(String path) { return throwError("FileNotFoundError", "No such file or directory: '" + path + "'"); }
    PyRaise importError(String msg) { return throwError("ModuleNotFoundError", msg); }

    boolean isStopIteration(PyObj value) {
        return isInstance(value, types.get("StopIteration"));
    }

    void checkInterrupt() {
        if ((++resourceTickCounter & 63) == 0) ScriptResourceManager.heartbeat();
        if (Thread.currentThread().isInterrupted()) {
            Thread.interrupted(); // clear so further checks do not instantly re-trigger? keep raised
            throw throwError("KeyboardInterrupt", "");
        }
    }

    // --- scopes ------------------------------------------------------------------------------

    PyObj lookup(String name, PyScope scope) {
        if (scope.globalDecls.contains(name)) {
            if (scope.globals.containsKey(name)) return scope.globals.get(name);
            if (builtins.containsKey(name)) return builtins.get(name);
            throw nameError("name '" + name + "' is not defined");
        }
        if (scope.nonlocalDecls.contains(name)) {
            PyScope s = scope.parent;
            while (s != null && !s.functionScope) s = s.parent;
            while (s != null) {
                if (s.vars.containsKey(name)) return s.vars.get(name);
                s = s.parent;
                while (s != null && !s.functionScope) s = s.parent;
            }
            throw nameError("free variable '" + name + "' referenced before assignment");
        }
        for (PyScope s = scope; s != null; s = s.parent) {
            if (s.vars.containsKey(name)) return s.vars.get(name);
        }
        if (scope.globals.containsKey(name)) return scope.globals.get(name);
        if (builtins.containsKey(name)) return builtins.get(name);
        if ("__name__".equals(name)) return new PyStr("__main__");
        throw nameError("name '" + name + "' is not defined");
    }

    void assignName(String name, PyObj value, PyScope scope) {
        if (scope.globalDecls.contains(name) || scope.moduleScope) {
            scope.globals.put(name, value);
            return;
        }
        if (scope.nonlocalDecls.contains(name)) {
            PyScope s = scope.parent;
            while (s != null && !s.functionScope) s = s.parent;
            while (s != null) {
                if (s.vars.containsKey(name)) {
                    s.vars.put(name, value);
                    return;
                }
                s = s.parent;
                while (s != null && !s.functionScope) s = s.parent;
            }
            throw throwError("SyntaxError", "no binding for nonlocal '" + name + "' found");
        }
        scope.vars.put(name, value);
    }

    void deleteName(String name, PyScope scope) {
        if (scope.globalDecls.contains(name) || scope.moduleScope) {
            if (!scope.globals.containsKey(name)) throw nameError("name '" + name + "' is not defined");
            scope.globals.remove(name);
            return;
        }
        if (scope.nonlocalDecls.contains(name)) {
            PyScope s = scope.parent;
            while (s != null && !s.functionScope) s = s.parent;
            while (s != null) {
                if (s.vars.remove(name) != null) return;
                s = s.parent;
                while (s != null && !s.functionScope) s = s.parent;
            }
            throw nameError("name '" + name + "' is not defined");
        }
        if (!scope.vars.containsKey(name)) throw nameError("name '" + name + "' is not defined");
        scope.vars.remove(name);
    }

    // --- statement execution -----------------------------------------------------------------

    void execBlock(List<Stmt> body, PyScope scope) {
        for (Stmt stmt : body) {
            checkInterrupt();
            execStmt(stmt, scope);
        }
    }

    void execStmt(Stmt stmt, PyScope scope) {
        currentScope = scope;
        Frame frame = frames().peekLast();
        if (frame != null && stmt.line() > 0) frame.line = stmt.line();
        if (stmt instanceof ExprStmt s) {
            evalExpr(s.value(), scope);
        } else if (stmt instanceof Assign s) {
            PyObj value = evalExpr(s.value(), scope);
            for (Expr target : s.targets()) assignTarget(target, value, scope);
        } else if (stmt instanceof AugAssign s) {
            augmentAssign(s.target(), s.op(), s.value(), scope, s.line());
        } else if (stmt instanceof AnnAssign s) {
            if (s.value() != null) {
                PyObj value = evalExpr(s.value(), scope);
                assignTarget(s.target(), value, scope);
            }
        } else if (stmt instanceof If s) {
            if (truthy(evalExpr(s.test(), scope))) execBlock(s.body(), scope);
            else execBlock(s.orelse(), scope);
        } else if (stmt instanceof While s) {
            execWhile(s, scope);
        } else if (stmt instanceof For s) {
            execFor(s, scope);
        } else if (stmt instanceof FunctionDef s) {
            execFunctionDef(s, scope);
        } else if (stmt instanceof ClassDef s) {
            execClassDef(s, scope);
        } else if (stmt instanceof Return s) {
            PyObj value = s.value() == null ? PyNone.INSTANCE : evalExpr(s.value(), scope);
            throw new ReturnSignal(value);
        } else if (stmt instanceof Break) {
            throw new BreakSignal();
        } else if (stmt instanceof Continue) {
            throw new ContinueSignal();
        } else if (stmt instanceof Pass) {
            // nothing
        } else if (stmt instanceof Raise s) {
            execRaise(s, scope);
        } else if (stmt instanceof Try s) {
            execTry(s, scope);
        } else if (stmt instanceof With s) {
            execWith(s, 0, scope);
        } else if (stmt instanceof Import s) {
            execImport(s, scope);
        } else if (stmt instanceof ImportFrom s) {
            execImportFrom(s, scope);
        } else if (stmt instanceof Global s) {
            scope.globalDecls.addAll(s.names());
        } else if (stmt instanceof Nonlocal s) {
            scope.nonlocalDecls.addAll(s.names());
        } else if (stmt instanceof Delete s) {
            for (Expr target : s.targets()) deleteTarget(target, scope);
        } else if (stmt instanceof Assert s) {
            if (!truthy(evalExpr(s.test(), scope))) {
                PyObj msg = s.msg() == null ? PyNone.INSTANCE : evalExpr(s.msg(), scope);
                PyInstance exc = makeException("AssertionError", "");
                if (!(msg instanceof PyNone)) {
                    exc.fields.put("args", new PyTuple(List.of(msg)));
                }
                throw newRaise(exc);
            }
        } else {
            throw runtimeError("unsupported statement: " + stmt.getClass().getSimpleName());
        }
    }

    private void execWhile(While s, PyScope scope) {
        boolean broke = false;
        while (truthy(evalExpr(s.test(), scope))) {
            checkInterrupt();
            try {
                execBlock(s.body(), scope);
            } catch (BreakSignal b) {
                broke = true;
                break;
            } catch (ContinueSignal ignored) {
            }
        }
        if (!broke) execBlock(s.orelse(), scope);
    }

    void execFor(For s, PyScope scope) {
        PyObj iterable = evalExpr(s.iter(), scope);
        PyIterator it = iterator(iterable, s.line());
        boolean broke = false;
        while (true) {
            checkInterrupt();
            PyObj item;
            try {
                item = it.next(this);
            } catch (PyRaise e) {
                if (isStopIteration(e.value)) break;
                throw e;
            }
            assignTarget(s.target(), item, scope);
            try {
                execBlock(s.body(), scope);
            } catch (BreakSignal b) {
                broke = true;
                break;
            } catch (ContinueSignal ignored) {
            }
        }
        if (!broke) execBlock(s.orelse(), scope);
    }

    private void execRaise(Raise s, PyScope scope) {
        PyObj value;
        if (s.exc() == null) {
            if (currentExceptions.isEmpty()) throw runtimeError("No active exception to reraise");
            value = currentExceptions.peek();
            throw newRaise(value);
        }
        PyObj excObj = evalExpr(s.exc(), scope);
        if (s.cause() != null) evalExpr(s.cause(), scope);
        if (excObj instanceof PyTypeObj t && t.exceptionFlag) {
            value = instantiate(t, new ArrayList<>(), new LinkedHashMap<>(), s.line());
        } else if (excObj instanceof PyInstance inst && inst.cls.exceptionFlag) {
            value = inst;
        } else if (excObj instanceof PyInstance && !instException(excObj)) {
            throw typeError("exceptions must derive from BaseException");
        } else {
            throw typeError("exceptions must derive from BaseException");
        }
        throw newRaise(value);
    }

    private boolean instException(PyObj o) {
        return o instanceof PyInstance i && i.cls.exceptionFlag;
    }

    private void execTry(Try s, PyScope scope) {
        boolean handled = false;
        PyRaise pending = null;
        try {
            try {
                execBlock(s.body(), scope);
            } catch (PyRaise e) {
                pending = e;
            } catch (ReturnSignal | BreakSignal | ContinueSignal | GeneratorCloseSignal ctrl) {
                if (!s.finalbody().isEmpty()) execBlock(s.finalbody(), scope);
                throw ctrl;
            }
            if (pending != null) {
                for (ExceptHandler h : s.handlers()) {
                    PyObj exc = pending.value;
                    boolean match;
                    if (h.type() == null) {
                        match = true;
                    } else {
                        PyObj typeSpec = evalExpr(h.type(), scope);
                        match = isInstance(exc, typeSpec);
                    }
                    if (!match) continue;
                    handled = true;
                    currentExceptions.push(exc);
                    try {
                        if (h.name() != null) assignName(h.name(), exc, scope);
                        execBlock(h.body(), scope);
                    } finally {
                        currentExceptions.pop();
                    }
                    break;
                }
                if (!handled) throw pending;
            } else {
                execBlock(s.orelse(), scope);
            }
        } finally {
            if (!s.finalbody().isEmpty()) execBlock(s.finalbody(), scope);
        }
    }

    private void execWith(With s, int index, PyScope scope) {
        if (index >= s.items().size()) {
            execBlock(s.body(), scope);
            return;
        }
        WithItem item = s.items().get(index);
        PyObj ctx = evalExpr(item.contextExpr(), scope);
        PyObj enter = getAttr(ctx, "__enter__", s.line());
        PyObj exit = getAttr(ctx, "__exit__", s.line());
        PyObj entered = call(enter, new ArrayList<>(), new LinkedHashMap<>(), s.line());
        if (item.optionalVars() != null) assignTarget(item.optionalVars(), entered, scope);
        PyRaise pending = null;
        RuntimeException control = null;
        try {
            execWith(s, index + 1, scope);
        } catch (PyRaise e) {
            pending = e;
        } catch (RuntimeException ctrl) {
            control = ctrl;
        }
        if (pending != null) {
            PyObj res = call(exit, List.of(
                    types.get("BaseException"),
                    pending.value,
                    PyNone.INSTANCE), new LinkedHashMap<>(), s.line());
            if (!truthy(res) || res instanceof PyNone) throw pending;
        } else {
            call(exit, List.of(PyNone.INSTANCE, PyNone.INSTANCE, PyNone.INSTANCE),
                    new LinkedHashMap<>(), s.line());
            if (control != null) throw control;
        }
    }

    // --- target assignment -------------------------------------------------------------------

    void assignTarget(Expr target, PyObj value, PyScope scope) {
        if (target instanceof Name n) {
            assignName(n.id(), value, scope);
        } else if (target instanceof Attribute a) {
            PyObj obj = evalExpr(a.value(), scope);
            setAttr(obj, a.attr(), value, a.line());
        } else if (target instanceof Subscript sub) {
            PyObj obj = evalExpr(sub.value(), scope);
            PyObj key = evalExpr(sub.slice(), scope);
            setItem(obj, key, value, sub.line());
        } else if (target instanceof TupleExpr t) {
            assignSequence(t.elts(), value, scope, t.line());
        } else if (target instanceof ListExpr l) {
            assignSequence(l.elts(), value, scope, l.line());
        } else if (target instanceof Starred st) {
            assignTarget(st.value(), new PyList(toList(value)), scope);
        } else {
            throw typeError("cannot assign to this expression");
        }
    }

    private void assignSequence(List<Expr> targets, PyObj value, PyScope scope, int line) {
        List<PyObj> values = toList(value);
        int starIndex = -1;
        for (int i = 0; i < targets.size(); i++) {
            if (targets.get(i) instanceof Starred) {
                if (starIndex >= 0) throw throwError("SyntaxError", "multiple starred expressions in assignment");
                starIndex = i;
            }
        }
        if (starIndex < 0) {
            if (values.size() != targets.size()) {
                throw valueError("not enough values to unpack (expected " + targets.size() + ", got " + values.size() + ")");
            }
            for (int i = 0; i < targets.size(); i++) assignTarget(targets.get(i), values.get(i), scope);
        } else {
            int before = starIndex;
            int after = targets.size() - starIndex - 1;
            if (values.size() < before + after) {
                throw valueError("not enough values to unpack (expected at least " + (before + after) + ", got " + values.size() + ")");
            }
            for (int i = 0; i < before; i++) assignTarget(targets.get(i), values.get(i), scope);
            List<PyObj> mid = new ArrayList<>(values.subList(before, values.size() - after));
            assignTarget(((Starred) targets.get(starIndex)).value(), new PyList(mid), scope);
            for (int i = 0; i < after; i++) {
                assignTarget(targets.get(starIndex + 1 + i), values.get(values.size() - after + i), scope);
            }
        }
    }

    private void deleteTarget(Expr target, PyScope scope) {
        if (target instanceof Name n) {
            deleteName(n.id(), scope);
        } else if (target instanceof Attribute a) {
            delAttr(evalExpr(a.value(), scope), a.attr(), a.line());
        } else if (target instanceof Subscript s) {
            delItem(evalExpr(s.value(), scope), evalExpr(s.slice(), scope), s.line());
        } else if (target instanceof TupleExpr t) {
            for (Expr e : t.elts()) deleteTarget(e, scope);
        } else if (target instanceof ListExpr l) {
            for (Expr e : l.elts()) deleteTarget(e, scope);
        } else {
            throw typeError("cannot delete this expression");
        }
    }

    private void augmentAssign(Expr target, String op, Expr valueExpr, PyScope scope, int line) {
        if (target instanceof Name n) {
            PyObj left = lookup(n.id(), scope);
            PyObj right = evalExpr(valueExpr, scope);
            assignName(n.id(), inplaceOp(left, op, right, line), scope);
        } else if (target instanceof Attribute a) {
            PyObj obj = evalExpr(a.value(), scope);
            PyObj left = getAttr(obj, a.attr(), line);
            PyObj right = evalExpr(valueExpr, scope);
            setAttr(obj, a.attr(), inplaceOp(left, op, right, line), line);
        } else if (target instanceof Subscript s) {
            PyObj obj = evalExpr(s.value(), scope);
            PyObj key = evalExpr(s.slice(), scope);
            PyObj left = getItem(obj, key, line);
            PyObj right = evalExpr(valueExpr, scope);
            setItem(obj, key, inplaceOp(left, op, right, line), line);
        } else {
            throw typeError("illegal expression for augmented assignment");
        }
    }

    // --- function / class definitions --------------------------------------------------------

    private void execFunctionDef(FunctionDef s, PyScope scope) {
        List<PyObj> decoratorValues = new ArrayList<>();
        for (Expr d : s.decorators()) decoratorValues.add(evalExpr(d, scope));
        PyObj fn = createFunction(s.name(), s.params(), s.body(), null, scope,
                findDocstring(s.body()));
        for (int i = decoratorValues.size() - 1; i >= 0; i--) {
            fn = call(decoratorValues.get(i), List.of(fn), new LinkedHashMap<>(), s.line());
        }
        assignName(s.name(), fn, scope);
    }

    PyFunction createFunction(String name, Params params, List<Stmt> body, Expr lambdaBody,
                              PyScope defScope, String doc) {
        PyScope closure = defScope.enclosingNonClass();
        if (closure == null) closure = mainScope;
        List<PyObj> defaults = new ArrayList<>();
        Map<String, PyObj> kwDefaults = new LinkedHashMap<>();
        for (Param p : params.params()) {
            if (p.defaultValue() != null) {
                PyObj val = evalExpr(p.defaultValue(), defScope);
                if (p.kind() == Param.KWONLY) kwDefaults.put(p.name(), val);
                else if (p.kind() == Param.POS) defaults.add(val);
            }
        }
        boolean generator = lambdaBody == null && containsYield(body);
        return new PyFunction(name, currentFile, params, body, lambdaBody, closure, defaults, kwDefaults,
                generator, doc, currentModuleName());
    }

    private static String findDocstring(List<Stmt> body) {
        if (body.isEmpty()) return null;
        if (body.get(0) instanceof ExprStmt es && es.value() instanceof Constant c && c.value() instanceof String s) {
            return s;
        }
        return null;
    }

    private static boolean containsYield(List<Stmt> body) {
        if (body == null) return false;
        for (Stmt s : body) {
            if (stmtHasYield(s)) return true;
        }
        return false;
    }

    private static boolean stmtHasYield(Stmt s) {
        if (s instanceof ExprStmt e) return exprHasYield(e.value());
        if (s instanceof Assign a) return exprHasYield(a.value());
        if (s instanceof AugAssign a) return exprHasYield(a.value());
        if (s instanceof AnnAssign a) return a.value() != null && exprHasYield(a.value());
        if (s instanceof If i) return exprHasYield(i.test()) || containsYield(i.body()) || containsYield(i.orelse());
        if (s instanceof While w) return exprHasYield(w.test()) || containsYield(w.body()) || containsYield(w.orelse());
        if (s instanceof For f) return exprHasYield(f.iter()) || containsYield(f.body()) || containsYield(f.orelse());
        if (s instanceof Return r) return r.value() != null && exprHasYield(r.value());
        if (s instanceof Try t) {
            if (containsYield(t.body()) || containsYield(t.orelse()) || containsYield(t.finalbody())) return true;
            for (ExceptHandler h : t.handlers()) if (containsYield(h.body())) return true;
            return false;
        }
        if (s instanceof With w) {
            for (WithItem it : w.items()) if (exprHasYield(it.contextExpr())) return true;
            return containsYield(w.body());
        }
        if (s instanceof Raise r) return r.exc() != null && exprHasYield(r.exc());
        if (s instanceof Assert a) return exprHasYield(a.test());
        return false;
    }

    private static boolean exprHasYield(Expr e) {
        if (e == null) return false;
        if (e instanceof Yield || e instanceof YieldFrom) return true;
        if (e instanceof UnaryOp u) return exprHasYield(u.operand());
        if (e instanceof BinOp b) return exprHasYield(b.left()) || exprHasYield(b.right());
        if (e instanceof BoolOp b) return b.values().stream().anyMatch(PyInterpreter::exprHasYield);
        if (e instanceof Compare c) {
            if (exprHasYield(c.left())) return true;
            return c.comparators().stream().anyMatch(PyInterpreter::exprHasYield);
        }
        if (e instanceof IfExp i) return exprHasYield(i.test()) || exprHasYield(i.body()) || exprHasYield(i.orelse());
        if (e instanceof Call c) {
            if (exprHasYield(c.func())) return true;
            for (CallArg a : c.args()) if (exprHasYield(a.value())) return true;
            return false;
        }
        if (e instanceof Attribute a) return exprHasYield(a.value());
        if (e instanceof Subscript s) return exprHasYield(s.value()) || exprHasYield(s.slice());
        if (e instanceof Slice s) return exprHasYield(s.lower()) || exprHasYield(s.upper()) || exprHasYield(s.step());
        if (e instanceof ListExpr l) return l.elts().stream().anyMatch(PyInterpreter::exprHasYield);
        if (e instanceof TupleExpr t) return t.elts().stream().anyMatch(PyInterpreter::exprHasYield);
        if (e instanceof SetExpr s) return s.elts().stream().anyMatch(PyInterpreter::exprHasYield);
        if (e instanceof DictExpr d) return d.entries().stream().anyMatch(en -> exprHasYield(en.key()) || exprHasYield(en.value()));
        if (e instanceof Starred s) return exprHasYield(s.value());
        if (e instanceof JoinedStr j) return j.values().stream().anyMatch(PyInterpreter::exprHasYield);
        if (e instanceof FormattedValue f) return exprHasYield(f.value()) || exprHasYield(f.formatSpec());
        if (e instanceof NamedExpr n) return exprHasYield(n.value());
        if (e instanceof GeneratorExp g) return exprHasYield(g.elt());
        return false;
    }

    private void execClassDef(ClassDef s, PyScope scope) {
        List<PyObj> decoratorValues = new ArrayList<>();
        for (Expr d : s.decorators()) decoratorValues.add(evalExpr(d, scope));
        List<PyObj> bases = new ArrayList<>();
        for (Expr b : s.bases()) bases.add(evalExpr(b, scope));
        if (bases.isEmpty()) bases.add(types.get("object"));
        for (PyObj b : bases) {
            if (!(b instanceof PyTypeObj)) throw typeError("bases must be types");
        }
        Map<String, PyObj> keywords = new LinkedHashMap<>();
        for (CallArg kw : s.keywords()) {
            if (kw.kind() == 1) keywords.put(kw.keyword(), evalExpr(kw.value(), scope));
            else if (kw.kind() == 3) {
                PyObj m = evalExpr(kw.value(), scope);
                if (m instanceof PyDict d) {
                    for (Map.Entry<PyObj, PyObj> en : d.map.entrySet()) {
                        if (en.getKey() instanceof PyStr ks) keywords.put(ks.value, en.getValue());
                    }
                }
            }
        }
        PyClass cls = new PyClass(s.name(), bases);
        cls.moduleName = currentModuleName();
        if (keywords.containsKey("metaclass")) {
            PyObj meta = keywords.get("metaclass");
            if (meta != types.get("type")) {
                // metaclass support is limited; ignore custom metaclasses
            }
        }
        String doc = findDocstring(s.body());
        if (doc != null) cls.dict.put("__doc__", new PyStr(doc));
        PyScope classScope = PyScope.classBody(scope, scope.globals);
        classScope.vars.put("__module__", new PyStr(cls.moduleName));
        classScope.vars.put("__qualname__", new PyStr(s.name()));
        execBlock(s.body(), classScope);
        cls.dict.putAll(classScope.vars);
        cls.dict.putIfAbsent("__module__", new PyStr(cls.moduleName));
        for (PyObj b : bases) {
            if (b instanceof PyTypeObj bt && bt.exceptionFlag) cls.exceptionFlag = true;
        }
        PyObj classObj = cls;
        for (int i = decoratorValues.size() - 1; i >= 0; i--) {
            classObj = call(decoratorValues.get(i), List.of(classObj), new LinkedHashMap<>(), s.line());
        }
        assignName(s.name(), classObj, scope);
    }

    String currentModuleName() {
        return moduleNameStack.isEmpty() ? "__main__" : moduleNameStack.peek();
    }

    // --- expression evaluation ---------------------------------------------------------------

    PyObj evalExpr(Expr e, PyScope scope) {
        currentScope = scope;
        Frame frame = frames().peekLast();
        if (frame != null && e.line() > 0) frame.line = e.line();
        if (e instanceof Constant c) return constantValue(c.value());
        if (e instanceof Name n) return lookup(n.id(), scope);
        if (e instanceof UnaryOp u) return evalUnary(u, scope);
        if (e instanceof BinOp b) {
            PyObj left = evalExpr(b.left(), scope);
            PyObj right = evalExpr(b.right(), scope);
            return binaryOp(left, b.op(), right, b.line());
        }
        if (e instanceof BoolOp b) {
            PyObj last = null;
            for (Expr v : b.values()) {
                last = evalExpr(v, scope);
                boolean t = truthy(last);
                if (b.op().equals("and") && !t) return last;
                if (b.op().equals("or") && t) return last;
            }
            return last;
        }
        if (e instanceof Compare c) {
            PyObj left = evalExpr(c.left(), scope);
            for (int i = 0; i < c.ops().size(); i++) {
                PyObj right = evalExpr(c.comparators().get(i), scope);
                if (!compareOp(c.ops().get(i), left, right, c.line())) return PyBool.FALSE;
                left = right;
            }
            return PyBool.TRUE;
        }
        if (e instanceof IfExp i) {
            return truthy(evalExpr(i.test(), scope)) ? evalExpr(i.body(), scope) : evalExpr(i.orelse(), scope);
        }
        if (e instanceof Lambda l) {
            return createFunction("<lambda>", l.params(), null, l.body(), scope, null);
        }
        if (e instanceof Call c) return evalCall(c, scope);
        if (e instanceof Attribute a) {
            return getAttr(evalExpr(a.value(), scope), a.attr(), a.line());
        }
        if (e instanceof Subscript s) {
            PyObj obj = evalExpr(s.value(), scope);
            PyObj key = evalExpr(s.slice(), scope);
            return getItem(obj, key, s.line());
        }
        if (e instanceof Slice s) {
            PyObj lower = s.lower() == null ? PyNone.INSTANCE : evalExpr(s.lower(), scope);
            PyObj upper = s.upper() == null ? PyNone.INSTANCE : evalExpr(s.upper(), scope);
            PyObj step = s.step() == null ? PyNone.INSTANCE : evalExpr(s.step(), scope);
            return new PySlice(lower, upper, step);
        }
        if (e instanceof ListExpr l) {
            PyList out = new PyList();
            for (Expr elt : l.elts()) addElt(out.items, evalExpr(elt, scope));
            return out;
        }
        if (e instanceof TupleExpr t) {
            List<PyObj> out = new ArrayList<>();
            for (Expr elt : t.elts()) addElt(out, evalExpr(elt, scope));
            return new PyTuple(out);
        }
        if (e instanceof SetExpr s) {
            PySet out = new PySet();
            for (Expr elt : s.elts()) {
                PyObj v = evalExpr(elt, scope);
                if (elt instanceof Starred) {
                    for (PyObj item : toList(v)) out.add(item, this);
                } else {
                    out.add(v, this);
                }
            }
            return out;
        }
        if (e instanceof DictExpr d) {
            PyDict out = new PyDict();
            for (DictEntry entry : d.entries()) {
                if (entry.key() == null) {
                    PyObj mapping = evalExpr(entry.value(), scope);
                    if (mapping instanceof PyDict md) {
                        out.map.putAll(md.map);
                    } else {
                        PyObj keys = getAttr(mapping, "keys", d.line());
                        for (PyObj k : toList(call(keys, new ArrayList<>(), new LinkedHashMap<>(), d.line()))) {
                            out.pySetItem(k, getItem(mapping, k, d.line()), this);
                        }
                    }
                } else {
                    out.pySetItem(evalExpr(entry.key(), scope), evalExpr(entry.value(), scope), this);
                }
            }
            return out;
        }
        if (e instanceof Starred st) {
            // starred expression outside a container/call: return the iterable unchanged
            return evalExpr(st.value(), scope);
        }
        if (e instanceof ListComp c) {
            List<PyObj> out = new ArrayList<>();
            PyScope comp = PyScope.function(scope, scope.globals);
            evalComp(0, c.clauses(), comp, () -> out.add(evalExpr(c.elt(), comp)), c.line());
            return new PyList(out);
        }
        if (e instanceof SetComp c) {
            PySet out = new PySet();
            PyScope comp = PyScope.function(scope, scope.globals);
            evalComp(0, c.clauses(), comp, () -> out.add(evalExpr(c.elt(), comp), this), c.line());
            return out;
        }
        if (e instanceof DictComp c) {
            PyDict out = new PyDict();
            PyScope comp = PyScope.function(scope, scope.globals);
            evalComp(0, c.clauses(), comp, () -> out.pySetItem(evalExpr(c.key(), comp), evalExpr(c.value(), comp), this), c.line());
            return out;
        }
        if (e instanceof GeneratorExp g) {
            PyScope outer = scope;
            PyGenerator gen = new PyGenerator(this, "<genexpr>", () -> {
                PyScope comp = PyScope.function(outer, outer.globals);
                evalComp(0, g.clauses(), comp, () -> yieldValue(evalExpr(g.elt(), comp)), g.line());
            });
            return gen;
        }
        if (e instanceof JoinedStr j) {
            StringBuilder sb = new StringBuilder();
            for (Expr part : j.values()) {
                if (part instanceof Constant c && c.value() instanceof String s) sb.append(s);
                else sb.append(PyFormat.str(evalExpr(part, scope), this));
            }
            return new PyStr(sb.toString());
        }
        if (e instanceof FormattedValue f) {
            PyObj val = evalExpr(f.value(), scope);
            if (f.conversion() == 'r') val = new PyStr(repr(val));
            else if (f.conversion() == 's') val = new PyStr(str(val));
            else if (f.conversion() == 'a') val = new PyStr(PyFormat.asciiString(repr(val)));
            String spec = "";
            if (f.formatSpec() != null) {
                PyObj sp = evalExpr(f.formatSpec(), scope);
                spec = sp instanceof PyStr s ? s.value : str(sp);
            }
            return new PyStr(PyFormat.formatValue(val, spec, this));
        }
        if (e instanceof NamedExpr n) {
            PyObj val = evalExpr(n.value(), scope);
            assignName(n.target(), val, scope);
            return val;
        }
        if (e instanceof Yield y) {
            PyObj val = y.value() == null ? PyNone.INSTANCE : evalExpr(y.value(), scope);
            return yieldValue(val);
        }
        if (e instanceof YieldFrom y) {
            PyObj iterable = evalExpr(y.value(), scope);
            PyIterator it = iterator(iterable, y.line());
            while (true) {
                PyObj item;
                try {
                    item = it.next(this);
                } catch (PyRaise ex) {
                    if (isStopIteration(ex.value)) break;
                    throw ex;
                }
                yieldValue(item);
            }
            return PyNone.INSTANCE;
        }
        if (e instanceof Await) {
            throw runtimeError("await is not supported");
        }
        throw runtimeError("unsupported expression: " + e.getClass().getSimpleName());
    }

    private void evalComp(int idx, List<CompFor> clauses, PyScope scope, Runnable emit, int line) {
        if (idx >= clauses.size()) {
            emit.run();
            return;
        }
        CompFor c = clauses.get(idx);
        PyObj iterable = evalExpr(c.iter(), scope);
        PyIterator it = iterator(iterable, c.line());
        while (true) {
            checkInterrupt();
            PyObj item;
            try {
                item = it.next(this);
            } catch (PyRaise e) {
                if (isStopIteration(e.value)) break;
                throw e;
            }
            PyScope inner = scope;
            assignTarget(c.target(), item, inner);
            boolean ok = true;
            for (Expr cond : c.ifs()) {
                if (!truthy(evalExpr(cond, inner))) {
                    ok = false;
                    break;
                }
            }
            if (ok) evalComp(idx + 1, clauses, inner, emit, line);
        }
    }

    private void addElt(List<PyObj> out, PyObj v) {
        out.add(v);
    }

    private static PyObj constantValue(Object value) {
        if (value == PyAst.NONE) return PyNone.INSTANCE;
        if (value == PyAst.ELLIPSIS) return PyEllipsis.INSTANCE;
        if (value instanceof String s) return new PyStr(s);
        if (value instanceof BigInteger bi) return new PyInt(bi);
        if (value instanceof Double d) return new PyFloat(d);
        if (value instanceof Boolean b) return PyBool.of(b);
        if (value instanceof byte[] b) return new PyBytes(b);
        if (value instanceof PyParser.ComplexLiteral cl) {
            return new PyComplex(0.0, Double.parseDouble(cl.raw));
        }
        return PyNone.INSTANCE;
    }

    PyObj evalCall(Call c, PyScope scope) {
        PyObj func = evalExpr(c.func(), scope);
        List<PyObj> args = new ArrayList<>();
        Map<String, PyObj> kwargs = new LinkedHashMap<>();
        for (CallArg a : c.args()) {
            if (a.kind() == 0) {
                PyObj v = evalExpr(a.value(), scope);
                args.add(v);
            } else if (a.kind() == 1) {
                kwargs.put(a.keyword(), evalExpr(a.value(), scope));
            } else if (a.kind() == 2) {
                PyObj v = evalExpr(a.value(), scope);
                for (PyObj item : toList(v)) args.add(item);
            } else if (a.kind() == 3) {
                PyObj v = evalExpr(a.value(), scope);
                if (!(v instanceof PyDict d)) throw typeError("argument after ** must be a mapping");
                for (Map.Entry<PyObj, PyObj> en : d.map.entrySet()) {
                    if (!(en.getKey() instanceof PyStr ks)) throw typeError("keywords must be strings");
                    kwargs.put(ks.value, en.getValue());
                }
            }
        }
        return call(func, args, kwargs, c.line());
    }

    PyObj evalUnary(UnaryOp u, PyScope scope) {
        if (u.op().equals("not")) return PyBool.of(!truthy(evalExpr(u.operand(), scope)));
        PyObj v = evalExpr(u.operand(), scope);
        if (u.op().equals("-")) {
            if (v instanceof PyInt i) return new PyInt(i.value.negate());
            if (v instanceof PyBool b) return new PyInt(b.value ? -1 : 0);
            if (v instanceof PyFloat f) return new PyFloat(-f.value);
            if (v instanceof PyComplex c) return new PyComplex(-c.real, -c.imag);
            PyObj m = tryDunder(v, "__neg__", new ArrayList<>(), u.line());
            if (m != null) return m;
            throw typeError("bad operand type for unary -: '" + v.typeName() + "'");
        }
        if (u.op().equals("+")) {
            if (PyRuntime.isRealNumber(v) || v instanceof PyComplex) return v;
            PyObj m = tryDunder(v, "__pos__", new ArrayList<>(), u.line());
            if (m != null) return m;
            throw typeError("bad operand type for unary +: '" + v.typeName() + "'");
        }
        if (u.op().equals("~")) {
            if (PyRuntime.isInteger(v)) return new PyInt(PyRuntime.toBigInt(v, this).not());
            PyObj m = tryDunder(v, "__invert__", new ArrayList<>(), u.line());
            if (m != null) return m;
            throw typeError("bad operand type for unary ~: '" + v.typeName() + "'");
        }
        throw runtimeError("unknown unary operator " + u.op());
    }

    // --- iteration / protocols ---------------------------------------------------------------

    PyIterator iterator(PyObj obj, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__iter__");
            if (f != null) {
                PyObj bound = bindDescriptor(f, inst, inst.cls);
                PyObj res = call(bound, new ArrayList<>(), new LinkedHashMap<>(), line);
                return iteratorFromIterResult(res, line);
            }
            if (findClassAttr(inst.cls, "__getitem__") != null) {
                final int[] idx = {0};
                return interp -> {
                    try {
                        return callMethod(inst, "__getitem__", List.of(new PyInt(idx[0]++)), null, line);
                    } catch (PyRaise e) {
                        if (isInstance(e.value, types.get("IndexError")) || isStopIteration(e.value)) throw interp.stopIteration();
                        throw e;
                    }
                };
            }
        }
        if (obj instanceof PyIterObject io) return io.iterator;
        if (obj instanceof PyGenerator g) return g::nextValue;
        return obj.pyIter(this);
    }

    private PyIterator iteratorFromIterResult(PyObj res, int line) {
        if (res instanceof PyGenerator g) return g::nextValue;
        if (res instanceof PyIterObject io) return io.iterator;
        if (res instanceof PyInstance inst) {
            if (findClassAttr(inst.cls, "__next__") != null) {
                return interp -> callMethod(inst, "__next__", new ArrayList<>(), null, line);
            }
            if (findClassAttr(inst.cls, "__iter__") != null) {
                PyObj again = callMethod(inst, "__iter__", new ArrayList<>(), null, line);
                if (again != res) return iteratorFromIterResult(again, line);
            }
        }
        return res.pyIter(this);
    }

    List<PyObj> toList(PyObj obj) {
        if (obj instanceof PyIterableHelper h) return h.toList(this);
        PyIterator it = iterator(obj, 0);
        List<PyObj> out = new ArrayList<>();
        while (true) {
            try {
                out.add(it.next(this));
            } catch (PyRaise e) {
                if (isStopIteration(e.value)) break;
                throw e;
            }
        }
        return out;
    }

    boolean truthy(PyObj o) {
        if (o instanceof PyInstance inst) {
            Found b = findClassAttr(inst.cls, "__bool__");
            if (b != null) {
                PyObj res = call(bindDescriptor(b, inst, inst.cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
                if (!(res instanceof PyBool)) throw typeError("__bool__ should return bool");
                return ((PyBool) res).value;
            }
            Found l = findClassAttr(inst.cls, "__len__");
            if (l != null) {
                PyObj res = call(bindDescriptor(l, inst, inst.cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
                return truthy(res);
            }
            return true;
        }
        return o.truthy();
    }

    int hash(PyObj o) {
        if (o instanceof PyInstance inst) {
            Found h = findClassAttr(inst.cls, "__hash__");
            if (h == null) {
                if (findClassAttr(inst.cls, "__eq__") != null) throw typeError("unhashable type: '" + inst.cls.name + "'");
                return System.identityHashCode(o);
            }
            PyObj hv = h.value;
            if (hv instanceof PyNone) throw typeError("unhashable type: '" + inst.cls.name + "'");
            PyObj res = call(bindDescriptor(h, inst, inst.cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
            return PyRuntime.toBigInt(res, this).intValue();
        }
        if (o instanceof PyList || o instanceof PyDict || o instanceof PySet) {
            throw typeError("unhashable type: '" + o.typeName() + "'");
        }
        return o.pyHash();
    }

    boolean equal(PyObj a, PyObj b) {
        if (a == b) return true;
        if (a instanceof PyInstance ia) {
            Found eq = findClassAttr(ia.cls, "__eq__");
            if (eq != null) {
                PyObj res = call(bindDescriptor(eq, ia, ia.cls), List.of(b), new LinkedHashMap<>(), 0);
                if (!(res instanceof PyNotImplemented)) return truthy(res);
            } else {
                return a == b;
            }
        }
        if (a instanceof PyList la && b instanceof PyList lb) {
            if (la.items.size() != lb.items.size()) return false;
            for (int i = 0; i < la.items.size(); i++) if (!equal(la.items.get(i), lb.items.get(i))) return false;
            return true;
        }
        if (a instanceof PyTuple ta && b instanceof PyTuple tb) {
            if (ta.items.size() != tb.items.size()) return false;
            for (int i = 0; i < ta.items.size(); i++) if (!equal(ta.items.get(i), tb.items.get(i))) return false;
            return true;
        }
        if (a instanceof PyDict da && b instanceof PyDict db) {
            if (da.map.size() != db.map.size()) return false;
            for (Map.Entry<PyObj, PyObj> e : da.map.entrySet()) {
                if (!db.map.containsKey(e.getKey())) return false;
                if (!equal(e.getValue(), db.map.get(e.getKey()))) return false;
            }
            return true;
        }
        if (a instanceof PySet sa && b instanceof PySet sb) {
            if (sa.items.size() != sb.items.size()) return false;
            return sa.items.containsAll(sb.items) && sb.items.containsAll(sa.items);
        }
        if (a instanceof PySet sa && b instanceof PyFrozenSet sb) {
            if (sa.items.size() != sb.items.size()) return false;
            return sa.items.containsAll(sb.items) && sb.items.containsAll(sa.items);
        }
        if (a instanceof PyFrozenSet fa && b instanceof PyFrozenSet fb) return fa.items.equals(fb.items);
        if (a instanceof PyFrozenSet fa && b instanceof PySet sb) {
            if (fa.items.size() != sb.items.size()) return false;
            return fa.items.containsAll(sb.items) && sb.items.containsAll(fa.items);
        }
        if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
            return a.pyEquals(b);
        }
        return a.pyEquals(b);
    }

    boolean compareOp(String op, PyObj a, PyObj b, int line) {
        if (op.equals("is")) return a == b;
        if (op.equals("is not")) return a != b;
        if (op.equals("in")) return contains(b, a, line);
        if (op.equals("not in")) return !contains(b, a, line);
        if (op.equals("==")) return equal(a, b);
        if (op.equals("!=")) return !equal(a, b);
        String dunder = switch (op) {
            case "<" -> "__lt__";
            case "<=" -> "__le__";
            case ">" -> "__gt__";
            case ">=" -> "__ge__";
            default -> null;
        };
        if (a instanceof PyInstance ia && dunder != null) {
            Found f = findClassAttr(ia.cls, dunder);
            if (f != null) {
                PyObj res = call(bindDescriptor(f, ia, ia.cls), List.of(b), new LinkedHashMap<>(), line);
                if (!(res instanceof PyNotImplemented)) return truthy(res);
            }
        }
        if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
            return numericOrder(op, a, b);
        }
        if (a instanceof PyStr sa && b instanceof PyStr sb) {
            return orderResult(op, sa.value.compareTo(sb.value));
        }
        if (a instanceof PyBytes ba && b instanceof PyBytes bb) {
            return orderResult(op, compareBytes(ba.value, bb.value));
        }
        if (a instanceof PyList la && b instanceof PyList lb) {
            return compareSequences(op, la.items, lb.items, line);
        }
        if (a instanceof PyTuple ta && b instanceof PyTuple tb) {
            return compareSequences(op, ta.items, tb.items, line);
        }
        if ((a instanceof PySet || a instanceof PyFrozenSet) && (b instanceof PySet || b instanceof PyFrozenSet)) {
            Set<PyObj> sa = a instanceof PySet s ? s.items : ((PyFrozenSet) a).items;
            Set<PyObj> sb = b instanceof PySet s ? s.items : ((PyFrozenSet) b).items;
            return switch (op) {
                case "<" -> sa.size() < sb.size() && sb.containsAll(sa);
                case "<=" -> sb.containsAll(sa);
                case ">" -> sa.size() > sb.size() && sa.containsAll(sb);
                case ">=" -> sa.containsAll(sb);
                default -> false;
            };
        }
        // reflected comparison
        PyObj other = b;
        if (other instanceof PyInstance ib) {
            String rev = switch (op) {
                case "<" -> "__gt__";
                case "<=" -> "__ge__";
                case ">" -> "__lt__";
                case ">=" -> "__le__";
                default -> null;
            };
            if (rev != null) {
                Found f = findClassAttr(ib.cls, rev);
                if (f != null) {
                    PyObj res = call(bindDescriptor(f, ib, ib.cls), List.of(a), new LinkedHashMap<>(), line);
                    if (!(res instanceof PyNotImplemented)) return truthy(res);
                }
            }
        }
        throw typeError("'" + op + "' not supported between instances of '" + a.typeName() + "' and '" + b.typeName() + "'");
    }

    private boolean numericOrder(String op, PyObj a, PyObj b) {
        if (a instanceof PyFloat fa && Double.isNaN(fa.value)) return false;
        if (b instanceof PyFloat fb && Double.isNaN(fb.value)) return false;
        int cmp;
        if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
            cmp = PyRuntime.toBigInt(a, this).compareTo(PyRuntime.toBigInt(b, this));
        } else {
            BigDecimal da = toBigDecimal(a);
            BigDecimal db = toBigDecimal(b);
            cmp = da.compareTo(db);
        }
        return orderResult(op, cmp);
    }

    private BigDecimal toBigDecimal(PyObj o) {
        if (PyRuntime.isInteger(o)) return new BigDecimal(PyRuntime.toBigInt(o, this));
        double d = ((PyFloat) o).value;
        if (Double.isInfinite(d)) return d > 0 ? new BigDecimal(Double.MAX_VALUE) : new BigDecimal(-Double.MAX_VALUE);
        return new BigDecimal(d);
    }

    private static boolean orderResult(String op, int cmp) {
        return switch (op) {
            case "<" -> cmp < 0;
            case "<=" -> cmp <= 0;
            case ">" -> cmp > 0;
            case ">=" -> cmp >= 0;
            default -> false;
        };
    }

    private boolean compareSequences(String op, List<PyObj> a, List<PyObj> b, int line) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) {
            if (!equal(a.get(i), b.get(i))) {
                return compareOp(op, a.get(i), b.get(i), line) || false;
            }
        }
        int cmp = Integer.compare(a.size(), b.size());
        return orderResult(op, cmp);
    }

    private static int compareBytes(byte[] a, byte[] b) {
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int c = (a[i] & 0xFF) - (b[i] & 0xFF);
            if (c != 0) return c;
        }
        return Integer.compare(a.length, b.length);
    }

    boolean contains(PyObj container, PyObj item, int line) {
        if (container instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__contains__");
            if (f != null) {
                return truthy(call(bindDescriptor(f, inst, inst.cls), List.of(item), new LinkedHashMap<>(), line));
            }
            if (findClassAttr(inst.cls, "__iter__") != null || findClassAttr(inst.cls, "__getitem__") != null) {
                PyIterator it = iterator(inst, line);
                while (true) {
                    try {
                        if (equal(it.next(this), item)) return true;
                    } catch (PyRaise e) {
                        if (isStopIteration(e.value)) return false;
                        throw e;
                    }
                }
            }
        }
        if (container instanceof PyDict d) {
            hash(item);
            return d.map.containsKey(item);
        }
        if (container instanceof PySet s) {
            hash(item);
            return s.items.contains(item);
        }
        if (container instanceof PyFrozenSet s) {
            hash(item);
            return s.items.contains(item);
        }
        return container.pyContains(item, this);
    }

    // --- attribute access --------------------------------------------------------------------

    record Found(PyObj value, PyTypeObj owner) {}

    Found findClassAttr(PyTypeObj cls, String name) {
        if (cls == null) return null;
        if (cls.dict.containsKey(name)) return new Found(cls.dict.get(name), cls);
        for (PyObj b : cls.bases) {
            if (b instanceof PyTypeObj bt) {
                Found f = findClassAttr(bt, name);
                if (f != null) return f;
            }
        }
        return null;
    }

    PyObj bindDescriptor(Found f, PyObj instance, PyTypeObj owner) {
        PyObj v = f.value;
        if (v instanceof PyFunction || v instanceof PyNativeFunction) {
            return instance == null ? v : new PyBoundMethod(instance, v, f.owner);
        }
        if (v instanceof PyProperty p) {
            if (instance == null) return p;
            if (p.fget == null || p.fget instanceof PyNone) throw attributeError(instance, "<property>");
            return call(p.fget, List.of(instance), new LinkedHashMap<>(), 0);
        }
        if (v instanceof PyStaticMethod sm) return sm.func;
        if (v instanceof PyClassMethod cm) {
            return new PyBoundMethod(owner == null ? f.owner : owner, cm.func, f.owner);
        }
        return v;
    }

    PyObj getAttr(PyObj obj, String name, int line) {
        if (obj instanceof PyInstance inst) {
            if (inst.fields.containsKey(name)) return inst.fields.get(name);
            if (name.equals("__class__")) return inst.cls;
            if (name.equals("__dict__")) {
                PyDict d = new PyDict();
                for (Map.Entry<String, PyObj> en : inst.fields.entrySet()) d.map.put(new PyStr(en.getKey()), en.getValue());
                return d;
            }
            Found f = findClassAttr(inst.cls, name);
            if (f != null) return bindDescriptor(f, inst, inst.cls);
            Found ga = findClassAttr(inst.cls, "__getattr__");
            if (ga != null) {
                return call(bindDescriptor(ga, inst, inst.cls), List.of(new PyStr(name)), new LinkedHashMap<>(), line);
            }
            throw attributeError(obj, name);
        }
        if (obj instanceof PySuper sup) {
            return getSuperAttr(sup, name, line);
        }
        if (obj instanceof PyTypeObj t) {
            switch (name) {
                case "__name__" -> { return new PyStr(t.name); }
                case "__qualname__" -> { return new PyStr(t.name); }
                case "__module__" -> { return new PyStr(t.moduleName); }
                case "__bases__" -> { return new PyTuple(new ArrayList<>(t.bases)); }
                case "__doc__" -> {
                    PyObj d = t.dict.get("__doc__");
                    return d == null ? PyNone.INSTANCE : d;
                }
                case "__mro__" -> {
                    List<PyObj> mro = new ArrayList<>();
                    collectMro(t, mro);
                    return new PyTuple(mro);
                }
                default -> {
                }
            }
            Found f = findClassAttr(t, name);
            if (f != null) {
                PyObj v = f.value;
                if (v instanceof PyProperty p && obj instanceof PyTypeObj) return p;
                if (v instanceof PyStaticMethod sm) return sm.func;
                if (v instanceof PyClassMethod cm) return new PyBoundMethod(t, cm.func, f.owner);
                return v;
            }
            if (t instanceof PyBuiltinType bt) {
                PyObj special = PyBuiltins.builtinTypeAttr(this, bt, name);
                if (special != null) return special;
            }
            if (name.equals("__call__") && t.name.equals("type")) return new PyNativeFunction("__call__", (in, args, kwargs, l) -> in.call(obj, args, kwargs, l));
            throw attributeError(obj, name);
        }
        if (obj instanceof PyModule m) {
            if (m.attrs.containsKey(name)) return m.attrs.get(name);
            if (name.equals("__dict__")) {
                PyDict d = new PyDict();
                for (Map.Entry<String, PyObj> en : m.attrs.entrySet()) d.map.put(new PyStr(en.getKey()), en.getValue());
                return d;
            }
            if (name.equals("__name__")) return new PyStr(m.name);
            throw attributeError(obj, name);
        }
        if (obj instanceof PyFunction fn) {
            switch (name) {
                case "__name__" -> { return new PyStr(fn.name); }
                case "__qualname__" -> { return new PyStr(fn.name); }
                case "__doc__" -> { return fn.docstring == null ? PyNone.INSTANCE : new PyStr(fn.docstring); }
                case "__defaults__" -> { return new PyTuple(new ArrayList<>(fn.defaults)); }
                case "__module__" -> { return new PyStr(fn.moduleName); }
                default -> {
                }
            }
        }
        if (obj instanceof PyProperty prop) {
            switch (name) {
                case "getter": return new PyNativeFunction("getter", (in, args, kw, l) -> new PyProperty(args.isEmpty() ? prop.fget : args.get(0), prop.fset, prop.fdel));
                case "setter": return new PyNativeFunction("setter", (in, args, kw, l) -> new PyProperty(prop.fget, args.isEmpty() ? prop.fset : args.get(0), prop.fdel));
                case "deleter": return new PyNativeFunction("deleter", (in, args, kw, l) -> new PyProperty(prop.fget, prop.fset, args.isEmpty() ? prop.fdel : args.get(0)));
                case "fget": return prop.fget;
                case "fset": return prop.fset;
                case "fdel": return prop.fdel;
                default: throw attributeError(obj, name);
            }
        }
        PyObj special = PyBuiltins.getAttr(this, obj, name, line);
        if (special != null) return special;
        return obj.pyGetAttr(name, this);
    }

    private void collectMro(PyTypeObj t, List<PyObj> out) {
        if (out.contains(t)) return;
        out.add(t);
        for (PyObj b : t.bases) {
            if (b instanceof PyTypeObj bt) collectMro(bt, out);
        }
    }

    PyObj getSuperAttr(PySuper sup, String name, int line) {
        PyTypeObj start = sup.startClass;
        if (sup.self instanceof PyInstance inst) {
            boolean after = false;
            for (PyObj b : inst.cls.bases) {
                if (b == start) {
                    after = true;
                    continue;
                }
                if (after && b instanceof PyTypeObj bt) {
                    Found f = findClassAttr(bt, name);
                    if (f != null) return bindDescriptor(f, inst, bt);
                }
            }
            for (PyObj b : inst.cls.bases) {
                if (b == start) continue;
                if (b instanceof PyTypeObj bt) {
                    Found f = findClassAttr(bt, name);
                    if (f != null) return bindDescriptor(f, inst, bt);
                }
            }
        } else if (sup.self instanceof PyTypeObj t) {
            for (PyObj b : t.bases) {
                if (b == start) continue;
                if (b instanceof PyTypeObj bt) {
                    Found f = findClassAttr(bt, name);
                    if (f != null) return bindDescriptor(f, t, bt);
                }
            }
        }
        throw attributeError(sup.self, name);
    }

    void setAttr(PyObj obj, String name, PyObj value, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, name);
            if (f != null && f.value instanceof PyProperty p && p.fset != null && !(p.fset instanceof PyNone)) {
                call(p.fset, List.of(inst, value), new LinkedHashMap<>(), line);
                return;
            }
            inst.fields.put(name, value);
            return;
        }
        if (obj instanceof PyClass cls) {
            cls.dict.put(name, value);
            return;
        }
        if (obj instanceof PyModule m) {
            m.attrs.put(name, value);
            return;
        }
        if (obj instanceof PyFunction fn && name.equals("__doc__")) {
            return;
        }
        throw attributeError(obj, name);
    }

    void delAttr(PyObj obj, String name, int line) {
        if (obj instanceof PyInstance inst) {
            if (!inst.fields.containsKey(name)) throw attributeError(obj, name);
            inst.fields.remove(name);
            return;
        }
        if (obj instanceof PyClass cls) {
            if (!cls.dict.containsKey(name)) throw attributeError(obj, name);
            cls.dict.remove(name);
            return;
        }
        if (obj instanceof PyModule m) {
            if (!m.attrs.containsKey(name)) throw attributeError(obj, name);
            m.attrs.remove(name);
            return;
        }
        throw attributeError(obj, name);
    }

    PyObj getItem(PyObj obj, PyObj key, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__getitem__");
            if (f != null) return call(bindDescriptor(f, inst, inst.cls), List.of(key), new LinkedHashMap<>(), line);
        }
        if (obj instanceof PyTypeObj t && key instanceof PySlice) {
            return new PyTypeObjAlias(t);
        }
        return obj.pyGetItem(key, this);
    }

    void setItem(PyObj obj, PyObj key, PyObj value, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__setitem__");
            if (f != null) {
                call(bindDescriptor(f, inst, inst.cls), List.of(key, value), new LinkedHashMap<>(), line);
                return;
            }
        }
        obj.pySetItem(key, value, this);
    }

    void delItem(PyObj obj, PyObj key, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__delitem__");
            if (f != null) {
                call(bindDescriptor(f, inst, inst.cls), List.of(key), new LinkedHashMap<>(), line);
                return;
            }
        }
        obj.pyDelItem(key, this);
    }

    static final class PyTypeObjAlias extends PyObj {
        final PyTypeObj type;
        PyTypeObjAlias(PyTypeObj type) { this.type = type; }
        @Override public String pyRepr() { return "<GenericAlias>"; }
    }

    // --- calls -------------------------------------------------------------------------------

    PyObj call(PyObj callable, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        if (kwargs == null) kwargs = new LinkedHashMap<>();
        checkInterrupt();
        if (callable instanceof PyFunction fn) {

            if (fn.generator) return createGenerator(fn, args, kwargs, line);
            return callFunction(fn, args, kwargs, line, null, null);
        }
        if (callable instanceof PyNativeFunction nf) {
            return nf.fn.call(this, args, kwargs, line);
        }
        if (callable instanceof PyBoundMethod bm) {
            List<PyObj> full = new ArrayList<>(args.size() + 1);
            full.add(bm.self);
            full.addAll(args);
            if (bm.func instanceof PyFunction fn) {
                if (fn.generator) return createGenerator(fn, full, kwargs, line);
                return callFunction(fn, full, kwargs, line, bm.self instanceof PyInstance ? (PyInstance) bm.self : null, bm.ownerClass);
            }
            if (bm.func instanceof PyNativeFunction nf) return nf.fn.call(this, full, kwargs, line);
            return call(bm.func, full, kwargs, line);
        }
        if (callable instanceof PyClass cls) {
            return instantiate(cls, args, kwargs, line);
        }
        if (callable instanceof PyBuiltinType bt) {
            return PyBuiltins.construct(this, bt, args, kwargs, line);
        }
        if (callable instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__call__");
            if (f != null) return call(bindDescriptor(f, inst, inst.cls), args, kwargs, line);
            throw typeError("'" + inst.cls.name + "' object is not callable");
        }
        if (callable instanceof PyTypeObj t) {
            return instantiate(t, args, kwargs, line);
        }
        if (callable instanceof PySimpleObject so) {
            PyObj c = so.attrs.get("__call__");
            if (c != null) return call(c, args, kwargs, line);
        }
        throw typeError("'" + callable.typeName() + "' object is not callable");
    }

    PyObj callMethod(PyObj obj, String name, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyObj m = getAttr(obj, name, line);
        return call(m, args, kwargs, line);
    }

    PyObj tryDunder(PyObj obj, String name, List<PyObj> args, int line) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, name);
            if (f != null) {
                PyObj res = call(bindDescriptor(f, inst, inst.cls), args, new LinkedHashMap<>(), line);
                if (!(res instanceof PyNotImplemented)) return res;
            }
        }
        return null;
    }

    private PyGenerator createGenerator(PyFunction fn, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyScope scope = bindScope(fn, args, kwargs, line);
        PyGenerator gen = new PyGenerator(this, fn.name, () -> {
            PyScope prevScope = null;
            frames().addLast(new Frame(fn.file, fn.name, fn.body.isEmpty() ? 1 : fn.body.get(0).line()));
            depth++;
            String prevModule = currentModuleName();
            moduleNameStack.push(fn.moduleName);
            try {
                if (depth > recursionLimit) throw throwError("RecursionError", "maximum recursion depth exceeded");
                try {
                    execBlock(fn.body, scope);
                } catch (ReturnSignal r) {
                    throw r;
                }
            } finally {
                moduleNameStack.pop();
                depth--;
                frames().pollLast();
            }
        });
        registerGenerator(gen);
        return gen;
    }

    PyObj callFunction(PyFunction fn, List<PyObj> args, Map<String, PyObj> kwargs, int line,
                       PyInstance self, PyTypeObj ownerClass) {
        PyScope scope = bindScope(fn, args, kwargs, line);
        frames().addLast(new Frame(fn.file, fn.name, fn.body == null || fn.body.isEmpty()
                ? (fn.lambdaBody == null ? 1 : fn.lambdaBody.line()) : fn.body.get(0).line()));
        depth++;
        String prevModule = currentModuleName();
        moduleNameStack.push(fn.moduleName);
        boolean pushedSelf = self != null;
        if (pushedSelf) {
            selfStack.push(self);
            if (ownerClass != null) classStack.push(ownerClass);
        }
        try {
            if (depth > recursionLimit) throw throwError("RecursionError", "maximum recursion depth exceeded");
            if (fn.lambdaBody != null) return evalExpr(fn.lambdaBody, scope);
            try {
                execBlock(fn.body, scope);
            } catch (ReturnSignal r) {
                return r.value == null ? PyNone.INSTANCE : r.value;
            }
            return PyNone.INSTANCE;
        } finally {
            if (pushedSelf) {
                selfStack.pop();
                if (ownerClass != null) classStack.pop();
            }
            moduleNameStack.pop();
            depth--;
            frames().pollLast();
        }
    }

    PyScope bindScope(PyFunction fn, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyScope scope = PyScope.function(fn.closure, fn.closure.globals);
        List<Param> params = fn.params.params();
        int pos = 0;
        int defaultIdx = 0;
        Map<String, PyObj> remainingKw = new LinkedHashMap<>(kwargs);
        Param vararg = null;
        Param kwarg = null;
        for (Param p : params) {
            if (p.kind() == Param.VARARG) {
                vararg = p;
                continue;
            }
            if (p.kind() == Param.KWARG) {
                kwarg = p;
                continue;
            }
            if (p.kind() == Param.POS) {
                PyObj value;
                if (pos < args.size()) {
                    if (remainingKw.containsKey(p.name())) {
                        throw typeError(fn.name + "() got multiple values for argument '" + p.name() + "'");
                    }
                    value = args.get(pos++);
                } else if (remainingKw.containsKey(p.name())) {
                    value = remainingKw.remove(p.name());
                } else if (p.defaultValue() != null) {
                    value = fn.defaults.get(defaultIdx);
                } else {
                    throw typeError(fn.name + "() missing required positional argument: '" + p.name() + "'");
                }
                if (p.defaultValue() != null) defaultIdx++;
                scope.vars.put(p.name(), value);
            } else { // KWONLY
                PyObj value;
                if (remainingKw.containsKey(p.name())) {
                    value = remainingKw.remove(p.name());
                } else if (fn.kwDefaults.containsKey(p.name())) {
                    value = fn.kwDefaults.get(p.name());
                } else {
                    throw typeError(fn.name + "() missing required keyword-only argument: '" + p.name() + "'");
                }
                scope.vars.put(p.name(), value);
            }
        }
        if (pos < args.size() && vararg == null) {
            throw typeError(fn.name + "() takes " + pos + " positional arguments but " + args.size() + " were given");
        }
        if (vararg != null) {
            scope.vars.put(vararg.name(), new PyTuple(args.subList(pos, args.size())));
        }
        if (kwarg != null) {
            PyDict d = new PyDict();
            for (Map.Entry<String, PyObj> en : remainingKw.entrySet()) d.map.put(new PyStr(en.getKey()), en.getValue());
            scope.vars.put(kwarg.name(), d);
        } else {
            if (!remainingKw.isEmpty()) {
                String key = remainingKw.keySet().iterator().next();
                throw typeError(fn.name + "() got an unexpected keyword argument '" + key + "'");
            }
        }
        return scope;
    }

    PyObj instantiate(PyTypeObj cls, List<PyObj> args, Map<String, PyObj> kwargs, int line) {
        PyInstance inst = new PyInstance(cls);
        if (cls.exceptionFlag) {
            inst.fields.put("args", new PyTuple(new ArrayList<>(args)));
        }
        Found init = findClassAttr(cls, "__init__");
        if (init != null && !(init.value instanceof PyNone)) {
            PyObj res = call(bindDescriptor(init, inst, cls), args, kwargs, line);
            if (!(res instanceof PyNone)) throw typeError("__init__() should return None, not '" + res.typeName() + "'");
        } else if (!args.isEmpty() || !kwargs.isEmpty()) {
            // allow builtin-like classes inheriting object to reject arguments
            if (!cls.exceptionFlag) {
                throw typeError(cls.name + "() takes no arguments");
            }
        }
        if (cls.exceptionFlag && !inst.fields.containsKey("args")) {
            inst.fields.put("args", new PyTuple(new ArrayList<>(args)));
        }
        return inst;
    }

    // --- operators ---------------------------------------------------------------------------

    PyObj binaryOp(PyObj a, String op, PyObj b, int line) {
        switch (op) {
            case "+": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) return new PyInt(PyRuntime.toBigInt(a, this).add(PyRuntime.toBigInt(b, this)));
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) return new PyFloat(PyRuntime.toDouble(a, this) + PyRuntime.toDouble(b, this));
                if (a instanceof PyComplex || b instanceof PyComplex) return complexAdd(a, b);
                if (a instanceof PyStr sa && b instanceof PyStr sb) return new PyStr(sa.value + sb.value);
                if (a instanceof PyBytes ba && b instanceof PyBytes bb) {
                    byte[] out = new byte[ba.value.length + bb.value.length];
                    System.arraycopy(ba.value, 0, out, 0, ba.value.length);
                    System.arraycopy(bb.value, 0, out, ba.value.length, bb.value.length);
                    return new PyBytes(out);
                }
                if (a instanceof PyList la && b instanceof PyList lb) {
                    List<PyObj> out = new ArrayList<>(la.items);
                    out.addAll(lb.items);
                    return new PyList(out);
                }
                if (a instanceof PyTuple ta && b instanceof PyTuple tb) {
                    List<PyObj> out = new ArrayList<>(ta.items);
                    out.addAll(tb.items);
                    return new PyTuple(out);
                }
                PyObj r = tryDunder(a, "__add__", List.of(b), line);
                if (r != null) return r;
                r = tryDunder(b, "__radd__", List.of(a), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "-": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) return new PyInt(PyRuntime.toBigInt(a, this).subtract(PyRuntime.toBigInt(b, this)));
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) return new PyFloat(PyRuntime.toDouble(a, this) - PyRuntime.toDouble(b, this));
                if (a instanceof PySet sa && b instanceof PySet sb) return new PySet(setDifference(sa.items, sb.items));
                if (a instanceof PyFrozenSet sa && b instanceof PyFrozenSet sb) return new PyFrozenSet(setDifference(sa.items, sb.items));
                PyObj r = tryDunder(a, "__sub__", List.of(b), line);
                if (r != null) return r;
                r = tryDunder(b, "__rsub__", List.of(a), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "*": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) return new PyInt(PyRuntime.toBigInt(a, this).multiply(PyRuntime.toBigInt(b, this)));
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) return new PyFloat(PyRuntime.toDouble(a, this) * PyRuntime.toDouble(b, this));
                if (a instanceof PyStr s && PyRuntime.isInteger(b)) return repeatStr(s.value, PyRuntime.toBigInt(b, this));
                if (PyRuntime.isInteger(a) && b instanceof PyStr s) return repeatStr(s.value, PyRuntime.toBigInt(a, this));
                if (a instanceof PyList l && PyRuntime.isInteger(b)) return repeatListChecked(l, PyRuntime.toBigInt(b, this));
                if (PyRuntime.isInteger(a) && b instanceof PyList l) return repeatListChecked(l, PyRuntime.toBigInt(a, this));
                if (a instanceof PyTuple t && PyRuntime.isInteger(b)) return new PyTuple(repeatListChecked(new PyList(new ArrayList<>(t.items)), PyRuntime.toBigInt(b, this)).items);
                if (PyRuntime.isInteger(a) && b instanceof PyTuple t) return new PyTuple(repeatListChecked(new PyList(new ArrayList<>(t.items)), PyRuntime.toBigInt(a, this)).items);
                if (a instanceof PyBytes ba && PyRuntime.isInteger(b)) return repeatBytes(ba.value, PyRuntime.toBigInt(b, this));
                PyObj r = tryDunder(a, "__mul__", List.of(b), line);
                if (r != null) return r;
                r = tryDunder(b, "__rmul__", List.of(a), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "/": {
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
                    double db = PyRuntime.toDouble(b, this);
                    if (db == 0.0) throw zeroDivision("float division by zero");
                    return new PyFloat(PyRuntime.toDouble(a, this) / db);
                }
                PyObj r = tryDunder(a, "__truediv__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "//": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger bi = PyRuntime.toBigInt(b, this);
                    if (bi.signum() == 0) throw zeroDivision("integer division or modulo by zero");
                    return new PyInt(floorDiv(PyRuntime.toBigInt(a, this), bi));
                }
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
                    double da = PyRuntime.toDouble(a, this), db = PyRuntime.toDouble(b, this);
                    if (db == 0.0) throw zeroDivision("float floor division by zero");
                    return new PyFloat(Math.floor(da / db));
                }
                PyObj r = tryDunder(a, "__floordiv__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "%": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger bi = PyRuntime.toBigInt(b, this);
                    if (bi.signum() == 0) throw zeroDivision("integer division or modulo by zero");
                    BigInteger ba = PyRuntime.toBigInt(a, this);
                    BigInteger r = ba.remainder(bi);
                    if (r.signum() != 0 && r.signum() != bi.signum()) r = r.add(bi);
                    return new PyInt(r);
                }
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
                    double da = PyRuntime.toDouble(a, this), db = PyRuntime.toDouble(b, this);
                    if (db == 0.0) throw zeroDivision("float modulo");
                    double r = da % db;
                    if (r != 0 && (r < 0) != (db < 0)) r += db;
                    return new PyFloat(r);
                }
                if (a instanceof PyStr fmt) {
                    return new PyStr(PyFormat.percentFormat(fmt.value, b, this));
                }
                PyObj r = tryDunder(a, "__mod__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "**": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger base = PyRuntime.toBigInt(a, this);
                    BigInteger exp = PyRuntime.toBigInt(b, this);
                    if (exp.signum() < 0) {
                        double da = base.doubleValue(), db = exp.doubleValue();
                        if (da == 0.0) throw zeroDivision("0.0 cannot be raised to a negative power");
                        return new PyFloat(Math.pow(da, db));
                    }
                    if (exp.compareTo(BigInteger.valueOf(1_000_000)) > 0 && base.abs().compareTo(BigInteger.ONE) > 0) {
                        throw overflowError("Exponent too large");
                    }
                    return new PyInt(base.pow(exp.intValue()));
                }
                if (PyRuntime.isRealNumber(a) && PyRuntime.isRealNumber(b)) {
                    return new PyFloat(Math.pow(PyRuntime.toDouble(a, this), PyRuntime.toDouble(b, this)));
                }
                PyObj r = tryDunder(a, "__pow__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "<<": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger sh = PyRuntime.toBigInt(b, this);
                    if (sh.signum() < 0) throw valueError("negative shift count");
                    if (sh.compareTo(BigInteger.valueOf(100000)) > 0) throw overflowError("shift count too large");
                    return new PyInt(PyRuntime.toBigInt(a, this).shiftLeft(sh.intValue()));
                }
                PyObj r = tryDunder(a, "__lshift__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case ">>": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger sh = PyRuntime.toBigInt(b, this);
                    if (sh.signum() < 0) throw valueError("negative shift count");
                    if (sh.compareTo(BigInteger.valueOf(100000)) > 0) return new PyInt(PyRuntime.toBigInt(a, this).signum() < 0 ? -1 : 0);
                    return new PyInt(PyRuntime.toBigInt(a, this).shiftRight(sh.intValue()));
                }
                PyObj r = tryDunder(a, "__rshift__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "&", "|", "^": {
                if (PyRuntime.isInteger(a) && PyRuntime.isInteger(b)) {
                    BigInteger ba = PyRuntime.toBigInt(a, this), bb = PyRuntime.toBigInt(b, this);
                    return new PyInt(op.equals("&") ? ba.and(bb) : op.equals("|") ? ba.or(bb) : ba.xor(bb));
                }
                if ((a instanceof PySet || a instanceof PyFrozenSet) && (b instanceof PySet || b instanceof PyFrozenSet)) {
                    Set<PyObj> sa = a instanceof PySet s ? s.items : ((PyFrozenSet) a).items;
                    Set<PyObj> sb = b instanceof PySet s ? s.items : ((PyFrozenSet) b).items;
                    java.util.LinkedHashSet<PyObj> out = new java.util.LinkedHashSet<>();
                    if (op.equals("&")) { for (PyObj x : sa) if (sb.contains(x)) out.add(x); }
                    else if (op.equals("|")) { out.addAll(sa); out.addAll(sb); }
                    else { for (PyObj x : sa) if (!sb.contains(x)) out.add(x); for (PyObj x : sb) if (!sa.contains(x)) out.add(x); }
                    return (a instanceof PyFrozenSet && b instanceof PyFrozenSet) ? new PyFrozenSet(out) : new PySet(out);
                }
                if (op.equals("|") && a instanceof PyDict da && b instanceof PyDict db) {
                    PyDict out = new PyDict();
                    out.map.putAll(da.map);
                    out.map.putAll(db.map);
                    return out;
                }
                String dunder = op.equals("&") ? "__and__" : op.equals("|") ? "__or__" : "__xor__";
                PyObj r = tryDunder(a, dunder, List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            case "@": {
                PyObj r = tryDunder(a, "__matmul__", List.of(b), line);
                if (r != null) return r;
                throw binTypeError(op, a, b);
            }
            default:
                throw runtimeError("unknown operator " + op);
        }
    }

    private PyObj complexAdd(PyObj a, PyObj b) {
        double[] ca = toComplexParts(a), cb = toComplexParts(b);
        return new PyComplex(ca[0] + cb[0], ca[1] + cb[1]);
    }

    private double[] toComplexParts(PyObj o) {
        if (o instanceof PyComplex c) return new double[]{c.real, c.imag};
        if (o instanceof PyFloat f) return new double[]{f.value, 0};
        if (o instanceof PyInt i) return new double[]{i.value.doubleValue(), 0};
        if (o instanceof PyBool b) return new double[]{b.value ? 1 : 0, 0};
        throw typeError("can't convert to complex");
    }

    private int intClamp(PyObj o) {
        BigInteger bi = PyRuntime.toBigInt(o, this);
        if (bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) return Integer.MAX_VALUE;
        if (bi.compareTo(BigInteger.valueOf(Integer.MIN_VALUE)) < 0) return Integer.MIN_VALUE;
        return bi.intValue();
    }

    private PyStr repeatStr(String s, BigInteger count) {
        if (count.signum() <= 0) return new PyStr("");
        if (count.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("string repeat count too large");
        }
        int n = count.intValue();
        long len = (long) s.length() * n;
        if (len > Integer.MAX_VALUE) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("repeated string too long");
        }
        ScriptResourceManager.preAllocate(len * 2L);
        return new PyStr(s.repeat(n));
    }

    private PyList repeatListChecked(PyList l, BigInteger count) {
        if (count.signum() <= 0) return new PyList();
        if (count.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("list repeat count too large");
        }
        int n = count.intValue();
        long total = (long) l.items.size() * n;
        if (total > Integer.MAX_VALUE / 8) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("repeated list too long");
        }
        ScriptResourceManager.preAllocate(total * 8L);
        return repeatList(l, n);
    }

    private PyBytes repeatBytes(byte[] bytes, BigInteger count) {
        if (count.signum() <= 0) return new PyBytes(new byte[0]);
        if (count.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("bytes repeat count too large");
        }
        int n = count.intValue();
        long len = (long) bytes.length * n;
        if (len > Integer.MAX_VALUE) {
            ScriptResourceManager.preAllocate(Long.MAX_VALUE);
            throw overflowError("repeated bytes too long");
        }
        ScriptResourceManager.preAllocate(len);
        byte[] out = new byte[(int) len];
        for (int i = 0; i < n; i++) System.arraycopy(bytes, 0, out, i * bytes.length, bytes.length);
        return new PyBytes(out);
    }

    private PyList repeatList(PyList l, int n) {
        List<PyObj> out = new ArrayList<>();
        for (int i = 0; i < Math.max(0, n); i++) out.addAll(l.items);
        return new PyList(out);
    }

    private static java.util.LinkedHashSet<PyObj> setDifference(Set<PyObj> a, Set<PyObj> b) {
        java.util.LinkedHashSet<PyObj> out = new java.util.LinkedHashSet<>(a);
        out.removeAll(b);
        return out;
    }

    private PyRaise binTypeError(String op, PyObj a, PyObj b) {
        return typeError("unsupported operand type(s) for " + op + ": '" + a.typeName() + "' and '" + b.typeName() + "'");
    }

    private static BigInteger floorDiv(BigInteger a, BigInteger b) {
        BigInteger[] qr = a.divideAndRemainder(b);
        BigInteger q = qr[0], r = qr[1];
        if (r.signum() != 0 && r.signum() != b.signum()) q = q.subtract(BigInteger.ONE);
        return q;
    }

    PyObj inplaceOp(PyObj left, String op, PyObj right, int line) {
        if (left instanceof PyList l && op.equals("+")) {
            l.items.addAll(toList(right));
            return l;
        }
        if (left instanceof PySet s) {
            if (op.equals("|")) {
                for (PyObj x : toList(right)) s.add(x, this);
                return s;
            }
            if (op.equals("&")) {
                PySet other = asSet(right, line);
                s.items.retainAll(other.items);
                return s;
            }
            if (op.equals("-")) {
                PySet other = asSet(right, line);
                s.items.removeAll(other.items);
                return s;
            }
            if (op.equals("^")) {
                PySet other = asSet(right, line);
                PySet out = new PySet();
                for (PyObj x : s.items) if (!other.items.contains(x)) out.add(x, this);
                for (PyObj x : other.items) if (!s.items.contains(x)) out.add(x, this);
                return out;
            }
        }
        if (left instanceof PyDict d && op.equals("|")) {
            if (right instanceof PyDict other) {
                d.map.putAll(other.map);
                return d;
            }
        }
        if (left instanceof PyList l && op.equals("*")) {
            int n = intClamp(right);
            List<PyObj> copy = new ArrayList<>(l.items);
            l.items.clear();
            for (int i = 0; i < Math.max(0, n); i++) l.items.addAll(copy);
            return l;
        }
        return binaryOp(left, op, right, line);
    }

    private PySet asSet(PyObj o, int line) {
        if (o instanceof PySet s) return s;
        PySet s = new PySet();
        for (PyObj x : toList(o)) s.add(x, this);
        return s;
    }

    // --- imports -----------------------------------------------------------------------------

    private void execImport(Import s, PyScope scope) {
        for (ImportAlias a : s.names()) {
            String[] parts = a.name().split("\\.");
            String prefix = parts[0];
            importModule(prefix, s.line());
            String full = prefix;
            for (int i = 1; i < parts.length; i++) {
                full = full + "." + parts[i];
                importModule(full, s.line());
            }
            PyObj mod = modules.get(full);
            if (a.asName() != null) {
                assignName(a.asName(), mod, scope);
            } else {
                assignName(prefix, modules.get(prefix), scope);
            }
        }
    }

    private void execImportFrom(ImportFrom s, PyScope scope) {
        String moduleName = s.module();
        if (s.level() > 0) {
            // relative import based on the current package/module
            String cur = currentModuleName();
            String pkg = cur.contains(".") ? cur.substring(0, cur.lastIndexOf('.')) : "";
            StringBuilder sb = new StringBuilder(pkg);
            for (int i = 1; i < s.level(); i++) {
                if (sb.indexOf(".") >= 0) sb.setLength(sb.lastIndexOf("."));
                else sb.setLength(0);
            }
            if (moduleName != null && !moduleName.isEmpty()) {
                if (sb.length() > 0) sb.append('.');
                sb.append(moduleName);
            }
            moduleName = sb.toString();
        }
        if (moduleName == null || moduleName.isEmpty()) throw importError("attempted relative import with no known parent package");
        PyObj mod = importModule(moduleName, s.line());
        if (!(mod instanceof PyModule mpy)) throw importError("module '" + moduleName + "' has no attribute");
        if (s.star()) {
            String all = null;
            PyObj allObj = mpy.attrs.get("__all__");
            List<String> names;
            if (allObj != null) {
                names = new ArrayList<>();
                for (PyObj o : toList(allObj)) names.add(str(o));
            } else {
                names = new ArrayList<>(mpy.attrs.keySet());
                names.removeIf(n -> n.startsWith("_"));
            }
            for (String n : names) {
                if (mpy.attrs.containsKey(n)) assignName(n, mpy.attrs.get(n), scope);
            }
            return;
        }
        for (ImportAlias a : s.names()) {
            PyObj val;
            if (mpy.attrs.containsKey(a.name())) {
                val = mpy.attrs.get(a.name());
            } else {
                try {
                    PyObj sub = importModule(moduleName + "." + a.name(), s.line());
                    val = sub;
                } catch (PyRaise e) {
                    throw importError("cannot import name '" + a.name() + "' from '" + moduleName + "'");
                }
            }
            assignName(a.asName() == null ? a.name() : a.asName(), val, scope);
        }
    }

    PyObj importModule(String name, int line) {
        if (modules.containsKey(name)) return modules.get(name);
        // builtin modules
        PyModule builtin = PyModules.create(this, name);
        if (builtin != null) {
            modules.put(name, builtin);
            syncSysModules(name, builtin);
            return builtin;
        }
        // local module from DCOS filesystem
        String rel = name.replace('.', '/');
        String file = resolveModuleFile(rel + ".py");
        String pkgFile = null;
        if (file == null) {
            pkgFile = resolveModuleFile(rel + "/__init__.py");
        }
        if (file == null && pkgFile == null) {
            throw importError("No module named '" + name + "'");
        }
        PyModule mod = new PyModule(name);
        mod.attrs.put("__name__", new PyStr(name));
        mod.attrs.put("__doc__", PyNone.INSTANCE);
        String filename = file != null ? file : pkgFile;
        mod.attrs.put("__file__", new PyStr(filename));
        if (pkgFile != null) mod.attrs.put("__path__", new PyList(List.of(new PyStr(DcosPath.parent(filename)))));
        mod.attrs.put("__package__", new PyStr(name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : (pkgFile != null ? name : "")));
        modules.put(name, mod);
        syncSysModules(name, mod);
        String source = env.readFile(filename);
        if (source == null) source = "";
        List<Stmt> stmts;
        try {
            stmts = PyParser.parseModule(source);
        } catch (PySyntaxError e) {
            modules.remove(name);
            printSyntaxError(e, filename);
            throw throwError("SyntaxError", e.getMessage());
        }
        PyScope scope = PyScope.module(mod.attrs);
        String prevFile = currentFile;
        currentFile = filename;
        moduleNameStack.push(name);
        frames().addLast(new Frame(filename, "<module>", 1));
        depth++;
        try {
            execBlock(stmts, scope);
        } finally {
            depth--;
            frames().pollLast();
            moduleNameStack.pop();
            currentFile = prevFile;
        }
        return mod;
    }

    private void syncSysModules(String name, PyObj module) {
        PyObj sys = modules.get("sys");
        if (sys instanceof PyModule sm) {
            PyObj md = sm.attrs.get("modules");
            if (md instanceof PyDict d) d.map.put(new PyStr(name), module);
        }
    }

    private String resolveModuleFile(String relPath) {
        List<String> roots = new ArrayList<>();
        roots.add(env.cwd());
        PyObj sys = modules.get("sys");
        if (sys instanceof PyModule sm && sm.attrs.get("path") instanceof PyList pl) {
            for (PyObj p : pl.items) roots.add(str(p));
        }
        buildRoots:
        for (String root : roots) {
            String dir = str(new PyStr(root));
            String abs = DcosPath.normalize(dir, relPath);
            if (env.isFile(abs)) return abs;
        }
        return null;
    }

    // --- type helpers ------------------------------------------------------------------------

    PyTypeObj typeOf(PyObj o) {
        if (o instanceof PyTypeObj) return types.get("type");
        if (o instanceof PyInstance inst) return inst.cls;
        if (o instanceof PyNone) return types.get("NoneType");
        if (o instanceof PyNotImplemented) return types.get("NotImplementedType");
        if (o instanceof PyEllipsis) return types.get("ellipsis");
        if (o instanceof PyBool) return types.get("bool");
        if (o instanceof PyInt) return types.get("int");
        if (o instanceof PyFloat) return types.get("float");
        if (o instanceof PyComplex) return types.get("complex");
        if (o instanceof PyStr) return types.get("str");
        if (o instanceof PyBytes) return types.get("bytes");
        if (o instanceof PyList) return types.get("list");
        if (o instanceof PyTuple) return types.get("tuple");
        if (o instanceof PyDict) return types.get("dict");
        if (o instanceof PySet) return types.get("set");
        if (o instanceof PyFrozenSet) return types.get("frozenset");
        if (o instanceof PyRange) return types.get("range");
        if (o instanceof PySlice) return types.get("slice");
        if (o instanceof PyFunction) return types.get("function");
        if (o instanceof PyModule) return types.get("module");
        if (o instanceof PyGenerator) return types.get("generator");
        if (o instanceof PyIterObject io) {
            PyTypeObj t = types.get(io.name);
            if (t != null) return t;
        }
        return types.get("object");
    }

    boolean isInstance(PyObj obj, PyObj typeSpec) {
        if (typeSpec instanceof PyTuple t) {
            for (PyObj item : t.items) if (isInstance(obj, item)) return true;
            return false;
        }
        if (!(typeSpec instanceof PyTypeObj t)) throw typeError("isinstance() arg 2 must be a type or tuple of types");
        if (t.name.equals("object") && t instanceof PyBuiltinType) return true;
        PyTypeObj actual = typeOf(obj);
        if (actual instanceof PyTypeObj at) {
            if (at == t || at.isSubclassOf(t)) return true;
        }
        if (obj instanceof PyBool && t.name.equals("int")) return true;
        if (t.name.equals("type") && obj instanceof PyTypeObj) return true;
        return false;
    }

    boolean isSubclass(PyObj sub, PyObj sup) {
        if (sup instanceof PyTuple t) {
            for (PyObj item : t.items) if (isSubclass(sub, item)) return true;
            return false;
        }
        if (!(sub instanceof PyTypeObj s)) throw typeError("issubclass() arg 1 must be a class");
        if (!(sup instanceof PyTypeObj t)) throw typeError("issubclass() arg 2 must be a class or tuple of classes");
        if (t.name.equals("object") && t instanceof PyBuiltinType) return true;
        if (s == t || s.isSubclassOf(t)) return true;
        if (s.name.equals("bool") && t.name.equals("int")) return true;
        return false;
    }

    int pyLen(PyObj obj) {
        if (obj instanceof PyInstance inst) {
            Found f = findClassAttr(inst.cls, "__len__");
            if (f == null) throw typeError("object of type '" + inst.cls.name + "' has no len()");
            PyObj res = call(bindDescriptor(f, inst, inst.cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
            return PyRuntime.toBigInt(res, this).intValue();
        }
        return obj.pyLen(this);
    }

    // --- string helpers ----------------------------------------------------------------------

    public String str(PyObj o) { return PyFormat.str(o, this); }
    public String repr(PyObj o) { return PyFormat.repr(o, this); }

    String defaultRepr(PyInstance inst) {
        Found r = findClassAttr(inst.cls, "__repr__");
        if (r != null) {
            PyObj res = call(bindDescriptor(r, inst, inst.cls), new ArrayList<>(), new LinkedHashMap<>(), 0);
            if (res instanceof PyStr s) return s.value;
        }
        return inst.defaultRepr();
    }

    // --- generators --------------------------------------------------------------------------

    void pushGenerator(PyGenerator g) {
        generatorStack.push(g);
    }

    void popGenerator() {
        if (!generatorStack.isEmpty()) generatorStack.pop();
    }

    PyObj yieldValue(PyObj value) {
        if (generatorStack.isEmpty()) throw runtimeError("'yield' outside function");
        return generatorStack.peek().sendFromGenerator(value);
    }

    String getEnv(String name) {
        return env.getenv(name);
    }

    /** Convenience path helper used by builtins/modules. */
    static final class DcosPath {
        private DcosPath() {}

        static String normalize(String cwd, String path) {
            return com.createdatacenters.client.DcosFs.normalize(cwd, path);
        }

        static String parent(String abs) {
            String p = com.createdatacenters.client.DcosFs.parent(abs);
            return p == null ? "/" : p;
        }

        static String base(String abs) {
            return com.createdatacenters.client.DcosFs.baseName(abs);
        }
    }

    interface LineWriter {
        void flushLine();
    }
}
