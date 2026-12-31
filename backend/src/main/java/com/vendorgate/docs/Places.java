package com.vendorgate.docs;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.text.TextPosition;

/** Finds where a value is printed on a page that contains real text. Places are parts of the page, from 0 to 1: top, left, bottom, right. */
public final class Places {

    /** @param plain only its letters and digits, in small letters */
    private record Glyph(String text, String plain, double x0, double y0, double x1, double y1, double base, double size) {}

    /** Letters that stand together, without a wide gap between them. */
    private record Piece(String text, List<Glyph> glyphs) {}

    /** A label and what stands beside it. */
    public record Pair(String label, String value, double[] box) {}

    private final List<List<Piece>> lines = new ArrayList<>();
    /** "+49" and "(040)" begin with a sign that is not searched for. */
    private final List<Glyph> signs = new ArrayList<>();
    private float width = 1, height = 1;

    /** Null for a page without text, such as a scan. */
    public static Places of(byte[] pdf, int page) throws IOException {
        return SafePdf.open(pdf, doc -> {
            if (page < 1 || page > doc.getNumberOfPages() || !TextReader.hasText(doc, page)) return null;
            Places p = new Places();
            List<Glyph> all = new ArrayList<>();
            new SafePdf.Text(page) {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition t : positions) {
                        if (t.getUnicode() == null || t.getUnicode().isBlank()) continue;
                        double h = Math.max(t.getHeightDir(), t.getFontSizeInPt() * 0.7);
                        all.add(new Glyph(t.getUnicode(), plain(t.getUnicode()), t.getXDirAdj(), t.getYDirAdj() - h, t.getXDirAdj() + t.getWidthDirAdj(), t.getYDirAdj() + h * 0.25, t.getYDirAdj(), Math.max(4, t.getFontSizeInPt())));
                        p.width = t.getPageWidth();
                        p.height = t.getPageHeight();
                    }
                }
            }.getText(doc);
            p.arrange(all);
            return p;
        });
    }

    /** About how many bytes this takes in the memory. */
    public long size() {
        long letters = signs.size();
        for (List<Piece> line : lines) for (Piece piece : line) letters += piece.glyphs().size();
        return 500 + letters * 180;
    }

    private void arrange(List<Glyph> all) {
        all.stream().filter(g -> "+(".contains(g.text())).forEach(signs::add);
        all.sort(Comparator.comparingDouble(Glyph::base));
        List<List<Glyph>> rows = new ArrayList<>();
        for (Glyph g : all) {
            if (rows.isEmpty() || g.base() - rows.getLast().getLast().base() > 2.5) rows.add(new ArrayList<>());
            rows.getLast().add(g);
        }
        for (List<Glyph> row : rows) {
            row.sort(Comparator.comparingDouble(Glyph::x0));
            List<Piece> pieces = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            List<Glyph> part = new ArrayList<>();
            for (Glyph g : row) {
                double gap = part.isEmpty() ? 0 : g.x0() - part.getLast().x1();
                if (gap > g.size() * 0.75) {
                    pieces.add(new Piece(text.toString(), part));
                    text = new StringBuilder();
                    part = new ArrayList<>();
                } else if (gap > g.size() * 0.15) text.append(' ');
                text.append(g.text());
                part.add(g);
            }
            pieces.add(new Piece(text.toString(), part));
            lines.add(pieces);
        }
    }

    private static String plain(String s) {
        return Digits.plain(s).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }

    /**
     * The value of one of the usual details.
     *
     * @param value what was read, or null for an empty box. Then the place beside its label is returned.
     * @param near  about where AI saw it, or null. The same words can stand on a page several times.
     * @return null when it is not on this page
     */
    public double[] find(DocType type, String field, String value, double[] near) {
        int line = -1;
        double after = 0;
        for (String label : TextReader.labels(type, field)) {
            for (int i = 0; i < lines.size() && line < 0; i++) {
                String first = lines.get(i).getFirst().text().toLowerCase(Locale.ROOT);
                if (!first.startsWith(label) || first.length() > label.length() && Character.isLetterOrDigit(first.charAt(label.length()))) continue;
                line = i;
                after = lines.get(i).getFirst().glyphs().getLast().x1();
            }
        }
        if (value == null || value.isBlank()) {
            if (line < 0) return null;
            Glyph g = lines.get(line).getFirst().glyphs().getFirst();
            double left = Math.max(after + 6, column());
            return box(left, g.y0() - 2, Math.max(left + 60, width - 55), g.y1() + 2);
        }
        String wanted = plain(value);
        if (wanted.isEmpty()) return null;
        if (near != null) return find(value, near);
        if (line >= 0) {
            // "[X] New vendor": the cross belongs to it, and the same words may stand beside an empty box.
            List<double[]> there = search(List.of(lines.get(line)), "x" + wanted, 7);
            if (there.isEmpty()) there = search(lines.subList(line, Math.min(lines.size(), line + 3)), wanted, 3);
            if (!there.isEmpty()) return there.getFirst();
        }
        List<double[]> all = search(lines, wanted, 3);
        return all.isEmpty() ? null : all.getFirst();
    }

    /** Further away than this part of the page, it is another place with the same words. */
    private static final double SAME_PLACE = 0.08;

    /** Any text that stands about where AI saw it, or null. */
    public double[] find(String value, double[] near) {
        String wanted = value == null ? "" : plain(value);
        if (wanted.isEmpty()) return null;
        return search(lines, wanted, 3).stream().min(Comparator.comparingDouble(b -> apart(b, near))).filter(b -> apart(b, near) < SAME_PLACE).orElse(null);
    }

    private static double apart(double[] a, double[] b) {
        return Math.abs(a[0] + a[2] - b[0] - b[2]) / 2 + Math.abs(a[1] - b[1]) / 4;
    }

    /** Longer texts are not searched for, and "1" can be on a page a thousand times. */
    private static final int MOST = 400;

    private List<double[]> search(List<List<Piece>> where, String wanted, double before) {
        List<double[]> out = new ArrayList<>();
        if (wanted.length() > MOST) return out;
        StringBuilder text = new StringBuilder();
        List<Glyph> at = new ArrayList<>();
        for (List<Piece> line : where) {
            for (Piece piece : line) {
                for (Glyph g : piece.glyphs()) {
                    text.append(g.plain());
                    for (int n = 0; n < g.plain().length(); n++) at.add(g);
                }
            }
        }
        for (int i = text.indexOf(wanted); i >= 0 && out.size() < MOST; i = text.indexOf(wanted, i + 1)) {
            double x0 = 1e9, y0 = 1e9, x1 = 0, y1 = 0;
            for (Glyph g : at.subList(i, i + wanted.length())) {
                x0 = Math.min(x0, g.x0());
                y0 = Math.min(y0, g.y0());
                x1 = Math.max(x1, g.x1());
                y1 = Math.max(y1, g.y1());
            }
            Glyph first = at.get(i);
            double start = x0;
            for (Glyph g : signs) if (Math.abs(g.base() - first.base()) < 2 && g.x1() <= start + 1 && g.x1() > start - 4) x0 = Math.min(x0, g.x0());
            out.add(box(x0 - before, y0 - 2, x1 + 3, y1 + 2));
        }
        return out;
    }

    /** Where most values start, so an empty box is drawn in the same column. */
    private double column() {
        Map<Long, Integer> starts = new HashMap<>();
        for (List<Piece> line : lines) if (line.size() > 1) starts.merge(Math.round(line.get(1).glyphs().getFirst().x0()), 1, Integer::sum);
        return starts.entrySet().stream().max(Map.Entry.comparingByValue()).filter(e -> e.getValue() > 1).map(e -> (double) e.getKey() - 3).orElse(0.0);
    }

    private double[] box(double x0, double y0, double x1, double y1) {
        return new double[] {part(y0, height), part(x0, width), part(y1, height), part(x1, width)};
    }

    private static double part(double v, double all) {
        return Math.round(Math.clamp(v / all, 0, 1) * 10000) / 10000.0;
    }

    /** The space above the label of the signature or stamp on our own form. */
    public double[] mark(String field) {
        for (List<Piece> line : lines) {
            for (Piece piece : line) {
                if (!piece.text().toLowerCase(Locale.ROOT).startsWith(field.equals("signed") ? "authorised signature" : "company stamp")) continue;
                Glyph g = piece.glyphs().getFirst();
                return box(g.x0() - 2, g.base() - 66, g.x0() + 182, g.base() - 11);
            }
        }
        return null;
    }

    /** The sentence that says the details are true, with its box. */
    public double[] declaration() {
        for (List<Piece> line : lines) {
            String text = String.join(" ", line.stream().map(Piece::text).toList());
            if (text.toLowerCase(Locale.ROOT).contains("i declare")) {
                Glyph a = line.getFirst().glyphs().getFirst(), b = line.getLast().glyphs().getLast();
                return box(a.x0() - 3, a.y0() - 2, b.x1() + 3, a.y1() + 2);
            }
        }
        return null;
    }

    public static final String BY_TEXT = "PDF text";

    /**
     * The details that nobody asked for, from the text of pages in one of our own layouts. AI does not have to look at these.
     *
     * @return null when there are none
     */
    public static Look look(String fileName, byte[] pdf, List<DocRead> docs) throws IOException {
        return look(fileName, page -> of(pdf, page), docs);
    }

    /** Gives the text of a page, or null when it has none. */
    public interface Pages {
        Places of(int page) throws IOException;
    }

    public static Look look(String fileName, Pages pages, List<DocRead> docs) throws IOException {
        List<Detail> out = new ArrayList<>();
        for (DocRead d : docs) {
            if (d.type() == DocType.OTHER || !d.fileName().equals(fileName)) continue;
            Places p = pages.of(d.page());
            if (p == null) continue;
            for (Pair x : p.others(d.type())) out.add(new Detail(d.page(), x.label(), null, x.value(), null, "DOCUMENT", "clear", x.box()));
        }
        return out.isEmpty() ? null : new Look(fileName, out, List.of(), BY_TEXT);
    }

    /** Lines with a label and a value that are not one of the usual details. */
    public List<Pair> others(DocType type) {
        List<Pair> out = new ArrayList<>();
        for (List<Piece> line : lines) {
            String first = line.getFirst().text().strip();
            if (line.size() < 2 || TextReader.isLabel(type, first) || first.length() > 60 || first.matches("(?i)authorised signature.*|date|pay|page \\d.*|[\\W\\d]+")) continue;
            List<Glyph> value = line.subList(1, line.size()).stream().flatMap(p -> p.glyphs().stream()).toList();
            String text = Clean.text(String.join(" ", line.subList(1, line.size()).stream().map(Piece::text).toList()), 1000).strip();
            Glyph a = value.getFirst(), b = value.getLast();
            out.add(new Pair(first.replaceFirst("\\s*:$", ""), text, box(a.x0() - 3, a.y0() - 2, b.x1() + 3, a.y1() + 2)));
        }
        return out;
    }
}
