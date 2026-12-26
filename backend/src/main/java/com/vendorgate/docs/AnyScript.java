package com.vendorgate.docs;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;

/**
 * Writes text in alphabets that a PDF font does not have, such as Hindi and Chinese, with the fonts of this computer.
 * The letters are drawn as shapes, so Hindi letters join correctly. Everything else is written as normal text.
 */
public final class AnyScript {
    private AnyScript() {}

    private static final FontRenderContext EXACT = new FontRenderContext(null, true, true);
    private static final List<String> LIKED = List.of("Nirmala UI", "Microsoft YaHei", "Noto Sans Devanagari", "WenQuanYi Micro Hei", "Noto Sans CJK SC");
    private static final Map<Integer, Font> FONT = new ConcurrentHashMap<>();
    private static final Font NONE = new Font(Font.DIALOG, Font.PLAIN, 1);

    /** False when no font on this computer has the letter. */
    public static boolean canWrite(int cp) {
        return font(cp) != NONE;
    }

    private static Font font(int cp) {
        return FONT.computeIfAbsent(cp, c -> Holder.FONTS.stream().filter(f -> f.canDisplay(c)).findFirst().orElse(NONE));
    }

    /** Looking through all fonts takes a moment, so it happens once and only when needed. */
    private static final class Holder {
        static final List<Font> FONTS = java.util.Arrays.stream(GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts())
                .filter(f -> !f.getFamily(java.util.Locale.ROOT).startsWith("Dialog"))
                .sorted(Comparator.comparingInt((Font f) -> {
                    int i = LIKED.indexOf(f.getFamily(java.util.Locale.ROOT));
                    return i < 0 ? LIKED.size() : i;
                }).thenComparing(f -> f.getFontName(java.util.Locale.ROOT).toLowerCase().contains("regular") || f.getFontName(java.util.Locale.ROOT).equals(f.getFamily(java.util.Locale.ROOT)) ? 0 : 1)
                        .thenComparing(f -> f.getFontName(java.util.Locale.ROOT))).toList();
    }

    private record Piece(String text, Font font) {}

    /** Joins neighbouring letters that need the same font. Marks and joiners stay with the letter before them. */
    private static List<Piece> pieces(String s, IntPredicate inPdfFont) {
        List<Piece> out = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        Font now = null;
        boolean started = false;
        for (int cp : s.codePoints().toArray()) {
            int type = Character.getType(cp);
            boolean attached = started && now != null && (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK || cp == 0x200C || cp == 0x200D);
            Font f = attached ? now : inPdfFont.test(cp) ? null : font(cp);
            if (started && f != now) {
                out.add(new Piece(text.toString(), now));
                text.setLength(0);
            }
            now = f;
            started = true;
            text.appendCodePoint(cp);
        }
        if (!text.isEmpty()) out.add(new Piece(text.toString(), now));
        return out;
    }

    private static TextLayout layout(Piece p, float size) {
        return new TextLayout(p.text(), p.font().deriveFont(size), EXACT);
    }

    public static float width(PDFont font, float size, String s, IntPredicate inPdfFont) throws IOException {
        float w = 0;
        for (Piece p : pieces(s, inPdfFont)) w += p.font() == null ? font.getStringWidth(p.text()) / 1000 * size : layout(p, size).getAdvance();
        return w;
    }

    /** Uses the current fill colour. */
    public static void write(PDPageContentStream c, PDFont font, float size, float x, float y, String s, IntPredicate inPdfFont) throws IOException {
        for (Piece p : pieces(s, inPdfFont)) {
            if (p.font() == null) {
                c.beginText();
                c.setFont(font, size);
                c.newLineAtOffset(x, y);
                c.showText(p.text());
                c.endText();
                x += font.getStringWidth(p.text()) / 1000 * size;
                continue;
            }
            TextLayout l = layout(p, size);
            draw(c, l.getOutline(new AffineTransform(1, 0, 0, -1, x, y)).getPathIterator(null));
            x += l.getAdvance();
        }
    }

    private static void draw(PDPageContentStream c, PathIterator path) throws IOException {
        float[] p = new float[6];
        float x = 0, y = 0;
        boolean any = false;
        for (; !path.isDone(); path.next()) {
            switch (path.currentSegment(p)) {
                case PathIterator.SEG_MOVETO -> c.moveTo(x = p[0], y = p[1]);
                case PathIterator.SEG_LINETO -> c.lineTo(x = p[0], y = p[1]);
                case PathIterator.SEG_QUADTO -> {
                    c.curveTo(x + (p[0] - x) * 2 / 3, y + (p[1] - y) * 2 / 3, p[2] + (p[0] - p[2]) * 2 / 3, p[3] + (p[1] - p[3]) * 2 / 3, p[2], p[3]);
                    x = p[2];
                    y = p[3];
                }
                case PathIterator.SEG_CUBICTO -> {
                    c.curveTo(p[0], p[1], p[2], p[3], p[4], p[5]);
                    x = p[4];
                    y = p[5];
                }
                default -> c.closePath();
            }
            any = true;
        }
        if (any) c.fill();
    }
}
