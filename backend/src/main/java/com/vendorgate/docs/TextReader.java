package com.vendorgate.docs;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/**
 * Reads PDFs that contain real text, without AI. It is exact, instant and free, so it always runs
 * first. Pages that are only pictures are reported back as unread.
 */
public final class TextReader {
    private TextReader() {}

    /**
     * @param complete  false when a form was found but its layout was not understood
     * @param pageTexts all text of every page, empty for a picture
     */
    public record Result(List<DocRead> docs, List<Integer> picturePages, List<String> notes, int pages, boolean complete, List<String> pageTexts) {}

    /** Who read a document when no AI looked at it. */
    public static final String READ_BY = "PDF text";

    private static final Pattern TICKED = Pattern.compile("\\[\\s*[Xx]\\s*]\\s*([^\\[]+)");
    private static final int RENDER_DPI = 100;
    private static final List<String> IDS = List.of("pan", "gstin", "accountNumber", "ifsc", "taxNumber", "bankCode");

    private static final Map<DocType, Map<String, String>> LABELS = Map.of(
            DocType.REGISTRATION_FORM, ordered(
                    "request type", "requestType", "legal name of business", "legalName", "legal name", "legalName",
                    "trading name", "tradeName", "trade name", "tradeName", "business type", "entityType",
                    "registered address", "address", "state", "state", "pan", "pan", "gstin", "gstin",
                    "msme registered", "msme", "contact person", "contactName", "email", "email", "phone", "phone",
                    "bank name", "bankName", "account holder name", "accountHolder", "account number", "accountNumber",
                    "ifsc code", "ifsc", "date", "date", "country", "country", "tax number", "taxNumber", "ein", "taxNumber",
                    "vat number", "taxNumber", "bank code", "bankCode", "routing number", "bankCode", "swift", "bankCode"),
            DocType.GST_CERTIFICATE, ordered(
                    "registration number (gstin)", "gstin", "registration number", "gstin", "gstin", "gstin",
                    "legal name", "legalName", "trade name, if any", "tradeName", "trade name", "tradeName",
                    "constitution of business", "entityType", "principal place of business", "address",
                    "state of registration", "state"),
            DocType.PAN_CARD, ordered("permanent account number", "pan", "name", "legalName"),
            DocType.BANK_PROOF, ordered(
                    "account holder", "accountHolder", "customer name", "accountHolder", "account name", "accountHolder",
                    "account no.", "accountNumber", "account number", "accountNumber", "account no", "accountNumber",
                    "ifsc code", "ifsc", "ifsc", "ifsc"));

    public static Result read(String fileName, byte[] pdf) throws IOException {
        List<DocRead> docs = new ArrayList<>();
        List<Integer> pictures = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        boolean complete = true;
        List<String> pageTexts = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            for (int i = 1; i <= doc.getNumberOfPages(); i++) {
                LabelFinder finder = new LabelFinder();
                finder.setSortByPosition(true);
                finder.setStartPage(i);
                finder.setEndPage(i);
                String text = finder.getText(doc);
                pageTexts.add(text);
                if (text.strip().length() < 40) {
                    BufferedImage page = renderer.renderImageWithDPI(i - 1, 60, ImageType.GRAY);
                    if (inkShare(page, 0, 0, page.getWidth(), page.getHeight()) < 0.001) {
                        notes.add("Page " + i + " of " + fileName + " is blank and was skipped.");
                    } else {
                        pictures.add(i);
                    }
                    continue;
                }
                DocType type = classify(text);
                if (type == DocType.OTHER) {
                    docs.add(new DocRead(type, fileName, i, Map.of(), "good", "a page titled \"" + firstLine(text) + "\"", READ_BY));
                    continue;
                }
                Map<String, String> fields = new LinkedHashMap<>();
                int seen = readLabels(text, LABELS.get(type), fields);
                if (type == DocType.BANK_PROOF && !fields.containsKey("bankName")) letterhead(text).ifPresent(name -> fields.put("bankName", name));
                if (type == DocType.REGISTRATION_FORM) {
                    ticked(fields, "requestType");
                    ticked(fields, "entityType");
                    ticked(fields, "msme");
                    Matcher declared = Pattern.compile("\\[\\s*([Xx]?)\\s*]\\s*I declare", Pattern.CASE_INSENSITIVE).matcher(text);
                    fields.put("declaration", declared.find() && !declared.group(1).isEmpty() ? "yes" : "no");
                    BufferedImage page = renderer.renderImageWithDPI(i - 1, RENDER_DPI, ImageType.GRAY);
                    fields.put("signed", hasInkAbove(page, finder.signature) ? "yes" : "no");
                    fields.put("stamped", hasInkAbove(page, finder.stamp) ? "yes" : "no");
                    if (seen < 12 || finder.signature == null) complete = false;
                } else if (seen < 2) {
                    complete = false;
                }
                docs.add(new DocRead(type, fileName, i, fields, "good", null, READ_BY));
            }
            return new Result(docs, pictures, notes, doc.getNumberOfPages(), complete, pageTexts);
        }
    }

    /** The labels that one of the usual details can have on a page, in small letters. */
    static List<String> labels(DocType type, String field) {
        return LABELS.getOrDefault(type, Map.of()).entrySet().stream().filter(e -> e.getValue().equals(field)).map(Map.Entry::getKey).toList();
    }

    static boolean isLabel(DocType type, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return LABELS.getOrDefault(type, Map.of()).keySet().stream().anyMatch(l -> lower.startsWith(l) && (lower.length() == l.length() || !Character.isLetterOrDigit(lower.charAt(l.length()))));
    }

    /** The text as it was written into the file, so columns are not mixed. Empty for a page that does not exist. */
    static String inDrawingOrder(byte[] pdf, int page) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper all = new PDFTextStripper();
            all.setStartPage(page);
            all.setEndPage(page);
            return page < 1 || page > doc.getNumberOfPages() ? "" : all.getText(doc);
        }
    }

    static boolean hasText(PDDocument doc, int page) throws IOException {
        PDFTextStripper all = new PDFTextStripper();
        all.setStartPage(page);
        all.setEndPage(page);
        return all.getText(doc).strip().length() >= 40;
    }

    /** Where the label under the signature or stamp is printed, or null when the page has no such text. */
    static float[] markLabel(PDDocument doc, int page, Marks.Kind kind) throws IOException {
        LabelFinder finder = new LabelFinder();
        finder.setSortByPosition(true);
        finder.setStartPage(page);
        finder.setEndPage(page);
        finder.getText(doc);
        return kind == Marks.Kind.SIGNATURE ? finder.signature : finder.stamp;
    }

    static DocType classify(String text) {
        String t = text.toUpperCase(Locale.ROOT);
        if (t.contains("VENDOR REGISTRATION FORM")) return DocType.REGISTRATION_FORM;
        if (t.contains("CANCELLED CHEQUE") || t.contains("BANK ACCOUNT CONFIRMATION")) return DocType.BANK_PROOF;
        if (t.contains("GST REGISTRATION") || t.contains("REGISTRATION NUMBER (GSTIN)")) return DocType.GST_CERTIFICATE;
        if (t.contains("PERMANENT ACCOUNT NUMBER")) return DocType.PAN_CARD;
        return DocType.OTHER;
    }

    /** A cheque and a bank letter have the name of the bank at the top, without a label. */
    private static Optional<String> letterhead(String text) {
        return text.strip().lines().map(String::strip).limit(3).filter(l -> classify(l) == DocType.OTHER && l.length() <= 60 && l.matches("(?iu)[\\p{L}&.' ]*\\bbank\\b[\\p{L}&.' ]*")).findFirst();
    }

    /** Fills in values and returns how many labels were recognised, including ones left empty. */
    private static int readLabels(String text, Map<String, String> labels, Map<String, String> fields) {
        int seen = 0;
        for (String line : text.split("\\R")) {
            String trimmed = line.strip(), lower = trimmed.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> l : labels.entrySet()) {
                String label = l.getKey();
                if (!lower.startsWith(label)) continue;
                if (lower.length() > label.length() && Character.isLetterOrDigit(lower.charAt(label.length()))) continue;
                String value = trimmed.substring(label.length()).replaceFirst("^[\\s:]+", "").strip();
                // "Tax number (EIN)": the part in brackets still belongs to the label.
                if (IDS.contains(l.getValue())) value = value.replaceFirst("^\\([^)]*\\)[\\s:]*", "");
                // A page title such as "Permanent Account Number Record" looks like a label with a value.
                // ID numbers always contain a digit, so text without one is not the value.
                if (IDS.contains(l.getValue()) && !value.isEmpty() && value.chars().noneMatch(Character::isDigit)) break;
                if (!fields.containsKey(l.getValue())) {
                    fields.put(l.getValue(), value);
                    seen++;
                }
                break;
            }
        }
        return seen;
    }

    /** With two boxes ticked, both are returned, because only the vendor knows which one is right. */
    private static void ticked(Map<String, String> fields, String key) {
        String raw = fields.get(key);
        if (raw == null) return;
        fields.put(key, String.join(" + ", TICKED.matcher(raw).results().map(m -> m.group(1).strip()).toList()));
    }

    private static String firstLine(String text) {
        String line = text.strip().lines().findFirst().orElse("Untitled").strip();
        return line.length() > 60 ? line.substring(0, 60) : line;
    }

    /** Looks for pen marks in the space just above a label such as "Authorised signature". */
    private static boolean hasInkAbove(BufferedImage page, float[] label) {
        if (label == null) return false;
        float s = RENDER_DPI / 72f;
        int x = (int) (label[0] * s), bottom = (int) ((label[1] - 16) * s), top = (int) ((label[1] - 62) * s);
        return inkShare(page, x, top, (int) (175 * s), bottom - top) > 0.004;
    }

    private static double inkShare(BufferedImage page, int x, int y, int w, int h) {
        int x0 = Math.clamp(x, 0, page.getWidth()), y0 = Math.clamp(y, 0, page.getHeight());
        int x1 = Math.clamp(x + w, x0, page.getWidth()), y1 = Math.clamp(y + h, y0, page.getHeight());
        Raster r = page.getRaster();
        long dark = 0, all = (long) (x1 - x0) * (y1 - y0);
        for (int j = y0; j < y1; j++) for (int i = x0; i < x1; i++) if (r.getSample(i, j, 0) < 190) dark++;
        return all == 0 ? 0 : (double) dark / all;
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }

    /** Remembers where the signature and stamp labels are printed. */
    private static final class LabelFinder extends PDFTextStripper {
        float[] signature;
        float[] stamp;

        @Override
        protected void writeString(String text, List<TextPosition> positions) throws IOException {
            String lower = text.toLowerCase(Locale.ROOT);
            int s = lower.indexOf("authorised signature"), c = lower.indexOf("company stamp");
            if (s >= 0 && s < positions.size()) signature = at(positions.get(s));
            if (c >= 0 && c < positions.size()) stamp = at(positions.get(c));
            super.writeString(text, positions);
        }

        private static float[] at(TextPosition p) {
            return new float[] {p.getXDirAdj(), p.getYDirAdj()};
        }
    }
}
