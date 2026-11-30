package io.github.askeita.phasor.sim;

import io.github.askeita.phasor.sim.bc.WallType;
import io.github.askeita.phasor.sim.bc.Walls;

/**
 * 2D acoustic pressure-velocity FDTD on a staggered (Yee) grid with flat row-major float arrays.
 * <pre>
 *   p  [NX   * NY  ] at cell centres           index j*NX + i
 *   vx [(NX+1)* NY ] at vertical cell faces    index j*(NX+1) + i  (face i lies between cells i-1 and i)
 *   vy [NX   *(NY+1)] at horizontal cell faces index j*NX + i      (face j lies between cells j-1 and j)
 * </pre>
 * Equations (rho: density, kappa = rho c^2, sigma: matched damping):
 * rho dv/dt = -grad p - rho sigma v ; dp/dt = -kappa div v - sigma p. Damping is integrated semi-implicitly
 * so it never limits the time step. Stability: c_max dt <= dx / sqrt(2).
 */
public final class AcousticSolver {

    private static final int SPONGE_ORDER = 3;
    /** Target normal-incidence round-trip reflection of the damping layer. */
    private static final double SPONGE_REFLECTION = 1e-4;
    /** Loss per time step above which a cell is a perfect conductor. */
    private static final double CONDUCTOR_LIMIT = 50;

    private final GridSpec grid;
    private final Walls walls;
    private final int nxT;
    private final int nyT;
    private int threads = RowParallel.defaultThreadCount();
    private FdtdKernel kernel = Kernels.defaultKernel();

    private final float[] p;
    private final float[] vx;
    private final float[] vy;
    private final float[] cap;
    private final float[] cbp;
    private final float[] cax;
    private final float[] cbx;
    private final float[] cay;
    private final float[] cby;

    private float[] rhoP;
    private float[] cP;
    private float[] sigP;
    private float[] pLossP;

    private float[] accP2;
    private float[] accIx;
    private float[] accIy;
    private long accCount;

    public AcousticSolver(GridSpec grid, Walls walls) {
        this.grid = grid;
        this.walls = walls;
        this.nxT = grid.totalNx();
        this.nyT = grid.totalNy();
        int cells = nxT * nyT;
        p = new float[cells];
        vx = new float[(nxT + 1) * nyT];
        vy = new float[nxT * (nyT + 1)];
        cap = new float[cells];
        cbp = new float[cells];
        cax = new float[vx.length];
        cbx = new float[vx.length];
        cay = new float[vy.length];
        cby = new float[vy.length];
    }

    /** Bytes needed by one solver for the given grid (fields, coefficients, material and accumulator arrays). */
    public static long estimateBytes(GridSpec g) {
        long total = g.totalCells();
        long phys = g.physicalCells();
        // p, cap, cbp + 2 face arrays each for v, ca, cb  (~ 3 + 6*(1+1/NX) floats), 3 material and 3 accumulator arrays
        return 4L * (total * 9 + total / 2 + phys * 7 + 2L * (g.totalNx() + g.totalNy()) * 6);
    }

    public GridSpec grid() {
        return grid;
    }

    /** Rebuilds update coefficients from the physical-domain material grids (row-major nx*ny). */
    public void rebuild(float[] rho, float[] c, float[] sigma) {
        rebuild(rho, c, sigma, null);
    }

    /**
     * As {@link #rebuild(float[], float[], float[])} with an extra loss rate on the primary field only (electric
     * conductivity over permittivity in EM). Cells with a loss rate so high that the field cannot move
     * (good conductors) are forced to zero, i.e. treated as perfect conductors.
     */
    public void rebuild(float[] rho, float[] c, float[] sigma, float[] pLoss) {
        this.rhoP = rho;
        this.cP = c;
        this.sigP = sigma;
        this.pLossP = pLoss;
        double dt = grid.dt();
        double dx = grid.dx();

        for (int j = 0; j < nyT; j++) {
            for (int i = 0; i < nxT; i++) {
                int k = j * nxT + i;
                double r = rho(i, j);
                double cc = cLocal(i, j);
                double h = 0.5 * (sigma(i, j) + primaryLoss(i, j)) * dt;
                if (h > CONDUCTOR_LIMIT) {
                    cap[k] = 0;
                    cbp[k] = 0;
                    continue;
                }
                cap[k] = (float) ((1 - h) / (1 + h));
                cbp[k] = (float) (r * cc * cc * dt / dx / (1 + h));
            }
        }

        for (int j = 0; j < nyT; j++) {
            for (int i = 0; i <= nxT; i++) {
                int k = j * (nxT + 1) + i;
                boolean wall = i == 0 || i == nxT;
                double r;
                double s;
                if (wall) {
                    WallType t = i == 0 ? walls.left() : walls.right();
                    if (t != WallType.PRESSURE_RELEASE) {
                        cax[k] = 0;
                        cbx[k] = 0;
                        continue;
                    }
                    int cell = i == 0 ? 0 : nxT - 1;
                    r = rho(cell, j);
                    s = sigma(cell, j);
                } else {
                    r = 0.5 * (rho(i - 1, j) + rho(i, j));
                    s = 0.5 * (sigma(i - 1, j) + sigma(i, j));
                }
                double h = 0.5 * s * dt;
                cax[k] = (float) ((1 - h) / (1 + h));
                cbx[k] = (float) (dt / (r * dx) / (1 + h));
            }
        }

        for (int j = 0; j <= nyT; j++) {
            for (int i = 0; i < nxT; i++) {
                int k = j * nxT + i;
                boolean wall = j == 0 || j == nyT;
                double r;
                double s;
                if (wall) {
                    WallType t = j == 0 ? walls.bottom() : walls.top();
                    if (t != WallType.PRESSURE_RELEASE) {
                        cay[k] = 0;
                        cby[k] = 0;
                        continue;
                    }
                    int cell = j == 0 ? 0 : nyT - 1;
                    r = rho(i, cell);
                    s = sigma(i, cell);
                } else {
                    r = 0.5 * (rho(i, j - 1) + rho(i, j));
                    s = 0.5 * (sigma(i, j - 1) + sigma(i, j));
                }
                double h = 0.5 * s * dt;
                cay[k] = (float) ((1 - h) / (1 + h));
                cby[k] = (float) (dt / (r * dx) / (1 + h));
            }
        }
    }

    private int physIndex(int i, int j) {
        int ci = Math.min(Math.max(i - grid.padLeft(), 0), grid.nx() - 1);
        int cj = Math.min(Math.max(j - grid.padBottom(), 0), grid.ny() - 1);
        return cj * grid.nx() + ci;
    }

    private double rho(int i, int j) {
        return rhoP[physIndex(i, j)];
    }

    private double cLocal(int i, int j) {
        return cP[physIndex(i, j)];
    }

    private double primaryLoss(int i, int j) {
        return pLossP == null ? 0 : pLossP[physIndex(i, j)];
    }

    private double sigma(int i, int j) {
        double s = sigP[physIndex(i, j)];
        double c = cLocal(i, j);
        if (i < grid.padLeft()) {
            s += spongeProfile(grid.padLeft() - i - 0.5, grid.padLeft(), c);
        }
        if (i >= grid.padLeft() + grid.nx()) {
            s += spongeProfile(i - (grid.padLeft() + grid.nx()) + 0.5, grid.padRight(), c);
        }
        if (j < grid.padBottom()) {
            s += spongeProfile(grid.padBottom() - j - 0.5, grid.padBottom(), c);
        }
        if (j >= grid.padBottom() + grid.ny()) {
            s += spongeProfile(j - (grid.padBottom() + grid.ny()) + 0.5, grid.padTop(), c);
        }
        return s;
    }

    private double spongeProfile(double depthCells, int padCells, double c) {
        double sigmaMax = (SPONGE_ORDER + 1) * c * Math.log(1 / SPONGE_REFLECTION) / (2 * padCells * grid.dx());
        return sigmaMax * Math.pow(depthCells / padCells, SPONGE_ORDER);
    }

    /** Index into the total pressure array of physical cell (i, j). */
    public int cellIndex(int i, int j) {
        return (j + grid.padBottom()) * nxT + (i + grid.padLeft());
    }

    /** Direct access to the pressure array for source injection and probes. */
    public float[] rawPressure() {
        return p;
    }

    public float pressureAt(int index) {
        return p[index];
    }

    /** Number of worker threads used per step (1 = serial). Small grids always run serially. */
    public void setThreads(int threads) {
        this.threads = Math.max(1, threads);
    }

    public int threads() {
        return threads;
    }

    /** Selects the SIMD kernel when {@code simd} is true and available; returns whether SIMD is now active. */
    public boolean setSimd(boolean simd) {
        kernel = simd && Kernels.simdAvailable() ? Kernels.simd() : Kernels.scalar();
        return kernel == Kernels.simd() && Kernels.simdAvailable();
    }

    public String kernelName() {
        return kernel.name();
    }

    public void step() {
        int t = nxT * nyT >= RowParallel.MIN_CELLS ? threads : 1;
        if (t <= 1) {
            updateVelocity(0, nyT + 1);
            updateWalls();
            updatePressure(0, nyT);
            return;
        }
        RowParallel.run(t, nyT + 1, this::updateVelocity);
        updateWalls();
        RowParallel.run(t, nyT, this::updatePressure);
    }

    /** Updates interior vx faces of rows [j0, j1) and interior vy faces of rows [j0, j1) (face row j). */
    void updateVelocity(int j0, int j1) {
        kernel.velocityX(vx, cax, cbx, p, nxT, j0, Math.min(j1, nyT));
        kernel.velocityY(vy, cay, cby, p, nxT, Math.max(j0, 1), Math.min(j1, nyT));
    }

    /** Sound-soft walls: ghost pressure is -p, so the wall-face gradient is 2p/dx. Rigid walls keep v = 0. */
    void updateWalls() {
        if (walls.left() == WallType.PRESSURE_RELEASE) {
            for (int j = 0; j < nyT; j++) {
                int k = j * (nxT + 1);
                vx[k] = cax[k] * vx[k] - cbx[k] * 2f * p[j * nxT];
            }
        }
        if (walls.right() == WallType.PRESSURE_RELEASE) {
            for (int j = 0; j < nyT; j++) {
                int k = j * (nxT + 1) + nxT;
                vx[k] = cax[k] * vx[k] + cbx[k] * 2f * p[j * nxT + nxT - 1];
            }
        }
        if (walls.bottom() == WallType.PRESSURE_RELEASE) {
            for (int i = 0; i < nxT; i++) {
                vy[i] = cay[i] * vy[i] - cby[i] * 2f * p[i];
            }
        }
        if (walls.top() == WallType.PRESSURE_RELEASE) {
            for (int i = 0; i < nxT; i++) {
                int k = nyT * nxT + i;
                vy[k] = cay[k] * vy[k] + cby[k] * 2f * p[(nyT - 1) * nxT + i];
            }
        }
    }

    void updatePressure(int j0, int j1) {
        kernel.pressure(p, cap, cbp, vx, vy, nxT, j0, j1);
    }

    /** Adds the current step to the running mean-square pressure and mean intensity (physical domain only). */
    public void accumulate() {
        int nx = grid.nx();
        int ny = grid.ny();
        if (accP2 == null) {
            accP2 = new float[nx * ny];
            accIx = new float[nx * ny];
            accIy = new float[nx * ny];
        }
        for (int j = 0; j < ny; j++) {
            int kt = (j + grid.padBottom()) * nxT + grid.padLeft();
            int kv = (j + grid.padBottom()) * (nxT + 1) + grid.padLeft();
            for (int i = 0; i < nx; i++) {
                int k = j * nx + i;
                float pv = p[kt + i];
                accP2[k] += pv * pv;
                accIx[k] += pv * 0.5f * (vx[kv + i] + vx[kv + i + 1]);
                accIy[k] += pv * 0.5f * (vy[kt + i] + vy[kt + i + nxT]);
            }
        }
        accCount++;
    }

    public void resetAccumulators() {
        if (accP2 != null) {
            java.util.Arrays.fill(accP2, 0);
            java.util.Arrays.fill(accIx, 0);
            java.util.Arrays.fill(accIy, 0);
        }
        accCount = 0;
    }

    public long accumulatedSteps() {
        return accCount;
    }

    public float[] physicalPressure() {
        int nx = grid.nx();
        float[] out = new float[nx * grid.ny()];
        for (int j = 0; j < grid.ny(); j++) {
            System.arraycopy(p, (j + grid.padBottom()) * nxT + grid.padLeft(), out, j * nx, nx);
        }
        return out;
    }

    public float[] physicalVelocityMagnitude() {
        int nx = grid.nx();
        float[] out = new float[nx * grid.ny()];
        for (int j = 0; j < grid.ny(); j++) {
            int kt = (j + grid.padBottom()) * nxT + grid.padLeft();
            int kv = (j + grid.padBottom()) * (nxT + 1) + grid.padLeft();
            for (int i = 0; i < nx; i++) {
                float ux = 0.5f * (vx[kv + i] + vx[kv + i + 1]);
                float uy = 0.5f * (vy[kt + i] + vy[kt + i + nxT]);
                out[j * nx + i] = (float) Math.sqrt(ux * ux + uy * uy);
            }
        }
        return out;
    }

    /** Root-mean-square pressure since the last accumulator reset, or null if nothing was accumulated. */
    public float[] physicalRms() {
        if (accCount == 0) {
            return null;
        }
        float[] out = new float[accP2.length];
        for (int k = 0; k < out.length; k++) {
            out[k] = (float) Math.sqrt(accP2[k] / accCount);
        }
        return out;
    }

    /** Magnitude of the time-averaged acoustic intensity <p v>, or null if nothing was accumulated. */
    public float[] physicalIntensity() {
        if (accCount == 0) {
            return null;
        }
        float[] out = new float[accP2.length];
        for (int k = 0; k < out.length; k++) {
            double ix = accIx[k] / (double) accCount;
            double iy = accIy[k] / (double) accCount;
            out[k] = (float) Math.sqrt(ix * ix + iy * iy);
        }
        return out;
    }

    /** Characteristic impedance rho*c of the physical grid. */
    public float[] physicalImpedance() {
        float[] out = new float[rhoP.length];
        for (int k = 0; k < out.length; k++) {
            out[k] = rhoP[k] * cP[k];
        }
        return out;
    }

    /** Acoustic energy per unit depth [J/m]; physicalOnly excludes the absorbing padding. */
    public double energy(boolean physicalOnly) {
        int i0 = physicalOnly ? grid.padLeft() : 0;
        int i1 = physicalOnly ? grid.padLeft() + grid.nx() : nxT;
        int j0 = physicalOnly ? grid.padBottom() : 0;
        int j1 = physicalOnly ? grid.padBottom() + grid.ny() : nyT;
        double sum = 0;
        for (int j = j0; j < j1; j++) {
            for (int i = i0; i < i1; i++) {
                int k = j * nxT + i;
                double r = rho(i, j);
                double c = cLocal(i, j);
                double pv = p[k];
                double ux = vx[j * (nxT + 1) + i];
                double ux1 = vx[j * (nxT + 1) + i + 1];
                double uy = vy[k];
                double uy1 = vy[k + nxT];
                double kinetic = 0.5 * r * 0.5 * (ux * ux + ux1 * ux1 + uy * uy + uy1 * uy1);
                sum += pv * pv / (2 * r * c * c) + kinetic;
            }
        }
        return sum * grid.dx() * grid.dx();
    }

    /** Largest |p| over the whole grid, or NaN/Infinity if the run has diverged. */
    public double maxAbsPressure() {
        double max = 0;
        for (float v : p) {
            if (!Float.isFinite(v)) {
                return Double.NaN;
            }
            max = Math.max(max, Math.abs(v));
        }
        return max;
    }

    public void reset() {
        java.util.Arrays.fill(p, 0);
        java.util.Arrays.fill(vx, 0);
        java.util.Arrays.fill(vy, 0);
        resetAccumulators();
    }
}
