package io.github.askeita.phasor.sim.src;

/**
 * Soft (additive) pressure source made of one or more grid cells, each with its own time delay.
 * Per step each cell receives amplitude * wavelet(t - delay) * (c dt / dx), which makes the radiated level
 * roughly independent of the grid spacing.
 */
public final class Source {

    private final String id;
    private final String kind;
    private final String description;
    private final Wavelet wavelet;
    private final double amplitude;
    private final int[] cells;
    private final double[] delays;
    private final double[] xs;
    private final double[] ys;
    private final float scale;

    public Source(String id, String kind, String description, Wavelet wavelet, double amplitude,
                  int[] cells, double[] delays, double[] xs, double[] ys, double stepScale) {
        this.id = id;
        this.kind = kind;
        this.description = description;
        this.wavelet = wavelet;
        this.amplitude = amplitude;
        this.cells = cells;
        this.delays = delays;
        this.xs = xs;
        this.ys = ys;
        this.scale = (float) (amplitude * stepScale);
    }

    public String id() {
        return id;
    }

    public String kind() {
        return kind;
    }

    public String description() {
        return description;
    }

    public Wavelet wavelet() {
        return wavelet;
    }

    public double amplitude() {
        return amplitude;
    }

    public int cellCount() {
        return cells.length;
    }

    public double[] xs() {
        return xs;
    }

    public double[] ys() {
        return ys;
    }

    public void inject(float[] p, double t) {
        for (int n = 0; n < cells.length; n++) {
            p[cells[n]] += scale * (float) wavelet.value(t - delays[n]);
        }
    }
}
