package io.github.askeita.phasor.render;

/** 256-entry colour lookup tables built from a few control colours (matplotlib/ColorBrewer values). */
public final class ColorMaps {

    private static final int[][] RDBU_R = {
            {5, 48, 97}, {33, 102, 172}, {67, 147, 195}, {146, 197, 222}, {209, 229, 240}, {247, 247, 247},
            {253, 219, 199}, {244, 165, 130}, {214, 96, 77}, {178, 24, 43}, {103, 0, 31}};
    private static final int[][] INFERNO = {
            {0, 0, 4}, {31, 12, 72}, {85, 15, 109}, {136, 34, 106}, {186, 54, 85}, {227, 89, 51},
            {249, 140, 10}, {249, 201, 50}, {252, 255, 164}};
    private static final int[][] GRAY = {{20, 20, 20}, {235, 235, 235}};

    public static final ColorMaps DIVERGING = new ColorMaps(RDBU_R);
    public static final ColorMaps SEQUENTIAL = new ColorMaps(INFERNO);
    public static final ColorMaps GRAYSCALE = new ColorMaps(GRAY);

    private final int[] lut = new int[256];

    private ColorMaps(int[][] stops) {
        for (int i = 0; i < 256; i++) {
            double pos = i / 255.0 * (stops.length - 1);
            int lo = Math.min((int) pos, stops.length - 2);
            double f = pos - lo;
            int r = (int) Math.round(stops[lo][0] + f * (stops[lo + 1][0] - stops[lo][0]));
            int g = (int) Math.round(stops[lo][1] + f * (stops[lo + 1][1] - stops[lo][1]));
            int b = (int) Math.round(stops[lo][2] + f * (stops[lo + 1][2] - stops[lo][2]));
            lut[i] = (r << 16) | (g << 8) | b;
        }
    }

    /** RGB for t in [0, 1] (clamped). */
    public int rgb(double t) {
        if (Double.isNaN(t)) {
            return lut[0];
        }
        return lut[(int) Math.round(Math.min(1, Math.max(0, t)) * 255)];
    }
}
