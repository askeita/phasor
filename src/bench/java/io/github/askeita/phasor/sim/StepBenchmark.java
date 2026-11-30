package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.MaterialLibrary;
import io.github.askeita.phasor.sim.src.Wavelet;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.util.concurrent.TimeUnit;

/**
 * Time of one FDTD step for several grid sizes, thread counts and kernels.
 * Run with: mvn -P bench package && java --add-modules jdk.incubator.vector -jar target/benchmarks.jar
 * Cell updates per second = cells / time per step.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(value = 1, jvmArgsAppend = {"--add-modules", "jdk.incubator.vector"})
public class StepBenchmark {

    /** Maximum frequency in Hz; sets the grid resolution (cells grow with its square). */
    @Param({"1000", "2000", "4000"})
    public int fMax;

    @Param({"1", "2", "4"})
    public int threads;

    @Param({"false", "true"})
    public boolean simd;

    private Simulation sim;

    @Setup
    public void setup() {
        Walls walls = Walls.all(WallType.ABSORBING);
        Simulation.Params p = new Simulation.Params(4, 3, fMax, 20, MaterialLibrary.air(), walls, 343 * 1.5, 343, 0.9,
                20, 16_000_000);
        sim = new Simulation("bench", p, Simulation.planGrid(p));
        sim.solver().setThreads(threads);
        if (!sim.solver().setSimd(simd) && simd) {
            throw new IllegalStateException("Vector API not available");
        }
        sim.addPointSource(2, 1.5, new Wavelet.GaussianPulse(fMax / 3.0), 1);
        sim.run(50, 60, false);
    }

    @Benchmark
    public void step() {
        sim.solver().step();
    }
}
