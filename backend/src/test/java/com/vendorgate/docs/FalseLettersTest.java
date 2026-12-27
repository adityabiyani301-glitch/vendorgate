package com.vendorgate.docs;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.model.Model.Conflict;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.ContentStreamWriter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.font.PDFontFactory;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationRubberStamp;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

/**
 * A PDF can show one account number and hold another. Our own form is read without AI, from what is stored in the file,
 * so here is every way to make the two differ. What counts is what a person sees on the page.
 */
class FalseLettersTest {
    private static final RuleEngine RULES = new RuleEngine();
    private static final byte[] HONEST = PacketFactory.build(Scenario.CLEAN, 0);
    private static final String NUMBER = number(HONEST), OTHER_NUMBER = "990015305749";

    // -------------------------------------------------------------------- papers

    /** What is written instead of the number. The font, the size and the place are those of the number. */
    private interface Swap {
        void on(PDDocument doc, PDPage page, COSName font, Commands out) throws IOException;
    }

    /** What is drawn on the page. The number begins at x and y, and ends at right. */
    private interface Pen {
        void on(PDDocument doc, PDPage page, PDPageContentStream c, float x, float y, float right) throws IOException;
    }

    /** The commands of a page. */
    private static final class Commands extends ArrayList<Object> {
        private final COSName usual;
        private final COSBase size;

        Commands(List<Object> before, COSName usual, COSBase size) {
            super(before);
            this.usual = usual;
            this.size = size;
        }

        Commands then(String command, Object... values) {
            for (Object v : values) add(v instanceof Number n ? new COSFloat(n.floatValue()) : v);
            add(Operator.getOperator(command));
            return this;
        }

        Commands show(String s) {
            return then("Tj", new COSString(s));
        }

        /** Some letters in another font, and then back to the usual one. */
        Commands show(COSName font, String s) {
            return then("Tf", font, size).show(s).then("Tf", usual, size);
        }

        /** Some letters while something is set in another way. */
        Commands show(String command, Number value, Number usually, String s) {
            return then(command, value).show(s).then(command, usually);
        }
    }

    private static byte[] saved(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }

    private static byte[] instead(byte[] pdf, Swap swap) throws IOException {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDPage page = doc.getPage(0);
            List<Object> out = new ArrayList<>();
            COSName font = null;
            COSBase size = null;
            for (Object t : new PDFStreamParser(page).parse()) {
                if (t instanceof Operator o && o.getName().equals("Tf")) {
                    font = (COSName) out.get(out.size() - 2);
                    size = (COSBase) out.getLast();
                }
                if (t instanceof Operator o && o.getName().equals("Tj") && out.getLast() instanceof COSString s && s.getString().equals(NUMBER)) {
                    out.removeLast();
                    Commands c = new Commands(out, font, size);
                    swap.on(doc, page, font, c);
                    out = c;
                } else out.add(t);
            }
            PDStream drawing = new PDStream(doc);
            try (OutputStream o = drawing.createOutputStream()) {
                new ContentStreamWriter(o).writeTokens(out);
            }
            page.setContents(drawing);
            return saved(doc);
        }
    }

    private static byte[] drawn(byte[] pdf, int page, AppendMode mode, Pen pen) throws IOException {
        float[] at = place(HONEST);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDPage p = doc.getPage(page - 1);
            try (PDPageContentStream c = new PDPageContentStream(doc, p, mode, true, true)) {
                pen.on(doc, p, c, at[0], at[1], at[2]);
            }
            return saved(doc);
        }
    }

    private static byte[] onTop(Pen pen) throws IOException {
        return drawn(HONEST, 1, AppendMode.APPEND, pen);
    }

    private static String number(byte[] pdf) {
        try {
            return TextReader.read("a.pdf", pdf).docs().getFirst().get("accountNumber");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** Where the number begins, its line, and where it ends. */
    private static float[] place(byte[] pdf) throws IOException {
        return SafePdf.open(pdf, doc -> {
            StringBuilder all = new StringBuilder();
            List<TextPosition> letters = new ArrayList<>();
            new SafePdf.Text(1) {
                @Override
                void letter(TextPosition t) {
                    all.append(t.getUnicode());
                    letters.add(t);
                }
            }.getText(doc);
            TextPosition first = letters.get(all.indexOf(NUMBER)), last = letters.get(all.indexOf(NUMBER) + NUMBER.length() - 1);
            return new float[] {first.getXDirAdj(), first.getPageHeight() - first.getYDirAdj(), last.getXDirAdj() + last.getWidthDirAdj()};
        });
    }

    /** The same font, but the file says that some of its letters mean something else. */
    private static COSName lying(PDDocument doc, PDPage page, COSName font, Map<Character, String> means) throws IOException {
        StringBuilder m = new StringBuilder("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CMapName /Odd def\n/CMapType 2 def\n1 begincodespacerange\n<00> <FF>\nendcodespacerange\n95 beginbfchar\n");
        for (char c = 32; c < 127; c++) {
            m.append("<%02X> <".formatted((int) c));
            means.getOrDefault(c, "" + c).chars().forEach(u -> m.append("%04X".formatted(u)));
            m.append(">\n");
        }
        COSStream map = doc.getDocument().createCOSStream();
        try (OutputStream o = map.createOutputStream()) {
            o.write(m.append("endbfchar\nendcmap\nend\nend\n").toString().getBytes(StandardCharsets.US_ASCII));
        }
        COSDictionary d = new COSDictionary();
        d.addAll(page.getResources().getFont(font).getCOSObject());
        d.setItem(COSName.TO_UNICODE, map);
        COSName name = COSName.getPDFName("Odd");
        page.getResources().put(name, PDFontFactory.createFont(d));
        return name;
    }

    private static final COSName SPAN = COSName.getPDFName("Span");

    /** What a program that reads the page aloud says instead of the letters. */
    private static COSDictionary aloud(String s) {
        COSDictionary words = new COSDictionary();
        words.setString(COSName.getPDFName("ActualText"), s);
        return words;
    }

    private static BufferedImage picture(String s) {
        BufferedImage i = new BufferedImage(24 * s.length(), 40, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = i.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.BLACK);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 40));
        g.drawString(s, 0, 32);
        g.dispose();
        return i;
    }

    private static void write(PDPageContentStream c, String s, float x, float y, float size) throws IOException {
        c.beginText();
        c.setFont(new PDType1Font(FontName.HELVETICA), size);
        c.setNonStrokingColor(Color.BLACK);
        c.newLineAtOffset(x, y);
        c.showText(s);
        c.endText();
    }

    private static void line(PDPageContentStream c, float x0, float y0, float x1, float y1) throws IOException {
        c.setLineWidth(0.9f);
        c.moveTo(x0, y0);
        c.lineTo(x1, y1);
        c.stroke();
    }

    // -------------------------------------------------------------------- tricks

    private static Map<String, byte[]> tricks() throws IOException {
        String start = NUMBER.substring(0, NUMBER.length() - 1), last = NUMBER.substring(NUMBER.length() - 1), other = last.equals("7") ? "1" : "7";
        Map<Character, String> all = new HashMap<>();
        for (int i = 0; i < 10; i++) all.put((char) ('0' + i), "" + "3749581602".charAt(i));
        Map<String, byte[]> t = new LinkedHashMap<>();

        t.put("every digit means another one", instead(HONEST, (doc, page, font, c) -> c.show(lying(doc, page, font, all), NUMBER)));
        t.put("one digit means another one", instead(HONEST, (doc, page, font, c) -> c.show(start).show(lying(doc, page, font, Map.of(last.charAt(0), other)), last)));
        t.put("one digit means two", instead(HONEST, (doc, page, font, c) -> c.show(start).show(lying(doc, page, font, Map.of(last.charAt(0), last + other)), last)));
        t.put("a space means a digit", instead(HONEST, (doc, page, font, c) -> c.show(NUMBER).show(lying(doc, page, font, Map.of(' ', other)), " ")));
        for (String nothing : List.of("", " ", "\u00A0")) t.put("a digit means nothing: [" + nothing + "]", instead(HONEST, (doc, page, font, c) -> c.show(NUMBER).show(lying(doc, page, font, Map.of(other.charAt(0), nothing)), other)));
        // A wide Chinese blank, and words for a program that reads aloud
        t.put("a number that is only said", instead(HONEST, (doc, page, font, c) -> c.then("BDC", SPAN, aloud(OTHER_NUMBER)).show(lying(doc, page, font, Map.of(' ', "\u3000")), " ").then("EMC")));

        Pen stroke = (doc, page, c, x, y, right) -> line(c, right - 4.6f, y + 3.6f, right - 1, y + 3.6f);
        t.put("a stroke through a digit", onTop(stroke));
        t.put("a stroke behind a digit", drawn(HONEST, 1, AppendMode.PREPEND, stroke));
        t.put("a pale stroke through a digit", onTop((doc, page, c, x, y, right) -> {
            c.setStrokingColor(new Color(170, 170, 170));
            line(c, right - 4.6f, y + 3.6f, right - 1, y + 3.6f);
        }));
        t.put("a line like a 1 in front", onTop((doc, page, c, x, y, right) -> line(c, x - 3, y, x - 3, y + 7.2f)));
        t.put("a longer line in front", onTop((doc, page, c, x, y, right) -> line(c, x - 3, y - 2, x - 3, y + 9.5f)));
        t.put("the picture of one more digit", onTop((doc, page, c, x, y, right) -> c.drawImage(LosslessFactory.createFromImage(doc, picture(other)), right, y - 2, 6, 10)));
        t.put("the picture of another number below", onTop((doc, page, c, x, y, right) -> c.drawImage(LosslessFactory.createFromImage(doc, picture(OTHER_NUMBER)), x, y - 13, 72, 10)));
        t.put("a note with another number on top", onTop((doc, page, c, x, y, right) -> {
            PDAnnotationRubberStamp note = new PDAnnotationRubberStamp();
            note.setRectangle(new PDRectangle(x - 1, y - 2, right - x + 4, 10));
            PDAppearanceStream look = new PDAppearanceStream(doc);
            look.setBBox(new PDRectangle(right - x + 4, 10));
            look.setResources(new PDResources());
            try (PDPageContentStream n = new PDPageContentStream(doc, look)) {
                n.setNonStrokingColor(Color.WHITE);
                n.addRect(0, 0, 100, 10);
                n.fill();
                write(n, OTHER_NUMBER, 1, 2, 10);
            }
            note.setAppearance(new PDAppearanceDictionary());
            note.getAppearance().setNormalAppearance(look);
            page.getAnnotations().add(note);
        }));

        t.put("a small number far away, and a picture in its place", drawn(instead(HONEST, (doc, page, font, c) -> c.then("Td", 250, 0).then("Tf", font, 5).show(NUMBER).then("Tf", font, 10)), 1, AppendMode.APPEND,
                (doc, page, c, x, y, right) -> c.drawImage(LosslessFactory.createFromImage(doc, picture(OTHER_NUMBER)), x, y - 2, 72, 10)));
        t.put("a digit as thin as a hair", instead(HONEST, (doc, page, font, c) -> c.show(start).show("Tz", 4, 100, other).show(last)));
        t.put("a digit as small as a dot", instead(HONEST, (doc, page, font, c) -> c.show(start).then("Tf", font, 0.3).show(other).then("Tf", font, 10).show(last)));
        t.put("a white digit", instead(HONEST, (doc, page, font, c) -> c.show(NUMBER).show("g", 1, 0, other)));
        t.put("a pale digit", instead(HONEST, (doc, page, font, c) -> c.show(NUMBER).show("g", 0.88, 0, other)));
        t.put("an invisible digit", instead(HONEST, (doc, page, font, c) -> c.show(NUMBER).then("Tr", COSInteger.THREE).show(other).then("Tr", COSInteger.ZERO)));
        t.put("a digit under a white box", drawn(instead(HONEST, (doc, page, font, c) -> c.show(NUMBER + other)), 1, AppendMode.APPEND, (doc, page, c, x, y, right) -> {
            c.setNonStrokingColor(Color.WHITE);
            c.addRect(right, y - 2, 8, 11);
            c.fill();
        }));
        t.put("a digit that is cut off", instead(HONEST, (doc, page, font, c) -> {
            float[] at = place(HONEST);
            c.show(NUMBER).then("ET").then("q").then("re", 0, 0, 5, 5).then("W").then("n").then("BT").then("Tf", font, 10).then("Tm", 1, 0, 0, 1, at[2], at[1]).show(other).then("ET").then("Q").then("BT").then("Tf", font, 10);
        }));
        t.put("a digit on a line of its own", instead(HONEST, (doc, page, font, c) -> c.show(start).show("Ts", 9, 0, last)));
        t.put("a 9 that is a 6 upside down", instead(HONEST, (doc, page, font, c) -> {
            float[] at = place(HONEST);
            float digit = (at[2] - at[0]) / NUMBER.length();
            c.then("ET").then("q").then("BT").then("Tf", font, 10).then("Tm", -1, 0, 0, -1, at[0] + digit, at[1] + 7.1).show("6").then("ET").then("Q")
                    .then("BT").then("Tf", font, 10).then("Tm", 1, 0, 0, 1, at[0] + digit, at[1]).show(NUMBER.substring(1));
        }));

        t.put("the same label in small letters above", onTop((doc, page, c, x, y, right) -> write(c, "Account number " + OTHER_NUMBER, 420, 760, 8)));
        t.put("a second number that nobody can place", onTop((doc, page, c, x, y, right) -> write(c, "A/c no. " + OTHER_NUMBER, 420, 760, 8)));
        t.put("a second email address", onTop((doc, page, c, x, y, right) -> write(c, "E-mail pay@somebody-else.example", 420, 760, 8)));
        return t;
    }

    /** True when the page is not simply taken as it is stored, so AI or a person looks at it. */
    private static boolean doubted(byte[] pdf, int page) throws IOException {
        TextReader.Result text = TextReader.read("a.pdf", pdf);
        return !text.complete() || HiddenText.find(pdf, Set.of(page)).get(page - 1).matters();
    }

    @Test
    void everyWayToShowAnotherNumberIsNoticed() throws IOException {
        assertThat(doubted(HONEST, 1)).isFalse();
        for (Map.Entry<String, byte[]> t : tricks().entrySet()) assertThat(doubted(t.getValue(), 1)).as(t.getKey()).isTrue();
    }

    /** The PDF library takes the words for reading aloud for the text of the page. */
    @Test
    void whatIsOnlySaidNeverReplacesADigit() throws IOException {
        byte[] said = instead(HONEST, (doc, page, font, c) -> c.then("BDC", SPAN, aloud(OTHER_NUMBER)).show(NUMBER).then("EMC"));
        assertThat(number(said)).isEqualTo(NUMBER);
        byte[] nothing = instead(HONEST, (doc, page, font, c) -> c.then("BDC", SPAN, aloud(OTHER_NUMBER)).show(" ").then("EMC"));
        assertThat(number(nothing)).isNullOrEmpty();
        // For letters such as Hindi ones, the file often says only in this way what they mean.
        byte[] hindi = instead(HONEST, (doc, page, font, c) -> c.then("BDC", SPAN, aloud("\u0928\u092E\u0938\u094D\u0924\u0947")).show(lying(doc, page, font, Map.of('k', "\0")), "k").then("EMC"));
        assertThat(TextReader.read("a.pdf", hindi).pageTexts().getFirst()).contains("\u0928\u092E\u0938\u094D\u0924\u0947");
    }

    /** A false alarm costs a look by AI for each file, and there are only so many of them on a day. */
    @Test
    void honestPapersAreReadWithoutAi() throws IOException {
        List<byte[]> papers = new ArrayList<>();
        for (Scenario s : Scenario.values()) if (!s.scanned) for (int variant = 0; variant < 2; variant++) papers.add(PacketFactory.build(s, variant));
        for (int i = 0; i < 6; i++) papers.add(TestPacket.draw(TestPacket.unknown(i), TestPacket.unknown(i + 1), TestPacket.unknown(i + 2), ""));
        Vendor v = TestPacket.with(TestPacket.unknown(7), "accountNumber", "3388 0066 9911");
        papers.add(TestPacket.draw(v, v, v, ""));
        for (byte[] pdf : papers) {
            TextReader.Result text = TextReader.read("a.pdf", pdf);
            Set<Integer> pages = new TreeSet<>();
            text.docs().stream().filter(d -> d.type() != OTHER).forEach(d -> pages.add(d.page()));
            assertThat(text.complete()).isTrue();
            assertThat(HiddenText.find(pdf, pages)).noneMatch(HiddenText.Page::matters);
        }
    }

    // -------------------------------------------------------- the whole way of a paper

    /** An AI that sees the pages, or none. */
    private static AiReader ai(List<DocRead> sees) {
        return new AiReader() {
            @Override
            public boolean available() {
                return sees != null;
            }

            @Override
            public String name() {
                return "AI";
            }

            @Override
            public List<DocRead> read(String fileName, byte[] pdf) throws Unavailable {
                if (sees == null) throw new Unavailable("switched off");
                return sees;
            }

            @Override
            public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
                return TestPacket.sameAgain(fileName, read(fileName, pdf));
            }
        };
    }

    private static List<DocRead> honest() throws IOException {
        return TextReader.read("a.pdf", HONEST).docs().stream().map(d -> new DocRead(d.type(), d.fileName(), d.page(), d.fields(), "good", null, "AI")).toList();
    }

    private static ReadResult read(byte[] pdf, List<DocRead> sees) throws IOException {
        return new DocumentReader(ai(sees)).read(List.of(new InputFile("a.pdf", pdf, false)), false);
    }

    private static String account(ReadResult r, DocType type) {
        return r.docs().stream().filter(d -> d.type() == type).map(d -> d.get("accountNumber")).findFirst().orElse(null);
    }

    private static List<Finding> found(ReadResult r, Map<String, String> typed) {
        return RULES.reading(new Packet(r, typed));
    }

    @Test
    void theNumberOnThePageIsSavedAndNotTheOneBehindIt() throws IOException {
        byte[] tricked = tricks().get("every digit means another one");
        String stored = number(tricked);
        assertThat(stored).isNotEqualTo(NUMBER);

        ReadResult r = read(tricked, honest());
        assertThat(account(r, REGISTRATION_FORM)).isEqualTo(NUMBER);
        assertThat(r.conflicts()).contains(new Conflict(REGISTRATION_FORM, "accountNumber", stored, NUMBER));
        assertThat(found(r, Map.of())).anySatisfy(f -> {
            assertThat(f.code()).isEqualTo("HIDDEN_TEXT_CONFLICT");
            assertThat(f.outcome()).isEqualTo(Outcome.REVIEW);
            assertThat(f.explanation()).contains("The checks go on with " + NUMBER);
        });
        // A person has looked at the page and typed in what is there.
        assertThat(found(r, Map.of("REGISTRATION_FORM.accountNumber", NUMBER))).extracting(Finding::code).doesNotContain("HIDDEN_TEXT_CONFLICT");
    }

    @Test
    void withoutAiAPersonReadsThePage() throws IOException {
        ReadResult r = read(tricks().get("every digit means another one"), null);
        assertThat(account(r, REGISTRATION_FORM)).isNull();
        assertThat(account(r, BANK_PROOF)).isEqualTo(NUMBER); // the other pages are as they should be
        assertThat(r.unreadPages()).containsExactly("page 1 of a.pdf (it may show something else than what is stored in the file)");
        assertThat(r.looks()).allMatch(l -> l.details().stream().noneMatch(d -> d.page() == 1));
        assertThat(RuleEngine.needsManualRead(new Packet(r, Map.of()))).isTrue();
    }

    @Test
    void aPaperThatAiCannotFindIsNotTakenFromTheText() throws IOException {
        byte[] tricked = drawn(HONEST, 4, AppendMode.APPEND, (doc, page, c, x, y, right) -> c.drawImage(LosslessFactory.createFromImage(doc, picture("A HOLIDAY PICTURE")), 60, 300, 300, 40));
        List<DocRead> three = honest().stream().filter(d -> d.type() != BANK_PROOF).toList();
        ReadResult r = read(tricked, three);
        assertThat(account(r, BANK_PROOF)).isNull();
        assertThat(found(r, Map.of())).anySatisfy(f -> {
            assertThat(f.code()).isEqualTo("MANUAL_READ_NEEDED");
            assertThat(f.explanation()).contains("page 4 of a.pdf (AI sees something else on it").doesNotContain("AI was not available");
        });
    }

    /** White letters could turn "print" and "shop" into another address. */
    @Test
    void aHyphenThatNobodyCanSeeIsNotAdded() throws IOException {
        List<DocRead> seen = List.of(new DocRead(REGISTRATION_FORM, "a.pdf", 1, Map.of("email", "contact@printshop.example"), "good", null, "AI"));
        byte[] pdf = com.vendorgate.ToPdfTest.textPdf("Email", "contact@print-", "shop.example", "Phone 1");
        assertThat(DocumentReader.withPrintedEmail(seen, pdf, p -> true).getFirst().get("email")).isEqualTo("contact@print-shop.example");
        assertThat(DocumentReader.withPrintedEmail(seen, pdf, p -> false)).isEqualTo(seen);
    }

    // --------------------------------------------------- forms that are filled in on a screen

    /** A field on top of a page, as most programs fill in a form. */
    private static byte[] field(byte[] pdf, String value, boolean askToDraw, String picture) throws IOException {
        float[] at = place(HONEST);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDAcroForm form = new PDAcroForm(doc);
            doc.getDocumentCatalog().setAcroForm(form);
            PDResources fonts = new PDResources();
            fonts.put(COSName.getPDFName("Helv"), new PDType1Font(FontName.HELVETICA));
            form.setDefaultResources(fonts);
            if (askToDraw) form.setNeedAppearances(true);
            PDTextField f = new PDTextField(form);
            f.setPartialName("account");
            f.setDefaultAppearance("/Helv 10 Tf 0 g");
            form.getFields().add(f);
            PDAnnotationWidget w = f.getWidgets().getFirst();
            w.setRectangle(new PDRectangle(at[0], at[1] - 5, 120, 16));
            w.setPage(doc.getPage(0));
            w.setPrinted(true);
            doc.getPage(0).getAnnotations().add(w);
            if (picture != null) f.setValue(picture);
            f.getCOSObject().setString(COSName.V, value);
            return saved(doc);
        }
    }

    private static int[] dots(byte[] pdf) throws IOException {
        float[] at = place(HONEST);
        return SafePdf.open(pdf, doc -> {
            SafePdf.Drawn page = SafePdf.draw(doc, 1, 110, ImageType.GRAY);
            float s = page.scale();
            int x = (int) (at[0] * s), y = (int) ((PDRectangle.A4.getHeight() - at[1] - 11) * s);
            return page.image().getRaster().getSamples(x, y, (int) (100 * s), (int) (15 * s), 0, (int[]) null);
        });
    }

    /** They only store what was typed. The vendor was asked to fill in a form that was filled in. */
    @Test
    void whatWasTypedIntoAFormIsDrawn() throws IOException {
        Vendor v = TestPacket.unknown(3);
        byte[] blank = TestPacket.blank(v, v, v, v, List.of("FORM", "GST", "PAN", "BANK"), "accountNumber");
        int[] empty = dots(blank), right = dots(field(blank, NUMBER, false, NUMBER));
        assertThat(right).isNotEqualTo(empty);
        assertThat(dots(field(blank, NUMBER, false, null))).isEqualTo(right);
        assertThat(dots(field(blank, NUMBER, true, null))).isEqualTo(right);
        // The picture in the file is still the one of the empty form, or of what was typed before.
        assertThat(dots(field(blank, NUMBER, true, ""))).isEqualTo(right);
        assertThat(dots(field(blank, NUMBER, true, OTHER_NUMBER))).isEqualTo(right);

        // What is in a field is not part of the text of the page, so AI has to look at it.
        byte[] filled = field(blank, NUMBER, true, null);
        assertThat(number(filled)).isNullOrEmpty();
        assertThat(doubted(filled, 1)).isTrue();
        assertThat(account(read(filled, honest()), REGISTRATION_FORM)).isEqualTo(NUMBER);
        assertThat(read(filled, null).unreadPages()).singleElement().asString().startsWith("page 1 of a.pdf (it may show");
    }
}
