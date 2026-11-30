package io.github.askeita.phasor.render;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * Renders a physical-domain scalar field as a PNG heat map with axes in metres, a numeric colour bar and
 * optional overlays. Fields larger than {@code maxPx} are down-sampled by max-abs pooling so thin features and
 * peaks survive; small grids are enlarged with nearest-neighbour so cells stay visible.
 */
public final class FieldRenderer {

    public record Marker(double x, double y, String label) {
    }

    public record Request(float[] data, int nx, int ny, double dx, boolean signed, ColorMaps colorMap,
                          double vmin, double vmax, String title, String unit,
                          List<java.awt.Shape> obstacles, List<Marker> sources, List<Marker> probes, int maxPx) {
    }

    private static final int MARGIN_LEFT = 62;
    private static final int MARGIN_RIGHT = 96;
    private static final int MARGIN_TOP = 34;
    private static final int MARGIN_BOTTOM = 46;
    private static final int BAR_WIDTH = 14;

    private FieldRenderer() {
    }

    /** Colour range [vmin, vmax]: symmetric for signed fields, [0, max] otherwise; fixed > 0 overrides auto. */
    public static double[] range(float[] data, boolean signed, Double fixed) {
        double max = 0;
        if (fixed != null) {
            max = fixed;
        } else {
            for (float v : data) {
                if (Float.isFinite(v)) {
                    max = Math.max(max, Math.abs(v));
                }
            }
        }
        if (max <= 0) {
            max = 1e-12;
        }
        return signed ? new double[]{-max, max} : new double[]{0, max};
    }

    public static byte[] render(Request r) throws IOException {
        int pool = Math.max(1, (int) Math.ceil(Math.max(r.nx(), r.ny()) / (double) r.maxPx()));
        int px = (r.nx() + pool - 1) / pool;
        int py = (r.ny() + pool - 1) / pool;
        BufferedImage field = new BufferedImage(px, py, BufferedImage.TYPE_INT_RGB);
        double span = r.vmax() - r.vmin();
        for (int j = 0; j < py; j++) {
            for (int i = 0; i < px; i++) {
                float best = 0;
                float bestAbs = -Float.MAX_VALUE;
                for (int jj = j * pool; jj < Math.min(r.ny(), (j + 1) * pool); jj++) {
                    for (int ii = i * pool; ii < Math.min(r.nx(), (i + 1) * pool); ii++) {
                        float v = r.data()[jj * r.nx() + ii];
                        float a = r.signed() ? Math.abs(v) : v;
                        if (a > bestAbs) {
                            bestAbs = a;
                            best = v;
                        }
                    }
                }
                field.setRGB(i, py - 1 - j, r.colorMap().rgb((best - r.vmin()) / span));
            }
        }

        double scale = Math.max(1.0, (double) r.maxPx() / Math.max(px, py));
        int pw = (int) Math.round(px * scale);
        int ph = (int) Math.round(py * scale);
        int width = MARGIN_LEFT + pw + MARGIN_RIGHT;
        int height = MARGIN_TOP + ph + MARGIN_BOTTOM;
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);

            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(field, MARGIN_LEFT, MARGIN_TOP, pw, ph, null);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

            double lx = r.nx() * r.dx();
            double ly = r.ny() * r.dx();
            AffineTransform toPx = new AffineTransform(pw / lx, 0, 0, -ph / ly, MARGIN_LEFT, MARGIN_TOP + ph);
            drawOverlays(g, r, toPx, pw, ph);
            drawAxes(g, lx, ly, pw, ph);
            drawColorBar(g, r, pw, ph);
            g.setColor(Color.BLACK);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            g.drawString(r.title(), MARGIN_LEFT, 20);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static void drawOverlays(Graphics2D g, Request r, AffineTransform toPx, int pw, int ph) {
        java.awt.Shape oldClip = g.getClip();
        g.setClip(MARGIN_LEFT, MARGIN_TOP, pw, ph);
        for (java.awt.Shape s : r.obstacles()) {
            java.awt.Shape t = toPx.createTransformedShape(s);
            g.setColor(new Color(90, 90, 90, 120));
            g.fill(t);
            g.setColor(new Color(20, 20, 20));
            g.setStroke(new BasicStroke(1.4f));
            g.draw(t);
        }
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        for (Marker m : r.sources()) {
            double cx = toPx.getScaleX() * m.x() + toPx.getTranslateX();
            double cy = toPx.getScaleY() * m.y() + toPx.getTranslateY();
            drawStar(g, cx, cy, 7);
            drawLabel(g, m.label(), cx + 9, cy - 6, new Color(150, 0, 150));
        }
        for (Marker m : r.probes()) {
            double cx = toPx.getScaleX() * m.x() + toPx.getTranslateX();
            double cy = toPx.getScaleY() * m.y() + toPx.getTranslateY();
            Polygon diamond = new Polygon(new int[]{(int) cx, (int) cx + 5, (int) cx, (int) cx - 5},
                    new int[]{(int) cy - 5, (int) cy, (int) cy + 5, (int) cy}, 4);
            g.setColor(Color.BLACK);
            g.fill(diamond);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(1.2f));
            g.draw(diamond);
            drawLabel(g, m.label(), cx + 8, cy + 14, Color.BLACK);
        }
        g.setClip(oldClip);
    }

    private static void drawStar(Graphics2D g, double cx, double cy, double radius) {
        Polygon star = new Polygon();
        for (int k = 0; k < 10; k++) {
            double rad = (k % 2 == 0) ? radius : radius * 0.42;
            double ang = -Math.PI / 2 + k * Math.PI / 5;
            star.addPoint((int) Math.round(cx + rad * Math.cos(ang)), (int) Math.round(cy + rad * Math.sin(ang)));
        }
        g.setColor(new Color(230, 0, 230));
        g.fill(star);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.2f));
        g.draw(star);
    }

    private static void drawLabel(Graphics2D g, String text, double x, double y, Color color) {
        g.setColor(new Color(255, 255, 255, 220));
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                g.drawString(text, (float) x + dx, (float) y + dy);
            }
        }
        g.setColor(color);
        g.drawString(text, (float) x, (float) y);
    }

    private static void drawAxes(Graphics2D g, double lx, double ly, int pw, int ph) {
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(1f));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        g.drawRect(MARGIN_LEFT, MARGIN_TOP, pw, ph);
        FontMetrics fm = g.getFontMetrics();
        double stepX = niceStep(lx / 6);
        for (double v = 0; v <= lx + 1e-9; v += stepX) {
            int x = MARGIN_LEFT + (int) Math.round(v / lx * pw);
            g.drawLine(x, MARGIN_TOP + ph, x, MARGIN_TOP + ph + 4);
            String s = tick(v);
            g.drawString(s, x - fm.stringWidth(s) / 2, MARGIN_TOP + ph + 17);
        }
        double stepY = niceStep(ly / 6);
        for (double v = 0; v <= ly + 1e-9; v += stepY) {
            int y = MARGIN_TOP + ph - (int) Math.round(v / ly * ph);
            g.drawLine(MARGIN_LEFT - 4, y, MARGIN_LEFT, y);
            String s = tick(v);
            g.drawString(s, MARGIN_LEFT - 7 - fm.stringWidth(s), y + 4);
        }
        String xl = "x [m]";
        g.drawString(xl, MARGIN_LEFT + pw / 2 - fm.stringWidth(xl) / 2, MARGIN_TOP + ph + 36);
        AffineTransform old = g.getTransform();
        g.rotate(-Math.PI / 2, 14, MARGIN_TOP + ph / 2.0);
        g.drawString("y [m]", 14 - fm.stringWidth("y [m]") / 2, MARGIN_TOP + ph / 2 + 4);
        g.setTransform(old);
    }

    private static void drawColorBar(Graphics2D g, Request r, int pw, int ph) {
        int x0 = MARGIN_LEFT + pw + 16;
        for (int k = 0; k < ph; k++) {
            double t = 1.0 - (k + 0.5) / ph;
            g.setColor(new Color(r.colorMap().rgb(t)));
            g.fillRect(x0, MARGIN_TOP + k, BAR_WIDTH, 1);
        }
        g.setColor(Color.BLACK);
        g.setStroke(new BasicStroke(1f));
        g.drawRect(x0, MARGIN_TOP, BAR_WIDTH, ph);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
        int ticks = 4;
        for (int k = 0; k <= ticks; k++) {
            double f = k / (double) ticks;
            double v = r.vmin() + f * (r.vmax() - r.vmin());
            int y = MARGIN_TOP + ph - (int) Math.round(f * ph);
            g.drawLine(x0 + BAR_WIDTH, y, x0 + BAR_WIDTH + 3, y);
            String s = "%.3g".formatted(Math.abs(v) < 1e-9 * Math.max(Math.abs(r.vmax()), Math.abs(r.vmin())) ? 0 : v);
            g.drawString(s, x0 + BAR_WIDTH + 6, y + 4);
        }
        g.drawString(r.unit(), x0, MARGIN_TOP - 6);
    }

    private static double niceStep(double raw) {
        double exp = Math.pow(10, Math.floor(Math.log10(raw)));
        double f = raw / exp;
        double nice = f < 1.5 ? 1 : f < 3.5 ? 2 : f < 7.5 ? 5 : 10;
        return nice * exp;
    }

    private static String tick(double v) {
        return Math.abs(v) < 1e-9 ? "0" : "%.4g".formatted(v);
    }
}
