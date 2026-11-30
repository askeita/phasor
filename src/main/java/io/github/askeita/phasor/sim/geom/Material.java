package io.github.askeita.phasor.sim.geom;

/**
 * Wave medium. Acoustic: density rho [kg/m^3] and sound speed c [m/s]. Electromagnetic (TM<sub>z</sub>): rho holds
 * the permeability mu [H/m] and c = 1/sqrt(mu*epsilon) [m/s], so rho*c is the wave impedance in both cases.
 * <p>
 * {@code damping} is a matched loss rate [1/s] applied to both fields (impedance unchanged). {@code pLoss} is a
 * loss rate [1/s] applied to the primary field only (pressure or Ez): for EM it equals sigma/epsilon for a
 * conductivity sigma, which makes the impedance complex like a real lossy dielectric.
 */
public record Material(String name, double rho, double c, double damping, double pLoss) {

    public static final double MU0 = 4e-7 * Math.PI;
    public static final double C0 = 299_792_458.0;
    public static final double EPS0 = 1 / (MU0 * C0 * C0);

    public Material {
        if (!(rho > 0) || !Double.isFinite(rho)) {
            throw new IllegalArgumentException("rho must be > 0 (kg/m^3 or H/m)");
        }
        if (!(c > 0) || !Double.isFinite(c)) {
            throw new IllegalArgumentException("c must be > 0 m/s");
        }
        if (damping < 0 || !Double.isFinite(damping) || pLoss < 0 || !Double.isFinite(pLoss)) {
            throw new IllegalArgumentException("damping and conductivity must be >= 0");
        }
    }

    public Material(String name, double rho, double c, double damping) {
        this(name, rho, c, damping, 0);
    }

    /** Electromagnetic medium from relative permittivity, relative permeability and conductivity [S/m]. */
    public static Material em(String name, double epsR, double muR, double sigma, double matchedDamping) {
        if (!(epsR > 0) || !(muR > 0) || sigma < 0) {
            throw new IllegalArgumentException("epsilon_r and mu_r must be > 0 and sigma >= 0");
        }
        double eps = EPS0 * epsR;
        double mu = MU0 * muR;
        return new Material(name, mu, 1 / Math.sqrt(mu * eps), matchedDamping, sigma / eps);
    }

    public double impedance() {
        return rho * c;
    }

    /** Relative permittivity, for EM materials. */
    public double epsR() {
        return 1 / (rho * c * c * EPS0);
    }

    /** Relative permeability, for EM materials. */
    public double muR() {
        return rho / MU0;
    }

    /** Conductivity [S/m], for EM materials. */
    public double sigma() {
        return pLoss * epsR() * EPS0;
    }

    /** Same impedance rho*c with the speed capped, so reflection is preserved while respecting the CFL limit. */
    public Material withSpeedLimit(double maxSpeed) {
        return new Material(name, rho * c / maxSpeed, maxSpeed, damping, pLoss);
    }
}
