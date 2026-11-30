package io.github.askeita.phasor.sim.geom;

/**
 * Acoustic medium: density rho [kg/m^3], sound speed c [m/s] and a matched damping rate [1/s]
 * (applied equally to pressure and velocity, so impedance rho*c is unchanged by the damping).
 */
public record Material(String name, double rho, double c, double damping) {

    public Material {
        if (!(rho > 0) || !Double.isFinite(rho)) {
            throw new IllegalArgumentException("rho must be > 0 kg/m^3");
        }
        if (!(c > 0) || !Double.isFinite(c)) {
            throw new IllegalArgumentException("c must be > 0 m/s");
        }
        if (damping < 0 || !Double.isFinite(damping)) {
            throw new IllegalArgumentException("damping must be >= 0 1/s");
        }
    }

    public double impedance() {
        return rho * c;
    }
}
