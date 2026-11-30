package io.github.askeita.phasor.sim.probe;

/** Virtual pressure sensor recording p(t) at the nearest grid cell into a fixed-size ring buffer. */
public final class Probe {

    public static final int CAPACITY = 1 << 18;

    private final String id;
    private final double x;
    private final double y;
    private final int cellIndex;
    private final float[] ring = new float[CAPACITY];
    private long count;

    public Probe(String id, double x, double y, int cellIndex) {
        this.id = id;
        this.x = x;
        this.y = y;
        this.cellIndex = cellIndex;
    }

    public String id() {
        return id;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public int cellIndex() {
        return cellIndex;
    }

    public void record(float v) {
        ring[(int) (count % CAPACITY)] = v;
        count++;
    }

    public long recorded() {
        return count;
    }

    public int available() {
        return (int) Math.min(count, CAPACITY);
    }

    public void clear() {
        count = 0;
    }

    /** Most recent {@code n} samples (oldest first); n is clamped to what is available. */
    public float[] last(int n) {
        int len = Math.min(n, available());
        float[] out = new float[len];
        long start = count - len;
        for (int k = 0; k < len; k++) {
            out[k] = ring[(int) ((start + k) % CAPACITY)];
        }
        return out;
    }

    public float latest() {
        return count == 0 ? 0f : ring[(int) ((count - 1) % CAPACITY)];
    }
}
