package io.github.askeita.phasor.sim.bc;

public record Walls(WallType left, WallType right, WallType bottom, WallType top) {

    public static Walls all(WallType t) {
        return new Walls(t, t, t, t);
    }
}
