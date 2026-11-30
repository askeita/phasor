package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.Material;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import io.github.askeita.phasor.sim.geom.Shape;
import io.github.askeita.phasor.sim.src.Wavelet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Threaded and SIMD kernels must reproduce the serial scalar result bit for bit. */
class ParallelKernelTest {

    private static float[] runScene(int threads, boolean simd) {
        Walls walls = new Walls(WallType.PRESSURE_RELEASE, WallType.ABSORBING, WallType.RIGID, WallType.ABSORBING);
        Simulation.Params p = new Simulation.Params(5, 4, 2000, 20, MaterialLibrary.air(), walls, 343 * 1.5, 343, 0.9,
                20, 4_000_000);
        Simulation s = new Simulation("par", p, Simulation.planGrid(p));
        assertTrue((long) s.grid().totalNx() * s.grid().totalNy() >= RowParallel.MIN_CELLS, "grid must trigger threading");
        s.solver().setThreads(threads);
        s.solver().setSimd(simd);
        s.addGeometry(new Shape.Circle(3.0, 2.0, 0.5), new Material("dense", 3 * 1.204, 343, 0));
        s.addGeometry(new Shape.Rect(1.0, 0.5, 0.6, 1.0), new Material("lossy", 1.204, 343, 40));
        s.addPointSource(1.5, 2.2, new Wavelet.GaussianPulse(800), 1);
        s.run(120, 120, true);
        return s.solver().physicalPressure().clone();
    }

    @Test
    void multithreadedMatchesSerial() {
        assertArrayEquals(runScene(1, false), runScene(4, false));
    }

    @Test
    void oddThreadCountMatchesSerial() {
        assertArrayEquals(runScene(1, false), runScene(7, false));
    }

    @Test
    void simdMatchesScalarSerialAndThreaded() {
        assumeTrue(Kernels.simdAvailable(), "jdk.incubator.vector not enabled");
        float[] ref = runScene(1, false);
        assertArrayEquals(ref, runScene(1, true));
        assertArrayEquals(ref, runScene(4, true));
    }
}
