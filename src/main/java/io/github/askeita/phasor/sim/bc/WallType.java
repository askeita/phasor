package io.github.askeita.phasor.sim.bc;

public enum WallType {
    /** Acoustic: normal velocity = 0 (sound-hard mirror). EM: perfect magnetic conductor (PMC), Ez has zero slope. */
    RIGID,
    /** Acoustic: pressure = 0 (sound-soft, inverts reflections). EM: perfect electric conductor (PEC), Ez = 0. */
    PRESSURE_RELEASE,
    /** Open space: a graded damping layer is appended outside the domain. */
    ABSORBING;

    public static WallType parse(String s) {
        return switch (s.toLowerCase()) {
            case "rigid", "reflective", "wall", "pmc" -> RIGID;
            case "pressure_release", "soft", "pec", "metal" -> PRESSURE_RELEASE;
            case "absorbing", "open", "sponge" -> ABSORBING;
            default -> throw new IllegalArgumentException(
                    "unknown boundary type '" + s + "' (use rigid, pressure_release or absorbing; "
                            + "in em mode pec = pressure_release and pmc = rigid)");
        };
    }

    public String id() {
        return name().toLowerCase();
    }

    /** Wall name in the vocabulary of the given physics. */
    public String id(io.github.askeita.phasor.sim.Physics physics) {
        if (physics == io.github.askeita.phasor.sim.Physics.EM) {
            return switch (this) {
                case RIGID -> "pmc";
                case PRESSURE_RELEASE -> "pec";
                case ABSORBING -> "absorbing";
            };
        }
        return id();
    }
}
