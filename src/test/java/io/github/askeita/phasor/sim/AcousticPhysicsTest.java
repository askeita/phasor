package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.Material;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import io.github.askeita.phasor.sim.geom.Shape;
import io.github.askeita.phasor.sim.probe.Fft;
import io.github.askeita.phasor.sim.probe.Probe;
import io.github.askeita.phasor.sim.src.Wavelet;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AcousticPhysicsTest {

    static final double C = 343.0;

    static Simulation sim(double lx, double ly, double fMax, Walls walls) {
        Simulation.Params p = new Simulation.Params(lx, ly, fMax, 20, MaterialLibrary.air(), walls, C * 1.5, C, 0.9,
                20, 4_000_000);
        return new Simulation("test", p, Simulation.planGrid(p));
    }

    static long stepsFor(Simulation s, double seconds) {
        return (long) Math.ceil(seconds / s.grid().dt());
    }

    @Test
    void pulseArrivalTimeMatchesDistanceOverSpeed() {
        Simulation s = sim(6, 6, 600, Walls.all(WallType.ABSORBING));
        s.addPointSource(3, 3, new Wavelet.GaussianPulse(200), 1);
        Probe near = s.addProbe(4, 3);
        Probe far = s.addProbe(5, 3);
        s.run(stepsFor(s, 0.014), 60, false);

        double dt = s.grid().dt();
        double onsetNear = onset(near.last(near.available()), 0.1) * dt;
        double onsetFar = onset(far.last(far.available()), 0.1) * dt;
        double expected = 1.0 / C;
        assertEquals(expected, onsetFar - onsetNear, 0.1 * expected, "arrival delay between probes 1 m apart");
    }

    @Test
    void pointSourceAmplitudeDecaysAsInverseSqrtOfDistance() {
        Simulation s = sim(5, 5, 1200, Walls.all(WallType.ABSORBING));
        s.addPointSource(2.5, 2.5, new Wavelet.Sine(1000), 1);
        Probe a = s.addProbe(3.1, 2.5);
        Probe b = s.addProbe(3.7, 2.5);
        s.run(stepsFor(s, 0.022), 60, false);

        int window = (int) (3.0 / 1000 / s.grid().dt());
        double ampA = maxAbs(a.last(window));
        double ampB = maxAbs(b.last(window));
        assertEquals(Math.sqrt(0.6 / 1.2), ampB / ampA, 0.06 * Math.sqrt(0.5));
    }

    @Test
    void closedRigidBoxConservesEnergy() {
        Simulation s = sim(3, 2, 600, Walls.all(WallType.RIGID));
        s.addPointSource(1.2, 0.9, new Wavelet.GaussianPulse(300), 1);
        s.run(stepsFor(s, 0.012), 60, false);
        double min = Double.MAX_VALUE;
        double max = 0;
        for (int k = 0; k < 20; k++) {
            s.run(200, 60, false);
            double e = s.solver().energy(false);
            min = Math.min(min, e);
            max = Math.max(max, e);
        }
        assertTrue(max > 0);
        assertTrue((max - min) / max < 0.03, "energy drift " + (max - min) / max);
    }

    @Test
    void schemeIsStableBelowAndUnstableAboveCflLimit() {
        double dx = 0.01;
        double limit = dx / (C * Math.sqrt(2));
        assertTrue(peakAfterSteps(dx, 0.95 * limit) < 10, "stable below the CFL limit");
        double unstable = peakAfterSteps(dx, 1.1 * limit);
        assertTrue(!Double.isFinite(unstable) || unstable > 1e6, "must blow up above the CFL limit");
    }

    private static double peakAfterSteps(double dx, double dt) {
        GridSpec g = new GridSpec(60, 60, 0, 0, 0, 0, dx, dt);
        AcousticSolver solver = new AcousticSolver(g, Walls.all(WallType.RIGID));
        int n = 60 * 60;
        float[] rho = new float[n];
        float[] c = new float[n];
        float[] sigma = new float[n];
        java.util.Arrays.fill(rho, 1.204f);
        java.util.Arrays.fill(c, (float) C);
        solver.rebuild(rho, c, sigma);
        java.util.Random rnd = new java.util.Random(1);
        float[] p = solver.rawPressure();
        for (int k = 0; k < n; k++) {
            p[k] = (float) rnd.nextGaussian();
        }
        for (int i = 0; i < 3000; i++) {
            solver.step();
        }
        return solver.maxAbsPressure();
    }

    @Test
    void roomModesAppearAtAnalyticFrequencies() {
        Simulation s = sim(4.0, 3.0, 250, Walls.all(WallType.RIGID));
        double lx = s.grid().lengthX();
        double ly = s.grid().lengthY();
        s.addPointSource(0.7, 0.5, new Wavelet.Ricker(100), 1);
        Probe probe = s.addProbe(lx - 0.4, ly - 0.3);
        s.run(stepsFor(s, 2.0), 120, false);

        Fft.Spectrum spectrum = Fft.amplitudeSpectrum(probe.last(probe.available()), s.grid().dt(), 4);
        List<Fft.Peak> peaks = Fft.peaks(spectrum, 30, -60, 20, 200);
        double[][] modes = {{1, 0}, {0, 1}, {1, 1}, {2, 0}};
        for (double[] m : modes) {
            double expected = C / 2 * Math.hypot(m[0] / lx, m[1] / ly);
            boolean found = peaks.stream().anyMatch(pk -> Math.abs(pk.frequency() - expected) < 0.015 * expected);
            assertTrue(found, "mode (%d,%d) expected near %.2f Hz, peaks: %s".formatted((int) m[0], (int) m[1],
                    expected, peaks.stream().map(pk -> "%.1f".formatted(pk.frequency())).toList()));
        }
    }

    @Test
    void absorbingBoundaryRemovesMostOfThePulseEnergy() {
        Simulation s = sim(3, 3, 600, Walls.all(WallType.ABSORBING));
        s.addPointSource(1.5, 1.5, new Wavelet.GaussianPulse(300), 1);
        s.run(stepsFor(s, 0.004), 60, false);
        double peakEnergy = 0;
        for (int k = 0; k < 4; k++) {
            s.run(stepsFor(s, 0.001), 60, false);
            peakEnergy = Math.max(peakEnergy, s.solver().energy(true));
        }
        s.run(stepsFor(s, 0.035), 60, false);
        double residual = s.solver().energy(true);
        assertTrue(peakEnergy > 0);
        assertTrue(residual / peakEnergy < 1e-3, "residual fraction " + residual / peakEnergy);
    }

    @Test
    void impedanceStepReflectsWithTheAnalyticCoefficient() {
        Walls walls = new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING, WallType.ABSORBING);
        Simulation s = sim(0.4, 5, 1000, walls);
        double lx = s.grid().lengthX();
        double ly = s.grid().lengthY();
        Material dense = new Material("dense", 3 * 1.204, C, 0);
        s.addGeometry(new Shape.Rect(0, 3.0, lx, ly - 3.0), dense);
        s.addLineSource(0, 1.0, lx, 1.0, new Wavelet.GaussianPulse(300), 1);
        Probe probe = s.addProbe(lx / 2, 2.0);
        s.run(stepsFor(s, 0.02), 60, false);

        float[] series = probe.last(probe.available());
        int split = (int) (0.0079 / s.grid().dt());
        double incident = maxAbs(java.util.Arrays.copyOfRange(series, 0, split));
        double reflected = maxAbs(java.util.Arrays.copyOfRange(series, split, series.length));
        double expected = (3.0 - 1.0) / (3.0 + 1.0);
        assertEquals(expected, reflected / incident, 0.05 * expected);
    }

    @Test
    void pressureReleaseWallInvertsAndRigidWallPreservesSign() {
        double rigid = reflectionCoefficient(WallType.RIGID);
        double soft = reflectionCoefficient(WallType.PRESSURE_RELEASE);
        assertTrue(rigid > 0.9, "rigid reflection coefficient " + rigid);
        assertTrue(soft < -0.9, "pressure-release reflection coefficient " + soft);
    }

    /** Signed ratio of the reflected to the incident pulse peak at a probe in front of the top wall. */
    private static double reflectionCoefficient(WallType top) {
        Walls walls = new Walls(WallType.RIGID, WallType.RIGID, WallType.ABSORBING, top);
        Simulation s = sim(0.4, 3, 1000, walls);
        double lx = s.grid().lengthX();
        s.addLineSource(0, 1.0, lx, 1.0, new Wavelet.GaussianPulse(300), 1);
        Probe probe = s.addProbe(lx / 2, 2.0);
        s.run(stepsFor(s, 0.016), 60, false);
        float[] series = probe.last(probe.available());
        int split = (int) (0.0079 / s.grid().dt());
        return signedPeak(series, split, series.length) / signedPeak(series, 0, split);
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

    static double maxAbs(float[] a) {
        double m = 0;
        for (float v : a) {
            m = Math.max(m, Math.abs(v));
        }
        return m;
    }

    /** Index of the first sample whose magnitude exceeds the given fraction of the overall peak. */
    static int onset(float[] a, double fraction) {
        double threshold = fraction * maxAbs(a);
        for (int k = 0; k < a.length; k++) {
            if (Math.abs(a[k]) >= threshold) {
                return k;
            }
        }
        return -1;
    }
}
