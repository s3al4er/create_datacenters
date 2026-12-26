package com.createdatacenters.client.python;

/** Base class of every runtime value in the DCOS Python interpreter. */
public abstract class PyObj {
    public String pyRepr() {
        return pyStr();
    }

    public String pyStr() {
        return pyRepr();
    }

    public boolean truthy() {
        return true;
    }

    public int pyHash() {
        return System.identityHashCode(this);
    }

    public boolean pyEquals(PyObj other) {
        return this == other;
    }

    public PyObj pyGetAttr(String name, PyInterpreter in) {
        throw in.attributeError(this, name);
    }

    public PyObj pyGetItem(PyObj key, PyInterpreter in) {
        throw in.typeError("'" + typeName() + "' object is not subscriptable");
    }

    public void pySetItem(PyObj key, PyObj value, PyInterpreter in) {
        throw in.typeError("'" + typeName() + "' object does not support item assignment");
    }

    public void pyDelItem(PyObj key, PyInterpreter in) {
        throw in.typeError("'" + typeName() + "' object does not support item deletion");
    }

    public int pyLen(PyInterpreter in) {
        throw in.typeError("object of type '" + typeName() + "' has no len()");
    }

    public boolean pyContains(PyObj item, PyInterpreter in) {
        PyIterator it = pyIter(in);
        while (true) {
            try {
                PyObj v = it.next(in);
                if (in.equal(v, item)) return true;
            } catch (PyRaise e) {
                if (in.isStopIteration(e.value)) return false;
                throw e;
            }
        }
    }

    public PyIterator pyIter(PyInterpreter in) {
        throw in.typeError("'" + typeName() + "' object is not iterable");
    }

    public String typeName() {
        return "object";
    }

    @Override
    public final int hashCode() {
        return pyHash();
    }

    @Override
    public final boolean equals(Object obj) {
        return obj instanceof PyObj other && pyEquals(other);
    }
}
