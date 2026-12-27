package com.vendorgate.docs;

import java.awt.Shape;
import java.awt.geom.PathIterator;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.fontbox.cff.CFFCIDFont;
import org.apache.fontbox.cff.CFFFont;
import org.apache.fontbox.cff.CFFType1Font;
import org.apache.fontbox.ttf.OpenTypeFont;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.fontbox.type1.Type1Font;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType0;
import org.apache.pdfbox.pdmodel.font.PDCIDFontType2;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDTrueTypeFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1CFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;

/**
 * Things in a PDF that are small in the file and gigantic as soon as they are drawn: lists full of empty lists, lines
 * that all cross each other, letters that are made of other letters. The PDF library works through each of them in one
 * go, where nothing can stop it. So they are measured before it gets them.
 */
final class Growth {
    private Growth() {}

    /** How many numbers, names and lists may be in the memory at the same time. Each of them needs about 100 bytes. */
    static final int MOST_PIECES = (int) Math.clamp(Runtime.getRuntime().maxMemory() / 400, 500_000, 5_000_000);

    /** Counts what a text in the language of PDF consists of. */
    static final class Pieces {
        private static final int BETWEEN = 0, PIECE = 1, COMMAND = 2, TEXT = 3, REMARK = 4, PICTURE = 5;

        /** All of them. */
        long all;
        /** The most that ever came before a command. A reader has to keep them all until the command says what they are for. */
        long together;
        private long now;
        private int state, depth, last;
        private boolean escaped;

        /** Whatever comes now has nothing to do with what was before. */
        void next() {
            state = BETWEEN;
            now = depth = last = 0;
            escaped = false;
        }

        void add(byte b) {
            int c = b & 0xFF;
            switch (state) {
                case TEXT -> {
                    if (escaped) escaped = false;
                    else if (c == '\\') escaped = true;
                    else if (c == '(') depth++;
                    else if (c == ')' && --depth == 0) state = BETWEEN;
                }
                case REMARK -> {
                    if (c == '\n' || c == '\r') state = BETWEEN;
                }
                case PICTURE -> {
                    // The dots of a picture stand in the middle of the text, up to the letters "EI".
                    last = last << 8 | c;
                    if (space(c) && (last & 0xFFFF00) == ('E' << 16 | 'I' << 8) && space(last >>> 24)) state = BETWEEN;
                }
                default -> {
                    switch (c) {
                        case 0, '\t', '\n', '\f', '\r', ' ', ')', '>', ']', '}' -> begin(BETWEEN);
                        case '%' -> begin(REMARK);
                        case '(' -> {
                            begin(TEXT);
                            depth = 1;
                            count();
                        }
                        case '[', '<', '{' -> {
                            begin(BETWEEN);
                            count();
                        }
                        case '/' -> {
                            begin(PIECE);
                            count();
                        }
                        default -> {
                            if (state == COMMAND) last = last << 8 | c;
                            else if (state == BETWEEN) {
                                state = c >= '0' && c <= '9' || c == '+' || c == '-' || c == '.' ? PIECE : COMMAND;
                                last = c;
                                if (state == PIECE) count();
                                else all++;
                            }
                        }
                    }
                }
            }
        }

        private static boolean space(int c) {
            return c == ' ' || c == '\n' || c == '\r' || c == '\t';
        }

        private void begin(int next) {
            boolean picture = state == COMMAND && last == ('I' << 8 | 'D');
            if (state == COMMAND) now = 0;
            state = picture ? PICTURE : next;
        }

        private void count() {
            all++;
            together = Math.max(together, ++now);
        }
    }

    /** How many numbers a program for a colour may put aside. In real ones it is hardly ever more than 20. */
    static final int MOST_NUMBERS = 1000;
    /** The largest fonts, with all Chinese letters, have about 20 MB. */
    private static final int MOST_FONT = 40 << 20;

    /**
     * Looks for a few numbers that stand for millions of things, in an entry of a PDF and in everything that is written
     * inside it.
     *
     * @param others gets the entries that are only named here
     */
    static void look(COSBase entry, Consumer<COSObject> others) {
        Limits.check();
        switch (entry) {
            case COSObject other -> others.accept(other);
            case COSArray list -> {
                // A colour that is mixed from more than 32 inks cannot be printed anyway.
                if (list.size() > 1 && COSName.DEVICEN.equals(list.get(0)) && list.getObject(1) instanceof COSArray inks && inks.size() > 32) throw tooManyColours();
                for (int i = 0; i < list.size(); i++) look(list.get(i), others);
            }
            case COSDictionary d -> {
                for (COSBase inside : d.getValues()) look(inside, others);
                // "From letter 0 to letter 2000000000, all are 500 wide."
                if (codes(d.getDictionaryObject(COSName.W), 1) + codes(d.getDictionaryObject(COSName.W2), 3) > MOST_PIECES) throw tooManyLetters();
                colours(d);
                for (COSName table : List.of(COSName.TO_UNICODE, COSName.ENCODING)) letterTable(content(d, table));
                for (COSName file : List.of(COSName.FONT_FILE, COSName.FONT_FILE2, COSName.FONT_FILE3)) new Tables(content(d, file)).measure(file == COSName.FONT_FILE3);
            }
            case null, default -> { }
        }
    }

    private static byte[] content(COSDictionary of, COSName name) {
        if (!(of.getDictionaryObject(name) instanceof COSStream s)) return new byte[0];
        try (InputStream in = s.createInputStream()) {
            byte[] b = in.readNBytes(MOST_FONT + 1);
            if (b.length > MOST_FONT) throw heavy("A font in it is too large");
            return b;
        } catch (Limits.TooHeavy e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            return new byte[0]; // it is broken, and the library cannot read it either
        }
    }

    private static double codes(COSBase widths, int each) {
        double all = 0;
        if (widths instanceof COSArray w) {
            for (int i = 0; i + 1 < w.size(); ) {
                if (w.getObject(i + 1) instanceof COSArray) i += 2;
                else {
                    if (w.getObject(i) instanceof COSNumber from && w.getObject(i + 1) instanceof COSNumber to) all += Math.max(0, to.floatValue() - from.floatValue());
                    i += 2 + each;
                }
            }
        }
        return all;
    }

    /** A function that gives a colour can be asked once for every dot of a page. */
    private static void colours(COSDictionary d) {
        if (d.getDictionaryObject(COSName.FUNCTION) instanceof COSArray several && several.size() > 32) throw tooManyColours();
        switch (d.getInt(COSName.FUNCTION_TYPE, -1)) {
            case 0 -> { // a table. Between its values it looks at two for every number that it gets, and at two for each of those
                if (!(d.getDictionaryObject(COSName.SIZE) instanceof COSArray size)) return;
                double values = 1;
                for (COSBase one : size) if (one instanceof COSNumber v) values *= Math.max(1, v.floatValue());
                if (size.size() > 10 || values > MOST_PIECES) throw tooManyColours();
            }
            case 3 -> { // several others, one after the other
                if (d.getDictionaryObject(COSName.BOUNDS) instanceof COSArray bounds && bounds.size() > 1000) throw tooManyColours();
            }
            default -> { }
        }
    }

    private static final Pattern LETTERS = Pattern.compile("\\s*+<([0-9A-Fa-f\\s]*+)>\\s*+<([0-9A-Fa-f\\s]*+)>\\s*+(?:<([0-9A-Fa-f\\s]*+)>|\\[[^\\]]*+])");

    /**
     * A table that says which letters the codes of a font stand for. "From code 0 to code 2000000000" is one short line
     * in it, and the library writes all of them down.
     */
    private static void letterTable(byte[] table) {
        String s = new String(table, StandardCharsets.ISO_8859_1);
        double all = 0;
        for (int at = -1; (at = s.indexOf("usecmap", at + 1)) >= 0; ) all += 60_000; // another table that comes with the library
        Matcher line = LETTERS.matcher(s);
        for (int at = 0; (at = s.indexOf("beginbfrange", at)) >= 0; ) {
            at += 12;
            while (line.region(at, s.length()).lookingAt()) {
                Limits.check();
                String to = line.group(3) == null ? "" : line.group(3).replaceAll("\\s", "");
                double codes = (double) code(line.group(2)) - code(line.group(1)) + 1;
                // With one byte it begins again and again. With more it ends after 256, except when all are meant.
                if (!to.isEmpty()) all += to.length() <= 2 ? Math.max(0, codes) : to.matches("0+") && codes > 65_535 ? 65_536 : 256;
                at = line.end();
                if (all > MOST_PIECES * 2.0) throw tooManyLetters();
            }
        }
        if (all > MOST_PIECES * 2.0) throw tooManyLetters();
    }

    /** As the library does it: only the last four bytes count. */
    private static int code(String hex) {
        String s = hex.replaceAll("\\s", "");
        int code = 0;
        for (int i = 0; i < s.length(); i++) code = code << 4 | Character.digit(s.charAt(i), 16);
        return s.length() % 2 == 0 ? code : code << 4;
    }

    // ------------------------------------------------------------------ shapes

    private static final int MOST_LINES = 200_000, MOST_STEPS = 20_000_000, MOST_CROSSINGS = MOST_PIECES / 4;

    /**
     * True when these shapes must not be cut with each other. Every place where two lines cross makes new lines, and a
     * star with 40,000 points has several hundred million such places.
     */
    static boolean tangled(List<? extends Shape> shapes) {
        int n = 0;
        for (Shape s : shapes) for (PathIterator i = s.getPathIterator(null); !i.isDone(); i.next()) n++;
        if (n < 400) return false;
        if (n > MOST_LINES) return true;
        // The box around every line
        float[] left = new float[n], right = new float[n], top = new float[n], bottom = new float[n];
        long[] order = new long[n];
        double[] p = new double[6];
        n = 0;
        for (Shape s : shapes) {
            double x = 0, y = 0, x0 = 0, y0 = 0;
            for (PathIterator i = s.getPathIterator(null); !i.isDone(); i.next()) {
                int points = switch (i.currentSegment(p)) {
                    case PathIterator.SEG_MOVETO -> {
                        x0 = x = p[0];
                        y0 = y = p[1];
                        yield 0;
                    }
                    case PathIterator.SEG_QUADTO -> 2;
                    case PathIterator.SEG_CUBICTO -> 3;
                    case PathIterator.SEG_CLOSE -> {
                        p[0] = x0;
                        p[1] = y0;
                        yield 1;
                    }
                    default -> 1;
                };
                if (points == 0) continue;
                double l = x, r = x, t = y, b = y;
                for (int k = 0; k < points; k++) {
                    x = p[2 * k];
                    y = p[2 * k + 1];
                    l = Math.min(l, x);
                    r = Math.max(r, x);
                    t = Math.min(t, y);
                    b = Math.max(b, y);
                }
                left[n] = (float) l;
                right[n] = (float) r;
                top[n] = (float) t;
                bottom[n] = (float) b;
                int bits = Float.floatToIntBits(top[n]);
                order[n] = (long) (bits ^ bits >> 31 & 0x7FFFFFFF) << 32 | n; // sorts numbers below zero correctly, too
                n++;
            }
        }
        Arrays.sort(order, 0, n);
        int steps = 0, crossings = 0;
        for (int a = 0; a < n; a++) {
            int i = (int) order[a];
            for (int b = a + 1; b < n; b++) {
                int j = (int) order[b];
                if (top[j] > bottom[i]) break;
                if (++steps > MOST_STEPS) return true;
                if (left[j] <= right[i] && left[i] <= right[j] && ++crossings > MOST_CROSSINGS) return true;
            }
        }
        return false;
    }

    // ----------------------------------------------------------------- letters

    /** The most complicated real letters, some Chinese ones, have a few thousand. */
    private static final int MOST_IN_A_LETTER = 100_000;
    private static final long MOST_IN_A_FONT = 100_000_000;
    /** Fonts that were looked at. They are forgotten together with their file. */
    private static final Map<COSBase, Boolean> known = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Call this before a font is used. A letter can be made of several others, and each of those again, so that twenty
     * short entries stand for a letter with billions of points.
     */
    static void letters(PDFont font) throws IOException {
        if (font == null || !font.isEmbedded() || known.putIfAbsent(font.getCOSObject(), true) != null) return;
        switch (font) {
            case PDType1Font f when f.getType1Font() != null -> type1(f.getType1Font());
            case PDType1CFont f when f.getCFFType1Font() != null -> cff(f.getCFFType1Font());
            case PDTrueTypeFont f -> trueType(f.getTrueTypeFont());
            case PDType0Font f -> {
                switch (f.getDescendantFont()) {
                    case PDCIDFontType0 d when d.getCFFFont() != null -> cff(d.getCFFFont());
                    case PDCIDFontType2 d -> trueType(d.getTrueTypeFont());
                    default -> { }
                }
            }
            default -> { }
        }
    }

    private static void trueType(TrueTypeFont f) throws IOException {
        if (f == null) return;
        if (f instanceof OpenTypeFont o && o.isPostScript()) {
            if (o.getCFF() != null) cff(o.getCFF().getFont());
            return;
        }
        if (f.getTableMap().get("glyf") == null || f.getIndexToLocation() == null) return;
        byte[] data = f.getTableBytes(f.getTableMap().get("glyf"));
        long[] at = f.getIndexToLocation().getOffsets();
        int[] points = new int[at.length];
        for (int i = 0; i < at.length - 1; i++) {
            Limits.check();
            if (points(data, at, points, i, 0) > MOST_IN_A_LETTER) throw tooMany();
        }
    }

    private static final int WORKING = -1;

    /** @param known the number for every letter that was already counted, where 0 means not yet */
    private static long points(byte[] b, long[] at, int[] known, int letter, int depth) {
        if (letter >= at.length - 1 || at[letter + 1] <= at[letter] || at[letter] < 0 || at[letter] + 10 > b.length || known[letter] == WORKING) return 1;
        if (known[letter] > 0) return known[letter];
        if (depth > 100) throw tooMany();
        known[letter] = WORKING;
        int p = (int) at[letter], parts = (short) two(b, p);
        long n = 1;
        p += 10;
        if (parts >= 0) n += parts == 0 ? 0 : two(b, p + 2 * parts - 2) + 1;
        else {
            int flags;
            do {
                flags = two(b, p);
                n += points(b, at, known, two(b, p + 2), depth + 1);
                // How far each part is moved and stretched stands in between, in a length that depends on these flags.
                p += 4 + ((flags & 1) != 0 ? 4 : 2) + ((flags & 8) != 0 ? 2 : (flags & 0x40) != 0 ? 4 : (flags & 0x80) != 0 ? 8 : 0);
            } while ((flags & 0x20) != 0 && p + 4 <= b.length && n <= MOST_IN_A_LETTER);
        }
        known[letter] = (int) Math.min(n, Integer.MAX_VALUE);
        return n;
    }

    private static int two(byte[] b, int at) {
        return at < 0 || at + 1 >= b.length ? 0 : (b[at] & 0xFF) << 8 | b[at + 1] & 0xFF;
    }

    /**
     * The tables of a font say where to look for the next one, and thousands of them can name the same place. The PDF
     * library reads it every time.
     */
    private static final class Tables {
        private final byte[] b;
        private long left = 5_000_000;

        Tables(byte[] b) {
            this.b = b;
        }

        private void spend(long steps) {
            left -= Math.max(1, steps);
            if (left < 0) throw heavy("A font in it has too many parts");
        }

        private int one(long at) {
            return at < 0 || at >= b.length ? 0 : b[(int) at] & 0xFF;
        }

        private int two(long at) {
            return one(at) << 8 | one(at + 1);
        }

        private int four(long at) {
            return two(at) << 16 | two(at + 2);
        }

        private long unsigned(long at) {
            return Integer.toUnsignedLong(four(at));
        }

        /** @param compact true when it can also be a font without any tables around it */
        void measure(boolean compact) {
            int kind = four(0);
            if (b.length == 0) return;
            if (compact && kind != 0x00010000 && kind != 0x74727565 && kind != 0x4F54544F && kind != 0x74746366) lists(0); // not "true", "OTTO" or "ttcf"
            long start = kind == 0x74746366 ? unsigned(12) : 0;
            for (int i = 0, n = two(start + 4); i < n; i++) {
                spend(1);
                long at = start + 12 + 16L * i, from = unsigned(at + 8);
                switch (four(at)) {
                    case 0x636D6170 -> codes(from); // "cmap"
                    case 0x47535542 -> replacements(from); // "GSUB"
                    case 0x43464620 -> lists(from); // "CFF "
                    case 0x6E616D65 -> { // "name"
                        for (int k = 0, names = two(from + 2); k < names; k++) spend(two(from + 6 + 12L * k + 8) / 8);
                    }
                    default -> { }
                }
            }
        }

        // A compact font consists of lists. Each begins with how many things are in it, how many bytes there are for the
        // place of each, and these places.

        private long place(long list, int i) {
            int each = Math.clamp(one(list + 2), 1, 4);
            return list + 2 + each * (two(list) + 1L) + (unsigned(list + 3 + (long) each * i) >>> 8 * (4 - each));
        }

        private long end(long list) {
            return two(list) == 0 ? list + 2 : place(list, two(list));
        }

        /** Its letters stand in groups, and each group names a list of parts for them. */
        private void lists(long font) {
            long names = font + 4, tops = end(names);
            if (two(names) > 1) throw tooManyLetters(); // there is never more than one font in a PDF
            long groups = value(place(tops, 0), place(tops, 1), 12 << 8 | 36, 0);
            if (groups <= 0) return;
            groups += font;
            for (int i = 0, n = two(groups); i < n; i++) {
                long size = value(place(groups, i), place(groups, i + 1), 18, 1), own = font + value(place(groups, i), place(groups, i + 1), 18, 0), parts = value(own, own + size, 19, 0);
                spend(1 + size + (parts > 0 ? two(own + parts) : 0));
            }
        }

        /**
         * Looks for a command between two places.
         *
         * @param back 0 for the last number before it, 1 for the one before that
         */
        private long value(long from, long to, int command, int back) {
            long last = 0, before = 0;
            for (long at = from; at < Math.min(to, b.length); ) {
                spend(1);
                int c = one(at);
                if (c < 22) {
                    int found = c == 12 ? 12 << 8 | one(at + 1) : c;
                    if (found == command) return back == 0 ? last : before;
                    at += c == 12 ? 2 : 1;
                    continue;
                }
                before = last;
                if (c == 28) last = (short) two(at + 1);
                else if (c == 29) last = four(at + 1);
                else if (c < 247) last = c - 139;
                else last = c < 251 ? (c - 247) * 256 + one(at + 1) + 108 : -(c - 251) * 256 - one(at + 1) - 108;
                if (c == 30) do at++; while (at < b.length && one(at) >> 4 != 15 && (one(at) & 15) != 15); // a number with a point
                at += c == 28 ? 3 : c == 29 ? 5 : c < 247 ? 1 : 2;
            }
            return 0;
        }

        /** Which letter belongs to which number. */
        private void codes(long from) {
            for (int i = 0, n = two(from + 2); i < n; i++) {
                long table = from + unsigned(from + 4 + 8L * i + 4);
                switch (two(table)) {
                    case 4 -> {
                        int twice = two(table + 6);
                        for (int k = 0; k < twice; k += 2) spend(1L + two(table + 14 + k) - two(table + 16 + twice + k));
                    }
                    case 8, 12, 13 -> {
                        long groups = table + (two(table) == 8 ? 8204 : 12), count = unsigned(groups);
                        for (long k = 0, at = groups + 4; k < count && at + 12 <= b.length; k++, at += 12) spend(Math.min(65_536, 1 + unsigned(at + 4) - unsigned(at)));
                    }
                    default -> spend(1000);
                }
            }
        }

        /** Which letters are replaced by others in some languages. */
        private void replacements(long from) {
            long scripts = from + two(from + 4), features = from + two(from + 6), lookups = from + two(from + 8);
            for (int i = 0, n = two(scripts); i < n; i++) {
                long script = scripts + two(scripts + 2 + 6L * i + 4);
                spend(two(script + two(script) + 4));
                for (int k = 0, languages = two(script + 2); k < languages; k++) spend(1L + two(script + two(script + 4 + 6L * k + 4) + 4));
            }
            for (int i = 0, n = two(features); i < n; i++) spend(1L + two(features + two(features + 2 + 6L * i + 4) + 2));
            for (int i = 0, n = lookups == from ? 0 : two(lookups); i < n; i++) {
                long lookup = lookups + two(lookups + 2 + 2L * i);
                for (int k = 0, parts = two(lookup + 4); k < parts; k++) {
                    long part = lookup + two(lookup + 6 + 2L * k);
                    int kind = two(lookup);
                    if (kind == 7) { // it stands somewhere else
                        kind = two(part + 2);
                        part += unsigned(part + 4);
                    }
                    spend(1);
                    if (kind < 1 || kind > 4) continue;
                    long letters = part + two(part + 2);
                    int many = two(letters + 2);
                    if (two(letters) == 1) spend(many);
                    else for (int g = 0; g < many; g++) spend(1L + two(letters + 4 + 6L * g + 2) - two(letters + 4 + 6L * g));
                    if (kind == 1) continue;
                    for (int s = 0, sets = two(part + 4); s < sets; s++) {
                        long set = part + two(part + 6 + 2L * s);
                        int inside = two(set);
                        spend(1L + inside);
                        if (kind == 4) for (int g = 0; g < inside; g++) spend(two(set + two(set + 2 + 2L * g) + 2));
                    }
                }
            }
        }
    }

    private static void type1(Type1Font f) {
        Walk w = new Walk(f.getSubrsArray(), List.of(), true);
        f.getCharStringsDict().values().forEach(w::letter);
    }

    private static void cff(CFFFont f) {
        List<byte[]> all = f.getGlobalSubrIndex() == null ? List.of() : f.getGlobalSubrIndex(), letters = f.getCharStringBytes();
        long left = MOST_IN_A_FONT;
        for (int i = 0; i < letters.size(); i++) {
            Map<String, Object> own = switch (f) {
                case CFFType1Font t -> t.getPrivateDict();
                case CFFCIDFont c -> {
                    int part = c.getFdSelect() == null ? -1 : c.getFdSelect().getFDIndex(i);
                    yield part >= 0 && part < c.getPrivDicts().size() ? c.getPrivDicts().get(part) : Map.of();
                }
                default -> Map.of();
            };
            Walk w = new Walk(own.get("Subrs") instanceof byte[][] s ? Arrays.asList(s) : List.of(), all, false);
            w.leftInFont = left;
            w.letter(letters.get(i));
            left = w.leftInFont;
        }
    }

    /**
     * Goes through a letter in the same way as the PDF library, but only counts. In these fonts, a letter is a small
     * program that can call others, and the library writes all of it down in full length.
     */
    private static final class Walk {
        final List<byte[]> own, shared;
        final boolean old;
        long leftInFont = MOST_IN_A_FONT;
        private int left, stems, pushed;
        private final int[] numbers = new int[256];

        Walk(List<byte[]> own, List<byte[]> shared, boolean old) {
            this.own = own;
            this.shared = shared;
            this.old = old;
        }

        void letter(byte[] code) {
            Limits.check();
            left = MOST_IN_A_LETTER;
            stems = pushed = 0;
            walk(code, 0);
        }

        private void push(int v) {
            numbers[pushed % numbers.length] = v;
            pushed++;
        }

        private int pop() {
            return pushed == 0 ? Integer.MIN_VALUE / 2 : numbers[--pushed % numbers.length];
        }

        private void call(List<byte[]> from, int depth) {
            int i = pop() + (old ? 0 : from.size() < 1240 ? 107 : from.size() < 33900 ? 1131 : 32768);
            if (i >= 0 && i < from.size()) walk(from.get(i), depth + 1);
        }

        private void walk(byte[] c, int depth) {
            if (c == null) return;
            if (depth > 100) throw tooMany();
            for (int i = 0; i < c.length; ) {
                if (--left < 0 || --leftInFont < 0) throw tooMany();
                int b = c[i++] & 0xFF;
                if (b >= 32 && b <= 246) push(b - 139);
                else if (b >= 247 && b <= 254) {
                    int next = i < c.length ? c[i++] & 0xFF : 0;
                    push(b < 251 ? (b - 247) * 256 + next + 108 : -(b - 251) * 256 - next - 108);
                } else if (b == 255) {
                    push(old ? two(c, i) << 16 | two(c, i + 2) : (short) two(c, i));
                    i += 4;
                } else if (b == 28 && !old) {
                    push((short) two(c, i));
                    i += 2;
                } else if (b == 10) call(own, depth);
                else if (b == 29 && !old) call(shared, depth);
                else if (b == 12) {
                    int what = i < c.length ? c[i++] & 0xFF : 0;
                    if (old && what == 16) { // its own number and how many values it takes. The values come back with "pop"
                        pop();
                        pop();
                    } else if (!old || what != 17) pushed = 0;
                } else {
                    if (!old && (b == 1 || b == 3 || b == 18 || b == 23)) stems += pushed / 2;
                    if (!old && (b == 19 || b == 20)) {
                        stems += pushed / 2;
                        i += (stems + 7) / 8;
                    }
                    if (b != 11) pushed = 0; // the end of a called part keeps the numbers
                }
            }
        }
    }

    private static Limits.TooHeavy tooMany() {
        return heavy("A letter in it has too many parts");
    }

    private static Limits.TooHeavy tooManyLetters() {
        return heavy("A font in it has too many letters");
    }

    private static Limits.TooHeavy tooManyColours() {
        return heavy("A colour in it has too many parts");
    }

    static Limits.TooHeavy heavy(String why) {
        return new Limits.TooHeavy(why, true);
    }
}
