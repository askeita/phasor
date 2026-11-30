package io.github.askeita.phasor.sim;

/** Row-range FDTD update loops. Implementations must produce bit-identical results. */
interface FdtdKernel {

    /** vx[j][i] for interior faces i in [1, nx) of rows [j0, j1). */
    void velocityX(float[] vx, float[] cax, float[] cbx, float[] p, int nx, int j0, int j1);

    /** vy[j][i] for rows [j0, j1) (face row j, must be >= 1). */
    void velocityY(float[] vy, float[] cay, float[] cby, float[] p, int nx, int j0, int j1);

    void pressure(float[] p, float[] cap, float[] cbp, float[] vx, float[] vy, int nx, int j0, int j1);

    String name();
}
