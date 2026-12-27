package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.text.TextPosition;

/**
 * Finds text that is inside a PDF but that nobody can see: white on white, invisible, under a picture, or under other
 * letters. It draws every page with and without its text. Where both look the same, the text is not visible.
 */
public final class HiddenText {
    private HiddenText() {}

    /** The name under which whole hidden words are kept, like any other detail of a document. */
    public static final String FIELD = "hiddenText";
    /** Behind the number of a page, when AI did not find the document there that the stored text speaks of. */
    public static final String NOT_THERE = " (AI sees something else on it than what is stored in the file)";

    /**
     * @param runs    hidden letters and digits that belong together, without spaces
     * @param mostly  true when nearly all text is hidden. That is normal for a scan with searchable text behind it
     * @param crowded true when there are more letters than fit on a page, so not all of them were looked at
     * @param faked   true when the page shows something else than what is stored in the file
     */
    record Page(List<String> runs, boolean mostly, boolean crowded, boolean faked) {
        /** Whole hidden words. Behind a scan they are normal, and one or two letters are often printed over each other. */
        List<String> words() {
            return mostly ? List.of() : runs.stream().filter(r -> r.length() >= 10).toList();
        }

        /** Hidden pieces long enough to be a tax or account number. */
        List<String> numbers() {
            return runs.stream().filter(HiddenText::isNumber).toList();
        }

        /** True when the text of this page must not be trusted before somebody has looked at the page itself. */
        boolean matters() {
            return crowded || faked || !numbers().isEmpty();
        }

        /** In words, behind the number of the page. */
        String why() {
            return faked && numbers().isEmpty() ? " (it may show something else than what is stored in the file)" : " (it holds text that cannot be seen)";
        }
    }

    private static final int DPI = 110;

    static boolean isNumber(String s) {
        return s.length() >= 8 && s.chars().filter(Character::isDigit).count() >= 4;
    }

    static List<Page> find(byte[] pdf) throws IOException {
        return find(pdf, Set.of());
    }

    /** @param byText the pages that are read without AI. There, everything has to look like what is stored. */
    static List<Page> find(byte[] pdf, Set<Integer> byText) throws IOException {
        return SafePdf.open(pdf, doc -> {
            List<Page> out = new ArrayList<>();
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                Glyphs g = new Glyphs(i);
                g.getText(doc);
                if (g.seen.isEmpty()) {
                    out.add(new Page(List.of(), false, false, false));
                    continue;
                }
                SafePdf.Drawn page = SafePdf.draw(doc, i, DPI, ImageType.GRAY), bare = SafePdf.draw(doc, i, DPI, ImageType.GRAY, false);
                boolean faked = byText.contains(i) && !g.tooMany() && (g.spoken || FalseLetters.on(g.seen, page.image(), bare.image(), page.scale()));
                out.add(compare(g, page.image(), bare.image(), page.scale(), faked));
            }
            return out;
        });
    }

    private static Page compare(Glyphs all, BufferedImage page, BufferedImage bare, float scale, boolean faked) {
        List<TextPosition> glyphs = all.seen;
        Covers covers = new Covers(glyphs);
        List<String> runs = new ArrayList<>();
        StringBuilder run = new StringBuilder();
        int hidden = 0;
        boolean different = false;
        for (int i = 0; i < glyphs.size(); i++) {
            Limits.check();
            TextPosition t = glyphs.get(i);
            Cover cover = covers.of(i);
            boolean seen = visible(t, page, bare, scale);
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
        return new Page(runs, hidden > glyphs.size() * 0.8, all.tooMany(), faked);
    }

    private static boolean visible(TextPosition t, BufferedImage page, BufferedImage bare, float s) {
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
    private static final class Covers {
        /** Left, right, top and bottom of every letter from A to Z and every digit. */
        private final float[] x0, x1, y0, y1;
        /** Zero for everything else. Signs of other alphabets, such as Hindi vowels, belong on top of each other. */
        private final char[] letter;

        Covers(List<TextPosition> glyphs) {
            int n = glyphs.size();
            x0 = new float[n];
            x1 = new float[n];
            y0 = new float[n];
            y1 = new float[n];
            letter = new char[n];
            for (int i = 0; i < n; i++) {
                TextPosition t = glyphs.get(i);
                x0[i] = t.getXDirAdj();
                x1[i] = x0[i] + t.getWidthDirAdj();
                y1[i] = t.getYDirAdj();
                y0[i] = y1[i] - t.getHeightDir();
                char c = t.getUnicode().charAt(0);
                if (t.getUnicode().length() == 1 && (c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z')) letter[i] = c;
            }
        }

        Cover of(int i) {
            if (letter[i] == 0) return Cover.NONE;
            Cover found = Cover.NONE;
            for (int j = i + 1; j < letter.length; j++) {
                if (letter[j] == 0) continue;
                float w = Math.min(x1[i], x1[j]) - Math.max(x0[i], x0[j]), h = Math.min(y1[i], y1[j]) - Math.max(y0[i], y0[j]);
                if (w > 0.6 * Math.min(x1[i] - x0[i], x1[j] - x0[j]) && h > 0.6 * Math.min(y1[i] - y0[i], y1[j] - y0[j])) {
                    if (letter[j] != letter[i]) return Cover.OTHER_LETTER;
                    found = Cover.SAME_LETTER;
                }
            }
            return found;
        }
    }

    /** Every letter in the order in which it was drawn. */
    private static final class Glyphs extends SafePdf.Text {
        final List<TextPosition> seen = new ArrayList<>();

        Glyphs(int page) {
            super(page);
        }

        @Override
        void letter(TextPosition t) {
            if (t.getUnicode() != null && !t.getUnicode().isBlank()) seen.add(t);
        }
    }
}
