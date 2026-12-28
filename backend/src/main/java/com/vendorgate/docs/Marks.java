package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.rendering.ImageType;

/**
 * Cuts the signature and the stamp out of a form and compares their shape with the ones we hold. This is plain
 * geometry, not AI, so the same picture always gives the same score. It shows whether two marks look alike. It cannot
 * prove who made them.
 */
public final class Marks {
    private Marks() {}

    /**
     * The limits were set by comparing the made-up businesses with each other on clean, scanned and noisy pages. The same
     * signature scored 0.84 or more and another one 0.68 or less. For stamps it was 0.91 and 0.87. MarksTest checks this.
     */
    public enum Kind {
        SIGNATURE("signed", 0.76), STAMP("stamped", 0.89);

        public final String field;
        /** Two marks with at least this score count as the same. */
        public final double same;

        Kind(String field, double same) {
            this.field = field;
            this.same = same;
        }
    }

    private static final int DPI = 150, WIDTH = 120, REACH = 1;
    /** Where the marks are on our own form, used for scans because those have no text to search for. In points from the top left. */
    private static final float[] SIGNATURE_LABEL = {50, 762}, STAMP_LABEL = {330, 762};

    /** The mark with noise removed, dark on white, or empty when there is no ink in that place. */
    public static Optional<BufferedImage> cut(byte[] pdf, int page, Kind kind) throws IOException {
        return SafePdf.open(pdf, doc -> {
            if (page < 1 || page > doc.getNumberOfPages()) return Optional.empty();
            float[] label = TextReader.markLabel(doc, page, kind);
            // Text without the label means another layout, so nobody knows where the marks are on it.
            if (label == null && TextReader.hasText(doc, page)) return Optional.empty();
            if (label == null) label = kind == Kind.SIGNATURE ? SIGNATURE_LABEL : STAMP_LABEL;
            SafePdf.Drawn drawn = SafePdf.draw(doc, page, DPI, ImageType.GRAY);
            BufferedImage all = drawn.image();
            float s = drawn.scale();
            int x = Math.clamp((int) ((label[0] - 8) * s), 0, all.getWidth() - 1), y = Math.clamp((int) ((label[1] - 72) * s), 0, all.getHeight() - 1);
            int w = Math.clamp((int) (190 * s), 1, all.getWidth() - x), h = Math.clamp((int) (56 * s), 1, all.getHeight() - y);
            boolean[][] ink = ink(all.getSubimage(x, y, w, h));
            return ink == null ? Optional.empty() : Optional.of(picture(ink));
        });
    }

    /** OURS has the labels under the marks as text, OTHER has text without them, and a PICTURE has no text at all. */
    public enum Layout { OURS, OTHER, PICTURE }

    public static Layout layout(byte[] pdf, int page) throws IOException {
        return SafePdf.open(pdf, doc -> {
            if (page < 1 || page > doc.getNumberOfPages() || !TextReader.hasText(doc, page)) return Layout.PICTURE;
            return TextReader.markLabel(doc, page, Kind.SIGNATURE) != null ? Layout.OURS : Layout.OTHER;
        });
    }

    /** The whole page as a picture. */
    static BufferedImage page(byte[] pdf, int page) throws IOException {
        BufferedImage picture = SafePdf.open(pdf, doc -> page < 1 || page > doc.getNumberOfPages() ? null : SafePdf.draw(doc, page, DPI, ImageType.RGB).image());
        if (picture == null) throw new IOException("There is no page " + page);
        return picture;
    }

    /**
     * AI points at a mark, and this checks it with the dots on the page: the box is made larger until the whole mark is
     * inside. Null when there is hardly anything in it, so the wrong place was meant.
     */
    static double[] fit(BufferedImage page, double[] b) {
        int w = page.getWidth(), h = page.getHeight();
        int x0 = (int) (b[1] * w), x1 = Math.min(w, (int) Math.ceil(b[3] * w)), y0 = (int) (b[0] * h), y1 = Math.min(h, (int) Math.ceil(b[2] * h));
        int sideways = Math.max(20, (x1 - x0) * 6 / 10), upright = Math.max(12, (y1 - y0) * 5 / 10);
        // The part of the page that the mark could possibly reach.
        int left = Math.max(0, x0 - sideways), top = Math.max(0, y0 - upright), right = Math.min(w, x1 + sideways), bottom = Math.min(h, y1 + upright);
        boolean[][] ink = marked(page, left, top, right - left, bottom - top);
        x0 -= left; x1 -= left; y0 -= top; y1 -= top;
        int wide = ink[0].length, high = ink.length;
        int inkTop = high, inkBottom = -1, inkLeft = wide, inkRight = -1;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                if (!ink[y][x]) continue;
                inkTop = Math.min(inkTop, y); inkBottom = Math.max(inkBottom, y); inkLeft = Math.min(inkLeft, x); inkRight = Math.max(inkRight, x);
            }
        }
        if (inkBottom - inkTop < (y1 - y0) * 0.4 || inkRight - inkLeft < (x1 - x0) * 0.35) return null;
        for (boolean grown = true; grown; ) {
            int a = x0, c = y0, d = x1, e = y1;
            // Letters in a stamp have gaps between them. Below and above only what is connected belongs to it.
            for (int x = x0 - 1; x >= Math.max(0, x0 - 24); x--) if (column(ink, x, y0, y1)) { x0 = x; break; }
            for (int x = x1; x < Math.min(wide, x1 + 24); x++) if (column(ink, x, y0, y1)) { x1 = x + 1; break; }
            for (int y = y0 - 1; y >= Math.max(0, y0 - 3); y--) if (row(ink, y, x0, x1)) { y0 = y; break; }
            for (int y = y1; y < Math.min(high, y1 + 3); y++) if (row(ink, y, x0, x1)) { y1 = y + 1; break; }
            grown = a != x0 || c != y0 || d != x1 || e != y1;
        }
        return new double[] {(double) (y0 + top) / h, (double) (x0 + left) / w, (double) (y1 + top) / h, (double) (x1 + left) / w};
    }

    private static boolean column(boolean[][] ink, int x, int y0, int y1) {
        int n = 0;
        for (int y = y0; y < y1; y++) if (ink[y][x]) n++;
        return n > 1;
    }

    private static boolean row(boolean[][] ink, int y, int x0, int x1) {
        int n = 0;
        for (int x = x0; x < x1; x++) if (ink[y][x]) n++;
        return n > 1;
    }

    /** Everything that is not paper, in any colour, without printed lines across the page. */
    private static boolean[][] marked(BufferedImage page, int left, int top, int w, int h) {
        boolean[][] ink = new boolean[h][w];
        for (int band = 0; band < 3; band++) {
            double[][] v = new double[h][w];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) v[y][x] = page.getRaster().getSample(left + x, top + y, band);
            if (grain(v) > 4) v = smooth(smooth(v));
            double paper = paper(v);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) ink[y][x] |= v[y][x] < paper * 0.72;
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int end = x;
                while (end < w && ink[y][end]) end++;
                if (end - x >= 40) java.util.Arrays.fill(ink[y], x, end, false);
                x = Math.max(x, end);
            }
        }
        return ink;
    }

    /** Cuts marks out of any form exactly as they look on it, in colour. Places are top, left, bottom and right, from 0 to 1. */
    public static Map<String, BufferedImage> cut(byte[] pdf, int page, Map<String, double[]> places) throws IOException {
        if (places.isEmpty()) return Map.of();
        BufferedImage all = page(pdf, page);
        int w = all.getWidth(), h = all.getHeight();
        Map<String, BufferedImage> out = new HashMap<>();
        places.forEach((field, b) -> {
            // A little room around it, but not below, because there the printed line and its label begin.
            int x0 = (int) Math.max(0, (b[1] - 0.008) * w), y0 = (int) Math.max(0, (b[0] - 0.006) * h);
            int x1 = (int) Math.min(w, (b[3] + 0.008) * w), y1 = (int) Math.min(h, (b[2] + 0.002) * h);
            if (x1 <= x0 || y1 <= y0) return;
            BufferedImage part = new BufferedImage(x1 - x0, y1 - y0, BufferedImage.TYPE_INT_RGB);
            part.createGraphics().drawImage(all, -x0, -y0, null);
            out.put(field, part);
        });
        return out;
    }

    /** Printed letters are easier to tell apart with more dots than are needed for comparing. */
    private static final int FINE = 200;

    /**
     * Whether a mark consists of printed letters, such as "Digitally signed by A. Rao". Many of them stand exactly on one
     * line, one beside the other, and a pen does not do that. A font that imitates handwriting is not noticed.
     */
    public static boolean typed(byte[] pdf, int page, double[] b) throws IOException {
        BufferedImage all = SafePdf.open(pdf, doc -> page < 1 || page > doc.getNumberOfPages() ? null : SafePdf.draw(doc, page, FINE, ImageType.GRAY).image());
        if (all == null) return false;
        int x0 = Math.max(0, (int) ((b[1] - 0.005) * all.getWidth())), x1 = Math.min(all.getWidth(), (int) Math.ceil((b[3] + 0.005) * all.getWidth()));
        int y0 = Math.max(0, (int) ((b[0] - 0.003) * all.getHeight())), y1 = Math.min(all.getHeight(), (int) Math.ceil((b[2] + 0.003) * all.getHeight()));
        return x1 - x0 > 20 && y1 - y0 > 6 && typed(all.getSubimage(x0, y0, x1 - x0, y1 - y0));
    }

    static boolean typed(BufferedImage image) {
        return letters(image) >= 6;
    }

    /** How many parts stand on one line and look like letters, or 0 when most of the ink is something else. */
    static int letters(BufferedImage image) {
        List<Part> parts = parts(image);
        if (parts.size() < 6) return 0;
        double[] heights = parts.stream().mapToDouble(p -> p.y1 - p.y0 + 1).sorted().toArray();
        double usual = heights[heights.length / 2];
        List<Part> letters = parts.stream().filter(p -> p.y1 - p.y0 + 1 >= usual * 0.6 && p.y1 - p.y0 + 1 <= usual * 2.2 && p.x1 - p.x0 + 1 <= usual * 2.6).toList();
        long all = parts.stream().mapToLong(Part::size).sum(), best = 0;
        double near = Math.max(1, usual * 0.09);
        int most = 0;
        // The scan can be a little tilted.
        for (double slope = -0.06; slope <= 0.0601; slope += 0.005) {
            for (Part first : letters) {
                double line = first.y1 - slope * first.x0;
                int n = 0;
                long ink = 0;
                for (Part p : letters) {
                    double off = p.y1 - slope * p.x0 - line;
                    if (Math.abs(off) <= near) n++;
                    // "g" and "y" reach below the line, and quotation marks stand above it.
                    if (off > -usual * 1.6 && off <= usual * 0.6) ink += p.size;
                }
                if (n > most || n == most && ink > best) {
                    most = n;
                    best = ink;
                }
            }
        }
        return best < all * 0.6 / Math.max(1, rows(parts, usual)) ? 0 : most;
    }

    /** About how many lines of letters there can be above each other. */
    private static int rows(List<Part> parts, double usual) {
        int top = parts.stream().mapToInt(Part::y0).min().orElse(0), bottom = parts.stream().mapToInt(Part::y1).max().orElse(0);
        return (int) Math.clamp((bottom - top) / (usual * 1.7), 1, 4);
    }

    private record Part(int x0, int y0, int x1, int y1, int size) {}

    /** Everything dark that hangs together, without specks and without printed lines. */
    private static List<Part> parts(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        double[][] v = new double[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) v[y][x] = image.getRaster().getSample(x, y, 0);
        if (grain(v) > 9) v = smooth(v);
        double paper = paper(v);
        boolean[][] ink = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) ink[y][x] = v[y][x] < paper * 0.62;
            for (int x = 0; x < w; x++) {
                int end = x;
                while (end < w && ink[y][end]) end++;
                if (end - x >= 50) java.util.Arrays.fill(ink[y], x, end, false);
                x = Math.max(x, end);
            }
        }
        List<Part> out = new ArrayList<>();
        ArrayDeque<int[]> todo = new ArrayDeque<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!ink[y][x]) continue;
                ink[y][x] = false;
                todo.push(new int[] {x, y});
                int x0 = x, x1 = x, y0 = y, y1 = y, n = 0;
                while (!todo.isEmpty()) {
                    int[] p = todo.pop();
                    n++;
                    x0 = Math.min(x0, p[0]); x1 = Math.max(x1, p[0]); y0 = Math.min(y0, p[1]); y1 = Math.max(y1, p[1]);
                    for (int j = Math.max(0, p[1] - 1); j <= Math.min(h - 1, p[1] + 1); j++) {
                        for (int i = Math.max(0, p[0] - 1); i <= Math.min(w - 1, p[0] + 1); i++) {
                            if (!ink[j][i]) continue;
                            ink[j][i] = false;
                            todo.push(new int[] {i, j});
                        }
                    }
                }
                if (n >= 10 && y1 - y0 >= 4) out.add(new Part(x0, y0, x1, y1, n));
            }
        }
        return out;
    }

    /** The shape alone, for comparing. Red ink has to count as dark as well. */
    public static BufferedImage grey(BufferedImage image) {
        BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
        out.createGraphics().drawImage(image, 0, 0, null);
        return out;
    }

    /** From 0 (nothing in common) to 1 (the same shape). Small shifts, tilts and size differences do not matter. */
    public static double similarity(BufferedImage a, BufferedImage b) {
        Strokes x = strokes(a), y = strokes(b);
        return x == null || y == null ? 0 : similarity(x, y);
    }

    /** The middle lines of a mark. Finding them takes most of the time, so they are kept when one mark is compared with many. */
    public record Strokes(int[][] points) {}

    /** @return null when there is hardly any ink */
    public static Strokes strokes(BufferedImage image) {
        boolean[][] ink = ink(image);
        return ink == null ? null : new Strokes(resize(ink));
    }

    public static double similarity(Strokes a, Strokes b) {
        int[][] first = a.points, second = b.points;
        boolean[][] nearFirst = near(first);
        double best = 0, tilt = 0;
        for (double t = -3; t <= 3; t++) {
            double score = bestShift(first, nearFirst, turn(second, t, 1));
            if (score > best) { best = score; tilt = t; }
        }
        // A tilted or slightly clipped scan also changes the measured size a little.
        for (double size : new double[] {0.95, 0.975, 1.025, 1.05}) best = Math.max(best, bestShift(first, nearFirst, turn(second, tilt, size)));
        return best;
    }

    private static double bestShift(int[][] first, boolean[][] nearFirst, int[][] second) {
        boolean[][] nearSecond = near(second);
        // Rough steps first, then every place around the best one.
        double top = -1;
        int x = 0, y = 0;
        for (int dy = -4; dy <= 4; dy += 2) {
            for (int dx = -4; dx <= 4; dx += 2) {
                double score = score(first, nearFirst, second, nearSecond, dx, dy);
                if (score > top) { top = score; x = dx; y = dy; }
            }
        }
        for (int dy = y - 1; dy <= y + 1; dy++) {
            for (int dx = x - 1; dx <= x + 1; dx++) top = Math.max(top, score(first, nearFirst, second, nearSecond, dx, dy));
        }
        return top;
    }

    /** Both ways, so a mark with extra strokes scores as badly as one with strokes left out. */
    private static double score(int[][] first, boolean[][] nearFirst, int[][] second, boolean[][] nearSecond, int dx, int dy) {
        return Math.min(covered(second, nearFirst, dx, dy), covered(first, nearSecond, -dx, -dy));
    }

    public static byte[] png(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static BufferedImage image(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private static final long MOST_DOTS = 2_000_000;

    /** A picture that somebody put into the database by hand. Null when it is none, or far too large for a signature. */
    public static BufferedImage picture(byte[] file) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader r = readers.next();
            try {
                r.setInput(in);
                return (long) r.getWidth(0) * r.getHeight(0) > MOST_DOTS ? null : r.read(0);
            } finally {
                r.dispose();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Only the ink, without the empty paper around it. That is how a mark looks that was cut out of a form. */
    public static BufferedImage bare(BufferedImage image) {
        boolean[][] ink = ink(grey(image));
        return ink == null ? image : picture(ink);
    }

    // ------------------------------------------------------------------ cleaning

    /** Finds pen marks: removes grain, ignores pale lines, drops specks and cuts away the empty border. */
    private static boolean[][] ink(BufferedImage image) {
        int w = image.getWidth(), h = image.getHeight();
        double[][] v = new double[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) v[y][x] = image.getRaster().getSample(x, y, 0);
        double grain = grain(v);
        for (int i = 0; i < (grain > 25 ? 3 : grain > 6 ? 2 : 1); i++) v = smooth(v);
        double paper = paper(v);
        boolean[][] ink = new boolean[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) ink[y][x] = v[y][x] < paper * 0.66;
        return trim(withoutSpecks(ink));
    }

    /** How much neighbouring dots differ, which is large on a grainy scan and close to zero on a clean page. */
    private static double grain(double[][] v) {
        double sum = 0;
        int n = 0;
        for (double[] row : v) {
            for (int x = 1; x < row.length; x++) {
                double d = Math.abs(row[x] - row[x - 1]);
                if (d < 120) {
                    sum += d;
                    n++;
                }
            }
        }
        return n == 0 ? 0 : sum / n;
    }

    private static double paper(double[][] v) {
        int[] count = new int[256];
        int all = 0;
        for (double[] row : v) for (double d : row) { count[(int) Math.clamp(d, 0, 255)]++; all++; }
        int seen = 0;
        for (int i = 255; i >= 0; i--) if ((seen += count[i]) > all / 3) return i;
        return 255;
    }

    private static double[][] smooth(double[][] v) {
        int h = v.length, w = v[0].length;
        double[][] out = new double[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double sum = 0;
                int n = 0;
                for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++) {
                    for (int i = Math.max(0, x - 1); i <= Math.min(w - 1, x + 1); i++) { sum += v[j][i]; n++; }
                }
                out[y][x] = sum / n;
            }
        }
        return out;
    }

    /** Keeps connected strokes. Dots are noise, and a long flat stroke at the bottom is the printed line. */
    private static boolean[][] withoutSpecks(boolean[][] ink) {
        int h = ink.length, w = ink[0].length;
        boolean[][] seen = new boolean[h][w], keep = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!ink[y][x] || seen[y][x]) continue;
                List<int[]> part = new ArrayList<>();
                ArrayDeque<int[]> todo = new ArrayDeque<>(List.of(new int[] {x, y}));
                seen[y][x] = true;
                int x0 = x, x1 = x, y0 = y, y1 = y;
                while (!todo.isEmpty()) {
                    int[] p = todo.pop();
                    part.add(p);
                    x0 = Math.min(x0, p[0]); x1 = Math.max(x1, p[0]); y0 = Math.min(y0, p[1]); y1 = Math.max(y1, p[1]);
                    for (int j = -1; j <= 1; j++) {
                        for (int i = -1; i <= 1; i++) {
                            int nx = p[0] + i, ny = p[1] + j;
                            if (nx < 0 || ny < 0 || nx >= w || ny >= h || seen[ny][nx] || !ink[ny][nx]) continue;
                            seen[ny][nx] = true;
                            todo.push(new int[] {nx, ny});
                        }
                    }
                }
                boolean line = x1 - x0 > 60 && y1 - y0 < (x1 - x0) / 12;
                if (part.size() >= 25 && !line) part.forEach(p -> keep[p[1]][p[0]] = true);
            }
        }
        return keep;
    }

    private static boolean[][] trim(boolean[][] ink) {
        int x0 = Integer.MAX_VALUE, x1 = -1, y0 = Integer.MAX_VALUE, y1 = -1;
        for (int y = 0; y < ink.length; y++) {
            for (int x = 0; x < ink[0].length; x++) {
                if (!ink[y][x]) continue;
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
            }
        }
        if (x1 - x0 < 12 || y1 - y0 < 6) return null;
        boolean[][] out = new boolean[y1 - y0 + 1][x1 - x0 + 1];
        for (int y = 0; y < out.length; y++) System.arraycopy(ink[y0 + y], x0, out[y], 0, out[0].length);
        return out;
    }

    private static BufferedImage picture(boolean[][] ink) {
        int edge = 6;
        BufferedImage out = new BufferedImage(ink[0].length + 2 * edge, ink.length + 2 * edge, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < out.getHeight(); y++) {
            for (int x = 0; x < out.getWidth(); x++) {
                int j = y - edge, i = x - edge;
                boolean dark = j >= 0 && i >= 0 && j < ink.length && i < ink[0].length && ink[j][i];
                out.getRaster().setSample(x, y, 0, dark ? 30 : 255);
            }
        }
        return out;
    }

    // ----------------------------------------------------------------- comparing

    /** The ink as points on a grid of a fixed width, so the resolution of the scan does not matter. */
    private static int[][] resize(boolean[][] ink) {
        double scale = (double) WIDTH / Math.max(ink[0].length, ink.length);
        boolean[][] grid = new boolean[WIDTH + 1][WIDTH + 1];
        // Looks back from the grid to the picture, so a small mark that is made larger gets no holes.
        for (int y = 0; y <= WIDTH; y++) {
            for (int x = 0; x <= WIDTH; x++) {
                int y1 = Math.min(ink.length - 1, (int) Math.ceil((y + 1) / scale) - 1), x1 = Math.min(ink[0].length - 1, (int) Math.ceil((x + 1) / scale) - 1);
                for (int j = (int) (y / scale); j <= y1; j++) for (int i = (int) (x / scale); i <= x1; i++) grid[y][x] |= ink[j][i];
            }
        }
        List<int[]> points = new ArrayList<>();
        thin(grid);
        for (int y = 0; y <= WIDTH; y++) for (int x = 0; x <= WIDTH; x++) if (grid[y][x]) points.add(new int[] {x, y});
        return points.toArray(int[][]::new);
    }

    /** Peels strokes down to their middle line (Zhang and Suen, 1984), so a thick pen and a thin pen look the same. */
    private static void thin(boolean[][] g) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int pass = 0; pass < 2; pass++) {
                List<int[]> remove = new ArrayList<>();
                for (int y = 0; y < g.length; y++) {
                    for (int x = 0; x < g[0].length; x++) {
                        if (!g[y][x]) continue;
                        boolean[] n = {at(g, x, y - 1), at(g, x + 1, y - 1), at(g, x + 1, y), at(g, x + 1, y + 1),
                            at(g, x, y + 1), at(g, x - 1, y + 1), at(g, x - 1, y), at(g, x - 1, y - 1)};
                        int filled = 0, turns = 0;
                        for (int i = 0; i < 8; i++) {
                            if (n[i]) filled++;
                            if (!n[i] && n[(i + 1) % 8]) turns++;
                        }
                        if (filled < 2 || filled > 6 || turns != 1) continue;
                        if (pass == 0 ? (n[0] && n[2] && n[4]) || (n[2] && n[4] && n[6]) : (n[0] && n[2] && n[6]) || (n[0] && n[4] && n[6])) continue;
                        remove.add(new int[] {x, y});
                    }
                }
                remove.forEach(p -> g[p[1]][p[0]] = false);
                changed |= !remove.isEmpty();
            }
        }
    }

    private static boolean at(boolean[][] g, int x, int y) {
        return y >= 0 && x >= 0 && y < g.length && x < g[0].length && g[y][x];
    }

    private static int[][] turn(int[][] points, double degrees, double size) {
        double angle = Math.toRadians(degrees), cx = 0, cy = 0, sin = size * Math.sin(angle), cos = size * Math.cos(angle);
        for (int[] p : points) { cx += p[0]; cy += p[1]; }
        cx /= points.length;
        cy /= points.length;
        int[][] out = new int[points.length][];
        for (int i = 0; i < points.length; i++) {
            double x = points[i][0] - cx, y = points[i][1] - cy;
            out[i] = new int[] {(int) Math.round(cx + x * cos - y * sin), (int) Math.round(cy + x * sin + y * cos)};
        }
        return out;
    }

    private static final int EDGE = 20, SIZE = WIDTH + 2 * EDGE + 1;

    /** Every place on the grid that is no more than REACH steps away from ink. */
    private static boolean[][] near(int[][] points) {
        boolean[][] near = new boolean[SIZE][SIZE];
        for (int[] p : points) {
            if (!inside(p[0], p[1])) continue;
            int x = p[0] + EDGE, y = p[1] + EDGE;
            for (int j = Math.max(0, y - REACH); j <= Math.min(SIZE - 1, y + REACH); j++) {
                for (int i = Math.max(0, x - REACH); i <= Math.min(SIZE - 1, x + REACH); i++) near[j][i] = true;
            }
        }
        return near;
    }

    private static double covered(int[][] points, boolean[][] near, int dx, int dy) {
        int hit = 0;
        for (int[] p : points) {
            int x = p[0] + dx, y = p[1] + dy;
            if (inside(x, y) && near[y + EDGE][x + EDGE]) hit++;
        }
        return (double) hit / points.length;
    }

    private static boolean inside(int x, int y) {
        return x >= -EDGE && y >= -EDGE && x + EDGE < SIZE && y + EDGE < SIZE;
    }
}
