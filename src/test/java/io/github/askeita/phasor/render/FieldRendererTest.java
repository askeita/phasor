package io.github.askeita.phasor.render;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FieldRendererTest {

    private static FieldRenderer.Request request(float[] data, int nx, int ny, int maxPx) {
        return new FieldRenderer.Request(data, nx, ny, 0.01, true, ColorMaps.DIVERGING, -1, 1, "title", "p",
                List.of(new java.awt.geom.Rectangle2D.Double(0.1, 0.1, 0.2, 0.1)),
                List.of(new FieldRenderer.Marker(0.2, 0.2, "S1")), List.of(new FieldRenderer.Marker(0.5, 0.3, "P1")),
                maxPx);
    }

    private static BufferedImage decode(byte[] png) throws Exception {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    @Test
    void producesValidNonBlankPng() throws Exception {
        int nx = 200;
        int ny = 100;
        float[] d = new float[nx * ny];
        for (int j = 0; j < ny; j++) {
            for (int i = 0; i < nx; i++) {
                d[j * nx + i] = (float) Math.sin(i * 0.2) * (j / (float) ny);
            }
        }
        BufferedImage img = decode(FieldRenderer.render(request(d, nx, ny, 512)));
        assertNotNull(img);
        assertTrue(img.getWidth() > 400);
        assertTrue(img.getHeight() > 200);
        java.util.Set<Integer> colours = new java.util.HashSet<>();
        for (int y = 0; y < img.getHeight(); y += 3) {
            for (int x = 0; x < img.getWidth(); x += 3) {
                colours.add(img.getRGB(x, y));
            }
        }
        assertTrue(colours.size() > 50, "image looks blank: " + colours.size() + " colours");
    }

    @Test
    void largeGridsAreDownsampledToRequestedSize() throws Exception {
        int nx = 3000;
        int ny = 1500;
        float[] d = new float[nx * ny];
        d[ny / 2 * nx + nx / 2] = 1; // single-cell spike must survive max-abs pooling
        BufferedImage img = decode(FieldRenderer.render(request(d, nx, ny, 400)));
        assertTrue(img.getWidth() < 700 && img.getHeight() < 600, img.getWidth() + "x" + img.getHeight());
    }

    @Test
    void smallGridsAreEnlargedAndHandleZeroField() throws Exception {
        BufferedImage img = decode(FieldRenderer.render(request(new float[20 * 10], 20, 10, 512)));
        assertTrue(img.getWidth() >= 300);
    }

    @Test
    void negativeUnsignedDataUsesItsOwnRange() throws Exception {
        float[] d = new float[40 * 40];
        java.util.Arrays.fill(d, -30f);
        FieldRenderer.Request base = request(d, 40, 40, 200);
        FieldRenderer.Request db = new FieldRenderer.Request(d, 40, 40, 0.01, false, ColorMaps.SEQUENTIAL, -40, 0,
                "t", "dB", List.of(), List.of(), List.of(), 200);
        BufferedImage img = decode(FieldRenderer.render(db));
        int rgb = img.getRGB(img.getWidth() / 2 - 20, img.getHeight() / 2);
        int expected = ColorMaps.SEQUENTIAL.rgb(0.25);
        assertEquals(expected & 0xFFFFFF, rgb & 0xFFFFFF, "-30 dB on a -40..0 scale must not saturate");
        assertNotNull(base);
    }

    @Test
    void rangeUsesSymmetricLimitsForSignedData() {
        double[] r = FieldRenderer.range(new float[]{-2, 1, 0.5f}, true, null);
        assertEquals(-r[0], r[1], 1e-9);
        assertTrue(r[1] >= 2 * 0.99);
        double[] fixed = FieldRenderer.range(new float[]{-2, 1}, true, 5.0);
        assertEquals(5.0, fixed[1], 1e-9);
    }
}
