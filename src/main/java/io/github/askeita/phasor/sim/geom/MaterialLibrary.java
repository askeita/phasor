package io.github.askeita.phasor.sim.geom;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class MaterialLibrary {

    private static final Map<String, Material> PRESETS = new LinkedHashMap<>();

    static {
        add(new Material("air", 1.204, 343.0, 0));
        add(new Material("helium", 0.166, 1007.0, 0));
        add(new Material("water", 998.0, 1480.0, 0));
        add(new Material("wood", 700.0, 3500.0, 0));
        add(new Material("glass", 2500.0, 5000.0, 0));
        add(new Material("concrete", 2300.0, 3400.0, 0));
        add(new Material("steel", 7800.0, 5900.0, 0));
        add(new Material("rigid", 8000.0, 6000.0, 0));
        // Impedance-matched to air: absorbs without reflecting, 1/e amplitude decay length = c/damping (~0.23 m)
        add(new Material("foam_absorber", 1.204, 343.0, 1500.0));
    }

    private MaterialLibrary() {
    }

    private static void add(Material m) {
        PRESETS.put(m.name(), m);
    }

    public static Optional<Material> find(String name) {
        return Optional.ofNullable(PRESETS.get(name == null ? null : name.toLowerCase()));
    }

    public static Material air() {
        return PRESETS.get("air");
    }

    public static Map<String, Material> all() {
        return PRESETS;
    }
}
