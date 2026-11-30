package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.Material;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import io.github.askeita.phasor.sim.geom.Shape;
import io.github.askeita.phasor.sim.probe.Probe;
import io.github.askeita.phasor.sim.src.Wavelet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmPhysicsTest {

    static final double C0 = Material.C0;

    static Simulation sim(double lx, double ly, double fMax, double maxIndex, Walls walls) {
        Material vacuum = MaterialLibrary.vacuum();
        Simulation.Params p = new Simulation.Params(lx, ly, fMax, 20, vacuum, walls, C0, C0 / maxIndex, 0.9, 20,
                4_000_000, Physics.EM);
        return new Simulation("em-test", p, Simulation.planGrid(p));
    }

    static long stepsFor(Simulation s, double seconds) {
        return (long) Math.ceil(seconds / s.grid().dt());
    }

    @Test
    void pulseTravelsAtTheSpeedOfLight() {
        Simulation s = sim(2, 2, 3e9, 1, Walls.all(WallType.ABSORBING));
        s.addPointSource(1, 1, new Wavelet.GaussianPulse(1e9), 1);
        Probe near = s.addProbe(1.4, 1);
        Probe far = s.addProbe(1.9, 1);
        s.run(stepsFor(s, 4e-9), 60, false);
        double dt = s.grid().dt();
        double delay = (onset(far.last(far.available())) - onset(near.last(near.available()))) * dt;
        double expected = 0.5 / C0;
        assertEquals(expected, delay, 0.1 * expected);
    }

    @Test
    void pecInvertsAndPmcPreservesTheElectricField() {
        assertTrue(wallReflection(WallType.PRESSURE_RELEASE) < -0.9);
        assertTrue(wallReflection(WallType.RIGID) > 0.9);
    }

    private static double wallReflection(WallType top) {
        Walls walls = new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING, top);
        Simulation s = sim(0.3, 2.4, 1.5e9, 1, walls);
        double lx = s.grid().lengthX();
        s.addLineSource(0, 0.6, lx, 0.6, new Wavelet.GaussianPulse(5e8), 1);
        Probe probe = s.addProbe(lx / 2, 1.2);
        s.run(stepsFor(s, 1.4e-8), 60, false);
        float[] series = probe.last(probe.available());
        int split = onset(series) + (int) ((2.4 - 1.2) / C0 / s.grid().dt());
        return signedPeak(series, split, series.length) / signedPeak(series, 0, split);
    }

    @Test
    void glassInterfaceReflectsWithTheFresnelCoefficient() {
        Simulation s = sim(0.3, 2.4, 1.5e9, 1.5, new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING,
                WallType.ABSORBING));
        double lx = s.grid().lengthX();
        double ly = s.grid().lengthY();
        s.addGeometry(new Shape.Rect(0, 1.6, lx, ly - 1.6), Material.em("glass", 2.25, 1, 0, 0));
        s.addLineSource(0, 0.6, lx, 0.6, new Wavelet.GaussianPulse(5e8), 1);
        Probe probe = s.addProbe(lx / 2, 1.0);
        s.run(stepsFor(s, 1.0e-8), 60, false);
        float[] series = probe.last(probe.available());
        int split = splitIndex(series, (1.6 - 1.0) * 2 / C0 / 2, s.grid().dt());
        double r = signedPeak(series, split, series.length) / signedPeak(series, 0, split);
        assertEquals(-0.2, r, 0.02);
    }

    @Test
    void lossyMediumAttenuatesTheFieldAsExpNegativeAlphaL() {
        double sigma = 0.01;
        Simulation s = sim(0.3, 3, 1.5e9, 1, new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING,
                WallType.ABSORBING));
        double lx = s.grid().lengthX();
        double ly = s.grid().lengthY();
        s.addGeometry(new Shape.Rect(0, 0, lx, ly), Material.em("lossy", 1, 1, sigma, 0));
        s.addLineSource(0, 0.4, lx, 0.4, new Wavelet.Sine(1e9), 1);
        Probe a = s.addProbe(lx / 2, 0.8);
        Probe b = s.addProbe(lx / 2, 1.6);
        s.run(stepsFor(s, 1.2e-8), 60, false);
        int window = (int) (2e-9 / s.grid().dt());
        double ratio = maxAbs(b.last(window)) / maxAbs(a.last(window));
        double alpha = sigma / 2 * 376.730313;
        assertEquals(Math.exp(-alpha * 0.8), ratio, 0.08 * Math.exp(-alpha * 0.8));
    }

    @Test
    void convexGlassLensFocusesNearTheThinLensFocalLength() {
        double[] with = axialPeak(true);
        double[] without = axialPeak(false);
        assertTrue(with[0] > 1.5 * without[0], "lens gain " + with[0] / without[0]);
        // focal length R/(2(n-1)) = 0.2125 m measured from the lens centre at x = 0.4 m
        assertEquals(0.4 + 0.2125, with[1], 0.08);
    }

    /** Peak of the time-averaged E rms along the optical axis behind the lens, and its x position. */
    private static double[] axialPeak(boolean withLens) {
        Simulation s = sim(1.0, 0.8, 4e9, 2, new Walls(WallType.ABSORBING, WallType.ABSORBING, WallType.ABSORBING,
                WallType.ABSORBING));
        double ly = s.grid().lengthY();
        if (withLens) {
            s.addGeometry(new Shape.Lens(0.4, ly / 2, 0.4, 0.1, 0), Material.em("n=2", 4, 1, 0, 0));
        }
        s.addLineSource(0.1, ly / 2 - 0.35, 0.1, ly / 2 + 0.35, new Wavelet.Sine(3e9), 1);
        s.run(stepsFor(s, 3e-9), 60, false);
        s.solver().resetAccumulators();
        s.run(stepsFor(s, 2e-9), 60, true);
        float[] rms = s.solver().physicalRms();
        assertNotNull(rms);
        GridSpec g = s.grid();
        int j = (int) (ly / 2 / g.dx());
        double best = 0;
        int bestI = 0;
        for (int i = (int) (0.5 / g.dx()); i < (int) (0.9 / g.dx()); i++) {
            if (rms[j * g.nx() + i] > best) {
                best = rms[j * g.nx() + i];
                bestI = i;
            }
        }
        return new double[]{best, (bestI + 0.5) * g.dx()};
    }

    @Test
    void perfectConductorBlocksTransmission() {
        Simulation s = sim(0.3, 2.4, 1.5e9, 1, new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING,
                WallType.ABSORBING));
        double lx = s.grid().lengthX();
        double ly = s.grid().lengthY();
        s.addGeometry(new Shape.Rect(0, 1.4, lx, 0.1), MaterialLibrary.find(Physics.EM, "pec").orElseThrow());
        s.addLineSource(0, 0.6, lx, 0.6, new Wavelet.Sine(1e9), 1);
        Probe behind = s.addProbe(lx / 2, 2.0);
        Probe front = s.addProbe(lx / 2, 1.0);
        s.run(stepsFor(s, 1.2e-8), 60, false);
        int window = (int) (2e-9 / s.grid().dt());
        assertTrue(maxAbs(behind.last(window)) < 1e-3 * maxAbs(front.last(window)));
        assertTrue(ly > 1.5);
    }

    private static int onset(float[] a) {
        double peak = maxAbs(a);
        for (int k = 0; k < a.length; k++) {
            if (Math.abs(a[k]) > 0.1 * peak) {
                return k;
            }
        }
        return a.length;
    }

    /** Index halfway between the incident peak and the reflected peak (the incident pulse is the larger one). */
    private static int splitIndex(float[] series, double halfSeparationSeconds, double dt) {
        int peak = 0;
        for (int k = 0; k < series.length; k++) {
            if (Math.abs(series[k]) > Math.abs(series[peak])) {
                peak = k;
            }
        }
        return peak + (int) (halfSeparationSeconds / dt);
    }

    private static double signedPeak(float[] a, int from, int to) {
        double best = 0;
        for (int k = from; k < to; k++) {
            if (Math.abs(a[k]) > Math.abs(best)) {
                best = a[k];
            }
        }
        return best;
    }

    private static double maxAbs(float[] a) {
        double m = 0;
        for (float v : a) {
            m = Math.max(m, Math.abs(v));
        }
        return m;
    }

}
