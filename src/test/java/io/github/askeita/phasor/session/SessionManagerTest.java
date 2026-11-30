package io.github.askeita.phasor.session;

import io.github.askeita.phasor.sim.PhasorException;
import io.github.askeita.phasor.sim.Simulation;
import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SessionManagerTest {

    private static Simulation.Params params(double size) {
        return new Simulation.Params(size, size, 300, 20, MaterialLibrary.air(), Walls.all(WallType.RIGID), 515, 343,
                0.9, 20, 0);
    }

    private static SessionManager.Config config(long ttlMs, int maxSessions, long budgetMb) {
        return new SessionManager.Config(ttlMs, maxSessions, budgetMb << 20, 4_000_000);
    }

    @Test
    void idleSessionsAreEvictedAfterTtl() {
        AtomicLong now = new AtomicLong(1_000);
        try (SessionManager m = new SessionManager(config(60_000, 4, 512), now::get, false)) {
            String id = m.create(params(2)).id();
            now.addAndGet(59_000);
            assertEquals(0, m.evictExpired());
            m.withSimulation(id, s -> s.id()); // touching refreshes the idle timer
            now.addAndGet(59_000);
            assertEquals(0, m.evictExpired());
            now.addAndGet(2_000);
            assertEquals(1, m.evictExpired());
            assertThrows(PhasorException.class, () -> m.withSimulation(id, s -> s.id()));
            assertEquals(0, m.memoryInUse());
        }
    }

    @Test
    void sessionCountIsLimited() {
        try (SessionManager m = new SessionManager(config(60_000, 2, 512), System::currentTimeMillis, false)) {
            m.create(params(1));
            String second = m.create(params(1)).id();
            PhasorException e = assertThrows(PhasorException.class, () -> m.create(params(1)));
            assertTrue(e.getMessage().contains("limit"));
            assertTrue(m.delete(second));
            assertDoesNotThrow(() -> m.create(params(1)));
        }
    }

    @Test
    void memoryBudgetIsEnforced() {
        try (SessionManager m = new SessionManager(config(60_000, 50, 1), System::currentTimeMillis, false)) {
            PhasorException e = assertThrows(PhasorException.class, () -> m.create(params(20)));
            assertTrue(e.getMessage().toLowerCase().contains("memory"), e.getMessage());
        }
    }

    @Test
    void unknownIdGivesHelpfulError() {
        try (SessionManager m = new SessionManager(config(60_000, 2, 512), System::currentTimeMillis, false)) {
            PhasorException e = assertThrows(PhasorException.class, () -> m.withSimulation("sim-zzz", s -> s));
            assertTrue(e.getMessage().contains("sim-zzz"));
        }
    }
}
