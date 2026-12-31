package com.vendorgate.docs;

import com.vendorgate.docs.Limits.TooHeavy;
import com.vendorgate.docs.Limits.Unreadable;
import com.vendorgate.docs.ToPdf.Refused;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Paint;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.SoftReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.filter.MissingImageReaderException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.pdmodel.fixup.processor.AcroFormDefaultsProcessor;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.color.PDColor;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceN;
import org.apache.pdfbox.pdmodel.graphics.color.PDPattern;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.pattern.PDShadingPattern;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.rendering.PageDrawer;
import org.apache.pdfbox.rendering.PageDrawerParameters;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens and draws PDF files that may have been built to do harm: pages as large as a football field, pictures that unpack
 * to gigabytes, drawings that hold themselves.
 */
public final class SafePdf {
    private SafePdf() {}

    private static final Logger log = LoggerFactory.getLogger(SafePdf.class);

    /** Most dots along the longer side of a page that is drawn. Paper up to A4 never comes near it. */
    private static final int LONGEST_SIDE = 2400;
    /** A larger picture inside a page is read with fewer dots. No drawing needs more than this. */
    static final double MOST_DOTS = 12_000_000;
    /** The smallest print on A4 has about 20,000 letters on a page. */
    static final int MOST_LETTERS = 40_000;
    /** One code in a file can stand for a few letters, such as "ffi", but not for a whole text. */
    private static final int LONGEST_LETTER = 16;
    /** Pictures in colours that have to be worked out dot by dot. Real ones are small emblems. */
    private static final double MOST_MIXED_DOTS = Growth.MOST_PIECES / 2.0;
    /** What everything in a file together may unpack to. */
    private static final long MOST_IN_ALL = 800L << 20;

    static {
        // Pictures from office scanners need two more decoders, and Java only finds them from here.
        ClassLoader before = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(SafePdf.class.getClassLoader());
        ImageIO.scanForPlugins();
        Thread.currentThread().setContextClassLoader(before);
    }

    /** Files that took too long or filled the memory. Nobody should wait for the same again, or bring the server down with it. */
    private static final Set<String> heavy = ConcurrentHashMap.newKeySet();
    private static volatile Consumer<String> remember = sha -> {};

    /**
     * @param before   files that were found out before the last restart
     * @param remember keeps the ones that are found out from now on
     */
    public static void known(Collection<String> before, Consumer<String> remember) {
        heavy.addAll(before);
        SafePdf.remember = remember;
    }

    public static void never(byte[] pdf) {
        String sha = Hashes.sha256(pdf);
        if (heavy.size() < 10_000 && heavy.add(sha)) remember.accept(sha);
    }

    private static boolean isKnown(byte[] pdf) {
        return !heavy.isEmpty() && heavy.contains(Hashes.sha256(pdf));
    }

    public interface Use<T> {
        T with(PDDocument doc) throws IOException;
    }

    /**
     * Opens a file, works with it and closes it, all within the usual limits.
     *
     * @throws Unreadable when the file is damaged, or too heavy
     */
    public static <T> T open(byte[] pdf, Use<T> use) throws IOException {
        if (isKnown(pdf)) throw TooHeavy.slow();
        try {
            return Limits.within(Limits.SECONDS, pdf, () -> {
                try (PDDocument doc = Brakes.open(pdf)) {
                    drawFields(doc);
                    return use.with(doc);
                }
            });
        } catch (TooHeavy e) {
            if (e.always) never(pdf);
            throw e;
        } catch (Limits.Busy e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            if (Thread.currentThread().isInterrupted()) throw e; // the app is being stopped
            log.warn("A damaged file, {}", Hashes.sha256(pdf), e);
            throw new Unreadable("It is damaged", e, Limits.DAMAGED);
        }
    }

    /** Most fields of a form that are drawn here, the longest text in one of them, and the longest list to choose from. */
    private static final int MOST_FIELDS = 500, LONGEST_TEXT = 2000, LONGEST_LIST = 1000;

    /**
     * Some programs only store what was typed into a form and leave it to others to draw it. Without this, such a form
     * would look empty, and the vendor would be asked to fill it in again.
     */
    private static void drawFields(PDDocument doc) {
        try {
            PDAcroForm form = doc.getDocumentCatalog().getAcroForm(null);
            if (form == null) return;
            boolean all = form.getNeedAppearances();
            new AcroFormDefaultsProcessor(doc).process();
            int n = 0;
            for (PDField f : form.getFieldTree()) {
                Limits.check();
                if (++n > MOST_FIELDS) return;
                if (f instanceof PDVariableText t && isUsual(t) && (all || t.getWidgets().stream().anyMatch(w -> w.getNormalAppearanceStream() == null))) draw(form, t);
            }
        } catch (TooHeavy e) {
            throw e;
        } catch (RuntimeException e) {
            log.info("The fields of a form could not be drawn: {}", e.toString());
        }
    }

    /** True for a field that somebody filled in, unless there is far more in it than in the field of any real form. */
    private static boolean isUsual(PDVariableText field) {
        String look = field.getDefaultAppearance();
        if (look != null && look.length() > LONGEST_TEXT || field.getCOSObject().getDictionaryObject(COSName.OPT) instanceof COSArray list && list.size() > LONGEST_LIST) return false;
        String value = field.getValueAsString();
        return value != null && !value.isBlank() && value.length() <= LONGEST_TEXT;
    }

    /** The picture that is in the file often still shows the empty field, and the new one would be drawn on top of it. */
    private static void draw(PDAcroForm form, PDVariableText field) {
        Map<COSDictionary, COSBase> before = new LinkedHashMap<>();
        for (PDAnnotationWidget w : field.getWidgets()) {
            before.put(w.getCOSObject(), w.getCOSObject().getItem(COSName.AP));
            w.getCOSObject().removeItem(COSName.AP);
        }
        try {
            form.refreshAppearances(List.of(field));
        } catch (TooHeavy e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            // This one stays as it was, and the others are still drawn.
            before.forEach((w, picture) -> w.setItem(COSName.AP, picture));
        }
    }

    static final String HEAVY = "is far too large when it is opened. Print it to a new PDF, or take a photo of each page, and try again";

    /**
     * Looks through a new file before anything else is done with it.
     *
     * @return the number of its pages
     * @throws Refused with the words for the person who sent it
     */
    public static int check(byte[] pdf, int maxPages) throws Refused {
        if (isKnown(pdf)) throw new Refused(HEAVY);
        try {
            return Limits.within(Limits.SECONDS, pdf, () -> {
                try (PDDocument doc = Brakes.open(pdf)) {
                    int says = doc.getNumberOfPages(), n = 0;
                    if (says > maxPages) throw new Refused("has " + says + " pages. The limit is " + maxPages);
                    // The number is only a note inside the file, and it can be wrong.
                    for (PDPage p : doc.getPages()) if (p != null && ++n > maxPages) throw new Refused("has more than " + maxPages + " pages. The limit is " + maxPages);
                    if (n == 0) throw new Refused("has no pages");
                    if (n != says) throw new Refused("is damaged and cannot be opened");
                    for (int i = 0; i < n; i++) doc.getPage(i);
                    measure(doc.getDocument());
                    return n;
                }
            });
        } catch (InvalidPasswordException e) {
            throw new Refused("is protected by a password. Remove the password and try again");
        } catch (Refused e) {
            throw e;
        } catch (TooHeavy e) {
            if (!e.always) throw new Limits.Busy(); // others need the memory at the moment
            never(pdf);
            throw new Refused(HEAVY);
        } catch (Limits.Busy e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new Refused("is damaged and cannot be opened");
        }
    }

    // ---------------------------------------------------------------- measuring

    /** Goes through everything in a file, unpacks it once without keeping it, and looks at the size of the pictures. */
    private static void measure(COSDocument doc) {
        Deque<COSObject> todo = new ArrayDeque<>();
        Set<COSObjectKey> seen = new HashSet<>();
        for (COSObjectKey key : List.copyOf(doc.getXrefTable().keySet())) todo.add(doc.getObjectFromPool(key));
        Growth.look(doc.getTrailer(), todo::add);
        long all = 0;
        while (!todo.isEmpty()) {
            COSObject next = todo.poll();
            if (!seen.add(next.getKey())) continue;
            try {
                COSBase entry = next.getObject();
                Growth.look(entry, todo::add);
                if (entry instanceof COSStream s) all += measure(s);
            } catch (TooHeavy e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                // Many files have a broken piece that nobody needs.
            }
            if (all > MOST_IN_ALL) throw Growth.heavy("It unpacks to too much");
        }
    }

    /** @return how much it is when it is unpacked, as far as that can be said without drawing it */
    private static long measure(COSStream s) throws IOException {
        boolean text = !COSName.IMAGE.equals(s.getCOSName(COSName.SUBTYPE)) && !COSName.EMBEDDED_FILE.equals(s.getCOSName(COSName.TYPE));
        Growth.Pieces pieces = text ? new Growth.Pieces() : null;
        // The library does each kind of packing only once, even if it is named twice.
        Map<Filter, String> filters = new LinkedHashMap<>();
        for (COSName name : new PDStream(s).getFilters()) filters.putIfAbsent(FilterFactory.INSTANCE.getFilter(name), name.getName());
        byte[] data = null;
        long all = 0;
        int i = 0;
        if (filters.isEmpty() && text) {
            try (InputStream in = s.createRawInputStream()) {
                all = in.transferTo(new Counted(false, pieces));
            }
        }
        for (Map.Entry<Filter, String> f : filters.entrySet()) {
            try (InputStream in = data != null ? new ByteArrayInputStream(data) : s.createRawInputStream()) {
                if (Brakes.isPicture(f.getValue())) {
                    Brakes.fits(f.getKey(), in.readAllBytes(), s, i);
                    break;
                }
                boolean last = i == filters.size() - 1;
                Counted out = new Counted(!last, last ? pieces : null);
                f.getKey().decode(in, out, s, i++);
                all += out.n;
                data = out.kept.toByteArray();
            }
        }
        if (text && pieces.together > (s.getInt(COSName.FUNCTION_TYPE, -1) == 4 ? Growth.MOST_NUMBERS : Growth.MOST_PIECES)) throw Growth.heavy("It holds too many small things");
        return all;
    }

    private static final class Counted extends OutputStream {
        final ByteArrayOutputStream kept = new ByteArrayOutputStream();
        final boolean keep;
        final Growth.Pieces pieces;
        long n;

        Counted(boolean keep, Growth.Pieces pieces) {
            this.keep = keep;
            this.pieces = pieces;
        }

        @Override
        public void write(int b) {
            n++;
            if (keep) kept.write(b);
            if (pieces != null) pieces.add((byte) b);
        }

        @Override
        public void write(byte[] b, int from, int length) {
            n += length;
            if (keep) kept.write(b, from, length);
            if (pieces != null) for (int i = from; i < from + length; i++) pieces.add(b[i]);
        }
    }

    // ------------------------------------------------------------------ drawing

    /**
     * @param scale    dots for each point of the page
     * @param complete false when a picture on the page could not be drawn, so the page may look empty and is not
     */
    record Drawn(BufferedImage image, float scale, boolean complete) {}

    static Drawn draw(PDDocument doc, int page, int dpi, ImageType colours) throws IOException {
        return draw(doc, page, dpi, colours, true);
    }

    /** Draws a page, which has a number from 1. A page as large as a poster gets fewer dots, so it always fits into memory. */
    static Drawn draw(PDDocument doc, int page, int dpi, ImageType colours, boolean withText) throws IOException {
        PDRectangle size = doc.getPage(page - 1).getCropBox();
        float longest = Math.max(size.getWidth(), size.getHeight()), use = longest > 0 ? Math.min(dpi, LONGEST_SIDE * 72f / longest) : dpi;
        List<Drawer> drawers = new ArrayList<>();
        PDFRenderer r = new PDFRenderer(doc) {
            @Override
            protected PageDrawer createPageDrawer(PageDrawerParameters p) throws IOException {
                drawers.add(new Drawer(p, withText));
                return drawers.getLast();
            }
        };
        r.setSubsamplingAllowed(true);
        BufferedImage image = r.renderImageWithDPI(page - 1, use, colours);
        return new Drawn(image, use / 72f, drawers.stream().noneMatch(d -> d.missing));
    }

    /** The commands that write letters on a page. */
    private static final Set<String> SHOWS = Set.of("Tj", "TJ", "'", "\"");

    private static final class Drawer extends PageDrawer {
        private final boolean withText;
        private int lines;
        boolean missing;

        Drawer(PageDrawerParameters p, boolean withText) throws IOException {
            super(p);
            this.withText = withText;
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            Limits.check();
            if (SHOWS.contains(operator.getName())) Growth.letters(getGraphicsState().getTextState().getFont());
            super.processOperator(operator, operands);
        }

        @Override
        protected void operatorException(Operator operator, List<COSBase> operands, IOException e) throws IOException {
            missing |= e instanceof MissingImageReaderException || List.of("Do", "BI").contains(operator.getName());
            super.operatorException(operator, operands, e);
        }

        @Override
        protected void showGlyph(Matrix m, PDFont font, int code, Vector v) throws IOException {
            Limits.check();
            if (withText) super.showGlyph(m, font, code, v);
        }

        // -------------------------------------------------------------- shapes

        /** Only what is inside such a shape is drawn from now on. */
        @Override
        public void clip(int windingRule) {
            super.clip(windingRule);
            simpler();
        }

        /** Letters can be used as such a shape as well. */
        @Override
        public void endText() throws IOException {
            boolean shape = getGraphicsState().getTextState().getRenderingMode().isClip();
            super.endText();
            if (shape) simpler();
        }

        /** When a shape is too tangled, the box around it is used. At worst, a little more is drawn than there should be. */
        private void simpler() {
            List<Path2D> shapes = getGraphicsState().getCurrentClippingPaths();
            for (int i = shapes.size() - 1; i >= 0 && Growth.tangled(shapes); i--) shapes.set(i, new Path2D.Double(shapes.get(i).getBounds2D()));
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            lines = 0;
            // A pattern or a run of colours is cut to the shape first.
            if (getGraphicsState().getNonStrokingColorSpace() instanceof PDPattern && Growth.tangled(List.of(getLinePath()))) {
                missing = true;
                getLinePath().reset();
            } else super.fillPath(windingRule);
        }

        @Override
        public void strokePath() throws IOException {
            lines = 0;
            super.strokePath();
        }

        @Override
        public void endPath() {
            lines = 0;
            super.endPath();
        }

        @Override
        public void lineTo(float x, float y) {
            if (++lines > Growth.MOST_PIECES) throw Growth.heavy("A shape in it has too many lines");
            super.lineTo(x, y);
        }

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            if (++lines > Growth.MOST_PIECES) throw Growth.heavy("A shape in it has too many lines");
            super.curveTo(x1, y1, x2, y2, x3, y3);
        }

        // ------------------------------------------------------------ pictures

        /** The same picture can be on a page many times. */
        private final Map<COSBase, SoftReference<BufferedImage>> ready = new IdentityHashMap<>();

        @Override
        public void drawImage(PDImage image) throws IOException {
            // Only its own kind of picture is asked by the library whether its layer is switched off.
            super.drawImage(image instanceof PDImageXObject x && x.getOptionalContent() != null ? image : quick(image, getSubsampling(image, null)));
        }

        @Override
        protected int getSubsampling(PDImage image, AffineTransform at) {
            // Office copiers put the writing into a very fine mask over a rough picture of the paper.
            double dots = dots(image);
            int most = Math.max(1, Math.min(image.getWidth(), image.getHeight()));
            try {
                if (image instanceof PDImageXObject x) {
                    for (PDImageXObject mask : new PDImageXObject[] {x.getSoftMask(), x.getMask()}) {
                        if (mask == null || dots(mask) <= dots) continue;
                        dots = dots(mask);
                        most = Integer.MAX_VALUE;
                    }
                }
            } catch (IOException e) {
                // It is drawn without its mask.
            }
            return Math.clamp((long) Math.ceil(Math.sqrt(dots / MOST_DOTS)), 1, most);
        }

        /** How many dots a picture has. Those that need much more work than others count for more. */
        private static double dots(PDImage image) {
            double dots = (double) image.getWidth() * image.getHeight();
            try {
                return image.getColorSpace() instanceof PDDeviceN ? dots * MOST_DOTS / MOST_MIXED_DOTS : dots;
            } catch (IOException | RuntimeException e) {
                return dots; // it will not be drawn at all
            }
        }

        /**
         * The same picture, made ready so that drawing it takes no longer than it has to. The writing on many office scans
         * is one fine mask that is filled with black, and it gets fewer dots. The library would need four bytes for every
         * dot, which is 140 MB for a page at 600 dpi.
         */
        private PDImage quick(PDImage image, int less) {
            return (PDImage) Proxy.newProxyInstance(PDImage.class.getClassLoader(), new Class<?>[] {PDImage.class}, (self, method, args) -> {
                if (method.getName().equals("getStencilImage")) return QuickPicture.of(less == 1 ? image.getStencilImage((Paint) args[0]) : filled(image, (Paint) args[0], less), false);
                if (method.getName().equals("getImage") && args != null && args[0] == null) {
                    SoftReference<BufferedImage> before = ready.get(image.getCOSObject());
                    BufferedImage picture = before == null ? null : before.get();
                    if (picture == null) ready.put(image.getCOSObject(), new SoftReference<>(picture = QuickPicture.of(image, less)));
                    return picture;
                }
                try {
                    return method.invoke(image, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            });
        }

        /** Every dot of the result stands for a small square of the mask, and is as dense as that square is full. */
        private static BufferedImage filled(PDImage mask, Paint paint, int less) throws IOException {
            int width = mask.getWidth(), height = mask.getHeight(), across = (width + less - 1) / less, down = (height + less - 1) / less;
            BufferedImage out = new BufferedImage(across, down, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.setPaint(paint);
            g.fillRect(0, 0, across, down);
            g.dispose();
            int[] dots = ((DataBufferInt) out.getRaster().getDataBuffer()).getData(), full = new int[across];
            boolean turned = mask.getDecode() != null && mask.getDecode().size() > 1 && mask.getDecode().toFloatArray()[0] > mask.getDecode().toFloatArray()[1];
            byte[] row = new byte[(width + 7) / 8];
            try (InputStream in = mask.createInputStream()) {
                for (int y = 0; y < height; y++) {
                    Limits.check();
                    int there = in.readNBytes(row, 0, row.length) * 8;
                    for (int x = 0; x < Math.min(width, there); x++) if ((row[x >> 3] >> 7 - (x & 7) & 1) == 0 != turned) full[x / less]++;
                    if (y % less != less - 1 && y != height - 1) continue;
                    int rows = y % less + 1, line = y / less * across;
                    for (int x = 0; x < across; x++) {
                        int cells = rows * Math.min(less, width - x * less), dense = (dots[line + x] >>> 24) * full[x] / cells;
                        dots[line + x] = dense << 24 | dots[line + x] & 0xFFFFFF;
                        full[x] = 0;
                    }
                }
            }
            return out;
        }

        // ------------------------------------------------------------- colours

        /**
         * Nets of coloured triangles are worked out in one go, and a few numbers can stand for more than a day of work.
         * They are only used in works of art, so they are left out.
         */
        @Override
        public void shadingFill(COSName name) throws IOException {
            if (isNet(getResources().getShading(name))) missing = true;
            else super.shadingFill(name);
        }

        @Override
        protected Paint getPaint(PDColor colour) throws IOException {
            if (colour.getColorSpace() instanceof PDPattern p && p.getPattern(colour) instanceof PDShadingPattern s && isNet(s.getShading())) {
                missing = true;
                return new Color(0, 0, 0, 0);
            }
            return super.getPaint(colour);
        }

        private static boolean isNet(PDShading s) {
            return s != null && s.getShadingType() > 3;
        }
    }

    /** Reads the letters of one page. */
    static class Text extends PDFTextStripper {
        private static final COSName ALOUD = COSName.getPDFName("ActualText");

        /** Words for a program that reads the page aloud. They stand for the letters that follow. */
        private static final class Aloud {
            final COSName tag;
            final COSDictionary words;
            boolean decided, used;

            Aloud(COSName tag, COSDictionary words) {
                this.tag = tag;
                this.words = words;
            }
        }

        private final Deque<Aloud> open = new ArrayDeque<>();
        private int letters;
        /** True when some of the text is not what the letters on the page say themselves. */
        boolean spoken;

        Text(int page) {
            setStartPage(page);
            setEndPage(page);
        }

        @Override
        protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
            Limits.check();
            if (SHOWS.contains(operator.getName())) Growth.letters(getGraphicsState().getTextState().getFont());
            super.processOperator(operator, operands);
        }

        @Override
        public final void beginMarkedContentSequence(COSName tag, COSDictionary properties) {
            open.push(new Aloud(tag, properties != null && properties.getString(ALOUD) != null ? properties : null));
        }

        @Override
        public final void endMarkedContentSequence() {
            Aloud last = open.poll();
            if (last != null && last.used) super.endMarkedContentSequence();
        }

        /** Letters that anybody can read. For others, such as Hindi ones, a file often only says in this way what they mean. */
        private static boolean plain(String s) {
            return s != null && !s.isEmpty() && s.chars().allMatch(c -> c >= ' ' && c < 0x370 || c >= 0x2000 && c < 0x2300);
        }

        /** With these words a file could show one number and say another, so they never stand for plain letters. */
        @Override
        protected final void processTextPosition(TextPosition t) {
            Limits.check();
            Aloud now = open.peek();
            if (now != null && now.words != null && !now.decided) {
                now.decided = true;
                now.used = !plain(t.getUnicode());
                spoken |= now.used;
                if (now.used) super.beginMarkedContentSequence(now.tag, now.words);
            }
            if (++letters <= MOST_LETTERS && (t.getUnicode() == null || t.getUnicode().length() <= LONGEST_LETTER)) letter(t);
        }

        void letter(TextPosition t) {
            super.processTextPosition(t);
        }

        /** True when there are more letters than fit on a page, so not all of them were read. */
        boolean tooMany() {
            return letters > MOST_LETTERS;
        }
    }
}
