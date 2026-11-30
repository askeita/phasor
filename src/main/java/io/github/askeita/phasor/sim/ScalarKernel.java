package io.github.askeita.phasor.sim;

/** Plain scalar loops (auto-vectorised by the JIT where possible). */
final class ScalarKernel implements FdtdKernel {

    static final ScalarKernel INSTANCE = new ScalarKernel();

    private ScalarKernel() {
    }

    @Override
    public void velocityX(float[] vx, float[] cax, float[] cbx, float[] p, int nx, int j0, int j1) {
        for (int j = j0; j < j1; j++) {
            int rowV = j * (nx + 1);
            int rowP = j * nx;
            for (int i = 1; i < nx; i++) {
                int k = rowV + i;
                vx[k] = cax[k] * vx[k] - cbx[k] * (p[rowP + i] - p[rowP + i - 1]);
            }
        }
    }

    @Override
    public void velocityY(float[] vy, float[] cay, float[] cby, float[] p, int nx, int j0, int j1) {
        for (int j = j0; j < j1; j++) {
            int row = j * nx;
            for (int i = 0; i < nx; i++) {
                int k = row + i;
                vy[k] = cay[k] * vy[k] - cby[k] * (p[k] - p[k - nx]);
            }
        }
    }

    @Override
    public void pressure(float[] p, float[] cap, float[] cbp, float[] vx, float[] vy, int nx, int j0, int j1) {
        for (int j = j0; j < j1; j++) {
            int rowP = j * nx;
            int rowV = j * (nx + 1);
            for (int i = 0; i < nx; i++) {
                int k = rowP + i;
                int kx = rowV + i;
                p[k] = cap[k] * p[k] - cbp[k] * ((vx[kx + 1] - vx[kx]) + (vy[k + nx] - vy[k]));
            }
        }
    }

    @Override
    public String name() {
        return "scalar";
    }
}
