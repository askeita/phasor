package io.github.askeita.phasor.sim.bc;

public enum WallType {
    /** Normal velocity = 0 (sound-hard wall, perfect mirror). */
    RIGID,
    /** Pressure = 0 at the wall (sound-soft, inverts the reflected wave). */
    PRESSURE_RELEASE,
    /** Open space: a graded damping layer is appended outside the domain. */
    ABSORBING;

    public static WallType parse(String s) {
        return switch (s.toLowerCase()) {
            case "rigid", "reflective", "wall" -> RIGID;
            case "pressure_release", "soft" -> PRESSURE_RELEASE;
            case "absorbing", "open", "sponge" -> ABSORBING;
            default -> throw new IllegalArgumentException(
                    "unknown boundary type '" + s + "' (use rigid, pressure_release or absorbing)");
        };
    }

    public String id() {
        return name().toLowerCase();
    }
}
