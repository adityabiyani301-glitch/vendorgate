package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.docs.TextReader;
import com.vendorgate.docs.ToPdf;
import com.vendorgate.docs.ToPdf.Kind;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.rules.TaxIds;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Photos and Word files become PDFs that show the same thing. */
public class ToPdfTest {

    public static byte[] textPdf(String... lines) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                c.beginText();
                c.setFont(new PDType1Font(FontName.HELVETICA), 12);
                c.setLeading(20);
                c.newLineAtOffset(60, 700);
                for (String l : lines) {
                    c.showText(l);
                    c.newLine();
                }
                c.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** Red in the top left quarter, blue in the bottom right one, white in between. */
    static byte[] picture(String format, int w, int h) throws IOException {
        BufferedImage i = new BufferedImage(w, h, format.equals("png") ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = i.createGraphics();
        if (!format.equals("png")) {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
        }
        g.setColor(Color.RED);
        g.fillRect(0, 0, w / 2, h / 2);
        g.setColor(Color.BLUE);
        g.fillRect(w / 2, h / 2, w / 2, h / 2);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(i, format, out);
        return out.toByteArray();
    }

    static byte[] word(String body, Map<String, byte[]> more) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
                    + "<w:body>" + body + "</w:body></w:document>").getBytes(StandardCharsets.UTF_8));
            for (var e : more.entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue());
            }
        }
        return out.toByteArray();
    }

    static byte[] word(String body) throws IOException {
        return word(body, Map.of());
    }

    private static byte[] convert(byte[] file) throws Exception {
        ToPdf.Result r = ToPdf.convert(file, ToPdf.kind(file), 15);
        assertThat(ToPdf.convert(file, ToPdf.kind(file), 15).pdf()).as("the same file gives the same PDF").isEqualTo(r.pdf());
        return r.pdf();
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            PDFTextStripper s = new PDFTextStripper();
            s.setSortByPosition(true);
            return s.getText(d);
        }
    }

    /** The colour seen at a place on the page, given as a share of its width and height. */
    private static String colour(byte[] pdf, double x, double y) throws IOException {
        try (PDDocument d = Loader.loadPDF(pdf)) {
            BufferedImage i = new PDFRenderer(d).renderImage(0);
            Color c = new Color(i.getRGB((int) (i.getWidth() * x), (int) (i.getHeight() * y)));
            return c.getRed() > 200 && c.getGreen() > 200 && c.getBlue() > 200 ? "white" : c.getRed() > 200 ? "red" : c.getBlue() > 200 ? "blue" : c.toString();
        }
    }

    @Test
    void photosFillThePageAndTransparentPartsAreWhite() throws Exception {
        for (String format : new String[] {"jpg", "png"}) {
            byte[] pdf = convert(picture(format, 1240, 1754));
            assertThat(colour(pdf, 0.05, 0.05)).isEqualTo("red");
            assertThat(colour(pdf, 0.95, 0.95)).isEqualTo("blue");
            assertThat(colour(pdf, 0.9, 0.1)).as(format).isEqualTo("white");
            assertThat(TextReader.read("x", pdf).picturePages()).containsExactly(1);
        }
        try (PDDocument d = Loader.loadPDF(convert(picture("jpg", 6000, 3000)))) {
            assertThat(d.getPage(0).getMediaBox().getWidth()).isGreaterThan(d.getPage(0).getMediaBox().getHeight());
        }
    }

    @Test
    void aPhotoTakenSidewaysIsTurnedUpright() throws Exception {
        byte[] jpg = picture("jpg", 1754, 1240);
        // Red is top left in the stored picture. Turned a quarter to the right it is top right, and blue is bottom left.
        assertThat(colour(convert(held(jpg, 6)), 0.95, 0.05)).isEqualTo("red");
        assertThat(colour(convert(held(jpg, 6)), 0.05, 0.95)).isEqualTo("blue");
        assertThat(colour(convert(held(jpg, 8)), 0.05, 0.95)).isEqualTo("red");
        assertThat(colour(convert(held(jpg, 3)), 0.95, 0.9)).isEqualTo("red");
        assertThat(colour(convert(held(jpg, 1)), 0.05, 0.1)).isEqualTo("red");
    }

    /** Adds the note a phone writes about how it was held. */
    private static byte[] held(byte[] jpg, int orientation) throws IOException {
        byte[] note = {(byte) 0xFF, (byte) 0xE1, 0, 34, 'E', 'x', 'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
            0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpg, 0, 2);
        out.write(note);
        out.write(jpg, 2, jpg.length - 2);
        return out.toByteArray();
    }

    @Test
    void aWordFormKeepsLabelsValuesBoxesAndPictures() throws Exception {
        String cell = "<w:tc><w:p><w:r><w:t>%s</w:t></w:r></w:p></w:tc>";
        String body = "<w:p><w:r><w:t>VENDOR REGISTRATION </w:t></w:r><w:r><w:t>FORM</w:t></w:r></w:p>"
                + "<w:p><w:r><w:rPr><w:vanish/></w:rPr><w:t>secret words</w:t></w:r><w:del><w:r><w:delText>old words</w:delText></w:r></w:del></w:p>"
                + "<w:tbl><w:tblGrid><w:gridCol w:w=\"3000\"/><w:gridCol w:w=\"6000\"/></w:tblGrid>"
                + "<w:tr>" + cell.formatted("Legal name of business") + "<w:sdt><w:sdtContent>" + cell.formatted("Zoë &amp; Söhne Private Limited") + "</w:sdtContent></w:sdt></w:tr>"
                + "<w:tr>" + cell.formatted("Business type") + cell.formatted("\u2612 Private Limited \u2610 Public Limited") + "</w:tr>"
                + "<w:tr>" + cell.formatted("Tax number (VAT)") + cell.formatted("DE 129273398") + "</w:tr>"
                + "<w:tr>" + cell.formatted("Country") + cell.formatted("Germany") + "</w:tr></w:tbl>"
                + "<w:p><w:r><w:drawing><a:blip r:embed=\"rId7\"/></w:drawing></w:r></w:p>";
        byte[] pdf = convert(word(body, Map.of("word/media/a.png", picture("png", 200, 100), "word/_rels/document.xml.rels",
                "<Relationships><Relationship Id=\"rId7\" Target=\"media/a.png\"/></Relationships>".getBytes())));
        assertThat(text(pdf)).contains("VENDOR REGISTRATION FORM", "Legal name of business Zoë & Söhne Private Limited", "[X] Private Limited [ ] Public Limited")
                .doesNotContain("secret", "old words");
        var form = TextReader.read("x", pdf).docs().getFirst();
        assertThat(form.type()).isEqualTo(DocType.REGISTRATION_FORM);
        assertThat(form.get("legalName")).isEqualTo("Zoë & Söhne Private Limited");
        assertThat(form.get("entityType")).isEqualTo("Private Limited");
        assertThat(form.get("country")).isEqualTo("Germany");
        assertThat(form.get("taxNumber")).isEqualTo("DE 129273398");
        try (PDDocument d = Loader.loadPDF(pdf)) {
            assertThat(d.getPage(0).getResources().getXObjectNames()).hasSize(1);
        }
    }

    @Test
    void longWordFilesContinueOnTheNextPageUpToTheLimit() throws Exception {
        String line = "<w:p><w:r><w:t>A line with number %d.</w:t></w:r></w:p>";
        StringBuilder rows = new StringBuilder(), cell = new StringBuilder();
        for (int i = 0; i < 100; i++) rows.append(line.formatted(i));
        for (int i = 100; i < 200; i++) cell.append(line.formatted(i));
        String all = text(convert(word(rows + "<w:tbl><w:tr><w:tc>" + cell + "</w:tc></w:tr></w:tbl>")));
        for (int i = 0; i < 200; i++) assertThat(all).contains("number " + i + ".");
        assertThatThrownBy(() -> ToPdf.convert(word(rows.toString().repeat(12)), Kind.WORD, 15)).hasMessageContaining("more than 15 pages");
    }

    @Test
    void otherFilesAreRefusedWithAReason() throws Exception {
        assertThatThrownBy(() -> ToPdf.kind("hello there".getBytes())).hasMessageContaining("is not a PDF file");
        assertThatThrownBy(() -> ToPdf.kind(new byte[0])).hasMessageContaining("is empty").hasMessageContaining("is not a PDF file");
        assertThatThrownBy(() -> ToPdf.kind(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1})).hasMessageContaining(".docx");
        byte[] jpg = picture("jpg", 300, 300), png = picture("png", 300, 300);
        assertThatThrownBy(() -> ToPdf.convert(Arrays.copyOf(jpg, 30), Kind.JPEG, 15)).hasMessageContaining("damaged");
        png[16] = 0x00; png[17] = 0x01; png[20] = 0x00; png[21] = 0x01; // claims to be 65 thousand dots wide and high
        assertThatThrownBy(() -> ToPdf.convert(png, Kind.PNG, 15)).hasMessageContaining("too large");
        assertThatThrownBy(() -> ToPdf.convert(word("<w:p>"), Kind.WORD, 15)).hasMessageContaining("damaged");
        ByteArrayOutputStream other = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(other)) {
            zip.putNextEntry(new ZipEntry("xl/workbook.xml"));
        }
        assertThatThrownBy(() -> ToPdf.convert(other.toByteArray(), Kind.WORD, 15)).hasMessageContaining("is not a PDF file");
    }

    @Test
    void numbersFromOtherCountries() {
        assertThat(TaxIds.isRoutingNumber("991200443")).isTrue();
        assertThat(TaxIds.isRoutingNumber("991200434")).isFalse();
        assertThat(TaxIds.isAccountAbroad("GB82WEST12345698765432")).isTrue();
        assertThat(TaxIds.isAccountAbroad("GB82WEST12345698765423")).isFalse();
        assertThat(TaxIds.isAccountAbroad("4400718265")).isTrue();
        assertThat(TaxIds.country("U.S.A.")).isEqualTo("United States");
        assertThat(TaxIds.country(" ")).isNull();
    }
}
