package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import org.apache.pdfbox.rendering.ImageType;

/** Draws a page of a PDF as a picture, for the screen and for AI. */
public final class PagePictures {
    private PagePictures() {}

    /** @throws IOException also when the page does not exist */
    public static byte[] jpeg(byte[] pdf, int page, int dpi) throws IOException {
        byte[] picture = SafePdf.open(pdf, doc -> page < 1 || page > doc.getNumberOfPages() ? null : jpeg(SafePdf.draw(doc, page, dpi, ImageType.RGB).image()));
        if (picture == null) throw new IOException("There is no page " + page);
        return picture;
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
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
