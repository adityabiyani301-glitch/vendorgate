package com.vendorgate.web;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.util.Matrix;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/** Draws the logo from the brand folder into a PDF: the shapes and the colours that are in the file, and nothing of its own. */
final class Logo {
    private static final String FILE = "/public/brand/sentinel-logo.svg";
    /** The letter of a command, or a number. */
    private static final Pattern PART = Pattern.compile("[A-Za-z]|-?(?:\\d+\\.?\\d*|\\.\\d+)");
    /** How far the handles of a curve are from its ends when four of them make a circle. */
    private static final float ROUND = 0.5523f;

    private Logo() {}

    /**
     * @param top the upper edge
     * @return how high the logo is at this width
     */
    static float draw(PDPageContentStream c, float x, float top, float width) throws IOException {
        Element logo = read();
        String[] size = logo.getAttribute("viewBox").split(" ");
        float scale = width / Float.parseFloat(size[2]);
        c.saveGraphicsState();
        // The file counts downwards, a PDF upwards.
        c.transform(new Matrix(scale, 0, 0, -scale, x, top));
        NodeList parts = logo.getElementsByTagName("*");
        for (int i = 0; i < parts.getLength(); i++) {
            Element e = (Element) parts.item(i);
            if (e.getTagName().equals("title")) continue;
            boolean line = e.hasAttribute("stroke");
            c.setNonStrokingColor(Color.decode(e.getAttribute("fill")));
            if (line) {
                c.setStrokingColor(Color.decode(e.getAttribute("stroke")));
                c.setLineWidth(number(e, "stroke-width"));
                c.setLineJoinStyle(e.getAttribute("stroke-linejoin").equals("round") ? 1 : 0);
            }
            switch (e.getTagName()) {
                case "path" -> path(c, e.getAttribute("d"));
                case "circle" -> circle(c, number(e, "cx"), number(e, "cy"), number(e, "r"));
                default -> throw new IOException("The logo has a part that cannot be drawn: " + e.getTagName());
            }
            if (line) c.fillAndStroke();
            else c.fill();
        }
        c.restoreGraphicsState();
        return scale * Float.parseFloat(size[3]);
    }

    private static Element read() throws IOException {
        try (InputStream in = Logo.class.getResourceAsStream(FILE)) {
            return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(in).getDocumentElement();
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("The logo cannot be read", e);
        }
    }

    private static float number(Element e, String name) {
        return Float.parseFloat(e.getAttribute(name));
    }

    /** Only the commands that count from the corner of the drawing. The files have no others. */
    private static void path(PDPageContentStream c, String d) throws IOException {
        Queue<String> parts = new ArrayDeque<>(PART.matcher(d).results().map(MatchResult::group).toList());
        float x = 0, y = 0, startX = 0, startY = 0;
        char command = 0;
        while (!parts.isEmpty()) {
            if (Character.isLetter(parts.peek().charAt(0))) command = parts.remove().charAt(0);
            // Numbers without a letter of their own belong to the same command as before.
            else if (command == 'M') command = 'L';
            switch (command) {
                case 'M' -> c.moveTo(startX = x = next(parts), startY = y = next(parts));
                case 'L' -> c.lineTo(x = next(parts), y = next(parts));
                case 'H' -> c.lineTo(x = next(parts), y);
                case 'V' -> c.lineTo(x, y = next(parts));
                case 'C' -> c.curveTo(next(parts), next(parts), next(parts), next(parts), x = next(parts), y = next(parts));
                case 'Q' -> {
                    // A PDF only has curves with two handles.
                    float qx = next(parts), qy = next(parts), toX = next(parts), toY = next(parts);
                    c.curveTo(x + (qx - x) * 2 / 3, y + (qy - y) * 2 / 3, toX + (qx - toX) * 2 / 3, toY + (qy - toY) * 2 / 3, toX, toY);
                    x = toX;
                    y = toY;
                }
                case 'Z', 'z' -> {
                    c.closePath();
                    x = startX;
                    y = startY;
                }
                default -> throw new IOException("The logo has a line that cannot be drawn: " + command);
            }
        }
    }

    private static float next(Queue<String> parts) {
        return Float.parseFloat(parts.remove());
    }

    /** Only the outline. The caller fills it or draws the line. */
    static void circle(PDPageContentStream c, float x, float y, float r) throws IOException {
        float h = r * ROUND;
        c.moveTo(x + r, y);
        c.curveTo(x + r, y + h, x + h, y + r, x, y + r);
        c.curveTo(x - h, y + r, x - r, y + h, x - r, y);
        c.curveTo(x - r, y - h, x - h, y - r, x, y - r);
        c.curveTo(x + h, y - r, x + r, y - h, x + r, y);
        c.closePath();
    }
}
