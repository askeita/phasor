package io.github.askeita.phasor.session;

import io.github.askeita.phasor.sim.Simulation;

import java.util.concurrent.locks.ReentrantLock;

public final class Session {

    private final Simulation simulation;
    private final ReentrantLock lock = new ReentrantLock();
    private final long createdAtMillis;
    private volatile long lastAccessMillis;

    Session(Simulation simulation, long now) {
        this.simulation = simulation;
        this.createdAtMillis = now;
        this.lastAccessMillis = now;
    }

    public Simulation simulation() {
        return simulation;
    }

    ReentrantLock lock() {
        return lock;
    }

    void touch(long now) {
        lastAccessMillis = now;
    }

    public long createdAtMillis() {
        return createdAtMillis;
    }

    public long lastAccessMillis() {
        return lastAccessMillis;
    }
}
