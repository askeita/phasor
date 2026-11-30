package io.github.askeita.phasor.sim.src;

/** Unit-peak source waveform. All pulse types are DC-free so they do not leave static pressure behind. */
public interface Wavelet {

    double value(double t);

    /** Highest frequency carrying significant energy [Hz]; used to check grid resolution. */
    double maxFrequency();

    String name();

    double frequency();

    /** Sine with a raised-cosine ramp over the first three periods to avoid a broadband switch-on transient. */
    record Sine(double frequency) implements Wavelet {
        @Override
        public double value(double t) {
            if (t < 0) {
                return 0;
            }
            double ramp = 3.0 / frequency;
            double env = t >= ramp ? 1.0 : 0.5 * (1 - Math.cos(Math.PI * t / ramp));
            return env * Math.sin(2 * Math.PI * frequency * t);
        }

        @Override
        public double maxFrequency() {
            return frequency;
        }

        @Override
        public String name() {
            return "sine";
        }
    }

    /** Ricker ("Mexican hat") wavelet with the given peak frequency. */
    record Ricker(double frequency) implements Wavelet {
        @Override
        public double value(double t) {
            double a = Math.PI * frequency * (t - 1.5 / frequency);
            return (1 - 2 * a * a) * Math.exp(-a * a);
        }

        @Override
        public double maxFrequency() {
            return 2.5 * frequency;
        }

        @Override
        public String name() {
            return "ricker";
        }
    }

    /** First derivative of a Gaussian, normalised to unit peak; spectrum peaks at the given frequency. */
    record GaussianPulse(double frequency) implements Wavelet {
        @Override
        public double value(double t) {
            double sigma = 1 / (2 * Math.PI * frequency);
            double u = (t - 4 * sigma) / sigma;
            return u * Math.exp(-0.5 * u * u) * Math.exp(0.5);
        }

        @Override
        public double maxFrequency() {
            return 3.0 * frequency;
        }

        @Override
        public String name() {
            return "gaussian";
        }
    }

    static Wavelet parse(String type, double frequency) {
        return switch (type.toLowerCase()) {
            case "sine", "cw" -> new Sine(frequency);
            case "ricker" -> new Ricker(frequency);
            case "gaussian", "gaussian_pulse", "pulse" -> new GaussianPulse(frequency);
            default -> throw new IllegalArgumentException(
                    "unknown wavelet '" + type + "' (use sine, ricker or gaussian)");
        };
    }
}
