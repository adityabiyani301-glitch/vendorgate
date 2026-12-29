package com.vendorgate.synth;

import com.vendorgate.docs.Marks;
import com.vendorgate.model.Model.Vendor;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Draws realistic but clearly labelled test submissions as PDF files. */
public final class PacketFactory {

    private final PDFont regular = new PDType1Font(FontName.HELVETICA);
    private final PDFont bold = new PDType1Font(FontName.HELVETICA_BOLD);

    /** Named after the vendor, so nobody knows from the name what comes out. No two of these files have the same one. */
    public static String fileName(Scenario s, int variant) {
        return World.fileName(vendor(s, variant));
    }

    /** Which one of its scenario a file is. The files of older cases still have their number in the name. */
    public static int variant(Scenario s, String fileName) {
        Matcher old = Pattern.compile("-(\\d+)\\.pdf$").matcher(fileName);
        if (old.find()) return Math.floorMod(Integer.parseInt(old.group(1)) - 1, World.VARIANTS);
        return IntStream.range(0, World.VARIANTS).filter(v -> fileName(s, v).equals(fileName)).findFirst().orElse(0);
    }

    /** The PDF for one scenario. The same scenario and variant always give the same file. */
    public static byte[] build(Scenario s, int variant) {
        byte[] clean = new PacketFactory().draw(s, variant);
        try {
            return switch (s) {
                case CLEAN_SCAN -> scan(clean, variant, 14, 1);
                case UNREADABLE_SCAN -> scan(clean, variant, 150, 14);
                default -> clean;
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The same packet before "scanning". Tests use it to know what a perfect reader would see. */
    public static byte[] buildUnscanned(Scenario s, int variant) {
        return new PacketFactory().draw(s, variant);
    }

    /** What a vendor would send after being asked for corrections: the same business, everything right. */
    public static byte[] buildCorrected(Scenario s, int variant) {
        return new PacketFactory().drawPacket(World.fresh(s, variant), null, variant);
    }

    private static Vendor vendor(Scenario s, int variant) {
        return switch (s) {
            case BANK_CHANGE -> World.existing(variant);
            case DUPLICATE_VENDOR -> World.existing(World.VARIANTS + variant);
            default -> World.fresh(s, variant);
        };
    }

    private byte[] draw(Scenario s, int variant) {
        return drawPacket(vendor(s, variant), s, variant);
    }

    private byte[] drawPacket(Vendor v, Scenario s, int variant) {
        String gstin = v.gstin(), certificateGstin = v.gstin(), account = v.accountNumber(), ifsc = v.ifsc();
        String holder = v.accountHolder(), bank = v.bankName();
        if (s != null) {
            switch (s) {
                case BANK_CHANGE -> account = World.changedAccount(v);
                case TRADE_NAME_ACCOUNT -> holder = World.tradingName(v);
                case GSTIN_PAN_MISMATCH -> {
                    gstin = World.gstin(v.gstin().substring(0, 2), World.fresh(Scenario.CLEAN, variant).pan());
                    certificateGstin = gstin;
                }
                case GSTIN_TYPO -> {
                    char wrong = gstin.charAt(8) == '9' ? '0' : (char) (gstin.charAt(8) + 1);
                    gstin = gstin.substring(0, 8) + wrong + gstin.substring(9);
                }
                case SHARED_ACCOUNT -> {
                    Vendor other = World.existing(World.EXISTING - 1 - variant);
                    account = other.accountNumber();
                    ifsc = other.ifsc();
                    bank = other.bankName();
                }
                default -> { }
            }
        }
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.setDocumentId((long) v.pan().hashCode() * 31 + (s == null ? 99 : s.ordinal()));
            boolean change = s == Scenario.BANK_CHANGE;
            form(doc, v, gstin, holder, account, ifsc, bank, change, s != Scenario.UNSIGNED, variant);
            certificate(doc, v, certificateGstin, List.of());
            pan(doc, v);
            if (s == Scenario.WRONG_DOCUMENT) electricityBill(doc, v);
            else if (s != Scenario.MISSING_DOCUMENT) {
                if (variant % 2 == 0) cheque(doc, holder, account, ifsc, bank);
                else bankLetter(doc, holder, account, ifsc, bank);
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Draws one file of the test pack. Every page can show different details, and any page can be left out. */
    static byte[] build(TestPack.Draft d, List<String> pages, int number) {
        PacketFactory f = new PacketFactory();
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.setDocumentId(number * 100L + pages.hashCode());
            for (String page : pages) {
                switch (page) {
                    case "FORM", "OLD_FORM" -> {
                        Vendor v = page.equals("FORM") ? d.form : d.oldForm;
                        f.form(doc, v, v.gstin(), v.accountHolder(), v.accountNumber(), v.ifsc(), v.bankName(), d.change, d.signed,
                                d.stamped, d.declared, d.signer, d.stampOwner, d.shake, number % 15, d);
                    }
                    case "GST" -> f.certificate(doc, d.certificate, d.certificate.gstin(), d.moreOnCertificate);
                    case "PAN" -> f.pan(doc, d.panCard);
                    case "BANK" -> {
                        Vendor v = d.bankProof;
                        if (number % 2 == 0) f.cheque(doc, v.accountHolder(), v.accountNumber(), v.ifsc(), v.bankName());
                        else f.bankLetter(doc, v.accountHolder(), v.accountNumber(), v.ifsc(), v.bankName());
                    }
                    case "BLANK" -> doc.addPage(new PDPage(PDRectangle.A4));
                    default -> throw new IllegalArgumentException(page);
                }
            }
            doc.save(out);
            return switch (d.scan) {
                case "GOOD" -> scan(out.toByteArray(), number, 14, 1);
                case "NOISY" -> scan(out.toByteArray(), number, 45, 1);
                case "UNREADABLE" -> scan(out.toByteArray(), number, 150, 14);
                default -> out.toByteArray();
            };
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------ pages

    private void form(PDDocument doc, Vendor v, String gstin, String holder, String account, String ifsc, String bank,
                      boolean change, boolean signed, int variant) throws IOException {
        form(doc, v, gstin, holder, account, ifsc, bank, change, signed, signed && variant % 4 != 3, true, v.pan(), v.pan(), 0, variant, new TestPack.Draft(v));
    }

    /** The signature or stamp of a business as a small picture. This is what our records hold. */
    public static BufferedImage specimen(Marks.Kind kind, String pan) {
        try (PDDocument doc = new PDDocument()) {
            boolean signature = kind == Marks.Kind.SIGNATURE;
            PDPage page = new PDPage(signature ? new PDRectangle(180, 60) : new PDRectangle(120, 60));
            doc.addPage(page);
            try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                if (signature) signature(c, new Random(pan.hashCode()), 0, 12, 24);
                else stamp(c, new Random(pan.hashCode()), 60, 30);
            }
            return new PDFRenderer(doc).renderImageWithDPI(0, 150, ImageType.GRAY);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void form(PDDocument doc, Vendor v, String gstin, String holder, String account, String ifsc, String bank, boolean change,
                      boolean signed, boolean stamped, boolean declared, String signer, String stampOwner, float shake, int variant,
                      TestPack.Draft more) throws IOException {
        try (PDPageContentStream c = page(doc, "VENDOR REGISTRATION FORM", new Color(28, 52, 92))) {
            float y = 742;
            y = section(c, "1. Business details", y);
            y = row(c, "Request type", box(!change) + " New vendor    " + box(change) + " Change to existing details", y);
            y = row(c, "Legal name of business", v.legalName(), y);
            y = row(c, "Trading name", v.tradeName(), y);
            String t = v.entityType() == null ? "" : v.entityType();
            y = row(c, "Business type", box(t.startsWith("Private")) + " Private Limited  " + box(t.startsWith("Public"))
                    + " Public Limited  " + box(t.startsWith("LLP")) + " LLP / Partnership  "
                    + box(t.startsWith("Sole") || more.alsoSole) + " Sole Proprietor", y);
            y = row(c, "Registered address", v.address(), y);
            y = row(c, "State", v.state(), y);
            y = row(c, "PAN", v.pan(), y);
            y = row(c, "GSTIN", gstin, y);
            y = row(c, "MSME registered", box(variant % 3 == 0) + " Yes  " + box(variant % 3 != 0) + " No", y);
            for (String[] r : more.moreOnForm) y = row(c, r[0], r[1], y);
            y = section(c, "2. Contact", y - 6);
            y = row(c, "Contact person", v.contactName(), y);
            y = row(c, "Email", v.email(), y);
            y = row(c, "Phone", v.phone(), y);
            y = section(c, "3. Bank account for payments", y - 6);
            y = row(c, "Bank name", bank, y);
            y = row(c, "Account holder name", holder, y);
            y = row(c, "Account number", account, y);
            y = row(c, "IFSC code", ifsc, y);
            y = section(c, "4. Declaration", y - 6);
            text(c, regular, 10, 50, y, box(declared) + " I declare that the details above are true and complete.");
            text(c, regular, 10, 50, y - 20, "Date");
            text(c, regular, 10, 200, y - 20, more.date != null ? more.date : String.format("%02d December 2026", 1 + variant));

            c.setStrokingColor(Color.GRAY);
            c.setLineWidth(0.7f);
            line(c, 50, 92, 230, 92);
            line(c, 330, 92, 510, 92);
            text(c, regular, 9, 50, 80, "Authorised signature");
            text(c, regular, 9, 330, 80, "Company stamp (optional)");
            if (signed) signature(c, new Random(signer.hashCode()), shake, 62, 112);
            if (stamped) stamp(c, new Random(stampOwner.hashCode()), 400, 122);
        }
    }

    private void certificate(PDDocument doc, Vendor v, String gstin, List<String[]> more) throws IOException {
        try (PDPageContentStream c = page(doc, "GST REGISTRATION CERTIFICATE", new Color(32, 92, 66))) {
            float y = 725;
            y = row(c, "Registration number (GSTIN)", gstin, y);
            y = row(c, "Legal name", v.legalName(), y);
            y = row(c, "Trade name, if any", v.tradeName(), y);
            y = row(c, "Constitution of business", v.entityType(), y);
            y = row(c, "Principal place of business", v.address(), y);
            y = row(c, "State of registration", v.state(), y);
            y = row(c, "Type of registration", "Regular", y);
            for (String[] r : more) y = row(c, r[0], r[1], y);
        }
    }

    private void pan(PDDocument doc, Vendor v) throws IOException {
        try (PDPageContentStream c = page(doc, "PERMANENT ACCOUNT NUMBER RECORD", new Color(110, 66, 24))) {
            float y = 725;
            y = row(c, "Permanent Account Number", v.pan(), y);
            row(c, "Name", v.legalName(), y);
        }
    }

    private void cheque(PDDocument doc, String holder, String account, String ifsc, String bank) throws IOException {
        try (PDPageContentStream c = page(doc, "CANCELLED CHEQUE", new Color(70, 50, 110))) {
            c.setStrokingColor(Color.GRAY);
            c.addRect(50, 470, 495, 230);
            c.stroke();
            text(c, bold, 13, 65, 675, bank);
            text(c, regular, 10, 65, 640, "Pay");
            line(c, 95, 638, 520, 638);
            row(c, "Account holder", holder, 595, 65);
            row(c, "Account no.", account, 570, 65);
            row(c, "IFSC", ifsc, 545, 65);
            c.setStrokingColor(new Color(170, 40, 40));
            c.setLineWidth(2);
            line(c, 300, 480, 530, 535);
            line(c, 320, 475, 540, 528);
        }
    }

    private void bankLetter(PDDocument doc, String holder, String account, String ifsc, String bank) throws IOException {
        try (PDPageContentStream c = page(doc, "BANK ACCOUNT CONFIRMATION", new Color(70, 50, 110))) {
            text(c, bold, 13, 50, 725, bank);
            text(c, regular, 10, 50, 700, "To whom it may concern: we confirm that the account below is held with us and is active.");
            float y = 670;
            y = row(c, "Customer name", holder, y);
            y = row(c, "Account number", account, y);
            row(c, "IFSC", ifsc, y);
        }
    }

    private void electricityBill(PDDocument doc, Vendor v) throws IOException {
        try (PDPageContentStream c = page(doc, "ELECTRICITY BILL", new Color(130, 96, 10))) {
            float y = 725;
            y = row(c, "Consumer", v.legalName(), y);
            y = row(c, "Consumer number", "0000-77-1234", y);
            y = row(c, "Billing month", "November 2026", y);
            row(c, "Amount due", "INR 8,412.00", y);
        }
    }

    // ---------------------------------------------------------------- drawing

    private PDPageContentStream page(PDDocument doc, String title, Color band) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        doc.addPage(page);
        PDPageContentStream c = new PDPageContentStream(doc, page);
        c.setNonStrokingColor(band);
        c.addRect(0, 782, PDRectangle.A4.getWidth(), 60);
        c.fill();
        c.setNonStrokingColor(Color.WHITE);
        text(c, bold, 17, 50, 806, title);
        c.setNonStrokingColor(Color.DARK_GRAY);
        text(c, regular, 8, 50, 24, "Made-up test document. Not a real record and not issued by any authority.");
        c.setNonStrokingColor(Color.BLACK);
        return c;
    }

    private float section(PDPageContentStream c, String title, float y) throws IOException {
        text(c, bold, 11, 50, y, title);
        return y - 23;
    }

    private float row(PDPageContentStream c, String label, String value, float y) throws IOException {
        return row(c, label, value, y, 50);
    }

    private float row(PDPageContentStream c, String label, String value, float y, float x) throws IOException {
        c.setNonStrokingColor(Color.DARK_GRAY);
        text(c, regular, 10, x, y, label);
        c.setNonStrokingColor(Color.BLACK);
        if (value != null) text(c, regular, 10, x + 150, y, value);
        c.setStrokingColor(new Color(215, 215, 215));
        c.setLineWidth(0.5f);
        line(c, x + 150, y - 5, 540, y - 5);
        return y - 22;
    }

    private static String box(boolean ticked) {
        return ticked ? "[X]" : "[ ]";
    }

    private static void text(PDPageContentStream c, PDFont font, float size, float x, float y, String s) throws IOException {
        c.beginText();
        c.setFont(font, size);
        c.newLineAtOffset(x, y);
        c.showText(s);
        c.endText();
    }

    private static void line(PDPageContentStream c, float x1, float y1, float x2, float y2) throws IOException {
        c.moveTo(x1, y1);
        c.lineTo(x2, y2);
        c.stroke();
    }

    /** @param shake how much the hand varies, in points. Nobody signs exactly the same way twice. */
    private static void signature(PDPageContentStream c, Random r, float shake, float x, float y) throws IOException {
        Random hand = new Random(7);
        c.setStrokingColor(new Color(24, 38, 140));
        c.setLineWidth(1.6f);
        c.moveTo(x, y);
        float start = x;
        int strokes = 4 + r.nextInt(5);
        for (int i = 0; i < strokes; i++) {
            float nx = x + (i == 0 ? 8 : -3) + r.nextFloat() * 110 / strokes + 5;
            // Tall first letter, then loops of very different height.
            float up = (i == 0 ? 34 : 6) + r.nextFloat() * (r.nextInt(3) == 0 ? 44 : 16), down = r.nextFloat() * 18;
            c.curveTo(x - 4 + r.nextFloat() * 14 + vary(hand, shake), y + up + vary(hand, shake), nx - r.nextFloat() * 14 + vary(hand, shake),
                    y - down + vary(hand, shake), nx, y + 10 * r.nextFloat() + vary(hand, shake));
            x = nx;
        }
        if (r.nextBoolean()) c.curveTo(x + 14, y + 26, start + 30, y - 4 + 14 * r.nextFloat(), start + 10 + r.nextFloat() * 30, y + 18 * r.nextFloat());
        c.stroke();
    }

    private static float vary(Random hand, float shake) {
        return shake == 0 ? 0 : (hand.nextFloat() * 2 - 1) * shake;
    }

    /** An oval or a box with an emblem inside. Proportions and emblem are different for every business. */
    private static void stamp(PDPageContentStream c, Random r, float x, float y) throws IOException {
        c.setStrokingColor(new Color(150, 30, 60));
        c.setLineWidth(1.8f);
        boolean oval = r.nextBoolean();
        float w = 20 + r.nextInt(28), h = 14 + r.nextInt(7), k = 0.5523f;
        if (oval) {
            c.moveTo(x + w, y);
            c.curveTo(x + w, y + h * k, x + w * k, y + h, x, y + h);
            c.curveTo(x - w * k, y + h, x - w, y + h * k, x - w, y);
            c.curveTo(x - w, y - h * k, x - w * k, y - h, x, y - h);
            c.curveTo(x + w * k, y - h, x + w, y - h * k, x + w, y);
        } else {
            c.addRect(x - w, y - h, 2 * w, 2 * h);
        }
        int corners = 5 + r.nextInt(5);
        double turn = r.nextDouble() * Math.PI;
        for (int i = 0; i < corners; i++) {
            double angle = turn + 2 * Math.PI * i / corners, size = 0.22 + 0.5 * r.nextDouble();
            float px = x + (float) (w * size * Math.cos(angle)), py = y + (float) (h * size * Math.sin(angle));
            if (i == 0) c.moveTo(px, py);
            else c.lineTo(px, py);
        }
        c.closePath();
        c.stroke();
    }

    // --------------------------------------------------------------- scanning

    /** Turns a clean PDF into page pictures: tilted, grainy and compressed, with no text inside. */
    private static byte[] scan(byte[] pdf, int seed, int noise, int blur) throws IOException {
        Random r = new Random(seed * 101L + noise);
        try (PDDocument in = org.apache.pdfbox.Loader.loadPDF(pdf); PDDocument out = new PDDocument();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            out.setDocumentId((long) seed * 1000 + noise);
            PDFRenderer renderer = new PDFRenderer(in);
            for (int i = 0; i < in.getNumberOfPages(); i++) {
                BufferedImage clean = renderer.renderImageWithDPI(i, 130, ImageType.GRAY);
                BufferedImage page = new BufferedImage(clean.getWidth(), clean.getHeight(), BufferedImage.TYPE_BYTE_GRAY);
                Graphics2D g = page.createGraphics();
                g.setColor(new Color(246, 246, 246));
                g.fillRect(0, 0, page.getWidth(), page.getHeight());
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                g.rotate(Math.toRadians(r.nextDouble() * 2 - 1), page.getWidth() / 2.0, page.getHeight() / 2.0);
                g.drawImage(clean, 0, 0, null);
                g.dispose();
                if (blur > 1) page = shrinkAndStretch(page, blur);
                for (int y = 0; y < page.getHeight(); y++) {
                    for (int x = 0; x < page.getWidth(); x++) {
                        int level = page.getRaster().getSample(x, y, 0) + (int) (r.nextGaussian() * noise);
                        page.getRaster().setSample(x, y, 0, Math.clamp(level, 0, 255));
                    }
                }
                PDPage target = new PDPage(PDRectangle.A4);
                out.addPage(target);
                PDImageXObject image = JPEGFactory.createFromImage(out, page, 0.6f);
                try (PDPageContentStream c = new PDPageContentStream(out, target)) {
                    c.drawImage(image, 0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight());
                }
            }
            out.save(bytes);
            return bytes.toByteArray();
        }
    }

    private static BufferedImage shrinkAndStretch(BufferedImage in, int factor) {
        BufferedImage small = new BufferedImage(in.getWidth() / factor, in.getHeight() / factor, in.getType());
        Graphics2D g = small.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(in, 0, 0, small.getWidth(), small.getHeight(), null);
        g.dispose();
        BufferedImage big = new BufferedImage(in.getWidth(), in.getHeight(), in.getType());
        g = big.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(small, 0, 0, big.getWidth(), big.getHeight(), null);
        g.dispose();
        return big;
    }
}
