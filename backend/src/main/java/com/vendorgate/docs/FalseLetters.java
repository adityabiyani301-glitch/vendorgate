package com.vendorgate.docs;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;
import org.apache.pdfbox.pdmodel.font.encoding.WinAnsiEncoding;
import org.apache.pdfbox.text.TextPosition;

/**
 * Finds a page that may show something else than what is stored in the file. A PDF can show one account number and hold
 * another: with a font whose 1 looks like a 7, with a stroke that turns a 3 into an 8, or with the picture of a number.
 * A person sees the page, and the text reader sees what is stored. So every letter is drawn once more as it should look
 * and compared with the page, and nothing else may stand there. It is only used where no AI looks at the page, and a
 * page in doubt is then shown to it, so a form that was made in another way only takes a little longer.
 */
final class FalseLetters {
    private FalseLetters() {}

    /** Every sign in the two fonts of our own form. A form in any other font is always shown to AI. */
    private static final Map<Integer, List<Shape>> SIGNS = signs();

    /**
     * How much a sign has to look like itself, from 0 to 1. On our own forms it is 0.986 for digits and capitals and 0.951
     * for the others at least. An O with the tail of a Q still gets 0.974, and a 6 that is an 8 gets 0.953.
     */
    private static final double NUMBER = 0.98, LETTER = 0.945;
    /** Nobody notices writing that is paler or smaller than this. On our own form it is 181 of 255 and 8 points at least. */
    private static final double PALEST = 120, SMALLEST = 7.5;
    /** No letter of a form is larger than this many dots. */
    private static final int LARGEST = 10_000;
    /** A smaller difference between two dots cannot be seen. */
    private static final int SAME = 24;
    /** The places for signature and stamp are above these words. */
    private static final List<String> MARKS = List.of("authorisedsignature", "companystamp");

    /**
     * @param letters everything that is stored on this page, without spaces
     * @param page    the page as a person sees it, in shades of grey
     * @param bare    the same page without its text
     * @param scale   dots for each point
     */
    static boolean on(List<TextPosition> letters, BufferedImage page, BufferedImage bare, float scale) {
        Raster a = page.getRaster(), b = bare.getRaster();
        int w = a.getWidth(), h = a.getHeight();
        BitSet known = new BitSet(w * h);
        List<Rectangle> places = new ArrayList<>();
        Map<Integer, Float> rows = new HashMap<>();
        StringBuilder text = new StringBuilder();
        for (TextPosition t : letters) {
            Limits.check();
            if (t.getUnicode().codePoints().allMatch(Character::isSpaceChar)) continue;
            Rectangle r = t.getDir() != 0 || t.getTextMatrix().getScalingFactorY() < SMALLEST ? null : place(t, a, b, scale);
            if (r == null) return true;
            places.add(r);
            text.append(t.getUnicode());
            rows.merge(Math.round(t.getYDirAdj() * scale), t.getTextMatrix().getScalingFactorY() * scale, Math::max);
            for (int y = Math.max(0, r.y - 1); y < Math.min(h, r.y + r.height + 1); y++) known.set(y * w + Math.max(0, r.x - 1), y * w + Math.min(w, r.x + r.width + 1));
        }
        return loose(a, b, known) || inRow(b, rows, scale) || writing(b, marks(text.toString().toLowerCase(Locale.ROOT), places, scale), scale);
    }

    /** All the room that belongs to a letter, or null when something else stands there. */
    private static Rectangle place(TextPosition t, Raster page, Raster bare, float scale) {
        List<Shape> looks = t.getUnicode().length() == 1 ? SIGNS.get((int) t.getUnicode().charAt(0)) : null;
        if (looks == null) return null;
        double left = t.getXDirAdj() * scale, base = t.getYDirAdj() * scale, high = t.getTextMatrix().getScalingFactorY() * scale;
        AffineTransform to = new AffineTransform(t.getTextMatrix().getScalingFactorX() * scale, 0, 0, -high, left, base);
        char c = t.getUnicode().charAt(0);
        double needed = c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' ? NUMBER : LETTER;
        for (Shape look : looks) {
            Shape sign = to.createTransformedShape(look);
            Rectangle2D s = sign.getBounds2D();
            int x0 = (int) Math.round(Math.min(left, s.getX())), x1 = (int) Math.round(Math.max(left + t.getWidthDirAdj() * scale, s.getMaxX()));
            int y0 = (int) Math.floor(base - 0.76 * high), y1 = (int) Math.ceil(base + 0.22 * high);
            if (x0 < 0 || y0 < 0 || x1 > page.getWidth() || y1 > page.getHeight() || x1 <= x0 || (long) (x1 - x0) * (y1 - y0) > LARGEST) return null;
            Rectangle room = new Rectangle(x0, y0, x1 - x0, y1 - y0);
            if (alike(sign, page, bare, room) >= needed) return room;
        }
        return null;
    }

    /** How much the writing in this room looks like the sign. The colour does not matter, as long as it can be seen. */
    private static double alike(Shape sign, Raster page, Raster bare, Rectangle r) {
        BufferedImage should = new BufferedImage(r.width, r.height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = should.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.translate(-r.x, -r.y);
        g.fill(sign);
        g.dispose();
        double both = 0, a = 0, b = 0;
        int dark = 255, light = 0;
        for (int y = 0; y < r.height; y++) {
            for (int x = 0; x < r.width; x++) {
                int s = should.getRaster().getSample(x, y, 0), behind = bare.getSample(r.x + x, r.y + y, 0), p = Math.abs(page.getSample(r.x + x, r.y + y, 0) - behind);
                both += s * p;
                a += s * s;
                b += p * p;
                dark = Math.min(dark, behind);
                light = Math.max(light, behind);
            }
        }
        // The dots of a full stop are only half covered, so its ink is darker than they are.
        double ink = a == 0 ? 0 : 255 * both / a;
        return ink < PALEST || light - dark > SAME ? 0 : both / Math.sqrt(a * b);
    }

    /** True when there is writing that belongs to no stored letter: a letter without a meaning, or a note on top of the page. */
    private static boolean loose(Raster page, Raster bare, BitSet known) {
        int w = page.getWidth();
        int[] a = new int[w], b = new int[w];
        for (int y = 0; y < page.getHeight(); y++) {
            page.getSamples(0, y, w, 1, 0, a);
            bare.getSamples(0, y, w, 1, 0, b);
            for (int x = known.nextClearBit(y * w) - y * w; x < w; x = known.nextClearBit(y * w + x + 1) - y * w) if (Math.abs(a[x] - b[x]) > SAME) return true;
        }
        return false;
    }

    /** Where a signature and a stamp may stand. There is no text at these places, and each of them is there once. */
    private static List<Rectangle> marks(String text, List<Rectangle> places, float scale) {
        List<Rectangle> out = new ArrayList<>();
        for (String label : MARKS) {
            int at = text.indexOf(label);
            if (at < 0 || text.indexOf(label, at + 1) >= 0) continue;
            Rectangle first = places.get(at);
            Rectangle room = new Rectangle((int) (first.x - 12 * scale), (int) (first.y - 76 * scale), (int) (212 * scale), (int) (72 * scale));
            if (places.stream().noneMatch(room::intersects)) out.add(room);
        }
        return out;
    }

    /** True when something is drawn in a row of text, for example one more digit in front of a number. A frame around the text is higher than a row. */
    private static boolean inRow(Raster bare, Map<Integer, Float> rows, float scale) {
        int margin = Math.round(15 * scale);
        for (Map.Entry<Integer, Float> row : rows.entrySet()) {
            Limits.check();
            int y0 = Math.clamp((int) (row.getKey() - 1.3 * row.getValue()), 0, bare.getHeight()), y1 = Math.clamp((int) (row.getKey() + 0.08 * row.getValue()), y0, bare.getHeight());
            for (int x = margin; x < bare.getWidth() - margin; x++) {
                int dark = 255, light = 0;
                for (int y = y0; y < y1; y++) {
                    int v = bare.getSample(x, y, 0);
                    dark = Math.min(dark, v);
                    light = Math.max(light, v);
                }
                if (light - dark > SAME) return true;
            }
        }
        return false;
    }

    /** So many strokes beside each other in this many points are writing. A frame and the two lines across a cheque have fewer. */
    private static final int STROKES = 5, WIDE = 100;

    /** True when there is a picture of writing on the page, for example a number just below the row of "Account number". */
    private static boolean writing(Raster bare, List<Rectangle> marks, float scale) {
        int w = bare.getWidth(), last = 0;
        int[] row = new int[w], starts = new int[w];
        for (int y = 0; y < bare.getHeight(); y++) {
            Limits.check();
            bare.getSamples(0, y, w, 1, 0, row);
            int n = 0;
            boolean falling = false, found = false;
            for (int x = 1; x < w; x++) {
                int change = row[x] - row[x - 1];
                if (change > SAME) falling = false;
                if (change >= -SAME || falling) continue;
                falling = true;
                int at = x, line = y;
                if (marks.stream().anyMatch(m -> m.contains(at, line))) continue;
                starts[n++] = x;
                found |= n >= STROKES && x - starts[n - STROKES] < WIDE * scale;
            }
            // Each bit is one row of dots. Digits are eight or more of them high.
            last = (last << 1 | (found ? 1 : 0)) & 63;
            if (Integer.bitCount(last) > 3) return true;
        }
        return false;
    }

    private static Map<Integer, List<Shape>> signs() {
        Map<Integer, List<Shape>> out = new HashMap<>();
        try {
            for (FontName name : List.of(FontName.HELVETICA, FontName.HELVETICA_BOLD)) {
                PDType1Font font = new PDType1Font(name);
                AffineTransform size = font.getFontMatrix().createAffineTransform();
                for (Map.Entry<Integer, String> sign : WinAnsiEncoding.INSTANCE.getCodeToNameMap().entrySet()) {
                    String letter = GlyphList.getAdobeGlyphList().toUnicode(sign.getValue());
                    if (letter != null && letter.length() == 1) out.computeIfAbsent((int) letter.charAt(0), k -> new ArrayList<>()).add(size.createTransformedShape(font.getNormalizedPath(sign.getKey())));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
