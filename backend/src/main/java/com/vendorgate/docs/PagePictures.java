package com.vendorgate.docs;

import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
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

    /**
     * The same picture with red, green and blue one after the other, which is how a JPEG is written. From any other order
     * Java fetches every dot on its own, and that takes longer than all the rest.
     */
    static BufferedImage inRows(BufferedImage image) {
        if (image.getType() != BufferedImage.TYPE_INT_RGB) return image;
        int w = image.getWidth(), h = image.getHeight();
        byte[] all = new byte[w * h * 3];
        int[] row = new int[w];
        for (int y = 0, at = 0; y < h; y++) {
            image.getRaster().getDataElements(0, y, w, 1, row);
            for (int dot : row) {
                all[at++] = (byte) (dot >> 16);
                all[at++] = (byte) (dot >> 8);
                all[at++] = (byte) dot;
            }
        }
        WritableRaster dots = Raster.createInterleavedRaster(new DataBufferByte(all, all.length), w, h, w * 3, 3, new int[] {0, 1, 2}, null);
        return new BufferedImage(new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE), dots, false, null);
    }

    private static byte[] jpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam how = writer.getDefaultWriteParam();
            how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            how.setCompressionQuality(0.85f);
            writer.write(null, new IIOImage(inRows(image), null, null), how);
            stream.flush();
            return out.toByteArray();
        } finally {
            writer.dispose();
        }
    }
}
