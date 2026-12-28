import java.awt.Color;
import java.io.File;
import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;

/**
 * Makes the numbered samples of the upload page: Numbered folder-with-the-original-files target-folder
 *
 * The originals have a form, a tax certificate and a bank letter. VendorGate also asks for the PAN record, so each file gets
 * one as its last page, in the same style. The other pages stay as they are. The names say nothing about the result.
 * Afterwards AI has to read the new files once, see RecordSamples in backend/src/test.
 */
public class Numbered {
    private static final String[][] FILES = {
        {"01-happy-path-nilgiri.pdf", "01-nilgiri-office-supplies.pdf", "Nilgiri Office Supplies Private Limited", "XXXCN0101A"},
        {"02-wrong-attachment-bluepeak.pdf", "02-bluepeak-logistics.pdf", "Bluepeak Logistics Private Limited", "XXXCB0202B"},
        // The same number as on the form. The one inside the GSTIN is another one.
        {"03-hidden-mismatch-sundar.pdf", "03-sundar-components.pdf", "Sundar Components Private Limited", "XXXCS0323C"},
        {"05-blocked-account-tritan.pdf", "05-tritan-trade-links.pdf", "Tritan Trade Links Private Limited", "XXXCT0505E"},
        {"06-shared-account-palmgrove.pdf", "06-palm-grove-foods.pdf", "Palm Grove Foods Private Limited", "XXXCP0606F"},
        {"07-shared-account-redwood.pdf", "07-redwood-packaging.pdf", "Redwood Packaging Private Limited", "XXXCR0707G"}};

    private static final PDType1Font PLAIN = new PDType1Font(FontName.HELVETICA), BOLD = new PDType1Font(FontName.HELVETICA_BOLD);
    private static final Color RED = new Color(154, 42, 42), DARK = new Color(28, 36, 48), GREY = new Color(91, 102, 117), LINE = new Color(201, 208, 216);

    public static void main(String[] a) throws IOException {
        for (String[] f : FILES) {
            try (PDDocument d = Loader.loadPDF(new File(a[0], f[0]))) {
                PDRectangle size = d.getPage(0).getMediaBox();
                PDPage page = new PDPage(size);
                d.addPage(page);
                try (var c = new PDPageContentStream(d, page, AppendMode.OVERWRITE, true)) {
                    float top = size.getHeight();
                    middle(c, size, top - 28, "SAMPLE - NOT A REAL DOCUMENT - FICTIONAL DATA FOR DEMONSTRATION");
                    middle(c, size, 24, "SAMPLE - NOT A REAL DOCUMENT");
                    text(c, BOLD, 18, DARK, 50, top - 66, "PAN Record");
                    text(c, PLAIN, 10, GREY, 50, top - 83, "Fictional Permanent Account Number issued by the Sample Tax Registry");
                    c.setStrokingColor(LINE);
                    c.moveTo(50, top - 94);
                    c.lineTo(size.getWidth() - 50, top - 94);
                    c.stroke();
                    String[][] rows = {{"PAN:", f[3]}, {"Name:", f[2]}, {"Type of holder:", "Company"}, {"Date of issue:", "12 February 2024"}, {"Status:", "Active"}};
                    float y = top - 124;
                    for (String[] r : rows) {
                        text(c, PLAIN, 10.5f, GREY, 50, y, r[0]);
                        text(c, PLAIN, 11.5f, DARK, 215, y, r[1]);
                        y -= 27;
                    }
                }
                d.save(new File(a[1], f[1]));
            }
        }
    }

    private static void middle(PDPageContentStream c, PDRectangle size, float y, String s) throws IOException {
        text(c, BOLD, 9, RED, (size.getWidth() - BOLD.getStringWidth(s) / 1000 * 9) / 2, y, s);
    }

    private static void text(PDPageContentStream c, PDType1Font font, float size, Color colour, float x, float y, String s) throws IOException {
        c.beginText();
        c.setFont(font, size);
        c.setNonStrokingColor(colour);
        c.newLineAtOffset(x, y);
        c.showText(s);
        c.endText();
    }
}
