package com.createdatacenters.client.python;

import java.util.List;

/** Internal control-flow exception carrying a Python exception object and traceback frames. */
final class PyRaise extends RuntimeException {
    final PyObj value;
    final List<Frame> frames;

    record Frame(String file, String func, int line) {}

    PyRaise(PyObj value, List<Frame> frames) {
        super(null, null, false, false);
        this.value = value;
        this.frames = frames;
    }
}
