package io.github.askeita.phasor.sim.geom;

import io.github.askeita.phasor.sim.Physics;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class MaterialLibrary {

    private static final Map<String, Material> ACOUSTIC = new LinkedHashMap<>();
    private static final Map<String, Material> EM = new LinkedHashMap<>();

    static {
        add(ACOUSTIC, new Material("air", 1.204, 343.0, 0));
        add(ACOUSTIC, new Material("helium", 0.166, 1007.0, 0));
        add(ACOUSTIC, new Material("water", 998.0, 1480.0, 0));
        add(ACOUSTIC, new Material("wood", 700.0, 3500.0, 0));
        add(ACOUSTIC, new Material("glass", 2500.0, 5000.0, 0));
        add(ACOUSTIC, new Material("concrete", 2300.0, 3400.0, 0));
        add(ACOUSTIC, new Material("steel", 7800.0, 5900.0, 0));
        add(ACOUSTIC, new Material("rigid", 8000.0, 6000.0, 0));
        // Impedance-matched to air: absorbs without reflecting, 1/e amplitude decay length = c/damping (~0.23 m)
        add(ACOUSTIC, new Material("foam_absorber", 1.204, 343.0, 1500.0));

        add(EM, Material.em("vacuum", 1, 1, 0, 0));
        add(EM, Material.em("air", 1, 1, 0, 0));
        // Optical glass (n = 1.5). RF building materials follow ITU-R P.2040 values near 1-2 GHz.
        add(EM, Material.em("glass", 2.25, 1, 0, 0));
        add(EM, Material.em("water", 80, 1, 0, 0));
        add(EM, Material.em("silicon", 11.7, 1, 0, 0));
        add(EM, Material.em("fr4", 4.4, 1, 0, 0));
        add(EM, Material.em("ptfe", 2.1, 1, 0, 0));
        add(EM, Material.em("concrete", 5.31, 1, 0.0326, 0));
        add(EM, Material.em("brick", 3.75, 1, 0.038, 0));
        add(EM, Material.em("drywall", 2.94, 1, 0.0116, 0));
        add(EM, Material.em("wood", 1.99, 1, 0.0047, 0));
        // Good conductors: the solver treats them as perfect electric conductors (Ez = 0 inside).
        add(EM, Material.em("copper", 1, 1, 5.8e7, 0));
        add(EM, Material.em("pec", 1, 1, 1e12, 0));
        // Impedance-matched to vacuum: absorbs without reflecting; 1/e amplitude decay length = c/damping (~0.15 m)
        add(EM, Material.em("absorber", 1, 1, 0, 2e9));
    }

    private MaterialLibrary() {
    }

    private static void add(Map<String, Material> map, Material m) {
        map.put(m.name(), m);
    }

    public static Map<String, Material> all(Physics physics) {
        return physics == Physics.EM ? EM : ACOUSTIC;
    }

    public static Optional<Material> find(Physics physics, String name) {
        return Optional.ofNullable(name == null ? null : all(physics).get(name.toLowerCase()));
    }

    public static Optional<Material> find(String name) {
        return find(Physics.ACOUSTIC, name);
    }

    public static Material air() {
        return ACOUSTIC.get("air");
    }

    public static Material vacuum() {
        return EM.get("vacuum");
    }

    public static Map<String, Material> all() {
        return ACOUSTIC;
    }
}
