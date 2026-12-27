package com.vendorgate.web;

import com.vendorgate.docs.Limits;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keeps an answer until it is complete, a short one in the memory and a long one on the disk, and only then sends it.
 * Otherwise everybody with a slow connection would hold a whole file in the memory for as long as the download takes, and
 * a few dozen of them would fill it.
 */
final class Answer extends HttpServletResponseWrapper {
    /** Most answers are shorter and never touch the disk. */
    private static final int SHORT = 64 << 10;
    /** What may lie on the disk for everybody together. */
    private static final long MOST_ON_DISK = 600L << 20;
    private static final AtomicLong onDisk = new AtomicLong();

    private final ServletOutputStream body = new Body();
    private final ByteArrayOutputStream start = new ByteArrayOutputStream();
    private PrintWriter writer;
    private Path file;
    private OutputStream disk;
    private long saved;

    Answer(HttpServletResponse real) {
        super(real);
    }

    @Override
    public ServletOutputStream getOutputStream() {
        return body;
    }

    @Override
    public PrintWriter getWriter() {
        if (writer == null) writer = new PrintWriter(new OutputStreamWriter(body, StandardCharsets.UTF_8));
        return writer;
    }

    /** Nothing goes out before all of it is there. */
    @Override
    public void flushBuffer() {}

    @Override
    public void reset() {
        super.reset();
        forget();
    }

    @Override
    public void resetBuffer() {
        super.resetBuffer();
        forget();
    }

    /** It is not needed any more: it was sent, or something went wrong and the answer is another one now. */
    void forget() {
        start.reset();
        writer = null;
        onDisk.addAndGet(-saved);
        saved = 0;
        if (file == null) return;
        try {
            finish();
            Files.deleteIfExists(file);
        } catch (IOException e) {
            file.toFile().deleteOnExit();
        }
        file = null;
    }

    /** Java keeps what was written last for as long as the writer is known, and that can be the whole file. */
    private void finish() throws IOException {
        if (disk != null) disk.close();
        disk = null;
    }

    private void add(byte[] b, int from, int n) throws IOException {
        if (file == null && start.size() + n <= SHORT) {
            start.write(b, from, n);
            return;
        }
        if (file == null) {
            file = Files.createTempFile("vendorgate-", ".answer");
            disk = Files.newOutputStream(file);
            save(start.toByteArray(), 0, start.size());
            start.reset();
        }
        save(b, from, n);
    }

    private void save(byte[] b, int from, int n) throws IOException {
        saved += n;
        if (onDisk.addAndGet(n) > MOST_ON_DISK) throw new Limits.Busy();
        disk.write(b, from, n);
    }

    void send() throws IOException {
        if (writer != null) writer.flush();
        long size = saved + start.size();
        if (size == 0 || isCommitted()) return;
        setContentLengthLong(size);
        ServletOutputStream to = getResponse().getOutputStream();
        if (file == null) {
            start.writeTo(to);
            return;
        }
        finish();
        long sent = 0, waited = 0;
        try (InputStream in = Files.newInputStream(file)) {
            byte[] some = new byte[16 << 10];
            for (int n; (n = in.read(some)) > 0; sent += n) {
                long asked = System.nanoTime();
                to.write(some, 0, n);
                waited += System.nanoTime() - asked;
                Door.tooSlow(sent + n, waited);
            }
        }
    }

    private final class Body extends ServletOutputStream {
        @Override
        public void write(int b) throws IOException {
            add(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int from, int n) throws IOException {
            add(b, from, n);
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setWriteListener(WriteListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
