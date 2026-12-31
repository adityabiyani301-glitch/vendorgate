package com.vendorgate.docs;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Turns a photo or a Word file into a PDF, so the viewer, the AI and every check work the same for all of them.
 * The same file always gives exactly the same PDF, so AI is never paid twice for it.
 */
public final class ToPdf {
    private ToPdf() {}

    public enum Kind { PDF, JPEG, PNG, WORD }

    /** The message continues the file name, as in "scan.png is damaged". */
    public static final class Refused extends IOException {
        Refused(String message) {
            super(message);
        }
    }

    public record Result(byte[] pdf, int pages) {}

    private static final int LONGEST_SIDE = 2500, MOST_SIDE = 30_000;
    private static final long MOST_PIXELS = 120_000_000L, HEAP = Runtime.getRuntime().maxMemory();
    /** This kind of JPEG has to be in memory as a whole, with six bytes for every pixel. */
    private static final long MOST_PROGRESSIVE = Math.clamp(HEAP / 20, 12_000_000, 40_000_000);
    private static final long MOST_UNZIPPED = Math.clamp(HEAP / 5, 40_000_000, 80_000_000);
    /** Text and tables. It takes many times this in memory. */
    private static final long MOST_XML = Math.clamp(HEAP / 40, 5_000_000, 12_000_000);
    private static final int MOST_PARTS = 5000, MOST_PASSES = 100;

    /** Looks at the content, because the name of a file can be wrong. */
    public static Kind kind(byte[] b) throws Refused {
        if (b.length == 0) throw new Refused("is empty, so it is not a PDF file. Please save or download it again");
        if (starts(b, '%', 'P', 'D', 'F')) return Kind.PDF;
        if (starts(b, 0xFF, 0xD8, 0xFF)) return Kind.JPEG;
        if (starts(b, 0x89, 'P', 'N', 'G')) return Kind.PNG;
        if (starts(b, 'P', 'K', 3, 4)) return Kind.WORD;
        if (starts(b, 0xD0, 0xCF, 0x11, 0xE0)) {
            throw new Refused("is an old .doc file or is protected by a password. Open it in Word, save it as .docx or PDF without a password, and try again");
        }
        throw new Refused("is not a PDF file, and not a JPEG, PNG or Word (.docx) file either");
    }

    private static boolean starts(byte[] b, int... first) {
        if (b.length <= first.length) return false;
        for (int i = 0; i < first.length; i++) if ((b[i] & 0xFF) != first[i]) return false;
        return true;
    }

    public static Result convert(byte[] file, Kind kind, int maxPages) throws Refused {
        try {
            return Limits.within(Limits.SECONDS, () -> {
                try (PDDocument doc = new PDDocument()) {
                    if (kind == Kind.WORD) new Word(doc, maxPages).write(unzip(file));
                    else photo(doc, decode(file));
                    doc.setDocumentId(1L); // otherwise the time of day would be part of the file
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    doc.save(out);
                    return new Result(out.toByteArray(), doc.getNumberOfPages());
                }
            });
        } catch (Refused | Limits.Busy e) {
            throw e;
        } catch (Limits.TooHeavy e) {
            if (!e.always) throw new Limits.Busy();
            throw new Refused(SafePdf.HEAVY);
        } catch (IOException | RuntimeException e) {
            throw new Refused("is damaged and cannot be opened");
        }
    }

    // ---------------------------------------------------------------- pictures

    static final int SEEN_DPI = 200;

    /**
     * What AI gets of a file. It would also read words that nobody can see: white ones, tiny ones, words beside the page,
     * under a picture or on a hidden layer. So it gets pictures of the pages, drawn by the same program as those on the screen.
     */
    static byte[] asSeen(byte[] pdf) throws IOException {
        return asSeen(pdf, 1, Integer.MAX_VALUE);
    }

    static byte[] asSeen(byte[] pdf, int first, int last) throws IOException {
        return SafePdf.open(pdf, from -> {
            ByteArrayOutputStream out;
            try (PDDocument doc = new PDDocument()) {
                int bytes = 5000;
                for (int i = first; i <= Math.min(last, from.getNumberOfPages()); i++) {
                    SafePdf.Drawn page = SafePdf.draw(from, i, SEEN_DPI, ImageType.RGB);
                    // AI would take the gap for an empty place, and nobody would know that something is missing.
                    if (!page.complete()) throw new IOException("A picture on page " + i + " cannot be shown");
                    BufferedImage image = page.image();
                    // In the shape of the page, because AI also says where things stand on it.
                    bytes += 2000 + photo(doc, image, new PDRectangle(image.getWidth() * 72f / SEEN_DPI, image.getHeight() * 72f / SEEN_DPI));
                }
                doc.setDocumentId(1L);
                // With its full size from the start, and copied when the other one is gone. Twelve pages of scanner noise are 38 MB, and there is no room for them three times.
                out = new ByteArrayOutputStream(bytes);
                doc.save(out);
            }
            return out.toByteArray();
        });
    }

    /** Fills the page, so a scan of a whole form ends up with everything in its usual place. */
    private static void photo(PDDocument doc, BufferedImage image) throws IOException {
        photo(doc, image, image.getWidth() > image.getHeight() ? new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()) : PDRectangle.A4);
    }

    /** @return how many bytes the picture takes */
    private static int photo(PDDocument doc, BufferedImage image, PDRectangle size) throws IOException {
        PDPage page = new PDPage(size);
        doc.addPage(page);
        float scale = Math.min(size.getWidth() / image.getWidth(), size.getHeight() / image.getHeight());
        float w = image.getWidth() * scale, h = image.getHeight() * scale;
        PDImageXObject picture = JPEGFactory.createFromImage(doc, PagePictures.inRows(image), 0.92f);
        try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
            c.drawImage(picture, (size.getWidth() - w) / 2, (size.getHeight() - h) / 2, w, h);
        }
        return picture.getStream().getLength();
    }

    private static final String TOO_LARGE = "is too large a picture. Save it with fewer pixels and try again";

    /**
     * Looks at the size that a JPEG claims to have, before anything is decoded. A few hundred bytes can claim to be a
     * picture that fills the whole memory.
     */
    static void jpegFits(byte[] b) {
        for (int at = 0; at + 9 < b.length; at++) {
            int kind = b[at + 1] & 0xFF;
            if (b[at] != (byte) 0xFF || kind == 0xFF || kind <= 1 || kind >= 0xD0 && kind <= 0xD9) continue;
            if (kind == 0xDA) { // the picture itself starts here
                // It can be sent in several passes over the whole picture. Ten are normal, and thousands take hours.
                int passes = 0;
                for (int i = at; i + 1 < b.length; i++) if (b[i] == (byte) 0xFF && b[i + 1] == (byte) 0xDA && ++passes > MOST_PASSES) throw Growth.heavy("A picture in it has too many passes");
                return;
            }
            if (kind >= 0xC0 && kind <= 0xCF && kind != 0xC4 && kind != 0xC8 && kind != 0xCC) {
                long h = number(b, at + 5, 2, false), w = number(b, at + 7, 2, false);
                boolean progressive = (kind & 3) == 2;
                if (w * h > (progressive ? MOST_PROGRESSIVE : MOST_PIXELS)) throw Growth.heavy("A picture in it is too large");
            }
            at += 1 + number(b, at + 2, 2, false);
        }
    }

    /** Upright, on white, and no larger than needed to read small print. */
    private static BufferedImage decode(byte[] b) throws IOException {
        if (starts(b, 0xFF, 0xD8, 0xFF)) {
            try {
                jpegFits(b);
            } catch (Limits.TooHeavy e) {
                throw new Refused(TOO_LARGE);
            }
        }
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(b))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) throw new Refused("is damaged and cannot be opened");
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if ((long) w * h > MOST_PIXELS || Math.max(w, h) > MOST_SIDE) throw new Refused(TOO_LARGE);
                ImageReadParam p = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(w, h) / LONGEST_SIDE);
                p.setSourceSubsampling(step, step, 0, 0);
                BufferedImage raw = reader.read(0, p);
                double scale = Math.min(1, (double) LONGEST_SIDE / Math.max(raw.getWidth(), raw.getHeight()));
                BufferedImage out = new BufferedImage(Math.max(1, (int) (raw.getWidth() * scale)), Math.max(1, (int) (raw.getHeight() * scale)),
                        BufferedImage.TYPE_INT_RGB);
                Graphics2D g = out.createGraphics();
                g.setColor(Color.WHITE);
                g.fillRect(0, 0, out.getWidth(), out.getHeight());
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.drawImage(raw, 0, 0, out.getWidth(), out.getHeight(), null);
                g.dispose();
                return upright(out, orientation(b));
            } finally {
                reader.dispose();
            }
        }
    }

    /** Phones store a photo as the sensor saw it and only note how the phone was held. This is that note, 1 to 8. */
    static int orientation(byte[] b) {
        try {
            if (!starts(b, 0xFF, 0xD8, 0xFF)) return 1;
            for (int at = 2; (b[at] & 0xFF) == 0xFF && (b[at + 1] & 0xFF) != 0xDA; at += 2 + number(b, at + 2, 2, false)) {
                if ((b[at + 1] & 0xFF) != 0xE1 || b[at + 4] != 'E' || b[at + 5] != 'x') continue;
                int tiff = at + 10;
                boolean little = b[tiff] == 'I';
                int list = tiff + number(b, tiff + 4, 4, little);
                for (int i = 0; i < number(b, list, 2, little); i++) {
                    int entry = list + 2 + i * 12;
                    if (number(b, entry, 2, little) == 0x0112) {
                        int value = number(b, entry + 8, 2, little);
                        return value >= 1 && value <= 8 ? value : 1;
                    }
                }
                return 1;
            }
        } catch (IndexOutOfBoundsException e) {
            // A broken note. The picture itself can still be fine.
        }
        return 1;
    }

    private static int number(byte[] b, int at, int bytes, boolean little) {
        int n = 0;
        for (int i = 0; i < bytes; i++) n = n << 8 | b[little ? at + bytes - 1 - i : at + i] & 0xFF;
        return n;
    }

    static BufferedImage upright(BufferedImage in, int orientation) {
        if (orientation == 1) return in;
        int w = in.getWidth(), h = in.getHeight();
        boolean sideways = orientation >= 5;
        BufferedImage out = new BufferedImage(sideways ? h : w, sideways ? w : h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < out.getHeight(); y++) {
            for (int x = 0; x < out.getWidth(); x++) {
                out.setRGB(x, y, switch (orientation) {
                    case 2 -> in.getRGB(w - 1 - x, y);
                    case 3 -> in.getRGB(w - 1 - x, h - 1 - y);
                    case 4 -> in.getRGB(x, h - 1 - y);
                    case 5 -> in.getRGB(y, x);
                    case 6 -> in.getRGB(y, h - 1 - x);
                    case 7 -> in.getRGB(w - 1 - y, h - 1 - x);
                    default -> in.getRGB(w - 1 - y, x);
                });
            }
        }
        return out;
    }

    // -------------------------------------------------------------------- Word

    private static Map<String, byte[]> unzip(byte[] file) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(file))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                boolean needed = e.getName().startsWith("word/") && !e.isDirectory();
                // Parts that nobody needs are unpacked as well, just to get past them.
                ByteArrayOutputStream part = new ByteArrayOutputStream();
                byte[] some = new byte[1 << 14];
                for (int n; (n = zip.read(some)) >= 0; ) {
                    Limits.check();
                    if ((total += n) > MOST_UNZIPPED || e.getName().endsWith(".xml") && part.size() > MOST_XML) throw new Refused("is too large when unpacked");
                    if (needed) part.write(some, 0, n);
                }
                if (++count > MOST_PARTS) throw new Refused("is too large when unpacked");
                if (needed) parts.put(e.getName(), part.toByteArray());
            }
        }
        if (!parts.containsKey("word/document.xml")) throw new Refused("is not a PDF file, and not a JPEG, PNG or Word (.docx) file either");
        return parts;
    }

    /**
     * Writes the content of a Word file: text, tables, tick boxes, pictures, headers and footers. The layout is simpler
     * than in Word. What counts is that every value stands next to its label.
     */
    private static final class Word {
        private static final float MARGIN = 45, SIZE = 10, PAD = 4;
        private static final float WIDTH = PDRectangle.A4.getWidth() - 2 * MARGIN, TOP = PDRectangle.A4.getHeight() - MARGIN;
        private static final int MOST_PICTURES = 60, DEEPEST_TABLE = 5;

        private sealed interface Item {
            float height();
        }

        private record Line(String text) implements Item {
            public float height() {
                return text.isEmpty() ? 6 : SIZE * 1.35f;
            }
        }

        private record Picture(PDImageXObject image, float width, float height) implements Item {}

        private record Cell(float x, float width, List<Item> items) {}

        private final PDDocument doc;
        private final PDFont font;
        private final int maxPages;
        private final Map<Integer, Boolean> known = new HashMap<>();
        private Map<String, byte[]> parts;
        private Map<String, String> links = Map.of();
        private PDPageContentStream c;
        private float y;
        private int pictures;

        Word(PDDocument doc, int maxPages) throws IOException {
            this.doc = doc;
            this.maxPages = maxPages;
            try (InputStream in = PDDocument.class.getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                this.font = PDType0Font.load(doc, in);
            }
        }

        void write(Map<String, byte[]> files) throws IOException {
            parts = files;
            Element root = xml("word/document.xml");
            Map<String, String> main = links("document.xml");
            newPage();
            part(root, main, "headerReference");
            links = main;
            blocks(root);
            part(root, main, "footerReference");
            c.close();
        }

        /** Headers and footers often hold the letterhead. Each is written once. */
        private void part(Element root, Map<String, String> main, String reference) throws IOException {
            Set<String> names = new LinkedHashSet<>();
            var all = root.getElementsByTagNameNS("*", reference);
            for (int i = 0; i < all.getLength(); i++) names.add(main.get(attribute((Element) all.item(i), "id")));
            for (String name : names) {
                if (name == null || !parts.containsKey("word/" + name)) continue;
                links = links(name);
                blocks(xml("word/" + name));
            }
        }

        private Element xml(String name) throws IOException {
            try {
                DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
                f.setNamespaceAware(true);
                f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); // no outside files, no entity bombs
                var builder = f.newDocumentBuilder();
                builder.setErrorHandler(null);
                return builder.parse(new ByteArrayInputStream(parts.get(name))).getDocumentElement();
            } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
                throw new IOException(e);
            }
        }

        private Map<String, String> links(String part) throws IOException {
            String name = "word/_rels/" + part + ".rels";
            if (!parts.containsKey(name)) return Map.of();
            Map<String, String> out = new HashMap<>();
            for (Element e : children(xml(name))) out.put(e.getAttribute("Id"), e.getAttribute("Target").replaceFirst("^/?word/", ""));
            return out;
        }

        // ------------------------------------------------------- reading

        private void blocks(Element parent) throws IOException {
            for (Element e : children(parent)) {
                Limits.check();
                if (is(e, "p")) for (Item i : paragraph(e, WIDTH, 0)) draw(i);
                else if (is(e, "tbl")) table(e);
                else if (!ignored(e)) blocks(e);
            }
        }

        private void table(Element table) throws IOException {
            List<Float> grid = new ArrayList<>();
            for (Element g : find(table, "tblGrid")) for (Element col : find(g, "gridCol")) grid.add(points(attribute(col, "w")));
            List<Element> rows = find(table, "tr");
            int columns = grid.size();
            for (Element row : rows) columns = Math.max(columns, find(row, "tc").stream().mapToInt(Word::span).sum());
            float sum = 0;
            for (float g : grid) sum += g;
            if (grid.size() < columns || sum <= 0) {
                grid.clear();
                for (int i = 0; i < columns; i++) grid.add(1f);
                sum = columns;
            }
            for (Element row : rows) {
                List<Cell> cells = new ArrayList<>();
                int at = 0;
                float x = MARGIN;
                for (Element tc : find(row, "tc")) {
                    float w = 0;
                    for (int end = Math.min(columns, at + span(tc)); at < end; at++) w += grid.get(at) / sum * WIDTH;
                    cells.add(new Cell(x, w, inside(tc, Math.max(20, w - 2 * PAD), 1)));
                    x += w;
                }
                draw(cells);
            }
            draw(new Line(""));
        }

        /** The content of a table cell or text box. A table inside a table becomes plain lines. */
        private List<Item> inside(Element parent, float width, int depth) throws IOException {
            List<Item> out = new ArrayList<>();
            if (depth > DEEPEST_TABLE) return out;
            for (Element e : children(parent)) {
                Limits.check();
                if (is(e, "p")) out.addAll(paragraph(e, width, depth));
                else if (is(e, "tbl")) for (Element row : find(e, "tr")) for (Element tc : find(row, "tc")) out.addAll(inside(tc, width, depth + 1));
                else if (!ignored(e)) out.addAll(inside(e, width, depth));
            }
            return out;
        }

        private List<Item> paragraph(Element p, float width, int depth) throws IOException {
            List<Item> out = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            for (Element props : find(p, "pPr")) if (!find(props, "numPr").isEmpty()) text.append("- ");
            runs(p, width, depth, text, out, null);
            flush(text, width, out);
            if (out.isEmpty()) out.add(new Line(""));
            return out;
        }

        private void runs(Element parent, float width, int depth, StringBuilder text, List<Item> out, Element extent) throws IOException {
            for (Element e : children(parent)) {
                String name = e.getLocalName();
                if (ignored(e) || (is(e, "r") && hidden(e))) continue;
                if (is(e, "t")) text.append(e.getTextContent());
                else if (is(e, "tab")) text.append("   ");
                else if (is(e, "br") || is(e, "cr")) flush(text, width, out);
                else if (is(e, "noBreakHyphen")) text.append('-');
                else if (is(e, "sym")) text.append(symbol(attribute(e, "char")));
                else if (is(e, "checkBox")) text.append(ticked(e) ? "[X] " : "[ ] ");
                else if (name.equals("blip") || name.equals("imagedata")) {
                    flush(text, width, out);
                    picture(links.get(attribute(e, name.equals("blip") ? "embed" : "id")), width, extent, out);
                } else if (name.equals("txbxContent")) {
                    flush(text, width, out);
                    out.addAll(inside(e, width, depth + 1));
                } else {
                    Element size = extent;
                    if (name.equals("inline") || name.equals("anchor")) for (Element x : children(e)) if (x.getLocalName().equals("extent")) size = x;
                    runs(e, width, depth, text, out, size);
                }
            }
        }

        private void picture(String target, float width, Element extent, List<Item> out) throws IOException {
            byte[] b = target == null ? null : parts.get("word/" + target);
            if (b == null || ++pictures > MOST_PICTURES) return;
            BufferedImage image;
            try {
                image = decode(b);
            } catch (Limits.TooHeavy e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                out.add(new Line("[A picture that cannot be shown]"));
                return;
            }
            float w = image.getWidth() * 0.75f, h = image.getHeight() * 0.75f;
            try {
                w = Float.parseFloat(extent.getAttribute("cx")) / 12700;
                h = Float.parseFloat(extent.getAttribute("cy")) / 12700;
            } catch (NullPointerException | NumberFormatException e) {
                // Older files do not say how large it is shown.
            }
            float scale = Math.min(1, Math.min(width / w, 500 / h));
            if (!(w * scale > 0 && h * scale > 0)) return;
            out.add(new Picture(JPEGFactory.createFromImage(doc, image, 0.92f), w * scale, h * scale + 4));
        }

        private static boolean ticked(Element box) {
            for (String name : List.of("checked", "default")) {
                for (Element e : find(box, name)) return !List.of("0", "false", "off").contains(attribute(e, "val"));
            }
            return false;
        }

        /** Tick boxes from the Wingdings fonts. */
        private static String symbol(String code) {
            return switch (code.toUpperCase().replaceFirst("^F0", "")) {
                case "FE", "FD", "FC", "FB", "52", "53", "54", "78" -> "[X]";
                case "A8", "6F", "A3", "71", "72" -> "[ ]";
                default -> " ";
            };
        }

        /** Deleted text, notes about the format, and second copies of the same text box for old versions of Word. */
        private static boolean ignored(Element e) {
            return switch (e.getLocalName()) {
                case "del", "moveFrom", "delText", "instrText", "pPr", "rPr", "sdtPr", "sdtEndPr", "tblPr", "tblGrid", "trPr", "tcPr", "sectPr",
                        "Fallback" -> true;
                default -> false;
            };
        }

        private static boolean hidden(Element run) {
            for (Element props : find(run, "rPr")) {
                for (Element v : find(props, "vanish")) return !List.of("0", "false", "off").contains(attribute(v, "val"));
            }
            return false;
        }

        /** Only elements of Word itself, because drawings use the same short names for other things. */
        private static boolean is(Element e, String name) {
            return name.equals(e.getLocalName()) && e.getNamespaceURI() != null && e.getNamespaceURI().contains("wordprocessingml");
        }

        /** Direct children with this name, also inside form fields and accepted changes that wrap them. */
        private static List<Element> find(Element parent, String name) {
            List<Element> out = new ArrayList<>();
            for (Element e : children(parent)) {
                if (is(e, name)) out.add(e);
                else if (List.of("sdt", "sdtContent", "ins", "customXml", "moveTo").contains(e.getLocalName())) out.addAll(find(e, name));
            }
            return out;
        }

        private static List<Element> children(Element parent) {
            List<Element> out = new ArrayList<>();
            for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e) out.add(e);
            return out;
        }

        private static String attribute(Element e, String name) {
            var all = e.getAttributes();
            for (int i = 0; i < all.getLength(); i++) if (name.equals(all.item(i).getLocalName())) return all.item(i).getNodeValue();
            return "";
        }

        private static int span(Element cell) {
            for (Element props : find(cell, "tcPr")) {
                for (Element s : find(props, "gridSpan")) return Math.clamp((long) points(attribute(s, "val")), 1, 60);
            }
            return 1;
        }

        private static float points(String number) {
            try {
                return Math.max(0, Float.parseFloat(number));
            } catch (NumberFormatException e) {
                return 0;
            }
        }

        // ------------------------------------------------------- writing

        private void flush(StringBuilder text, float width, List<Item> out) throws IOException {
            String s = printable(text.toString());
            text.setLength(0);
            StringBuilder line = new StringBuilder();
            for (String word : s.split("(?<= )")) {
                Limits.check();
                // Not even with empty lines would this fit on the pages that are allowed.
                if (out.size() > maxPages * 130) throw tooLong();
                if (!line.isEmpty() && (word.length() > 1000 || width(line + word.stripTrailing()) > width)) {
                    out.add(new Line(line.toString().stripTrailing()));
                    line.setLength(0);
                }
                for (int cp : word.codePoints().toArray()) {
                    String next = Character.toString(cp);
                    if (cp != ' ' && !line.isEmpty() && width(line + next) > width) { // one word longer than the line
                        Limits.check();
                        if (out.size() > maxPages * 130) throw tooLong();
                        out.add(new Line(line.toString()));
                        line.setLength(0);
                    }
                    line.append(next);
                }
            }
            if (!line.toString().isBlank()) out.add(new Line(line.toString().stripTrailing()));
        }

        private float width(String s) throws IOException {
            return AnyScript.width(font, SIZE, s, this::written);
        }

        private boolean written(int cp) {
            return known.computeIfAbsent(cp, this::inFont);
        }

        /** Tick boxes become [X] and [ ]. A letter that no font on this computer has becomes a question mark. */
        private String printable(String s) {
            StringBuilder out = new StringBuilder();
            int narrow = 0;
            for (int cp : s.codePoints().toArray()) {
                int type = Character.getType(cp);
                boolean shapes = cp == 0x200C || cp == 0x200D; // some Hindi letters need these
                // Letters without a width of their own never fill a line. No language puts many of them together.
                narrow = shapes || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK ? narrow + 1 : 0;
                if (narrow > 8) continue;
                if ("\u2612\u2611\u2713\u2714\u2717\u2718\u2705".indexOf(cp) >= 0) out.append("[X]");
                else if ("\u2610\u25A1\u25FB".indexOf(cp) >= 0) out.append("[ ]");
                else if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) out.append(' ');
                else if (shapes) out.appendCodePoint(cp);
                else if (type == Character.CONTROL || type == Character.FORMAT) continue;
                else if (written(cp) || AnyScript.canWrite(cp)) out.appendCodePoint(cp);
                else out.append('?');
            }
            return out.toString();
        }

        private boolean inFont(int cp) {
            try {
                font.encode(Character.toString(cp));
                return true;
            } catch (IOException | IllegalArgumentException e) {
                return false;
            }
        }

        private Refused tooLong() {
            return new Refused("has more than " + maxPages + " pages. The limit is " + maxPages);
        }

        private void newPage() throws IOException {
            if (doc.getNumberOfPages() == maxPages) throw tooLong();
            if (c != null) c.close();
            PDPage page = new PDPage(PDRectangle.A4);
            doc.addPage(page);
            c = new PDPageContentStream(doc, page);
            c.setLineWidth(0.5f);
            c.setStrokingColor(new Color(150, 150, 150));
            y = TOP;
        }

        private void draw(Item i) throws IOException {
            if (y - i.height() < MARGIN) newPage();
            draw(i, MARGIN, y);
            y -= i.height();
        }

        private void draw(Item i, float x, float top) throws IOException {
            switch (i) {
                case Picture p -> c.drawImage(p.image(), x, top - p.height() + 2, p.width(), p.height() - 4);
                case Line l -> {
                    if (l.text().isEmpty()) return;
                    AnyScript.write(c, font, SIZE, x, top - SIZE, l.text(), this::written);
                }
            }
        }

        /** One table row. A row that is longer than a page continues on the next one. */
        private void draw(List<Cell> row) throws IOException {
            float tallest = 0;
            for (Cell cell : row) {
                float h = 2 * PAD;
                for (Item i : cell.items()) h += i.height();
                tallest = Math.max(tallest, h);
            }
            if (tallest > y - MARGIN && tallest <= TOP - MARGIN) newPage();
            int[] next = new int[row.size()];
            boolean more = !row.isEmpty();
            while (more) {
                more = false;
                float used = 2 * PAD;
                for (int n = 0; n < row.size(); n++) {
                    List<Item> items = row.get(n).items();
                    float down = PAD;
                    while (next[n] < items.size() && down + items.get(next[n]).height() + PAD <= y - MARGIN) {
                        draw(items.get(next[n]), row.get(n).x() + PAD, y - down);
                        down += items.get(next[n]++).height();
                    }
                    used = Math.max(used, down + PAD);
                    more |= next[n] < items.size();
                }
                for (Cell cell : row) c.addRect(cell.x(), y - used, cell.width(), used);
                c.stroke();
                y -= used;
                if (more) newPage();
            }
        }
    }
}
