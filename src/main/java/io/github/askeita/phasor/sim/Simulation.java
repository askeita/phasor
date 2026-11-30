package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;
import io.github.askeita.phasor.sim.geom.Material;
import io.github.askeita.phasor.sim.geom.Shape;
import io.github.askeita.phasor.sim.probe.Probe;
import io.github.askeita.phasor.sim.src.Source;
import io.github.askeita.phasor.sim.src.Wavelet;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntBinaryOperator;

/** A 2D acoustic FDTD scene: grid, materials, sources, probes and the solver state advancing in time. */
public final class Simulation {

    public static final int MIN_CELLS_PER_SIDE = 10;

    public record Params(double lengthX, double lengthY, double fMax, double pointsPerWavelength, Material medium,
                         Walls walls, double maxSpeed, double minSpeed, double cfl, int absorberCells,
                         long maxCells, Physics physics) {

        public Params(double lengthX, double lengthY, double fMax, double pointsPerWavelength, Material medium,
                      Walls walls, double maxSpeed, double minSpeed, double cfl, int absorberCells, long maxCells) {
            this(lengthX, lengthY, fMax, pointsPerWavelength, medium, walls, maxSpeed, minSpeed, cfl, absorberCells,
                    maxCells, Physics.ACOUSTIC);
        }

        public Params withMaxCells(long cells) {
            return new Params(lengthX, lengthY, fMax, pointsPerWavelength, medium, walls, maxSpeed, minSpeed, cfl,
                    absorberCells, cells, physics);
        }
    }

    public record GeometryEntry(String id, Shape shape, Material requested, Material effective, int cells,
                                List<String> warnings) {
    }

    public record RunResult(long stepsDone, boolean truncated, double wallSeconds, double time,
                            double maxPressure, double minPressure, double energyDomain, double cellUpdatesPerSecond) {
    }

    private final String id;
    private final Params params;
    private final GridSpec grid;
    private final AcousticSolver solver;
    private final float[] rhoP;
    private final float[] cP;
    private final float[] sigP;
    private final float[] pLossP;
    private final List<GeometryEntry> geometry = new ArrayList<>();
    private final List<Source> sources = new ArrayList<>();
    private final List<Probe> probes = new ArrayList<>();
    private boolean materialsDirty = true;
    private long step;
    private int geometryCounter;
    private int sourceCounter;
    private int probeCounter;

    public Simulation(String id, Params params, GridSpec grid) {
        this.id = id;
        this.params = params;
        this.grid = grid;
        this.solver = new AcousticSolver(grid, params.walls());
        int n = grid.nx() * grid.ny();
        rhoP = new float[n];
        cP = new float[n];
        sigP = new float[n];
        pLossP = new float[n];
    }

    /** Validates parameters and derives the grid (dx, dt, padding) without allocating any field memory. */
    public static GridSpec planGrid(Params p) {
        require(p.lengthX() > 0 && p.lengthY() > 0, "domain lengths must be > 0 m");
        require(p.fMax() > 0, "f_max must be > 0 Hz");
        require(p.pointsPerWavelength() >= 6 && p.pointsPerWavelength() <= 60,
                "ppw (points per wavelength) must be between 6 and 60; 20 is a good default");
        require(p.cfl() > 0 && p.cfl() <= 1, "cfl must be in (0, 1]");
        require(p.maxSpeed() >= p.medium().c(), "max_speed must be >= the medium sound speed ("
                + p.medium().c() + " m/s)");
        require(p.minSpeed() > 0 && p.minSpeed() <= p.medium().c(), "min_speed must be in (0, medium speed]");
        require(p.absorberCells() >= 8 && p.absorberCells() <= 100, "absorber_cells must be between 8 and 100");

        double dx = p.minSpeed() / (p.fMax() * p.pointsPerWavelength());
        long nx = (long) Math.ceil(p.lengthX() / dx - 1e-9);
        long ny = (long) Math.ceil(p.lengthY() / dx - 1e-9);
        require(nx >= MIN_CELLS_PER_SIDE && ny >= MIN_CELLS_PER_SIDE,
                "domain is only %d x %d cells at dx=%.4g m; increase the domain size or f_max (dx = c/(f_max*ppw))"
                        .formatted(nx, ny, dx));
        Walls w = p.walls();
        int a = p.absorberCells();
        int pl = w.left() == WallType.ABSORBING ? a : 0;
        int pr = w.right() == WallType.ABSORBING ? a : 0;
        int pb = w.bottom() == WallType.ABSORBING ? a : 0;
        int pt = w.top() == WallType.ABSORBING ? a : 0;
        long total = (nx + pl + pr) * (ny + pb + pt);
        if (total > p.maxCells()) {
            double shrink = Math.sqrt((double) total / p.maxCells());
            throw new PhasorException(("grid would have %d cells (limit %d). Reduce f_max to about %.0f Hz, lower ppw, "
                    + "or shrink the domain to about %.3g x %.3g m.").formatted(total, p.maxCells(),
                    p.fMax() / shrink, p.lengthX() / shrink, p.lengthY() / shrink));
        }
        double dt = p.cfl() * dx / (p.maxSpeed() * Math.sqrt(2));
        return new GridSpec((int) nx, (int) ny, pl, pr, pb, pt, dx, dt);
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new PhasorException(message);
        }
    }

    public String id() {
        return id;
    }

    public Params params() {
        return params;
    }

    public GridSpec grid() {
        return grid;
    }

    public AcousticSolver solver() {
        return solver;
    }

    public List<GeometryEntry> geometry() {
        return geometry;
    }

    public List<Source> sources() {
        return sources;
    }

    public List<Probe> probes() {
        return probes;
    }

    public long steps() {
        return step;
    }

    public double time() {
        return step * grid.dt();
    }

    public long memoryBytes() {
        return AcousticSolver.estimateBytes(grid) + (long) Probe.CAPACITY * 4 * probes.size();
    }

    // ---------------------------------------------------------------- scene editing

    public GeometryEntry addGeometry(Shape shape, Material material) {
        double[] b = shape.bounds();
        if (b[2] < 0 || b[0] > grid.lengthX() || b[3] < 0 || b[1] > grid.lengthY()) {
            throw new PhasorException("shape lies completely outside the domain [0, %.4g] x [0, %.4g] m"
                    .formatted(grid.lengthX(), grid.lengthY()));
        }
        List<String> warnings = new ArrayList<>();
        Material eff = material;
        if (material.c() > params.maxSpeed()) {
            // preserve impedance rho*c (hence reflection) while respecting the CFL limit
            eff = material.withSpeedLimit(params.maxSpeed());
            warnings.add(params.physics() == Physics.EM
                    ? ("wave speed %.4g m/s exceeds max_speed %.4g m/s (CFL limit): using c=%.4g so that the "
                    + "impedance, and therefore reflection, is preserved.").formatted(material.c(),
                    params.maxSpeed(), params.maxSpeed())
                    : ("sound speed %.0f m/s exceeds max_speed %.0f m/s (CFL limit): using c=%.0f and "
                    + "rho=%.4g so that impedance rho*c, and therefore reflection, is preserved. Transmission "
                    + "through thick solids is not modelled accurately; set a higher max_speed in "
                    + "create_simulation if needed.").formatted(material.c(), params.maxSpeed(),
                    params.maxSpeed(), eff.rho()));
        }
        double ppwHere = eff.c() / (params.fMax() * grid.dx());
        if (ppwHere < 8) {
            warnings.add("only %.1f points per wavelength inside this material at f_max".formatted(ppwHere));
        }
        int[] count = {0};
        boolean snapped = rasterize(shape, (i, j) -> {
            count[0]++;
            return 0;
        });
        if (snapped) {
            warnings.add("shape thinner than one cell (dx=%.4g m): snapped to one cell thickness"
                    .formatted(grid.dx()));
        }
        if (count[0] == 0) {
            warnings.add("shape covers no grid cells (dx=%.4g m); make it larger".formatted(grid.dx()));
        }
        GeometryEntry entry = new GeometryEntry("G" + (++geometryCounter), shape, material, eff, count[0],
                warnings);
        geometry.add(entry);
        materialsDirty = true;
        return entry;
    }

    /**
     * Visits every physical cell covered by the shape; returns true if a thin rectangle had to be widened to one
     * cell on some axis.
     */
    private boolean rasterize(Shape shape, IntBinaryOperator visitor) {
        double dx = grid.dx();
        double[] b = shape.bounds();
        int i0 = Math.max(0, (int) Math.ceil(b[0] / dx - 0.5));
        int i1 = Math.min(grid.nx() - 1, (int) Math.floor(b[2] / dx - 0.5));
        int j0 = Math.max(0, (int) Math.ceil(b[1] / dx - 0.5));
        int j1 = Math.min(grid.ny() - 1, (int) Math.floor(b[3] / dx - 0.5));
        boolean snapped = false;
        if (shape instanceof Shape.Rect) {
            if (i0 > i1) {
                i0 = i1 = clamp((int) Math.floor(0.5 * (b[0] + b[2]) / dx), grid.nx());
                snapped = true;
            }
            if (j0 > j1) {
                j0 = j1 = clamp((int) Math.floor(0.5 * (b[1] + b[3]) / dx), grid.ny());
                snapped = true;
            }
        }
        boolean rect = shape instanceof Shape.Rect;
        for (int j = j0; j <= j1; j++) {
            for (int i = i0; i <= i1; i++) {
                if (rect || shape.contains((i + 0.5) * dx, (j + 0.5) * dx)) {
                    visitor.applyAsInt(i, j);
                }
            }
        }
        return snapped;
    }

    private static int clamp(int v, int n) {
        return Math.min(Math.max(v, 0), n - 1);
    }

    public boolean remove(String kind, String objectId) {
        boolean removed = switch (kind) {
            case "geometry" -> geometry.removeIf(g -> g.id().equalsIgnoreCase(objectId));
            case "source" -> sources.removeIf(s -> s.id().equalsIgnoreCase(objectId));
            case "probe" -> probes.removeIf(p -> p.id().equalsIgnoreCase(objectId));
            default -> throw new PhasorException("kind must be geometry, source or probe");
        };
        if (removed && kind.equals("geometry")) {
            materialsDirty = true;
        }
        return removed;
    }

    private int[] cellOf(double x, double y, String what) {
        if (x < 0 || x > grid.lengthX() || y < 0 || y > grid.lengthY()) {
            throw new PhasorException("%s (%.4g, %.4g) is outside the domain [0, %.4g] x [0, %.4g] m"
                    .formatted(what, x, y, grid.lengthX(), grid.lengthY()));
        }
        return new int[]{clamp((int) Math.floor(x / grid.dx()), grid.nx()),
                clamp((int) Math.floor(y / grid.dx()), grid.ny())};
    }

    private List<String> checkWavelet(Wavelet w) {
        List<String> warnings = new ArrayList<>();
        double fEff = w.maxFrequency();
        double ppwEff = params.minSpeed() / (fEff * grid.dx());
        if (ppwEff < 6) {
            throw new PhasorException(("source content up to %.0f Hz is not resolved by this grid (%.1f points per "
                    + "wavelength). Use a frequency <= %.0f Hz (for %s) or recreate the simulation with a higher "
                    + "f_max.").formatted(fEff, ppwEff, w.frequency() * params.fMax() / fEff, w.name()));
        }
        if (fEff > params.fMax()) {
            warnings.add(("highest source frequency %.0f Hz exceeds f_max=%.0f Hz: %.1f points per wavelength, "
                    + "expect some numerical dispersion").formatted(fEff, params.fMax(), ppwEff));
        }
        return warnings;
    }

    private double stepScale() {
        return params.medium().c() * grid.dt() / grid.dx();
    }

    public record AddedSource(Source source, List<String> warnings) {
    }

    public AddedSource addPointSource(double x, double y, Wavelet wavelet, double amplitude) {
        List<String> warnings = checkWavelet(wavelet);
        int[] c = cellOf(x, y, "source");
        String sid = "S" + (++sourceCounter);
        Source s = new Source(sid, "point", "point at (%.4g, %.4g) m".formatted(x, y), wavelet, amplitude,
                new int[]{solver.cellIndex(c[0], c[1])}, new double[]{0}, new double[]{x}, new double[]{y},
                stepScale());
        sources.add(s);
        return new AddedSource(s, warnings);
    }

    public AddedSource addLineSource(double x1, double y1, double x2, double y2, Wavelet wavelet,
                                     double amplitude) {
        List<String> warnings = checkWavelet(wavelet);
        int[] a = cellOf(x1, y1, "line source start");
        int[] b = cellOf(x2, y2, "line source end");
        List<int[]> cells = bresenham(a[0], a[1], b[0], b[1]);
        int[] idx = new int[cells.size()];
        double[] delays = new double[idx.length];
        double[] xs = new double[idx.length];
        double[] ys = new double[idx.length];
        for (int k = 0; k < idx.length; k++) {
            idx[k] = solver.cellIndex(cells.get(k)[0], cells.get(k)[1]);
            xs[k] = (cells.get(k)[0] + 0.5) * grid.dx();
            ys[k] = (cells.get(k)[1] + 0.5) * grid.dx();
        }
        String sid = "S" + (++sourceCounter);
        Source s = new Source(sid, "line", "line (%.4g, %.4g)-(%.4g, %.4g) m, %d cells".formatted(x1, y1, x2, y2,
                idx.length), wavelet, amplitude, idx, delays, xs, ys, stepScale());
        sources.add(s);
        return new AddedSource(s, warnings);
    }

    /**
     * Uniform linear array of point sources. axisDeg orients the array line (0 = along +x); the beam is steered
     * steerDeg away from broadside (the array normal, axisDeg + 90), positive counter-clockwise.
     */
    public AddedSource addPhasedArray(double x, double y, int elements, double spacing, double axisDeg,
                                      double steerDeg, Wavelet wavelet, double amplitude) {
        List<String> warnings = checkWavelet(wavelet);
        require(elements >= 2 && elements <= 256, "elements must be between 2 and 256");
        require(spacing > 0, "spacing must be > 0 m");
        double lambda = params.medium().c() / wavelet.frequency();
        if (spacing > lambda / 2 + 1e-12) {
            warnings.add("element spacing %.4g m exceeds half a wavelength (%.4g m): grating lobes will appear"
                    .formatted(spacing, lambda / 2));
        }
        if (spacing < grid.dx()) {
            warnings.add("element spacing is below one cell (dx=%.4g m): elements may share cells"
                    .formatted(grid.dx()));
        }
        double axis = Math.toRadians(axisDeg);
        double beam = axis + Math.PI / 2 + Math.toRadians(steerDeg);
        double ux = Math.cos(beam);
        double uy = Math.sin(beam);
        double[] ex = new double[elements];
        double[] ey = new double[elements];
        double[] proj = new double[elements];
        double maxProj = -Double.MAX_VALUE;
        for (int m = 0; m < elements; m++) {
            double s = (m - (elements - 1) / 2.0) * spacing;
            ex[m] = x + s * Math.cos(axis);
            ey[m] = y + s * Math.sin(axis);
            proj[m] = ex[m] * ux + ey[m] * uy;
            maxProj = Math.max(maxProj, proj[m]);
        }
        int[] idx = new int[elements];
        double[] delays = new double[elements];
        for (int m = 0; m < elements; m++) {
            int[] c = cellOf(ex[m], ey[m], "array element " + (m + 1));
            idx[m] = solver.cellIndex(c[0], c[1]);
            delays[m] = (maxProj - proj[m]) / params.medium().c();
        }
        String sid = "S" + (++sourceCounter);
        Source s = new Source(sid, "phased_array", ("%d-element array at (%.4g, %.4g) m, axis %.1f deg, spacing %.4g m,"
                + " steered %.1f deg from broadside").formatted(elements, x, y, axisDeg, spacing, steerDeg),
                wavelet, amplitude, idx, delays, ex, ey, stepScale());
        sources.add(s);
        return new AddedSource(s, warnings);
    }

    private static List<int[]> bresenham(int x0, int y0, int x1, int y1) {
        List<int[]> out = new ArrayList<>();
        int dx = Math.abs(x1 - x0);
        int dy = -Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx + dy;
        while (true) {
            out.add(new int[]{x0, y0});
            if (x0 == x1 && y0 == y1) {
                break;
            }
            int e2 = 2 * err;
            if (e2 >= dy) {
                err += dy;
                x0 += sx;
            }
            if (e2 <= dx) {
                err += dx;
                y0 += sy;
            }
        }
        return out;
    }

    public Probe addProbe(double x, double y) {
        int[] c = cellOf(x, y, "probe");
        Probe p = new Probe("P" + (++probeCounter), x, y, solver.cellIndex(c[0], c[1]));
        probes.add(p);
        return p;
    }

    // ---------------------------------------------------------------- materials

    /** Rebuilds material grids and solver coefficients if geometry changed since the last call. */
    public void ensureMaterials() {
        if (!materialsDirty) {
            return;
        }
        Material air = params.medium();
        java.util.Arrays.fill(rhoP, (float) air.rho());
        java.util.Arrays.fill(cP, (float) air.c());
        java.util.Arrays.fill(sigP, (float) air.damping());
        java.util.Arrays.fill(pLossP, (float) air.pLoss());
        int nx = grid.nx();
        for (GeometryEntry g : geometry) {
            Material m = g.effective();
            rasterize(g.shape(), (i, j) -> {
                int k = j * nx + i;
                rhoP[k] = (float) m.rho();
                cP[k] = (float) m.c();
                sigP[k] = (float) m.damping();
                pLossP[k] = (float) m.pLoss();
                return 0;
            });
        }
        solver.rebuild(rhoP, cP, sigP, pLossP);
        materialsDirty = false;
    }

    // ---------------------------------------------------------------- time stepping

    public RunResult run(long steps, double wallBudgetSeconds, boolean accumulate) {
        ensureMaterials();
        long t0 = System.nanoTime();
        long budgetNanos = (long) (wallBudgetSeconds * 1e9);
        float[] p = solver.rawPressure();
        double dt = grid.dt();
        long done = 0;
        boolean truncated = false;
        while (done < steps) {
            solver.step();
            step++;
            done++;
            double t = step * dt;
            for (int s = 0; s < sources.size(); s++) {
                sources.get(s).inject(p, t);
            }
            for (int k = 0; k < probes.size(); k++) {
                Probe pr = probes.get(k);
                pr.record(p[pr.cellIndex()]);
            }
            if (accumulate) {
                solver.accumulate();
            }
            if ((done & 255) == 0) {
                if (!Double.isFinite(solver.maxAbsPressure())) {
                    throw new PhasorException("simulation became numerically unstable (NaN/Inf) at t=%.6g s. "
                            .formatted(t) + "Call reset_simulation and check max_speed, cfl and material values.");
                }
                if (System.nanoTime() - t0 > budgetNanos && done < steps) {
                    truncated = true;
                    break;
                }
            }
        }
        double wall = (System.nanoTime() - t0) / 1e9;
        double maxAbs = solver.maxAbsPressure();
        if (!Double.isFinite(maxAbs)) {
            throw new PhasorException("simulation became numerically unstable (NaN/Inf). "
                    + "Call reset_simulation and check max_speed, cfl and material values.");
        }
        float[] phys = solver.physicalPressure();
        double max = -Double.MAX_VALUE;
        double min = Double.MAX_VALUE;
        for (float v : phys) {
            max = Math.max(max, v);
            min = Math.min(min, v);
        }
        double rate = wall > 0 ? done * (double) grid.totalCells() / wall : 0;
        return new RunResult(done, truncated, wall, time(), max, min, solver.energy(true), rate);
    }

    public void reset(boolean clearScene) {
        solver.reset();
        step = 0;
        probes.forEach(Probe::clear);
        if (clearScene) {
            geometry.clear();
            sources.clear();
            probes.clear();
            materialsDirty = true;
        }
    }
}
