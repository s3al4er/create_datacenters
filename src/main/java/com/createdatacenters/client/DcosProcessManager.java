package com.createdatacenters.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Client-side process table for a DCOS session. Every shell child (script, REPL helper, sleep,
 * ssh session) is registered with a PID and an owner token so it can be killed individually or
 * together with its session (e.g. when the laptop lid is closed).
 */
public final class DcosProcessManager {
    public static final class Proc {
        public final int pid;
        public final String command;
        public final Object owner;
        public final boolean background;
        public final boolean passive;
        public final long startedAt = System.currentTimeMillis();
        public volatile boolean alive = true;
        public volatile boolean killed = false;
        public volatile Thread thread;

        Proc(int pid, String command, Object owner, boolean background, boolean passive) {
            this.pid = pid;
            this.command = command == null ? "" : command;
            this.owner = owner;
            this.background = background;
            this.passive = passive;
        }

        public void kill() {
            killed = true;
            alive = false;
            Thread t = thread;
            if (t != null) t.interrupt();
        }

        public String name() {
            String c = command.trim();
            int sp = c.indexOf(' ');
            return sp < 0 ? c : c.substring(0, sp);
        }
    }

    private final CopyOnWriteArrayList<Proc> procs = new CopyOnWriteArrayList<>();
    private int nextPid = 100;
    private int nextJob = 1;

    public synchronized int allocatePid() {
        return nextPid++;
    }

    public synchronized int nextJobId() {
        return nextJob++;
    }

    public Proc spawn(String command, Object owner, boolean background, Consumer<Proc> body) {
        Proc p = new Proc(allocatePid(), command, owner, background, false);
        procs.add(p);
        Thread t = new Thread(() -> {
            p.thread = Thread.currentThread();
            try {
                body.accept(p);
            } finally {
                p.alive = false;
                procs.remove(p);
            }
        }, "dcos-proc-" + p.pid);
        t.setDaemon(true);
        p.thread = t;
        t.start();
        return p;
    }

    /** Register a long-lived process without a worker thread (ssh session, interactive shell). */
    public Proc registerPassive(String command, Object owner) {
        Proc p = new Proc(allocatePid(), command, owner, false, true);
        procs.add(p);
        return p;
    }

    public void retire(Proc p) {
        if (p == null) return;
        p.alive = false;
        procs.remove(p);
    }

    public List<Proc> list() {
        List<Proc> out = new ArrayList<>();
        for (Proc p : procs) {
            if (p.alive || (p.thread != null && p.thread.isAlive())) out.add(p);
        }
        out.sort(Comparator.comparingInt(p -> p.pid));
        return out;
    }

    public Proc findByPid(int pid) {
        for (Proc p : procs) {
            if (p.pid == pid && (p.alive || (p.thread != null && p.thread.isAlive()))) return p;
        }
        return null;
    }

    public void kill(Proc p) {
        if (p == null) return;
        p.kill();
        if (p.passive) procs.remove(p);
    }

    public void killByOwner(Object owner) {
        if (owner == null) return;
        for (Proc p : new ArrayList<>(procs)) {
            if (owner.equals(p.owner)) {
                p.kill();
                procs.remove(p);
            }
        }
    }

    public void killAll() {
        for (Proc p : new ArrayList<>(procs)) {
            p.kill();
            procs.remove(p);
        }
    }

    public boolean isEmpty() {
        return procs.isEmpty();
    }
}
