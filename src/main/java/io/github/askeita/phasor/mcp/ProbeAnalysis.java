package io.github.askeita.phasor.mcp;

import io.github.askeita.phasor.sim.Simulation;
import io.github.askeita.phasor.sim.probe.Fft;
import io.github.askeita.phasor.sim.probe.Probe;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns raw probe histories into compact, LLM-friendly summaries, spectra and decimated series. */
final class ProbeAnalysis {

    private static final int MAX_FFT_SAMPLES = 131072;
    private static final int MIN_FFT_SAMPLES = 64;

    private ProbeAnalysis() {
    }

    /** Rounds to 6 significant digits to keep JSON small. */
    static double r(double v) {
        if (!Double.isFinite(v) || v == 0) {
            return v;
        }
        return new BigDecimal(v).round(new MathContext(6)).doubleValue();
    }

    static Map<String, Object> summary(Simulation sim, Probe p, Double windowSeconds, int maxPeaks) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", p.id());
        out.put("x_m", r(p.x()));
        out.put("y_m", r(p.y()));
        out.put("samples_recorded", p.recorded());
        float[] w = window(sim, p, windowSeconds);
        if (w.length == 0) {
            out.put("note", "no samples yet: call run_simulation");
            return out;
        }
        double sumSq = 0;
        double maxAbs = 0;
        for (float v : w) {
            sumSq += (double) v * v;
            maxAbs = Math.max(maxAbs, Math.abs(v));
        }
        out.put("latest_" + sim.params().physics().fieldName(), r(p.latest()));
        out.put("window_rms", r(Math.sqrt(sumSq / w.length)));
        out.put("window_max_abs", r(maxAbs));
        out.put("window_s", r(w.length * sim.grid().dt()));
        if (w.length >= MIN_FFT_SAMPLES && maxAbs > 0) {
            Fft.Spectrum s = Fft.amplitudeSpectrum(tail(w, MAX_FFT_SAMPLES), sim.grid().dt(), 2);
            out.put("peaks", peaks(s, maxPeaks, 0, 3 * sim.params().fMax()));
        }
        return out;
    }

    static Map<String, Object> detail(Simulation sim, Probe p, Double windowSeconds, int maxPoints, int maxPeaks,
                                      boolean includeSpectrum, double fMin, double fMax) {
        Map<String, Object> out = summary(sim, p, windowSeconds, maxPeaks);
        float[] w = window(sim, p, windowSeconds);
        if (w.length == 0) {
            return out;
        }
        double dt = sim.grid().dt();
        int stride = Math.max(1, (int) Math.ceil(w.length / (double) maxPoints));
        List<Double> values = new ArrayList<>();
        for (int start = 0; start < w.length; start += stride) {
            float best = 0;
            for (int k = start; k < Math.min(w.length, start + stride); k++) {
                if (Math.abs(w[k]) >= Math.abs(best)) {
                    best = w[k];
                }
            }
            values.add(r(best));
        }
        Map<String, Object> series = new LinkedHashMap<>();
        series.put("t0_s", r((p.recorded() - w.length + 1) * dt));
        series.put("interval_s", r(stride * dt));
        series.put("note", stride > 1 ? "each value is the largest-magnitude sample of " + stride + " consecutive samples"
                : "every simulation step");
        series.put(sim.params().physics().fieldName(), values);
        out.put("time_series", series);

        if (includeSpectrum && w.length >= MIN_FFT_SAMPLES) {
            Fft.Spectrum s = Fft.amplitudeSpectrum(tail(w, MAX_FFT_SAMPLES), dt, 2);
            out.put("peaks", peaks(s, maxPeaks, fMin, fMax));
            out.put("spectrum_db", spectrumDb(s, fMin, fMax, 64));
        }
        return out;
    }

    private static List<Map<String, Object>> peaks(Fft.Spectrum s, int max, double fMin, double fMax) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Fft.Peak pk : Fft.peaks(s, max, -50, fMin, fMax)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("frequency_hz", r(pk.frequency()));
            m.put("amplitude", r(pk.amplitude()));
            m.put("db_re_strongest", r(Math.min(0, pk.dbRelative())));
            list.add(m);
        }
        return list;
    }

    private static List<List<Double>> spectrumDb(Fft.Spectrum s, double fMin, double fMax, int bins) {
        double[] a = s.amplitude();
        double global = 0;
        for (double v : a) {
            global = Math.max(global, v);
        }
        int k0 = Math.max(0, (int) Math.floor(fMin / s.df()));
        int k1 = Math.min(a.length - 1, (int) Math.ceil(fMax / s.df()));
        int per = Math.max(1, (int) Math.ceil((k1 - k0 + 1) / (double) bins));
        List<List<Double>> out = new ArrayList<>();
        for (int k = k0; k <= k1; k += per) {
            int best = k;
            for (int j = k; j < Math.min(k1 + 1, k + per); j++) {
                if (a[j] > a[best]) {
                    best = j;
                }
            }
            double db = global > 0 ? 20 * Math.log10(Math.max(a[best], 1e-30) / global) : -200;
            out.add(List.of(r(best * s.df()), r(Math.max(db, -120))));
        }
        return out;
    }

    private static float[] window(Simulation sim, Probe p, Double seconds) {
        int n = p.available();
        if (seconds != null) {
            n = Math.min(n, Math.max(1, (int) Math.round(seconds / sim.grid().dt())));
        }
        return p.last(n);
    }

    private static float[] tail(float[] a, int n) {
        return a.length <= n ? a : java.util.Arrays.copyOfRange(a, a.length - n, a.length);
    }
}
