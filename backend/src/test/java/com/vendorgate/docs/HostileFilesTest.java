package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.docs.ToPdf.Refused;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.filter.FilterFactory;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType4;
import org.apache.pdfbox.pdmodel.common.function.type4.Operators;
import org.apache.pdfbox.pdmodel.graphics.image.CCITTFactory;
import org.apache.pdfbox.rendering.ImageType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Files of a few kilobytes that would keep the server busy for days or fill its memory, and scans that only look like them. */
@Timeout(value = 90, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HostileFilesTest {
    private record Data(String about, byte[] bytes) {}

    /** Written by hand, because no program would write such a file. Every entry is a dictionary, some with data behind them. */
    private static byte[] file(List<Object> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> at = new ArrayList<>();
        put(out, "%PDF-1.7\n");
        for (Object e : entries) {
            at.add(out.size());
            put(out, at.size() + " 0 obj\n");
            if (e instanceof Data d) {
                put(out, "<< " + d.about + " /Length " + d.bytes.length + " >>\nstream\n");
                out.writeBytes(d.bytes);
                put(out, "\nendstream");
            } else put(out, "<< " + e + " >>");
            put(out, "\nendobj\n");
        }
        int table = out.size();
        put(out, "xref\n0 " + (at.size() + 1) + "\n0000000000 65535 f \n");
        at.forEach(a -> put(out, "%010d 00000 n \n".formatted(a)));
        put(out, "trailer\n<< /Root 1 0 R /Size " + (at.size() + 1) + " >>\nstartxref\n" + table + "\n%%EOF");
        return out.toByteArray();
    }

    private static void put(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** One page. The entries behind it have the numbers from 5. */
    private static byte[] page(int size, String resources, Data drawing, Object... more) {
        List<Object> all = new ArrayList<>(List.of("/Type /Catalog /Pages 2 0 R", "/Type /Pages /Kids [3 0 R] /Count 1",
                "/Type /Page /Parent 2 0 R /MediaBox [0 0 " + size + " " + size + "] /Contents 4 0 R /Resources << " + resources + " >>", drawing));
        all.addAll(List.of(more));
        return file(all);
    }

    private static Data drawing(String commands) {
        return new Data("", commands.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static byte[] packed(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream z = new DeflaterOutputStream(out, new Deflater(9))) {
            z.write(data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static BufferedImage drawn(byte[] pdf, int dpi) throws IOException {
        return SafePdf.open(pdf, doc -> {
            SafePdf.Drawn d = SafePdf.draw(doc, 1, dpi, ImageType.RGB);
            assertThat(d.complete()).isTrue();
            return d.image();
        });
    }

    private static int light(BufferedImage image, double x, double y) {
        return new Color(image.getRGB((int) (x * image.getWidth()), (int) (y * image.getHeight()))).getGreen();
    }

    // ------------------------------------------------------------ time and memory

    /** Eight drawings, and each of them shows the next one ten times. */
    @Test
    void aDrawingWithoutEndIsStoppedAndNotTriedAgain() {
        Object[] forms = new Object[8];
        for (int i = 0; i < forms.length; i++) {
            boolean last = i == forms.length - 1;
            forms[i] = new Data("/Type /XObject /Subtype /Form /BBox [0 0 100 100] /Resources << " + (last ? "" : "/XObject << /X " + (i + 6) + " 0 R >>") + " >>",
                    (last ? "0 0 10 10 re f " : "/X Do ".repeat(10)).getBytes());
        }
        byte[] pdf = page(100, "/XObject << /X 5 0 R >>", drawing("/X Do"), forms);
        assertThat(pdf.length).isLessThan(4000);
        long begun = System.nanoTime();
        assertThatThrownBy(() -> Limits.within(2, () -> drawn(pdf, 100))).isInstanceOf(Limits.TooHeavy.class);
        assertThat(System.nanoTime() - begun).isLessThan(TimeUnit.SECONDS.toNanos(30));
        // From now on it is known, also after a restart.
        begun = System.nanoTime();
        assertThatThrownBy(() -> SafePdf.open(pdf, PDDocument::getNumberOfPages)).isInstanceOf(Limits.TooHeavy.class);
        assertThatThrownBy(() -> SafePdf.check(pdf, 15)).isInstanceOf(Refused.class).hasMessageContaining("far too large");
        assertThat(System.nanoTime() - begun).isLessThan(TimeUnit.SECONDS.toNanos(1));
    }

    @Test
    void whatUnpacksToGigabytesIsRefused() {
        byte[] once = packed(new byte[300 << 20]);
        assertThat(once.length).isLessThan(400_000);
        for (byte[] pdf : List.of(page(100, "", new Data("/Filter /FlateDecode", once)),
                // Nobody draws this one, but it would be unpacked as well.
                page(100, "/Font << /F 5 0 R >>", drawing(""), "/Type /Font /Subtype /Type0 /ToUnicode 6 0 R", new Data("/Filter /FlateDecode", once)))) {
            assertThatThrownBy(() -> SafePdf.check(pdf, 15)).isInstanceOf(Refused.class).hasMessageContaining("far too large");
        }
    }

    @Test
    void tooManySmallThingsAreRefused() throws Exception {
        byte[] numbers = page(100, "/Many [" + "0 ".repeat(6_000_000) + "]", drawing(""));
        assertThatThrownBy(() -> SafePdf.check(numbers, 15)).isInstanceOf(Refused.class).hasMessageContaining("far too large");
        // A list in a list in a list. The library gives up on it, and the page is an empty one.
        byte[] deep = page(100, "/Deep " + "[".repeat(500_000) + "]".repeat(500_000), drawing(""));
        assertThat(SafePdf.check(deep, 15)).isEqualTo(1);
        assertThat(light(drawn(deep, 50), 0.5, 0.5)).isEqualTo(255);
    }

    @Test
    void aPageAsLargeAsATownGetsFewerDots() throws IOException {
        byte[] pdf = page(5_000_000, "", drawing("0 0 2500000 2500000 re f"));
        assertThat(SafePdf.check(pdf, 15)).isEqualTo(1);
        BufferedImage image = drawn(pdf, 200);
        assertThat(image.getWidth()).isBetween(100, 2401);
        assertThat(light(image, 0.25, 0.75)).isZero();
        assertThat(light(image, 0.75, 0.25)).isEqualTo(255);
    }

    /** The first lines of a picture say how large it is, and nothing has to be opened to read them. */
    @Test
    void aPictureThatClaimsToBeHugeIsRefused() throws Exception {
        byte[] jpeg = ByteBuffer.allocate(40).putShort((short) 0xFFD8).putShort((short) 0xFFC2).putShort((short) 17).put((byte) 8).putShort((short) 60000).putShort((short) 60000)
                .put((byte) 3).put(new byte[] {1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0}).array();
        assertThatThrownBy(() -> ToPdf.convert(jpeg, ToPdf.kind(jpeg), 15)).isInstanceOf(Refused.class).hasMessageContaining("too large a picture");
        byte[] pdf = page(100, "/XObject << /X 5 0 R >>", drawing("/X Do"), new Data("/Type /XObject /Subtype /Image /Width 10 /Height 10 /BitsPerComponent 8 /ColorSpace /DeviceRGB /Filter /DCTDecode", jpeg));
        assertThatThrownBy(() -> SafePdf.check(pdf, 15)).isInstanceOf(Refused.class).hasMessageContaining("far too large");
    }

    /** What a file unpacks to is only seen when these are in place. A new version of the library could leave them out without a word. */
    @Test
    void theBrakesAreInTheLibrary() throws Exception {
        assertThat(SafePdf.check(page(100, "", drawing("")), 15)).isEqualTo(1);
        assertThat(FilterFactory.INSTANCE.getFilter(COSName.FLATE_DECODE).getClass().getSimpleName()).isEqualTo("Unpacker");
        assertThat(FilterFactory.INSTANCE.getFilter("Fl").getClass().getSimpleName()).isEqualTo("Unpacker");
        Operators steps = Brakes.inside(PDFunctionType4.class, "OPERATORS", null);
        assertThat(steps.getOperator("add").getClass().getSimpleName()).isEqualTo("Step");
        // The library remembers every word of every file, and it has to be possible to make it forget.
        Field memories = Limits.class.getDeclaredField("MEMORIES");
        memories.setAccessible(true);
        assertThat((List<?>) memories.get(null)).hasSize(4);
        SafePdf.open(page(100, "", drawing("SomeStrangeWord1 SomeStrangeWord2")), doc -> new SafePdf.Text(1).getText(doc));
        assertThat((List<Map<?, ?>>) memories.get(null)).allMatch(Map::isEmpty);
    }

    // ----------------------------------------------------------------- whose turn

    /** It never comes to a place where it could be stopped, so it is left alone and the next file gets a thread of its own. */
    @Test
    void workThatCannotBeStoppedHoldsNobodyUp() throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
        assertThatThrownBy(() -> Limits.within(1, () -> {
            double x = 0;
            while (System.nanoTime() < end) x += Math.sqrt(x + 1);
            return x;
        })).isInstanceOf(Limits.TooHeavy.class);
        assertThat(System.nanoTime()).isLessThan(end);
        assertThat(Limits.within(5, () -> "next")).isEqualTo("next");
        assertThat(Limits.stuck()).isFalse();
    }

    @Test
    void nobodyAtAScreenWaitsForever() throws Exception {
        CountDownLatch open = new CountDownLatch(1);
        List<Thread> others = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            others.add(Thread.startVirtualThread(() -> {
                try {
                    Limits.within(60, () -> {
                        try {
                            return open.await(60, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            throw new IOException(e);
                        }
                    });
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }));
        }
        Thread.sleep(300);
        assertThatThrownBy(() -> ScopedValue.where(Limits.PATIENCE, 1).call(() -> Limits.within(5, () -> 1))).isInstanceOf(Limits.Busy.class);
        open.countDown();
        for (Thread t : others) t.join();
        assertThat(ScopedValue.where(Limits.PATIENCE, 1).call(() -> Limits.within(5, () -> 1))).isEqualTo(1);
    }

    // ------------------------------------------------------------ damaged, or odd but good

    private static final AiReader NO_AI = new AiReader() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String name() {
            return "none";
        }

        @Override
        public List<DocRead> read(String fileName, byte[] pdf) throws Unavailable {
            throw new Unavailable("switched off");
        }
    };

    @Test
    void aDamagedFileGoesToAPersonAndTheOthersAreStillRead() throws Exception {
        byte[] good = PacketFactory.build(Scenario.CLEAN, 0), damaged = "%PDF-1.7 and nothing else".getBytes();
        var read = new DocumentReader(NO_AI).read(List.of(new InputFile("damaged.pdf", damaged, false), new InputFile("good.pdf", good, false)), false);
        assertThat(read.unreadPages()).containsExactly("all of damaged.pdf, which is damaged");
        assertThat(read.docs()).hasSize(4).allMatch(d -> d.fileName().equals("good.pdf"));
        assertThatThrownBy(() -> SafePdf.check(damaged, 15)).isInstanceOf(Refused.class).hasMessage("is damaged and cannot be opened");
        assertThatThrownBy(() -> SafePdf.check(good, 3)).isInstanceOf(Refused.class).hasMessage("has 4 pages. The limit is 3");
    }

    /** Black in the lower left quarter. */
    private static BufferedImage scan(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.BLACK);
        g.fillRect(0, height / 2, width / 2, height - height / 2);
        g.dispose();
        return image;
    }

    private static byte[] scanned(String about, int width, int height, byte[] data) {
        return page(400, "/XObject << /X 5 0 R >>", drawing("0 g q 400 0 0 400 0 0 cm /X Do Q"), new Data("/Type /XObject /Subtype /Image /Width " + width + " /Height " + height + " " + about, data));
    }

    private static void quarterIsBlack(byte[] pdf) throws IOException {
        assertThat(SafePdf.check(pdf, 15)).isEqualTo(1);
        BufferedImage image = drawn(pdf, 150);
        assertThat(light(image, 0.25, 0.75)).isLessThan(15);
        for (double[] white : new double[][] {{0.25, 0.25}, {0.75, 0.25}, {0.75, 0.75}}) assertThat(light(image, white[0], white[1])).isGreaterThan(240);
        // It is a scan and not an empty page.
        assertThat(TextReader.read("scan.pdf", pdf).picturePages()).containsExactly(1);
    }

    /** Fax, JBIG2 and JPEG 2000 are what office scanners use. Without a reader for them the page is white, and a vendor is told that the form is missing. */
    @Test
    void theFormatsOfOfficeScannersAreRead() throws Exception {
        int w = 640, h = 480;
        byte[] fax;
        try (PDDocument doc = new PDDocument(); InputStream in = CCITTFactory.createFromImage(doc, scan(w, h, BufferedImage.TYPE_BYTE_BINARY)).getCOSObject().createRawInputStream()) {
            fax = in.readAllBytes();
        }
        quarterIsBlack(scanned("/BitsPerComponent 1 /ColorSpace /DeviceGray /Filter /CCITTFaxDecode /DecodeParms << /K -1 /Columns " + w + " /Rows " + h + " >>", w, h, fax));

        // The same data can stand inside a JBIG2 picture, behind a few words about the page and about its only part.
        ByteBuffer b = ByteBuffer.allocate(fax.length + 100);
        b.putInt(0).put((byte) 48).put((byte) 0).put((byte) 1).putInt(19).putInt(w).putInt(h).putInt(0).putInt(0).put((byte) 0).putShort((short) 0);
        b.putInt(1).put((byte) 38).put((byte) 0).put((byte) 1).putInt(18 + fax.length).putInt(w).putInt(h).putInt(0).putInt(0).put((byte) 0).put((byte) 1).put(fax);
        quarterIsBlack(scanned("/BitsPerComponent 1 /ColorSpace /DeviceGray /Filter /JBIG2Decode", w, h, Arrays.copyOf(b.array(), b.position())));

        ByteArrayOutputStream jpeg2000 = new ByteArrayOutputStream();
        assertThat(ImageIO.write(scan(w, h, BufferedImage.TYPE_3BYTE_BGR), "jpeg2000", jpeg2000)).isTrue();
        quarterIsBlack(scanned("/BitsPerComponent 8 /ColorSpace /DeviceRGB /Filter /JPXDecode", w, h, jpeg2000.toByteArray()));
    }

    /** At 600 dots per inch a page has 35 million of them, and the library alone would need 140 MB for one page. */
    @Test
    void aVeryFineScanNeedsLittleMemory() throws Exception {
        int w = 4960, h = 7016;
        byte[] rows = new byte[(w + 7) / 8 * h];
        Arrays.fill(rows, (byte) 0xFF);
        for (int y = h / 2; y < h; y++) Arrays.fill(rows, y * ((w + 7) / 8), y * ((w + 7) / 8) + w / 16, (byte) 0);
        byte[] pdf = scanned("/ImageMask true /BitsPerComponent 1 /Filter /FlateDecode", w, h, packed(rows));
        quarterIsBlack(pdf);
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long bytes = Limits.within(30, () -> {
            long before = threads.getCurrentThreadAllocatedBytes();
            drawn(pdf, 150);
            return threads.getCurrentThreadAllocatedBytes() - before;
        });
        assertThat(bytes >> 20).isLessThan(100);
    }

    @Test
    void aFaxThatClaimsToBeHugeIsRefused() {
        COSDictionary about = new COSDictionary(), how = new COSDictionary();
        about.setItem(COSName.FILTER, COSName.CCITTFAX_DECODE);
        how.setItem(COSName.COLUMNS, COSInteger.get(1_000_000));
        how.setItem(COSName.ROWS, COSInteger.get(1_000_000));
        about.setItem(COSName.DECODE_PARMS, how);
        assertThatThrownBy(() -> Brakes.fits(FilterFactory.INSTANCE.getFilter(COSName.CCITTFAX_DECODE), new byte[10], about, 0)).isInstanceOf(Limits.TooHeavy.class);
    }
}
