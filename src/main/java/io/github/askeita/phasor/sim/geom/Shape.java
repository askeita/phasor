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
