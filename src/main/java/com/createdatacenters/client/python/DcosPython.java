package com.createdatacenters.client.python;

import com.createdatacenters.client.python.PyAst.Stmt;
import com.createdatacenters.client.python.PyLexer.PySyntaxError;

import java.util.List;

/**
 * Public entry point of the DCOS Python 3 interpreter. A single instance represents one Python
 * process (script or interactive REPL) bound to a {@link PyEnv}.
 */
public final class DcosPython {
    private final PyInterpreter interpreter;
    private final PyEnv env;

    public DcosPython(PyEnv env) {
        this.env = env;
        this.interpreter = new PyInterpreter(env);
    }

    /** Run a complete module. Returns the process exit code. */
    public int runScript(String source, String filename, List<String> argv) {
        return interpreter.execute(source, filename, argv, true);
    }

    public int runCode(String source, List<String> argv) {
        return interpreter.execute(source, "<string>", argv, true);
    }

    public Repl createRepl() {
        return new Repl(interpreter, env);
    }

    /** Interactive REPL state (multi-line input, expression echo, exit()). */
    public static final class Repl {
        private final PyInterpreter interpreter;
        private final PyEnv env;
        private final StringBuilder buffer = new StringBuilder();
        private boolean exited;
        private int lastExitCode;
        private int lastStatus;
        private static final String FILENAME = "<stdin>";

        Repl(PyInterpreter interpreter, PyEnv env) {
            this.interpreter = interpreter;
            this.env = env;
        }

        public boolean isIncomplete() {
            return buffer.length() > 0;
        }

        public String prompt() {
            return buffer.length() > 0 ? "... " : ">>> ";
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

        public void close() {
            interpreter.closeGenerators();
        }

        /** Feed one input line. Output is written through the environment. */
        public void feed(String line) {
            if (exited) return;
            if (line == null) {
                if (buffer.length() > 0) {
                    buffer.setLength(0);
                }
                env.write("\n", false);
                exited = true;
                return;
            }
            if (buffer.length() == 0 && line.trim().isEmpty()) {
                lastStatus = 0;
                return;
            }
            buffer.append(line).append('\n');
            List<Stmt> stmts;
            try {
                stmts = interpreter.parse(buffer.toString());
            } catch (PySyntaxError e) {
                if (e.incomplete) {
                    return; // continue with the ... prompt
                }
                interpreter.printSyntaxError(e, FILENAME);
                buffer.setLength(0);
                lastStatus = 1;
                env.flush();
                return;
            }
            buffer.setLength(0);
            lastStatus = interpreter.executeInteractive(stmts, FILENAME);
            lastExitCode = interpreter.lastSystemExitCode;
            if (lastStatus == 2) {
                exited = true;
                interpreter.closeGenerators();
            }
            env.flush();
        }
    }
}
