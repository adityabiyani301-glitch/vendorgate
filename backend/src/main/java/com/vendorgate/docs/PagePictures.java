package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Draws a page of a PDF as a picture, for the screen and for AI. */
public final class PagePictures {
    private PagePictures() {}

    private static final int LONGEST_SIDE = 2400;

    /** @throws IOException also when the page does not exist */
    public static byte[] jpeg(byte[] pdf, int page, int dpi) throws IOException {
        BufferedImage image;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            if (page < 1 || page > doc.getNumberOfPages()) throw new IOException("There is no page " + page);
            var size = doc.getPage(page - 1).getCropBox();
            // A page can be a poster, and then the picture would not fit into memory.
            float most = LONGEST_SIDE * 72f / Math.max(size.getWidth(), size.getHeight());
            image = new PDFRenderer(doc).renderImageWithDPI(page - 1, Math.min(dpi, most), ImageType.RGB);
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam how = writer.getDefaultWriteParam();
            how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            how.setCompressionQuality(0.85f);
            writer.write(null, new IIOImage(image, null, null), how);
            stream.flush();
            return out.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
