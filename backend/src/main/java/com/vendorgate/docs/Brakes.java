package com.vendorgate.docs;

import java.io.ByteArrayInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.filter.DecodeOptions;
import org.apache.pdfbox.filter.DecodeResult;
import org.apache.pdfbox.filter.Filter;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType4;
import org.apache.pdfbox.pdmodel.common.function.type4.ExecutionContext;
import org.apache.pdfbox.pdmodel.common.function.type4.Operator;
import org.apache.pdfbox.pdmodel.common.function.type4.Operators;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The PDF library does a lot in one go, where nothing can stop it. These are brakes inside of it: wherever it reads the
 * file, unpacks something or works out a colour, the limits for time and memory are looked at. They hold for everything
 * in a file, no matter where it is hidden.
 */
final class Brakes {
    private Brakes() {}

    private static final Logger log = LoggerFactory.getLogger(Brakes.class);

    /** What one piece of a file may unpack to: a page scanned at 300 dpi without any loss has 26 MB. */
    static final long MOST_UNPACKED = Math.clamp(Runtime.getRuntime().maxMemory() / 3, 60L << 20, 250L << 20);
    /** This kind of picture needs up to 20 bytes of memory for every dot, whatever size it is drawn in. */
    private static final long MOST_JPEG_2000 = Math.clamp(Runtime.getRuntime().maxMemory() / 20, 10_000_000, 60_000_000);

    static {
        try {
            Map<COSName, Filter> filters = inside(FilterFactory.class, "filters", FilterFactory.INSTANCE);
            Map<Filter, Filter> mine = new IdentityHashMap<>(); // one of them can have two names
            filters.replaceAll((name, real) -> mine.computeIfAbsent(real, f -> new Unpacker(f, name.getName())));
            Map<String, Operator> steps = inside(Operators.class, "operators", inside(PDFunctionType4.class, "OPERATORS", null));
            steps.replaceAll((name, real) -> new Step(real));
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.error("The PDF library was changed, so files that were built to do harm cannot be stopped", e);
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T inside(Class<?> of, String name, Object where) throws ReflectiveOperationException {
        Field f = of.getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(where);
    }

    /** Opens a file. Nothing else may be used for a file that somebody has sent. */
    static PDDocument open(byte[] pdf) throws IOException {
        return new Parser(new Source(pdf)).parse();
    }

    // ----------------------------------------------------------------- reading

    /** The file, letter by letter as the library reads it. Everything that it finds there is counted. */
    private static final class Source extends RandomAccessReadBuffer {
        private final Growth.Pieces pieces = new Growth.Pieces();
        private long seen;
        private int reads;

        Source(byte[] pdf) {
            super(pdf);
        }

        @Override
        public int read() throws IOException {
            long at = pointer;
            int b = super.read();
            if ((++reads & 0xFFF) == 0) Limits.check();
            if (b >= 0 && at >= seen) {
                seen = at + 1;
                pieces.add((byte) b);
                if (pieces.all > Growth.MOST_PIECES) throw Growth.heavy("It holds too many small things");
            }
            return b;
        }

        @Override
        public void seek(long position) throws IOException {
            super.seek(position);
            seen = pointer;
            pieces.next();
        }

        /** The library looks a few letters ahead all the time. They are not counted again. */
        @Override
        public void rewind(int bytes) throws IOException {
            super.seek(pointer - bytes);
        }
    }

    private static final class Parser extends PDFParser {
        private final Growth.Pieces pieces = new Growth.Pieces();
        private final Set<Long> seen = new HashSet<>();

        Parser(Source source) throws IOException {
            super(source, "", null, null, IOUtils.createMemoryOnlyStreamCache());
        }

        /** Only the table of what is where in the file has widths. Every line of it becomes an entry in the memory. */
        @Override
        protected COSStream parseCOSStream(COSDictionary about) throws IOException {
            COSStream s = super.parseCOSStream(about);
            if (about.getDictionaryObject(COSName.W) instanceof COSArray widths) {
                long line = 0;
                for (int i = 0; i < widths.size(); i++) line += Math.max(0, widths.getInt(i, 0));
                try (InputStream in = s.createInputStream()) {
                    if (line == 0 || in.transferTo(OutputStream.nullOutputStream()) / line > Growth.MOST_PIECES) throw Growth.heavy("It holds too many small things");
                } catch (IOException e) {
                    // The library will find that out as well.
                }
            }
            return s;
        }

        /** Entries that are packed together. As soon as one of them is needed, all of them come into the memory. */
        @Override
        protected COSBase parseObjectStreamObject(long number, COSObjectKey key) throws IOException {
            if (seen.add(number) && document.getObjectFromPool(getObjectKey(number, 0)).getObject() instanceof COSStream s) {
                pieces.next();
                try (InputStream in = s.createInputStream()) {
                    byte[] some = new byte[1 << 13];
                    for (int n; (n = in.read(some)) > 0; ) {
                        for (int i = 0; i < n; i++) pieces.add(some[i]);
                        if (pieces.all > Growth.MOST_PIECES) throw Growth.heavy("It holds too many small things");
                    }
                } catch (IOException e) {
                    // The library will find that out as well.
                }
            }
            return super.parseObjectStreamObject(number, key);
        }
    }

    // --------------------------------------------------------------- unpacking

    /** Everything that is packed goes through one of these. */
    private static final class Unpacker extends Filter {
        private final Filter real;
        private final String name;

        Unpacker(Filter real, String name) {
            this.real = real;
            this.name = name;
        }

        @Override
        public DecodeResult decode(InputStream in, OutputStream out, COSDictionary about, int index) throws IOException {
            return decode(in, out, about, index, DecodeOptions.DEFAULT);
        }

        @Override
        public DecodeResult decode(InputStream in, OutputStream out, COSDictionary about, int index, DecodeOptions options) throws IOException {
            InputStream from = in;
            if (isPicture(name)) {
                byte[] data = in.readAllBytes();
                fits(this, data, about, index);
                from = new ByteArrayInputStream(data);
            }
            return real.decode(from, new Measured(out), about, index, options);
        }

        @Override
        protected void encode(InputStream in, OutputStream out, COSDictionary about) throws IOException {
            real.encode(in, out, about, 0);
        }

        /** What the file says about the way it was packed. */
        COSDictionary how(COSDictionary about, int index) {
            return getDecodeParams(about, index);
        }
    }

    private static final class Measured extends FilterOutputStream {
        private long n;

        Measured(OutputStream out) {
            super(out);
        }

        @Override
        public void write(int b) throws IOException {
            count(1);
            out.write(b);
        }

        @Override
        public void write(byte[] b, int from, int length) throws IOException {
            count(length);
            out.write(b, from, length);
        }

        private void count(int more) {
            n += more;
            if ((n & 0xFFF) < more) Limits.check(); // some write one byte after the other
            if (n > MOST_UNPACKED) throw Growth.heavy("It unpacks to too much");
        }
    }

    // ---------------------------------------------------------------- pictures

    /** True for the ways of packing that are only used for pictures. How large they get stands in the first lines. */
    static boolean isPicture(String filter) {
        return switch (filter) {
            case "DCTDecode", "DCT", "JPXDecode", "JBIG2Decode", "CCITTFaxDecode", "CCF" -> true;
            default -> false;
        };
    }

    /** Looks at what a picture says about itself, without unpacking it. */
    static void fits(Filter filter, byte[] data, COSDictionary about, int index) throws IOException {
        if (!(filter instanceof Unpacker u)) return;
        COSDictionary how = u.how(about, index);
        double bytes = switch (u.name) {
            case "DCTDecode", "DCT" -> {
                ToPdf.jpegFits(data); // it is unpacked outside the memory of Java, which nothing else limits
                yield 0;
            }
            case "JPXDecode" -> jpeg2000Dots(data) > MOST_JPEG_2000 ? Double.MAX_VALUE : 0;
            case "JBIG2Decode" -> {
                double all = jbig2Dots(data);
                if (how != null && how.getDictionaryObject(COSName.JBIG2_GLOBALS) instanceof COSStream shared) {
                    try (InputStream in = shared.createInputStream()) {
                        all += jbig2Dots(in.readAllBytes());
                    }
                }
                yield all / 8;
            }
            default -> { // fax
                int wide = how == null ? 1728 : how.getInt(COSName.COLUMNS, 1728), high = how == null ? 0 : how.getInt(COSName.ROWS, 0);
                yield (double) wide * Math.max(high, about.getInt(COSName.HEIGHT, COSName.H, 0)) / 8;
            }
        };
        if (bytes > MOST_UNPACKED) throw Growth.heavy("A picture in it is too large");
    }

    /** The size stands right behind the two marks that every one of them begins with. */
    private static double jpeg2000Dots(byte[] b) {
        for (int i = 0; i + 16 < b.length; i++) {
            if (b[i] != (byte) 0xFF || b[i + 1] != 0x4F || b[i + 2] != (byte) 0xFF || b[i + 3] != 0x51) continue;
            ByteBuffer size = ByteBuffer.wrap(b, i + 8, 8);
            return (double) Integer.toUnsignedLong(size.getInt()) * Integer.toUnsignedLong(size.getInt());
        }
        return 0;
    }

    /** These consist of a page and of parts on it, and each of them says how large it is. */
    private static double jbig2Dots(byte[] b) {
        double all = 0;
        ByteBuffer in = ByteBuffer.wrap(b);
        try {
            while (in.remaining() > 11) {
                long number = Integer.toUnsignedLong(in.getInt());
                int flags = in.get(), kind = flags & 0x3F, others = in.get() >> 5 & 7;
                if (others == 7) {
                    others = in.getInt(in.position() - 1) & 0x1FFFFFFF;
                    in.position(in.position() + 3 + (others + 8) / 8);
                }
                in.position(Math.addExact(in.position(), Math.multiplyExact(others, number <= 256 ? 1 : number <= 65536 ? 2 : 4)));
                in.position(in.position() + ((flags & 0x40) != 0 ? 4 : 1));
                int length = in.getInt(), from = in.position();
                if (kind >= 4 && kind <= 48 && kind != 16) all += (double) Integer.toUnsignedLong(in.getInt()) * Math.max(1, in.getInt());
                if (length < 0) break; // it goes on to the end
                in.position(Math.addExact(from, length));
            }
        } catch (RuntimeException e) {
            // It is cut off or damaged, and the reader will stop at the same place.
        }
        return all;
    }

    // ----------------------------------------------------------------- colours

    /** One step of a small program that works out a colour. It can run once for every dot of a page. */
    private static final class Step implements Operator {
        private final Operator real;
        private int n;

        Step(Operator real) {
            this.real = real;
        }

        @Override
        public void execute(ExecutionContext context) {
            if ((++n & 0x3F) == 0) Limits.check();
            if (context.getStack().size() > Growth.MOST_NUMBERS) throw Growth.heavy("A colour in it has too many parts");
            real.execute(context);
        }
    }
}
