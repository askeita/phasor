package io.github.askeita.phasor.sim.probe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Radix-2 FFT with Hann windowing, amplitude calibration and parabolic peak interpolation. */
public final class Fft {

    private Fft() {
    }

    public record Peak(double frequency, double amplitude, double dbRelative) {
    }

    /** One-sided amplitude spectrum: a sine of amplitude A appears as A near its frequency. */
    public record Spectrum(double df, double[] amplitude) {
        public double frequency(int bin) {
            return bin * df;
        }
    }

    public static Spectrum amplitudeSpectrum(float[] samples, double dt, int zeroPadFactor) {
        int n = samples.length;
        if (n < 8) {
            throw new IllegalArgumentException("need at least 8 samples for a spectrum");
        }
        double mean = 0;
        for (float s : samples) {
            mean += s;
        }
        mean /= n;
        int size = Integer.highestOneBit(n * Math.max(1, zeroPadFactor) - 1) << 1;
        double[] re = new double[size];
        double[] im = new double[size];
        double windowSum = 0;
        for (int k = 0; k < n; k++) {
            double w = 0.5 * (1 - Math.cos(2 * Math.PI * k / (n - 1)));
            re[k] = (samples[k] - mean) * w;
            windowSum += w;
        }
        transform(re, im);
        double[] amp = new double[size / 2 + 1];
        for (int k = 0; k < amp.length; k++) {
            amp[k] = 2 * Math.hypot(re[k], im[k]) / windowSum;
        }
        return new Spectrum(1.0 / (size * dt), amp);
    }

    /** Strongest local maxima above {@code floorDb} relative to the global maximum, strongest first. */
    public static List<Peak> peaks(Spectrum s, int max, double floorDb, double fMin, double fMax) {
        double[] a = s.amplitude();
        double global = 0;
        for (double v : a) {
            global = Math.max(global, v);
        }
        List<Peak> found = new ArrayList<>();
        if (global <= 0) {
            return found;
        }
        for (int k = 1; k < a.length - 1; k++) {
            double f = k * s.df();
            if (f < fMin || f > fMax || a[k] < a[k - 1] || a[k] <= a[k + 1]) {
                continue;
            }
            double db = 20 * Math.log10(a[k] / global);
            if (db < floorDb) {
                continue;
            }
            double l = Math.log(Math.max(a[k - 1], 1e-30));
            double c = Math.log(a[k]);
            double r = Math.log(Math.max(a[k + 1], 1e-30));
            double denom = l - 2 * c + r;
            double shift = denom == 0 ? 0 : 0.5 * (l - r) / denom;
            double amp = Math.exp(c - 0.25 * (l - r) * shift);
            found.add(new Peak((k + shift) * s.df(), amp, 20 * Math.log10(amp / global)));
        }
        found.sort(Comparator.comparingDouble(Peak::amplitude).reversed());
        return found.size() > max ? new ArrayList<>(found.subList(0, max)) : found;
    }

    private static void transform(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) {
                j ^= bit;
            }
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            double wr = Math.cos(ang);
            double wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1;
                double ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k;
                    int b = a + len / 2;
                    double tr = re[b] * cr - im[b] * ci;
                    double ti = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                    double ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
    }
}
