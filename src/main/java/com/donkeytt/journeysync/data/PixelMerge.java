package com.donkeytt.journeysync.data;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import javax.imageio.ImageIO;

/**
 * Pixel-level union of two renditions of the same map tile.
 *
 * <p>
 * The shared map is incremental: every client contributes the pixels it has actually explored, and
 * the server merges each upload into the stored tile instead of overwriting it. Coverage is the
 * union - an explored pixel, once stored, is never dropped just because a later render (from
 * incomplete region data) no longer sees it. Where both versions hold a color for the same pixel,
 * the incoming one wins as the newer observation. A stale or partial render can therefore no
 * longer shrink the shared map no matter which guards it slips past.
 * </p>
 *
 * <p>
 * {@link #fillMissingPng(byte[], byte[])} is the strict opposite - base wins, the second image only
 * fills the base's transparent pixels - for importing an older local copy of the same map.
 * </p>
 */
public final class PixelMerge {

    private PixelMerge() {}

    /**
     * Merge an incoming upload into the stored tile and return the merged PNG. Returns null when
     * the two images cannot be compared (unreadable data or different dimensions); the caller
     * then stores the upload as-is.
     */
    public static byte[] mergePng(byte[] storedPng, byte[] incomingPng) {
        try {
            BufferedImage stored = ImageIO.read(new ByteArrayInputStream(storedPng));
            BufferedImage incoming = ImageIO.read(new ByteArrayInputStream(incomingPng));
            if (stored == null || incoming == null || !sameSize(stored, incoming)) {
                return null;
            }
            int w = stored.getWidth();
            int h = stored.getHeight();
            int[] merged = stored.getRGB(0, 0, w, h, null, 0, w);
            int[] inc = incoming.getRGB(0, 0, w, h, null, 0, w);
            for (int p = 0; p < merged.length; p++) {
                if ((inc[p] >>> 24) != 0) {
                    merged[p] = inc[p]; // incoming holds a pixel: it wins (coverage union + newer color)
                }
                // otherwise keep the stored pixel: explored coverage is monotonic
            }
            return encode(merged, w, h);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Fill-only merge, the opposite priority of {@link #mergePng}: keep every pixel of
     * {@code basePng} and take a pixel from {@code fillerPng} only where the base is transparent.
     * Used to restore a map folder from older copies of the same world without ever overwriting
     * what the player's current map already shows. Returns null when the images cannot be compared
     * or the filler adds nothing.
     */
    public static byte[] fillMissingPng(byte[] basePng, byte[] fillerPng) {
        try {
            BufferedImage base = ImageIO.read(new ByteArrayInputStream(basePng));
            BufferedImage filler = ImageIO.read(new ByteArrayInputStream(fillerPng));
            if (base == null || filler == null || !sameSize(base, filler)) {
                return null;
            }
            int w = base.getWidth();
            int h = base.getHeight();
            int[] pixels = base.getRGB(0, 0, w, h, null, 0, w);
            int[] fill = filler.getRGB(0, 0, w, h, null, 0, w);
            boolean any = false;
            for (int p = 0; p < pixels.length; p++) {
                if ((pixels[p] >>> 24) == 0 && (fill[p] >>> 24) != 0) {
                    pixels[p] = fill[p];
                    any = true;
                }
            }
            return any ? encode(pixels, w, h) : null;
        } catch (IOException e) {
            return null;
        }
    }

    private static boolean sameSize(BufferedImage a, BufferedImage b) {
        return a.getWidth() == b.getWidth() && a.getHeight() == b.getHeight();
    }

    private static byte[] encode(int[] pixels, int w, int h) throws IOException {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, pixels, 0, w);
        ByteArrayOutputStream bout = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bout);
        return bout.toByteArray();
    }
}
