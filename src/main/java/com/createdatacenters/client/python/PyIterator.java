package com.createdatacenters.client.python;

/** Python iterator protocol: returns the next value or throws StopIteration through the interpreter. */
public interface PyIterator {
    PyObj next(PyInterpreter in);
}
