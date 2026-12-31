package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import javax.swing.ImageIcon;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceGray;
import org.apache.pdfbox.pdmodel.graphics.image.CCITTFactory;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;

/** The quick way has to give exactly the picture that Java and the PDF library give, down to the last dot. */
class QuickPictureTest {
    private static final Random random = new Random(7);

    private static BufferedImage noise(int w, int h, int type) {
        BufferedImage image = new BufferedImage(w, h, type);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                switch (type) {
                    case BufferedImage.TYPE_BYTE_GRAY -> image.getRaster().setSample(x, y, 0, random.nextInt(5) == 0 ? 0 : 255);
                    // Dots that cannot be seen at all and those without any light passing through are the special ones.
                    case BufferedImage.TYPE_INT_ARGB -> image.setRGB(x, y, new int[] {0, 255, random.nextInt(256)}[random.nextInt(3)] << 24 | random.nextInt(1 << 24));
                    default -> image.setRGB(x, y, random.nextInt(1 << 24));
                }
            }
        }
        return image;
    }

    private static int[] dots(Image image) {
        Image ready = new ImageIcon(image).getImage();
        BufferedImage out = new BufferedImage(ready.getWidth(null), ready.getHeight(null), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setComposite(AlphaComposite.Src);
        g.drawImage(ready, 0, 0, null);
        g.dispose();
        return out.getRGB(0, 0, out.getWidth(), out.getHeight(), null, 0, out.getWidth());
    }

    @Test
    void aPictureBecomesSmallerExactlyLikeInJava() {
        for (int type : new int[] {BufferedImage.TYPE_INT_RGB, BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_BYTE_GRAY}) {
            for (int i = 0; i < 120; i++) {
                int w = 1 + random.nextInt(160), h = 1 + random.nextInt(160);
                int across = i % 4 == 0 ? Math.max(1, w / (1 + random.nextInt(5))) : 1 + random.nextInt(w), down = i % 4 == 0 ? Math.max(1, h / (1 + random.nextInt(5))) : 1 + random.nextInt(h);
                BufferedImage image = noise(w, h, type), quick = QuickPicture.of(image, type == BufferedImage.TYPE_BYTE_GRAY);
                assertThat(quick).isInstanceOf(QuickPicture.class);
                Image small = quick.getScaledInstance(across, down, Image.SCALE_SMOOTH);
                assertThat(small).as("worked out here and not by Java").isInstanceOf(BufferedImage.class);
                assertThat(dots(small)).as("%d: %d x %d to %d x %d", type, w, h, across, down).isEqualTo(dots(image.getScaledInstance(across, down, Image.SCALE_SMOOTH)));
            }
        }
    }

    /** These are left to Java: larger ones, ones that need more dots than can be added up exactly, and kinds that nobody has checked. */
    @Test
    void whatIsNotCertainIsLeftToJava() {
        QuickPicture quick = (QuickPicture) QuickPicture.of(noise(200, 100, BufferedImage.TYPE_INT_RGB), false);
        for (int[] size : new int[][] {{201, 50}, {50, 101}, {1, 1}}) {
            Image image = quick.getScaledInstance(size[0], size[1], Image.SCALE_SMOOTH);
            assertThat(image).isNotInstanceOf(BufferedImage.class);
            assertThat(dots(image)).hasSize(size[0] * size[1]);
        }
        assertThat(quick.getScaledInstance(20, 10, Image.SCALE_FAST)).isNotInstanceOf(BufferedImage.class);
        BufferedImage grey = new BufferedImage(20, 20, BufferedImage.TYPE_BYTE_GRAY), part = noise(20, 20, BufferedImage.TYPE_INT_RGB).getSubimage(2, 2, 10, 10), other = new BufferedImage(20, 20, BufferedImage.TYPE_3BYTE_BGR);
        for (BufferedImage image : new BufferedImage[] {grey, part, other}) assertThat(QuickPicture.of(image, false)).isSameAs(image);
    }

    private static BufferedImage photo(int w, int h, int type) {
        BufferedImage image = new BufferedImage(w, h, type);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (type != BufferedImage.TYPE_INT_ARGB) {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
        }
        for (int i = 0; i < 60; i++) {
            g.setColor(type == BufferedImage.TYPE_BYTE_BINARY ? Color.BLACK : new Color(random.nextInt(256), random.nextInt(256), random.nextInt(256), type == BufferedImage.TYPE_INT_ARGB ? 60 + random.nextInt(196) : 255));
            if (i % 2 == 0) g.drawString("Bank 9977 " + i, random.nextInt(w), random.nextInt(h));
            else g.drawOval(random.nextInt(w), random.nextInt(h), 20 + random.nextInt(60), 20 + random.nextInt(60));
        }
        g.dispose();
        return image;
    }

    private static COSArray numbers(int... all) {
        COSArray out = new COSArray();
        Arrays.stream(all).forEach(n -> out.add(COSInteger.get(n)));
        return out;
    }

    /** Every way in which scanners, phones and Word put a picture into a PDF. */
    @Test
    void aPageIsDrawnExactlyLikeByTheLibrary() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            Map<String, PDImageXObject> all = new LinkedHashMap<>();
            all.put("grey photo", JPEGFactory.createFromImage(doc, photo(700, 500, BufferedImage.TYPE_BYTE_GRAY), 0.8f));
            all.put("photo", JPEGFactory.createFromImage(doc, photo(700, 500, BufferedImage.TYPE_INT_RGB), 0.8f));
            all.put("screenshot", LosslessFactory.createFromImage(doc, photo(640, 480, BufferedImage.TYPE_INT_RGB)));
            all.put("grey screenshot", LosslessFactory.createFromImage(doc, photo(640, 480, BufferedImage.TYPE_BYTE_GRAY)));
            all.put("logo that can be seen through", LosslessFactory.createFromImage(doc, photo(500, 400, BufferedImage.TYPE_INT_ARGB)));
            all.put("fax", CCITTFactory.createFromImage(doc, photo(1200, 900, BufferedImage.TYPE_BYTE_BINARY)));
            PDImageXObject turned = LosslessFactory.createFromImage(doc, photo(300, 300, BufferedImage.TYPE_BYTE_GRAY));
            turned.setDecode(numbers(1, 0));
            all.put("grey the other way round", turned);
            PDImageXObject without = LosslessFactory.createFromImage(doc, photo(300, 300, BufferedImage.TYPE_INT_RGB));
            without.getCOSObject().setItem(COSName.MASK, numbers(250, 255, 250, 255, 250, 255));
            all.put("without its white", without);
            PDImageXObject mask = CCITTFactory.createFromImage(doc, photo(800, 600, BufferedImage.TYPE_BYTE_BINARY));
            mask.setStencil(true);
            mask.getCOSObject().removeItem(COSName.COLORSPACE);
            all.put("mask", mask);
            byte[] half = new byte[60 * 40 / 2];
            random.nextBytes(half);
            all.put("too short", new PDImageXObject(doc, new ByteArrayInputStream(half), null, 60, 40, 8, PDDeviceGray.INSTANCE));

            for (Map.Entry<String, PDImageXObject> e : all.entrySet()) {
                PDPage page = new PDPage();
                doc.addPage(page);
                PDImageXObject x = e.getValue();
                float high = 200f * x.getHeight() / x.getWidth();
                try (PDPageContentStream c = new PDPageContentStream(doc, page)) {
                    c.setNonStrokingColor(new Color(20, 40, 160));
                    c.drawImage(x, 40, 560, 200, high);
                    c.drawImage(x, 300, 600, 60, high * 0.3f);
                    c.drawImage(x, new Matrix(0, 180, -180 * high / 200, 0, 560, 380)); // a page that lay sideways
                    c.drawImage(x, new Matrix(150, 4.5f, -4.5f, 150 * high / 200, 60, 200)); // a little tilted
                    c.drawImage(x, 260, 60, 330, 330 * high / 200);
                }
                for (int dpi : new int[] {60, 110, 150, 200}) {
                    for (ImageType colours : new ImageType[] {ImageType.RGB, ImageType.GRAY}) {
                        int number = doc.getNumberOfPages();
                        PDFRenderer plain = new PDFRenderer(doc);
                        plain.setSubsamplingAllowed(false); // it would leave out dots, and we only do that with far larger pictures
                        BufferedImage here = SafePdf.draw(doc, number, dpi, colours).image(), there = plain.renderImageWithDPI(number - 1, dpi, colours);
                        assertThat(here.getRaster().getPixels(0, 0, here.getWidth(), here.getHeight(), (int[]) null)).as("%s at %d dpi, %s", e.getKey(), dpi, colours)
                                .isEqualTo(there.getRaster().getPixels(0, 0, there.getWidth(), there.getHeight(), (int[]) null));
                    }
                }
            }
        }
    }
}
