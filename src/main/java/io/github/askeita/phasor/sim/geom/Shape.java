package io.github.askeita.phasor.sim.geom;

import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.List;

/** Obstacle outline in metres. Rasterised onto the grid by cell-centre sampling (staircase accuracy ~ dx). */
public sealed interface Shape {

    boolean contains(double x, double y);

    /** Bounding box {xMin, yMin, xMax, yMax}. */
    double[] bounds();

    java.awt.Shape toAwt();

    String describe();

    record Rect(double x, double y, double width, double height) implements Shape {
        public Rect {
            if (!(width > 0) || !(height > 0)) {
                throw new IllegalArgumentException("rect width and height must be > 0");
            }
        }

        @Override
        public boolean contains(double px, double py) {
            return px >= x && px <= x + width && py >= y && py <= y + height;
        }

        @Override
        public double[] bounds() {
            return new double[]{x, y, x + width, y + height};
        }

        @Override
        public java.awt.Shape toAwt() {
            return new Rectangle2D.Double(x, y, width, height);
        }

        @Override
        public String describe() {
            return "rect x=%.4g y=%.4g w=%.4g h=%.4g".formatted(x, y, width, height);
        }
    }

    record Circle(double x, double y, double radius) implements Shape {
        public Circle {
            if (!(radius > 0)) {
                throw new IllegalArgumentException("circle radius must be > 0");
            }
        }

        @Override
        public boolean contains(double px, double py) {
            double dx = px - x;
            double dy = py - y;
            return dx * dx + dy * dy <= radius * radius;
        }

        @Override
        public double[] bounds() {
            return new double[]{x - radius, y - radius, x + radius, y + radius};
        }

        @Override
        public java.awt.Shape toAwt() {
            return new Ellipse2D.Double(x - radius, y - radius, 2 * radius, 2 * radius);
        }

        @Override
        public String describe() {
            return "circle x=%.4g y=%.4g r=%.4g".formatted(x, y, radius);
        }
    }

    /**
     * Biconvex lens: two circular arcs spanning the given aperture with the given centre thickness. The optical axis
     * points along {@code axisDeg} (0 = +x). The refractive index comes from the material you give it.
     */
    final class Lens implements Shape {
        private final double x;
        private final double y;
        private final double aperture;
        private final double thickness;
        private final double axisDeg;
        private final Polygon outline;

        public Lens(double x, double y, double aperture, double thickness, double axisDeg) {
            if (!(aperture > 0) || !(thickness > 0)) {
                throw new IllegalArgumentException("lens aperture and thickness must be > 0");
            }
            if (thickness >= aperture) {
                throw new IllegalArgumentException("lens thickness must be smaller than its aperture");
            }
            this.x = x;
            this.y = y;
            this.aperture = aperture;
            this.thickness = thickness;
            this.axisDeg = axisDeg;
            this.outline = buildOutline();
        }

        /** Radius of curvature of each surface. */
        public double curvatureRadius() {
            double h = aperture / 2;
            double s = thickness / 2;
            return (h * h + s * s) / (2 * s);
        }

        /** Thin-lens focal length (lensmaker's equation) for a lens of refractive index n relative to its surroundings. */
        public double focalLength(double n) {
            return curvatureRadius() / (2 * (n - 1));
        }

        private Polygon buildOutline() {
            int n = 48;
            double r = curvatureRadius();
            double h = aperture / 2;
            double s = thickness / 2;
            double cos = Math.cos(Math.toRadians(axisDeg));
            double sin = Math.sin(Math.toRadians(axisDeg));
            List<double[]> pts = new java.util.ArrayList<>();
            for (int i = 0; i <= n; i++) {
                double u = -h + 2 * h * i / n;
                double a = -(r - s) + Math.sqrt(r * r - u * u);
                pts.add(new double[]{x + a * cos - u * sin, y + a * sin + u * cos});
            }
            for (int i = n; i >= 0; i--) {
                double u = -h + 2 * h * i / n;
                double a = (r - s) - Math.sqrt(r * r - u * u);
                pts.add(new double[]{x + a * cos - u * sin, y + a * sin + u * cos});
            }
            return new Polygon(pts);
        }

        @Override
        public boolean contains(double px, double py) {
            return outline.contains(px, py);
        }

        @Override
        public double[] bounds() {
            return outline.bounds();
        }

        @Override
        public java.awt.Shape toAwt() {
            return outline.toAwt();
        }

        @Override
        public String describe() {
            return "lens at (%.4g, %.4g) aperture=%.4g thickness=%.4g axis=%.1f deg, surface radius %.4g m"
                    .formatted(x, y, aperture, thickness, axisDeg, curvatureRadius());
        }
    }

    record Polygon(List<double[]> points) implements Shape {
        public Polygon {
            if (points.size() < 3) {
                throw new IllegalArgumentException("polygon needs at least 3 points");
            }
            points = List.copyOf(points);
        }

        @Override
        public boolean contains(double px, double py) {
            return path().contains(px, py);
        }

        private Path2D.Double path() {
            Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
            double[] first = points.get(0);
            path.moveTo(first[0], first[1]);
            for (int i = 1; i < points.size(); i++) {
                path.lineTo(points.get(i)[0], points.get(i)[1]);
            }
            path.closePath();
            return path;
        }

        @Override
        public double[] bounds() {
            double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
            for (double[] p : points) {
                x0 = Math.min(x0, p[0]);
                x1 = Math.max(x1, p[0]);
                y0 = Math.min(y0, p[1]);
                y1 = Math.max(y1, p[1]);
            }
            return new double[]{x0, y0, x1, y1};
        }

        @Override
        public java.awt.Shape toAwt() {
            return path();
        }

        @Override
        public String describe() {
            return "polygon with " + points.size() + " vertices";
        }
    }
}
