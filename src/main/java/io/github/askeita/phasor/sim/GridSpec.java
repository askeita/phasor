package io.github.askeita.phasor.sim;

/**
 * Discretisation of the physical domain plus the absorbing padding that sits outside it.
 * Physical cell (i,j) is centred at ((i+0.5)dx, (j+0.5)dx); the total grid adds pad cells on absorbing sides.
 */
public record GridSpec(int nx, int ny, int padLeft, int padRight, int padBottom, int padTop, double dx, double dt) {

    public int totalNx() {
        return nx + padLeft + padRight;
    }

    public int totalNy() {
        return ny + padBottom + padTop;
    }

    public double lengthX() {
        return nx * dx;
    }

    public double lengthY() {
        return ny * dx;
    }

    public long physicalCells() {
        return (long) nx * ny;
    }

    public long totalCells() {
        return (long) totalNx() * totalNy();
    }
}
