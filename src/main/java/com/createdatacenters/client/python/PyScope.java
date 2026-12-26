package com.createdatacenters.client.python;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A lexical scope used by the Python interpreter. */
final class PyScope {
    final PyScope parent;
    final Map<String, PyObj> vars;
    final Map<String, PyObj> globals;
    final boolean functionScope;
    final boolean classScope;
    final boolean moduleScope;
    final Set<String> globalDecls = new HashSet<>();
    final Set<String> nonlocalDecls = new HashSet<>();

    PyScope(PyScope parent, Map<String, PyObj> globals, boolean functionScope, boolean classScope, boolean moduleScope) {
        this.parent = parent;
        this.globals = globals;
        this.functionScope = functionScope;
        this.classScope = classScope;
        this.moduleScope = moduleScope;
        this.vars = moduleScope ? globals : new LinkedHashMap<>();
    }

    PyScope(PyScope parent, Map<String, PyObj> vars, Map<String, PyObj> globals,
            boolean functionScope, boolean classScope, boolean moduleScope) {
        this.parent = parent;
        this.globals = globals;
        this.functionScope = functionScope;
        this.classScope = classScope;
        this.moduleScope = moduleScope;
        this.vars = vars;
    }

    static PyScope module(Map<String, PyObj> globals) {
        return new PyScope(null, globals, false, false, true);
    }

    static PyScope function(PyScope closure, Map<String, PyObj> globals) {
        return new PyScope(closure, globals, true, false, false);
    }

    static PyScope classBody(PyScope enclosing, Map<String, PyObj> globals) {
        return new PyScope(enclosing, globals, false, true, false);
    }

    PyScope enclosingNonClass() {
        PyScope s = this;
        while (s != null && s.classScope) s = s.parent;
        return s;
    }

    PyScope enclosingFunction() {
        PyScope s = parent;
        while (s != null && !s.functionScope) s = s.parent;
        return s;
    }
}
