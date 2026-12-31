package com.vendorgate.docs;

import java.awt.Image;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.awt.image.PixelInterleavedSampleModel;
import java.awt.image.SinglePixelPackedSampleModel;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.pdmodel.graphics.color.PDColorSpace;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

/**
 * A picture inside a PDF that is drawn quickly. A scan has millions of dots, and the PDF library and Java ask several
 * questions about each of them. On a small server a single page takes seconds that way. Here the same is worked out
 * without the questions. Every dot is exactly the same as before, which QuickPictureTest checks.
 */
final class QuickPicture extends BufferedImage {
    /** True when red, green and blue are the same for every dot, so one of them is enough. */
    private final boolean grey;

    private QuickPicture(BufferedImage image, boolean grey) {
        super(image.getColorModel(), image.getRaster(), image.isAlphaPremultiplied(), null);
        this.grey = grey;
    }

    /** @param less only every so many dots are used, 1 for all of them */
    static BufferedImage of(PDImage image, int less) throws IOException {
        QuickPicture plain = less == 1 ? plain(image) : null;
        if (plain != null) return plain;
        BufferedImage picture = image.getImage(null, less);
        return of(picture, picture.getType() == TYPE_BYTE_GRAY && image.getBitsPerComponent() == 1);
    }

    /** @param blackAndWhite true when a dot is either black or white. Java has a scale of its own for the grey between them */
    static BufferedImage of(BufferedImage image, boolean blackAndWhite) {
        boolean known = switch (image.getType()) {
            case TYPE_INT_RGB, TYPE_INT_ARGB -> image.getRaster().getSampleModel() instanceof SinglePixelPackedSampleModel m && m.getScanlineStride() == image.getWidth()
                    && image.getRaster().getDataBuffer() instanceof DataBufferInt b && b.getNumBanks() == 1 && b.getOffset() == 0 && b.getSize() == image.getWidth() * image.getHeight();
            case TYPE_BYTE_GRAY -> blackAndWhite && image.getRaster().getSampleModel() instanceof PixelInterleavedSampleModel m && m.getScanlineStride() == image.getWidth() && m.getPixelStride() == 1
                    && image.getRaster().getDataBuffer() instanceof DataBufferByte b && b.getNumBanks() == 1 && b.getOffset() == 0 && b.getSize() == image.getWidth() * image.getHeight();
            default -> false;
        };
        return known ? new QuickPicture(image, image.getType() == TYPE_BYTE_GRAY) : image;
    }

    /** Grey dots, or red, green and blue ones, that lie in the file one after the other, as in most scans and photos. Null for any other kind. */
    private static QuickPicture plain(PDImage image) throws IOException {
        if (!(image instanceof PDImageXObject x) || x.isEmpty() || x.getBitsPerComponent() != 8 || x.getDecode() != null) return null;
        if (x.getColorKeyMask() != null || x.getMask() != null || x.getSoftMask() != null || x.getStream().getFilters().contains(COSName.JPX_DECODE)) return null;
        PDColorSpace colours = x.getColorSpace();
        int each = colours instanceof PDDeviceGray ? 1 : colours instanceof PDDeviceRGB ? 3 : 0, w = x.getWidth(), h = x.getHeight();
        if (each == 0 || w <= 0 || h <= 0 || (double) w * h > SafePdf.MOST_DOTS) return null;
        BufferedImage out = new BufferedImage(w, h, TYPE_INT_RGB);
        int[] dots = ((DataBufferInt) out.getRaster().getDataBuffer()).getData();
        // A photo inside the file can be larger than the file says. Then only this part of it is used.
        DecodeOptions all = new DecodeOptions(1);
        all.setSourceRegion(new Rectangle(0, 0, w, h));
        byte[] row = new byte[w * each];
        try (InputStream in = x.createInputStream(all)) {
            for (int y = 0, at = 0; y < h; y++) {
                Limits.check();
                int there = in.readNBytes(row, 0, row.length);
                if (there < row.length) Arrays.fill(row, there, row.length, (byte) 0);
                if (each == 1) {
                    for (byte b : row) dots[at++] = (b & 0xFF) * 0x010101;
                } else {
                    for (int i = 0; i < row.length; i += 3) dots[at++] = (row[i] & 0xFF) << 16 | (row[i + 1] & 0xFF) << 8 | row[i + 2] & 0xFF;
                }
            }
        }
        return new QuickPicture(out, each == 1);
    }

    /** So many dots can become one without the sum of them losing its last digits. */
    private static final long MOST_TOGETHER = 4096;

    /** The library asks for this when a picture has to become much smaller. */
    @Override
    public Image getScaledInstance(int w, int h, int how) {
        boolean usual = how == Image.SCALE_SMOOTH && w > 0 && h > 0 && w <= getWidth() && h <= getHeight() && (long) getWidth() * getHeight() <= MOST_TOGETHER * w * h;
        return usual ? new Smaller(w, h).picture() : super.getScaledInstance(w, h, how);
    }

    /**
     * Every new dot is the average of the part of the picture that it covers. The steps, their order and the kind of
     * numbers are those of {@link java.awt.image.AreaAveragingScaleFilter}, so the last digit is the same as well.
     */
    private final class Smaller {
        private final int across = getWidth(), down = getHeight(), w, h;
        private final float[] red, green, blue, alpha;
        private final int[] out;
        /** Where each new dot begins: the old dot, and how much of that one still belongs to the new dot before it. */
        private final int[] from, cut;
        /** What a colour from 0 to 255 counts when its dot is used as a whole. */
        private final float[] whole = new float[256];
        private int wholeFor = -1;
        private boolean solid = true;

        Smaller(int w, int h) {
            this.w = w;
            this.h = h;
            boolean clear = getType() == TYPE_INT_ARGB;
            red = new float[w];
            green = grey ? red : new float[w];
            blue = grey ? red : new float[w];
            alpha = clear ? new float[w] : null;
            out = new int[w * h];
            from = new int[w + 1];
            cut = new int[w + 1];
            for (int i = 0; i <= w; i++) {
                long at = (long) i * across;
                from[i] = (int) (at / w);
                cut[i] = (int) (at % w);
            }
        }

        BufferedImage picture() {
            int[] dots = getRaster().getDataBuffer() instanceof DataBufferInt b ? b.getData() : null;
            byte[] greys = getRaster().getDataBuffer() instanceof DataBufferByte b ? b.getData() : null;
            int left = 0, line = 0;
            for (int y = 0, at = 0; y < down; y++, at += across) {
                Limits.check();
                for (int more = h; more > 0; ) {
                    if (left == 0) {
                        for (float[] sums : new float[][] {red, green, blue, alpha}) if (sums != null) Arrays.fill(sums, 0);
                        left = down;
                    }
                    int part = Math.min(more, left);
                    if (part != wholeFor) {
                        float times = (float) w * part;
                        for (int i = 0; i < 256; i++) whole[i] = times * i;
                        wholeFor = part;
                    }
                    if (alpha != null) addClear(dots, at, part);
                    else if (greys != null) addGrey(greys, at, part);
                    else if (grey) addGrey(dots, at, part);
                    else addColour(dots, at, part);
                    more -= part;
                    if ((left -= part) == 0) write(line++);
                }
            }
            BufferedImage result = new BufferedImage(w, h, solid ? TYPE_INT_RGB : TYPE_INT_ARGB);
            System.arraycopy(out, 0, ((DataBufferInt) result.getRaster().getDataBuffer()).getData(), 0, out.length);
            return result;
        }

        private void addGrey(int[] dots, int at, int part) {
            for (int i = 0; i < w; i++) {
                int a = at + from[i], b = at + from[i + 1];
                float sum = red[i] + (float) (w - cut[i]) * part * (dots[a] & 0xFF);
                for (int n = a + 1; n < b; n++) sum += whole[dots[n] & 0xFF];
                if (cut[i + 1] > 0) sum += (float) cut[i + 1] * part * (dots[b] & 0xFF);
                red[i] = sum;
            }
        }

        private void addGrey(byte[] dots, int at, int part) {
            for (int i = 0; i < w; i++) {
                int a = at + from[i], b = at + from[i + 1];
                float sum = red[i] + (float) (w - cut[i]) * part * (dots[a] & 0xFF);
                for (int n = a + 1; n < b; n++) sum += whole[dots[n] & 0xFF];
                if (cut[i + 1] > 0) sum += (float) cut[i + 1] * part * (dots[b] & 0xFF);
                red[i] = sum;
            }
        }

        private void addColour(int[] dots, int at, int part) {
            for (int i = 0; i < w; i++) {
                int a = at + from[i], b = at + from[i + 1], dot = dots[a];
                float times = (float) (w - cut[i]) * part, r = red[i] + times * (dot >> 16 & 0xFF), g = green[i] + times * (dot >> 8 & 0xFF), l = blue[i] + times * (dot & 0xFF);
                for (int n = a + 1; n < b; n++) {
                    dot = dots[n];
                    r += whole[dot >> 16 & 0xFF];
                    g += whole[dot >> 8 & 0xFF];
                    l += whole[dot & 0xFF];
                }
                if (cut[i + 1] > 0) {
                    dot = dots[b];
                    times = (float) cut[i + 1] * part;
                    r += times * (dot >> 16 & 0xFF);
                    g += times * (dot >> 8 & 0xFF);
                    l += times * (dot & 0xFF);
                }
                red[i] = r;
                green[i] = g;
                blue[i] = l;
            }
        }

        /** Dots that can be seen through count less. */
        private void addClear(int[] dots, int at, int part) {
            for (int i = 0; i < w; i++) {
                int last = from[i + 1] - (cut[i + 1] > 0 ? 0 : 1);
                for (int n = from[i]; n <= last; n++) {
                    int dot = dots[at + n], amount = n == from[i] ? w - cut[i] : n == from[i + 1] ? cut[i + 1] : w;
                    float a = dot >>> 24, r = dot >> 16 & 0xFF, g = dot >> 8 & 0xFF, l = dot & 0xFF, times = (float) amount * part;
                    if (a != 255.0f) {
                        float share = a / 255.0f;
                        r *= share;
                        g *= share;
                        l *= share;
                    }
                    alpha[i] += times * a;
                    red[i] += times * r;
                    green[i] += times * g;
                    blue[i] += times * l;
                }
            }
        }

        private void write(int line) {
            float all = (float) across * down;
            for (int i = 0, at = line * w; i < w; i++) {
                float by = all;
                int a = 255;
                if (alpha != null) {
                    a = Math.clamp(Math.round(alpha[i] / all), 0, 255);
                    if (a > 0 && a < 255) by = alpha[i] / 255;
                    if (a < 255) solid = false;
                }
                int r = Math.clamp(Math.round(red[i] / by), 0, 255);
                if (grey) out[at++] = 0xFF000000 | r * 0x010101;
                else out[at++] = a << 24 | r << 16 | Math.clamp(Math.round(green[i] / by), 0, 255) << 8 | Math.clamp(Math.round(blue[i] / by), 0, 255);
            }
        }
    }
}
