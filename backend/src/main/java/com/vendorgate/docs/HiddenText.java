package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

/**
 * Finds text that is inside a PDF but that nobody can see: white on white, invisible, under a picture, or under other
 * letters. It draws every page with and without its text. Where both look the same, the text is not visible.
 */
final class HiddenText {
    private HiddenText() {}

    /**
     * @param runs   hidden letters and digits that belong together, without spaces
     * @param mostly true when nearly all text is hidden. That is normal for a scan with searchable text behind it
     */
    record Page(List<String> runs, boolean mostly) {
        /** Hidden pieces long enough to be a tax or account number. */
        List<String> numbers() {
            return runs.stream().filter(HiddenText::isNumber).toList();
        }
    }

    private static final int DPI = 110;

    static boolean isNumber(String s) {
        return s.length() >= 8 && s.chars().filter(Character::isDigit).count() >= 4;
    }

    static List<Page> find(byte[] pdf) throws IOException {
        List<Page> out = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFRenderer all = new PDFRenderer(doc), without = new WithoutText(doc);
            for (int i = 0; i < doc.getNumberOfPages(); i++) {
                Glyphs g = new Glyphs();
                g.setStartPage(i + 1);
                g.setEndPage(i + 1);
                g.getText(doc);
                if (g.seen.isEmpty()) {
                    out.add(new Page(List.of(), false));
                    continue;
                }
                out.add(compare(g.seen, all.renderImageWithDPI(i, DPI, ImageType.GRAY), without.renderImageWithDPI(i, DPI, ImageType.GRAY)));
            }
        }
        return out;
    }

    private static Page compare(List<TextPosition> glyphs, BufferedImage page, BufferedImage bare) {
        List<String> runs = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        int hidden = 0;
        boolean different = false;
        for (int i = 0; i < glyphs.size(); i++) {
            TextPosition t = glyphs.get(i);
            Cover cover = cover(glyphs, i);
            boolean seen = visible(t, page, bare);
            if (seen && cover == Cover.NONE) {
                if (different) runs.add(run.toString());
                run.setLength(0);
                different = false;
            } else {
                // The same letter twice in one place is only a way to print in bold, unless its neighbours were changed.
                if (!seen || cover == Cover.OTHER_LETTER) {
                    hidden++;
                    different = true;
                }
                run.append(Digits.plain(t.getUnicode()).toUpperCase().replaceAll("[^\\p{L}\\p{N}]", ""));
            }
        }
        if (different) runs.add(run.toString());
        return new Page(runs, hidden > glyphs.size() * 0.8);
    }

    private static boolean visible(TextPosition t, BufferedImage page, BufferedImage bare) {
        float s = DPI / 72f;
        int x0 = Math.clamp((int) (t.getXDirAdj() * s) - 1, 0, page.getWidth()), x1 = Math.clamp((int) ((t.getXDirAdj() + t.getWidthDirAdj()) * s) + 2, x0, page.getWidth());
        int y0 = Math.clamp((int) ((t.getYDirAdj() - t.getHeightDir()) * s) - 2, 0, page.getHeight()), y1 = Math.clamp((int) (t.getYDirAdj() * s) + 2, y0, page.getHeight());
        // Sideways text and text outside the page are left alone, because the place cannot be compared.
        if (t.getDir() != 0 || x0 == x1 || y0 == y1) return true;
        Raster a = page.getRaster(), b = bare.getRaster();
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) if (Math.abs(a.getSample(x, y, 0) - b.getSample(x, y, 0)) > 20) return true;
        return false;
    }

    private enum Cover { NONE, SAME_LETTER, OTHER_LETTER }

    /** Whether a letter was drawn later in the same place. */
    private static Cover cover(List<TextPosition> glyphs, int i) {
        TextPosition t = glyphs.get(i);
        if (!plain(t)) return Cover.NONE;
        Cover found = Cover.NONE;
        for (int j = i + 1; j < glyphs.size(); j++) {
            TextPosition o = glyphs.get(j);
            if (!plain(o)) continue;
            float w = Math.min(t.getXDirAdj() + t.getWidthDirAdj(), o.getXDirAdj() + o.getWidthDirAdj()) - Math.max(t.getXDirAdj(), o.getXDirAdj());
            float h = Math.min(t.getYDirAdj(), o.getYDirAdj()) - Math.max(t.getYDirAdj() - t.getHeightDir(), o.getYDirAdj() - o.getHeightDir());
            if (w > 0.6 * Math.min(t.getWidthDirAdj(), o.getWidthDirAdj()) && h > 0.6 * Math.min(t.getHeightDir(), o.getHeightDir())) {
                if (!o.getUnicode().equals(t.getUnicode())) return Cover.OTHER_LETTER;
                found = Cover.SAME_LETTER;
            }
        }
        return found;
    }

    /** Signs of other alphabets, such as Hindi vowels, belong on top of each other. */
    private static boolean plain(TextPosition t) {
        return t.getUnicode() != null && t.getUnicode().matches("[A-Za-z0-9]");
    }

    /** Every letter in the order in which it was drawn. */
    private static final class Glyphs extends PDFTextStripper {
        final List<TextPosition> seen = new ArrayList<>();

        @Override
        protected void processTextPosition(TextPosition t) {
            if (t.getUnicode() != null && !t.getUnicode().isBlank()) seen.add(t);
        }
    }

    private static final class WithoutText extends PDFRenderer {
        WithoutText(PDDocument doc) {
            super(doc);
        }

        @Override
        protected PageDrawer createPageDrawer(PageDrawerParameters p) throws IOException {
            return new PageDrawer(p) {
                @Override
                protected void showGlyph(Matrix m, PDFont font, int code, Vector v) {
                    // nothing is drawn
                }
            };
        }
    }
}
