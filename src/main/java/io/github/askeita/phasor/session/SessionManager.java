package io.github.askeita.phasor.session;

import io.github.askeita.phasor.sim.AcousticSolver;
import io.github.askeita.phasor.sim.GridSpec;
import io.github.askeita.phasor.sim.PhasorException;
import io.github.askeita.phasor.sim.Simulation;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * In-memory store of live simulations. Idle sessions are evicted after a TTL and creation is limited by both a
 * session count and a total memory budget, so abandoned LLM sessions cannot exhaust the heap.
 */
public final class SessionManager implements AutoCloseable {

    public record Config(long ttlMillis, int maxSessions, long memoryBudgetBytes, long maxCells) {

        public static Config fromEnvironment() {
            long heap = Runtime.getRuntime().maxMemory();
            long defaultBudget = Math.min(1024L << 20, heap / 2);
            return new Config(
                    TimeUnit.MINUTES.toMillis(readLong("PHASOR_SESSION_TTL_MINUTES", 30)),
                    (int) readLong("PHASOR_MAX_SESSIONS", 8),
                    readLong("PHASOR_MEMORY_BUDGET_MB", defaultBudget >> 20) << 20,
                    readLong("PHASOR_MAX_CELLS", 4_194_304));
        }

        private static long readLong(String name, long fallback) {
            String v = System.getenv(name);
            if (v == null || v.isBlank()) {
                return fallback;
            }
            try {
                return Long.parseLong(v.trim());
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    private final Config config;
    private final LongSupplier clock;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final ScheduledExecutorService sweeper;

    public SessionManager(Config config) {
        this(config, System::currentTimeMillis, true);
    }

    SessionManager(Config config, LongSupplier clock, boolean startSweeper) {
        this.config = config;
        this.clock = clock;
        if (startSweeper) {
            sweeper = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "phasor-session-sweeper");
                t.setDaemon(true);
                return t;
            });
            sweeper.scheduleAtFixedRate(this::evictExpired, 30, 30, TimeUnit.SECONDS);
        } else {
            sweeper = null;
        }
    }

    public Config config() {
        return config;
    }

    public synchronized Simulation create(Simulation.Params base) {
        evictExpired();
        if (sessions.size() >= config.maxSessions()) {
            throw new PhasorException(("session limit reached (%d active simulations). Call delete_simulation on one "
                    + "you no longer need; active ids: %s").formatted(config.maxSessions(), sessions.keySet()));
        }
        Simulation.Params params = new Simulation.Params(base.lengthX(), base.lengthY(), base.fMax(),
                base.pointsPerWavelength(), base.medium(), base.walls(), base.maxSpeed(), base.minSpeed(),
                base.cfl(), base.absorberCells(), config.maxCells());
        GridSpec grid = Simulation.planGrid(params);
        long needed = AcousticSolver.estimateBytes(grid);
        long used = memoryInUse();
        if (used + needed > config.memoryBudgetBytes()) {
            throw new PhasorException(("not enough memory budget: this simulation needs ~%d MB, %d MB of %d MB are "
                    + "in use. Delete unused simulations or reduce f_max/domain size.")
                    .formatted(needed >> 20, used >> 20, config.memoryBudgetBytes() >> 20));
        }
        String id = newId();
        Simulation sim = new Simulation(id, params, grid);
        sessions.put(id, new Session(sim, clock.getAsLong()));
        return sim;
    }

    private String newId() {
        String id;
        do {
            id = "sim-" + Integer.toHexString(random.nextInt() | 0x10000000);
        } while (sessions.containsKey(id));
        return id;
    }

    public long memoryInUse() {
        long sum = 0;
        for (Session s : sessions.values()) {
            sum += s.simulation().memoryBytes();
        }
        return sum;
    }

    /** Runs {@code action} with exclusive access to the simulation and refreshes its idle timer. */
    public <T> T withSimulation(String id, Function<Simulation, T> action) {
        Session s = id == null ? null : sessions.get(id);
        if (s == null) {
            throw new PhasorException("unknown simulation_id '%s' (it may have expired after %d min idle). Active ids: %s"
                    .formatted(id, config.ttlMillis() / 60000, sessions.keySet()));
        }
        s.lock().lock();
        try {
            if (!sessions.containsKey(id)) {
                throw new PhasorException("simulation '%s' was deleted".formatted(id));
            }
            s.touch(clock.getAsLong());
            try {
                return action.apply(s.simulation());
            } finally {
                s.touch(clock.getAsLong());
            }
        } finally {
            s.lock().unlock();
        }
    }

    public boolean delete(String id) {
        Session s = sessions.get(id);
        if (s == null) {
            return false;
        }
        s.lock().lock();
        try {
            return sessions.remove(id) != null;
        } finally {
            s.lock().unlock();
        }
    }

    public List<Session> list() {
        List<Session> out = new ArrayList<>(sessions.values());
        out.sort(Comparator.comparingLong(Session::createdAtMillis));
        return out;
    }

    /** Removes sessions idle longer than the TTL; returns how many were evicted. */
    public int evictExpired() {
        long now = clock.getAsLong();
        int evicted = 0;
        for (Map.Entry<String, Session> e : sessions.entrySet()) {
            Session s = e.getValue();
            if (now - s.lastAccessMillis() > config.ttlMillis() && s.lock().tryLock()) {
                try {
                    if (now - s.lastAccessMillis() > config.ttlMillis() && sessions.remove(e.getKey(), s)) {
                        evicted++;
                    }
                } finally {
                    s.lock().unlock();
                }
            }
        }
        return evicted;
    }

    @Override
    public void close() {
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
        sessions.clear();
    }
}
