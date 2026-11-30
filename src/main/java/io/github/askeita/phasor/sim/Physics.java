package io.github.askeita.phasor.sim;

import java.util.Locale;

/**
 * Wave physics solved by the engine. Both modes share one solver because 2D TM<sub>z</sub> Maxwell equations are
 * the 2D acoustic equations under the exact mapping p = Ez, v = (-Hy, Hx), rho = mu, 1/kappa = epsilon,
 * so rho*c is the wave impedance sqrt(mu/epsilon) in both cases.
 */
public enum Physics {
    ACOUSTIC("acoustic", "pressure", "p", "|v|", "|I|"),
    EM("em", "ez", "Ez", "|H|", "|S|");

    private final String id;
    private final String fieldName;
    private final String symbol;
    private final String flowSymbol;
    private final String fluxSymbol;

    Physics(String id, String fieldName, String symbol, String flowSymbol, String fluxSymbol) {
        this.id = id;
        this.fieldName = fieldName;
        this.symbol = symbol;
        this.flowSymbol = flowSymbol;
        this.fluxSymbol = fluxSymbol;
    }

    public String id() {
        return id;
    }

    /** Name of the primary field in tool output: pressure or ez. */
    public String fieldName() {
        return fieldName;
    }

    public String symbol() {
        return symbol;
    }

    /** Symbol of the secondary field (particle speed or magnetic field magnitude). */
    public String flowSymbol() {
        return flowSymbol;
    }

    /** Symbol of the energy flux (acoustic intensity or Poynting vector). */
    public String fluxSymbol() {
        return fluxSymbol;
    }

    /** Unit label for the primary, secondary and flux fields. */
    public String primaryUnit() {
        return this == EM ? "V/m" : "a.u.";
    }

    public String flowUnit() {
        return this == EM ? "A/m" : "a.u.";
    }

    public String fluxUnit() {
        return this == EM ? "W/m^2" : "a.u.";
    }

    public static Physics parse(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "acoustic", "acoustics" -> ACOUSTIC;
            case "em", "electromagnetic", "electromagnetics", "tmz", "tm_z" -> EM;
            default -> throw new PhasorException("mode must be 'acoustic' or 'em', got '" + s + "'");
        };
    }
}
