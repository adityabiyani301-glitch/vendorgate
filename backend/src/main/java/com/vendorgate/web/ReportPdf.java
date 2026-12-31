package com.vendorgate.web;

import com.vendorgate.docs.AnyScript;
import com.vendorgate.docs.Limits;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import tools.jackson.databind.JsonNode;

/** The downloadable decision report. */
final class ReportPdf implements AutoCloseable {
    private static final float LEFT = 48, RIGHT = 547, BOTTOM = 56;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss").withZone(ZoneId.of("Asia/Kolkata"));
    private static final Color INK = new Color(25, 25, 25), SOFT = new Color(102, 102, 102), BRAND = new Color(0x12, 0x3B, 0x3A);

    private final PDDocument doc = new PDDocument();
    private final PDFont regular = new PDType1Font(FontName.HELVETICA), bold = new PDType1Font(FontName.HELVETICA_BOLD);
    private PDPageContentStream c;
    private float y;

    interface Pages {
        /** One page of a file as a JPEG. */
        byte[] picture(UUID file, int page) throws IOException;
    }

    /** @param sheet every detail with its place, see {@link com.vendorgate.cases.Sheets} */
    static byte[] build(Map<String, Object> detail, Map<String, Object> sheet, Pages pages) throws IOException {
        try (ReportPdf r = new ReportPdf()) {
            return r.draw(detail, sheet, pages);
        }
    }

    /** What a status looks like, in the same colours as on the website. Never without its sign and its word. */
    private static final Color APPROVED = new Color(0x1C7046), REJECTED = new Color(0xA93027), PERSON = new Color(0x96540A), VENDOR = new Color(0x2C5AA8);

    private record Look(String word, Color color, boolean problem) {}

    /** The same words and colours as on the website. */
    private static final Map<String, Look> STATES = Map.of("FRAUD", new Look("FRAUD LIST", new Color(124, 20, 28), true), "WRONG", new Look("WRONG", new Color(210, 31, 33), true), "MISSING", new Look("MISSING", new Color(176, 41, 109), true),
            "CHECK", new Look("LOOK AT IT", new Color(191, 82, 9), true), "RIGHT", new Look("MATCHES", new Color(29, 125, 45), false), "TAKEN", new Look("ELSEWHERE", new Color(37, 110, 200), false),
            "READ", new Look("NOT CHECKED", SOFT, false), "BLANK", new Look("EMPTY", SOFT, false));
    /** More would make the report too large to send. */
    private static final int MOST_PAGES = 30;
    /** Some pages take many seconds to draw. After this long, the rest is left out. */
    private static final long PICTURES_NANOS = 60_000_000_000L;

    @SuppressWarnings("unchecked")
    private void details(Map<String, Object> sheet, Pages pages) throws IOException {
        List<Map<String, Object>> docs = (List<Map<String, Object>>) sheet.getOrDefault("docs", List.of());
        if (docs.isEmpty()) return;
        heading("Every detail on the documents");
        Map<Object, Integer> numbers = new HashMap<>();
        for (Map<String, Object> d : docs) {
            boolean missing = Boolean.TRUE.equals(d.get("missing"));
            y -= 4;
            need(34);
            paragraph(bold, 10.5f, missing ? STATES.get("MISSING").color() : INK, LEFT, d.get("title") + (missing ? ": not in this upload" : "   (" + d.get("fileName") + ", page " + d.get("firstPage") + ")"));
            if (Boolean.TRUE.equals(d.get("blurred"))) paragraph(regular, 9, INK, LEFT, "Too blurred or noisy to read." + (((List<?>) d.get("boxes")).isEmpty() ? "" : " What is listed here may be wrong."));
            int n = 0;
            for (Map<String, Object> b : (List<Map<String, Object>>) d.get("boxes")) {
                Look look = STATES.get(str(b.get("state")));
                if (look.problem()) numbers.put(b.get("key"), ++n);
                need(16);
                write(bold, 7.5f, look.color(), LEFT, (look.problem() ? n + "  " : "") + look.word());
                paragraph(regular, 9, INK, LEFT + 72, b.get("label") + ": " + show(b.get("value")));
                List<String> notes = (List<String>) b.get("notes");
                if (!notes.isEmpty()) paragraph(regular, 8.5f, SOFT, LEFT + 82, String.join(" ", notes));
            }
        }
        int drawn = 0;
        long end = System.nanoTime() + PICTURES_NANOS;
        for (Map<String, Object> d : docs) {
            if (d.get("fileId") == null) continue;
            for (int page = (Integer) d.get("firstPage"); page <= (Integer) d.get("lastPage") && drawn < MOST_PAGES; page++, drawn++) {
                newPage();
                paragraph(bold, 11, INK, LEFT, d.get("title") + ", page " + page + " of " + d.get("fileName"));
                PDImageXObject image;
                try {
                    if (System.nanoTime() > end) throw new IOException("No time left");
                    image = JPEGFactory.createFromByteArray(doc, pages.picture((UUID) d.get("fileId"), page));
                } catch (IOException | Limits.Unreadable | Limits.Busy e) {
                    // The list above is complete without the picture.
                    paragraph(regular, 10, SOFT, LEFT, "This page could not be drawn for the report. Open the file on the page of the case to see it.");
                    continue;
                }
                float scale = Math.min((RIGHT - LEFT) / image.getWidth(), (y - BOTTOM) / image.getHeight()), w = image.getWidth() * scale, h = image.getHeight() * scale, top = y + 6;
                c.drawImage(image, LEFT, top - h, w, h);
                c.setStrokingColor(new Color(200, 200, 200));
                c.addRect(LEFT, top - h, w, h);
                c.stroke();
                for (Map<String, Object> b : (List<Map<String, Object>>) d.get("boxes")) {
                    if (!Integer.valueOf(page).equals(b.get("page")) || !(b.get("box") instanceof double[] at)) continue;
                    Look look = STATES.get(str(b.get("state")));
                    float x0 = LEFT + (float) at[1] * w, y0 = top - (float) at[2] * h, bw = (float) (at[3] - at[1]) * w, bh = (float) (at[2] - at[0]) * h;
                    // White around the line, so it also shows on a dark page.
                    c.setStrokingColor(Color.WHITE);
                    c.setLineWidth(look.problem() ? 3.4f : 1.7f);
                    c.addRect(x0, y0, bw, bh);
                    c.stroke();
                    c.setStrokingColor(look.color());
                    c.setLineWidth(look.problem() ? 1.8f : 0.7f);
                    c.setLineDashPattern(str(b.get("state")).equals("MISSING") ? new float[] {4, 3} : new float[0], 0);
                    c.addRect(x0, y0, bw, bh);
                    c.stroke();
                    c.setLineDashPattern(new float[0], 0);
                    if (numbers.containsKey(b.get("key"))) {
                        c.setNonStrokingColor(look.color());
                        float nx = Boolean.TRUE.equals(b.get("numberBefore")) ? Math.max(LEFT, x0 - 15) : x0 + bw + 3;
                        c.addRect(nx, y0 + bh / 2 - 5.5f, 12, 11);
                        c.fill();
                        String number = String.valueOf(numbers.get(b.get("key")));
                        write(bold, 7.5f, Color.WHITE, nx + 6 - width(bold, 7.5f, number) / 2, y0 + bh / 2 - 2.7f, number);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private byte[] draw(Map<String, Object> d, Map<String, Object> sheet, Pages pages) throws IOException {
        newPage();
        String status = str(d.get("status")), tagline = "Every vendor checked before approval.";
        float height = Logo.draw(c, LEFT, 812, 150);
        write(regular, 9.5f, SOFT, RIGHT - width(regular, 9.5f, tagline), tagline);
        y = 812 - height - 32;
        write(bold, 18, BRAND, LEFT, "Vendor onboarding report");
        y -= 22;
        write(regular, 10, SOFT, LEFT, str(d.get("ref")) + "   |   " + or(d.get("vendorName"), "Name not read yet")
                + "   |   Printed " + TIME.format(new Date().toInstant()) + " IST");
        y -= 34;
        String owner = str(d.get("owner"));
        c.setNonStrokingColor(switch (status) {
            case "APPROVED" -> APPROVED;
            case "REJECTED", "FAILED" -> REJECTED;
            default -> "VENDOR".equals(owner) ? VENDOR : PERSON;
        });
        c.addRect(LEFT, y - 14, RIGHT - LEFT, 34);
        c.fill();
        sign(status, owner, LEFT + 20, y + 4.6f);
        write(bold, 13, Color.WHITE, LEFT + 36, status.equals("PENDING")
                ? "PENDING - " + ("VENDOR".equals(owner) ? "waiting for the vendor" : "needs a person to decide") : status);
        y -= 34;
        paragraph(regular, 10.5f, INK, LEFT, or(d.get("summary"), ""));
        paragraph(regular, 9.5f, SOFT, LEFT, decided(d, status, owner));

        List<Map<String, Object>> runs = (List<Map<String, Object>>) d.get("runs");
        Map<String, Object> run = runs.getFirst();

        heading("Checks and reasons");
        for (String outcome : List.of("REJECT", "REVIEW", "VENDOR_ACTION", "NOTE", "PASS")) {
            for (JsonNode f : (JsonNode) run.get("findings")) {
                if (!f.path("outcome").asString().equals(outcome)) continue;
                String tag = switch (outcome) {
                    case "REJECT" -> "REJECT";
                    case "REVIEW" -> "REVIEW";
                    case "VENDOR_ACTION" -> "VENDOR";
                    case "NOTE" -> "NOTE";
                    default -> "PASS";
                };
                need(40);
                write(bold, 8, switch (outcome) {
                    case "REJECT" -> REJECTED;
                    case "REVIEW" -> PERSON;
                    case "VENDOR_ACTION" -> VENDOR;
                    case "PASS" -> APPROVED;
                    default -> SOFT;
                }, LEFT, tag);
                paragraph(bold, 10, INK, LEFT + 52, f.path("title").asString());
                paragraph(regular, 9.5f, SOFT, LEFT + 52, f.path("explanation").asString());
                for (JsonNode e : f.path("evidence")) {
                    paragraph(regular, 9, INK, LEFT + 62, evidence(e));
                }
                y -= 5;
            }
        }

        heading("Details compared");
        String nothing = Boolean.TRUE.equals(d.get("blurredForm")) ? "(not readable)" : ((List<String>) d.get("missingDocuments")).contains("REGISTRATION_FORM") ? "(no form)" : "(blank)";
        for (Map<String, Object> row : (List<Map<String, Object>>) d.get("comparison")) {
            List<String> parts = new ArrayList<>();
            Map<String, Object> taken = (Map<String, Object>) row.get("taken");
            parts.add("Form: " + (row.get("form") == null ? nothing : str(row.get("form"))) + (Boolean.TRUE.equals(row.get("corrected")) ? " (typed by reviewer)" : "")
                    + (taken == null ? "" : ", taken from the " + taken.get("label") + ": " + taken.get("value")));
            for (Map<String, Object> doc : (List<Map<String, Object>>) row.get("documents")) {
                parts.add(doc.get("label") + ": " + show(doc.get("value")) + ("DIFFERENT".equals(doc.get("match")) ? " (different)" : ""));
            }
            if (row.get("onFile") != null) {
                parts.add("On file: " + show(row.get("onFile")) + (Boolean.TRUE.equals(row.get("changed")) ? " (changed)" : ""));
            }
            need(16);
            write(bold, 9, INK, LEFT, str(row.get("label")));
            paragraph(regular, 9, INK, LEFT + 130, String.join("   |   ", parts));
        }

        heading("Stages");
        for (Map<String, Object> s : (List<Map<String, Object>>) run.get("stages")) {
            need(16);
            write(bold, 9, INK, LEFT, str(s.get("title")));
            paragraph(regular, 9, INK, LEFT + 150, or(s.get("summary"), str(s.get("status")).toLowerCase()));
        }

        heading("Audit trail (times in IST)");
        for (Map<String, Object> a : (List<Map<String, Object>>) d.get("audit")) {
            need(14);
            write(regular, 8.5f, SOFT, LEFT, TIME.format(((Date) a.get("at")).toInstant()));
            paragraph(regular, 8.5f, INK, LEFT + 125, a.get("actor") + ": " + str(a.get("action")).replace('_', ' ').toLowerCase()
                    + (a.get("detail") == null ? "" : " - " + a.get("detail")));
        }
        details(sheet, pages);
        c.close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }

    /** The same signs as on the website, in white around the given middle. */
    private void sign(String status, String owner, float x, float m) throws IOException {
        c.saveGraphicsState();
        c.setStrokingColor(Color.WHITE);
        c.setLineWidth(1.6f);
        c.setLineCapStyle(1);
        c.setLineJoinStyle(1);
        switch (status) {
            case "APPROVED" -> line(x - 6.5f, m - 0.3f, x - 2, m - 4.8f, x + 6.5f, m + 4.6f);
            case "REJECTED" -> {
                Logo.circle(c, x, m, 7);
                line(x - 2.6f, m - 2.6f, x + 2.6f, m + 2.6f);
                line(x - 2.6f, m + 2.6f, x + 2.6f, m - 2.6f);
            }
            case "FAILED" -> {
                line(x - 7, m - 5.6f, x + 7, m - 5.6f, x, m + 6.6f, x - 7, m - 5.6f);
                line(x, m + 2, x, m - 1.2f);
                line(x, m - 3.4f, x, m - 3.4f);
            }
            default -> {
                if (status.equals("PENDING") && !"VENDOR".equals(owner)) {
                    Logo.circle(c, x, m + 3.4f, 3);
                    c.moveTo(x - 6, m - 6.4f);
                    c.curveTo(x - 6, m + 0.6f, x + 6, m + 0.6f, x + 6, m - 6.4f);
                } else {
                    Logo.circle(c, x, m, 7);
                    line(x, m + 3.8f, x, m, x + 2.8f, m - 1.6f);
                }
            }
        }
        c.stroke();
        c.restoreGraphicsState();
    }

    private void line(float... points) throws IOException {
        c.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) c.lineTo(points[i], points[i + 1]);
    }

    /** One line of a finding. With a vendor on the fraud list, both sides and what comparing them gave. */
    private static String evidence(JsonNode e) {
        String here = e.path("value").asString(""), listed = e.path("listed").asString(""), match = e.path("match").asString(""), note = e.path("note").asString("");
        if (listed.isEmpty() && match.isEmpty()) return e.path("source").asString("") + ": " + show(here.isEmpty() ? null : here) + (note.isEmpty() ? "" : "   (" + note + ")");
        String result = switch (match) {
            case "SAME" -> "   THE SAME";
            case "ALMOST" -> "   ALMOST THE SAME";
            case "COMMON" -> "   (the same, but many vendors have that)";
            default -> "";
        };
        return e.path("source").asString("") + ": " + show(here.isEmpty() ? null : here) + "   |   on the fraud list: " + show(listed.isEmpty() ? null : listed) + result + (note.isEmpty() ? "" : "   (" + note + ")");
    }

    private static String show(Object v) {
        return v == null ? "(blank)" : str(v);
    }

    private void heading(String s) throws IOException {
        y -= 12;
        need(50);
        write(bold, 12, INK, LEFT, s);
        y -= 7;
        c.setStrokingColor(new Color(215, 215, 215));
        c.moveTo(LEFT, y);
        c.lineTo(RIGHT, y);
        c.stroke();
        y -= 16;
    }

    /** Writes wrapped text from the given left edge and moves down past it. */
    private void paragraph(PDFont font, float size, Color color, float x, String s) throws IOException {
        for (String line : wrap(font, size, RIGHT - x, clean(s))) {
            need(size + 4);
            write(font, size, color, x, line);
            y -= size + 4;
        }
    }

    /** More than ever fit on one line. */
    private static final int MOST_LETTERS = 300;

    private List<String> wrap(PDFont font, float size, float width, String s) throws IOException {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            while (word.length() > MOST_LETTERS || width(font, size, word) > width) { // a single very long word
                int cut = 1, most = Math.min(word.length(), MOST_LETTERS);
                while (cut < most) {
                    int half = (cut + most + 1) / 2;
                    if (width(font, size, word.substring(0, half)) <= width) cut = half;
                    else most = half - 1;
                }
                // Never between the two halves of a letter
                if (cut > 1 && Character.isHighSurrogate(word.charAt(cut - 1))) cut--;
                if (!line.isEmpty()) lines.add(line.toString());
                line.setLength(0);
                lines.add(word.substring(0, cut));
                word = word.substring(cut);
            }
            String next = line.isEmpty() ? word : line + " " + word;
            if (width(font, size, next) > width) {
                lines.add(line.toString());
                line = new StringBuilder(word);
            } else {
                line = new StringBuilder(next);
            }
        }
        lines.add(line.toString());
        return lines;
    }

    private static float width(PDFont f, float size, String s) throws IOException {
        return AnyScript.width(f, size, s, ReportPdf::basic);
    }

    private static boolean basic(int cp) {
        return cp >= 0x20 && cp <= 0x7E;
    }

    private void write(PDFont font, float size, Color color, float x, String s) throws IOException {
        write(font, size, color, x, y, s);
    }

    private void write(PDFont font, float size, Color color, float x, float at, String s) throws IOException {
        c.setNonStrokingColor(color);
        AnyScript.write(c, font, size, x, at, clean(s), ReportPdf::basic);
    }

    private void need(float space) throws IOException {
        if (y - space < BOTTOM) newPage();
    }

    private void newPage() throws IOException {
        if (c != null) c.close();
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        c = new PDPageContentStream(doc, page);
        y = 790;
    }

    /** The built-in PDF fonts only know basic Latin letters. Others are drawn, or become "?" if this computer has no font for them. */
    private static String clean(String s) {
        return s.replace('\u2013', '-').replace('\u2014', '-').replace('\u2018', '\'').replace('\u2019', '\'')
                .replace('\u201c', '"').replace('\u201d', '"').replaceAll("\\s+", " ").codePoints()
                .map(cp -> basic(cp) || cp == 0x200C || cp == 0x200D || AnyScript.canWrite(cp) ? cp : '?')
                .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
    }

    /** The same words as on the page of the case. */
    private static String decided(Map<String, Object> d, String status, String owner) {
        if (status.equals("APPROVED") || status.equals("REJECTED")) {
            String who = or(d.get("decidedBy"), "Rules");
            return "Decided by " + (who.equals("Rules") ? "the fixed rules" : who) + ".";
        }
        return "Not decided yet." + (status.equals("PROCESSING") ? "" : "VENDOR".equals(owner) ? " The fixed rules asked the vendor."
                : " A person has to look at it" + (d.get("reminders") == null ? "." : ", and the vendor was asked for something as well."));
    }

    private static String str(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String or(Object o, String fallback) {
        return o == null || o.toString().isBlank() ? fallback : o.toString();
    }

    @Override
    public void close() throws IOException {
        doc.close();
    }
}
