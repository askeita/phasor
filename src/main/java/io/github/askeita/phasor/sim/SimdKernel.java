package io.github.askeita.phasor.sim;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;

/**
 * Explicit SIMD loops using the incubating Vector API. Uses separate multiply and subtract (no fused multiply-add)
 * so results are bit-identical to {@link ScalarKernel}. Only loaded when the module is available.
 */
final class SimdKernel implements FdtdKernel {

    private static final VectorSpecies<Float> S = FloatVector.SPECIES_PREFERRED;

    @Override
    public void velocityX(float[] vx, float[] cax, float[] cbx, float[] p, int nx, int j0, int j1) {
        for (int j = j0; j < j1; j++) {
            int rowV = j * (nx + 1);
            int rowP = j * nx;
            int i = 1;
            for (; i + S.length() <= nx; i += S.length()) {
                int k = rowV + i;
                FloatVector pr = FloatVector.fromArray(S, p, rowP + i);
                FloatVector pl = FloatVector.fromArray(S, p, rowP + i - 1);
                FloatVector a = FloatVector.fromArray(S, cax, k).mul(FloatVector.fromArray(S, vx, k));
                FloatVector b = FloatVector.fromArray(S, cbx, k).mul(pr.sub(pl));
                a.sub(b).intoArray(vx, k);
            }
            for (; i < nx; i++) {
                int k = rowV + i;
                vx[k] = cax[k] * vx[k] - cbx[k] * (p[rowP + i] - p[rowP + i - 1]);
            }
        }
    }

    @Override
    public void velocityY(float[] vy, float[] cay, float[] cby, float[] p, int nx, int j0, int j1) {
        int upper = S.loopBound(nx);
        for (int j = j0; j < j1; j++) {
            int row = j * nx;
            int i = 0;
            for (; i < upper; i += S.length()) {
                int k = row + i;
                FloatVector a = FloatVector.fromArray(S, cay, k).mul(FloatVector.fromArray(S, vy, k));
                FloatVector d = FloatVector.fromArray(S, p, k).sub(FloatVector.fromArray(S, p, k - nx));
                a.sub(FloatVector.fromArray(S, cby, k).mul(d)).intoArray(vy, k);
            }
            for (; i < nx; i++) {
                int k = row + i;
                vy[k] = cay[k] * vy[k] - cby[k] * (p[k] - p[k - nx]);
            }
        }
    }

    @Override
    public void pressure(float[] p, float[] cap, float[] cbp, float[] vx, float[] vy, int nx, int j0, int j1) {
        int upper = S.loopBound(nx);
        for (int j = j0; j < j1; j++) {
            int rowP = j * nx;
            int rowV = j * (nx + 1);
            int i = 0;
            for (; i < upper; i += S.length()) {
                int k = rowP + i;
                int kx = rowV + i;
                FloatVector dvx = FloatVector.fromArray(S, vx, kx + 1).sub(FloatVector.fromArray(S, vx, kx));
                FloatVector dvy = FloatVector.fromArray(S, vy, k + nx).sub(FloatVector.fromArray(S, vy, k));
                FloatVector a = FloatVector.fromArray(S, cap, k).mul(FloatVector.fromArray(S, p, k));
                a.sub(FloatVector.fromArray(S, cbp, k).mul(dvx.add(dvy))).intoArray(p, k);
            }
            for (; i < nx; i++) {
                int k = rowP + i;
                int kx = rowV + i;
                p[k] = cap[k] * p[k] - cbp[k] * ((vx[kx + 1] - vx[kx]) + (vy[k + nx] - vy[k]));
            }
        }
    }

    @Override
    public String name() {
        return "simd(" + S.vectorBitSize() + "-bit)";
    }
}
