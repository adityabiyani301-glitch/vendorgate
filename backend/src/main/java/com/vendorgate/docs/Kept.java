package com.vendorgate.docs;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.ToLongFunction;

/**
 * Remembers what was drawn from a file or found in it. The contents of a stored file never change, so nobody has to wait
 * for the same work twice. Ten people who open a case at the same moment wait for one drawing, and not for ten. What
 * nobody has asked for the longest is forgotten first, and all of it when the memory is needed for something else.
 */
public final class Kept {
    private Kept() {}

    /** What all of it may take together: 14 MB on the smallest server, which is about 100 pages. */
    private static final long MOST = Math.clamp(Runtime.getRuntime().maxMemory() / 16, 8L << 20, 100L << 20);
    /** Nobody waits longer than this for the work of somebody else. Then it is done once more. */
    private static final int MINUTES = 5;

    private record Key(Object file, int page, String what) {}

    private record Result(Object value, long bytes) {}

    /** The one that was used last is at the end. */
    private static final Map<Key, Result> known = new LinkedHashMap<>(64, 0.75f, true);
    private static final Map<Key, CompletableFuture<Object>> atWork = new HashMap<>();
    private static long bytes;

    /**
     * Gives back what is known, or does the work and remembers it. Whoever changes the result changes it for everybody.
     * When the work fails, nothing is remembered.
     *
     * @param file the id of a stored file, or the fingerprint of any other
     * @param what names the work, so the same words always have to stand for the same work
     * @param size about how many bytes the result takes. It is not asked for a result that is null
     */
    @SuppressWarnings("unchecked")
    public static <T> T of(Object file, int page, String what, ToLongFunction<T> size, Limits.Work<T> work) throws IOException {
        Key key = new Key(file, page, what);
        while (true) {
            CompletableFuture<Object> mine = null, theirs;
            synchronized (known) {
                Result r = known.get(key);
                if (r != null) return (T) r.value();
                theirs = atWork.get(key);
                if (theirs == null) atWork.put(key, mine = new CompletableFuture<>());
            }
            if (mine != null) return work(key, mine, size, work);
            try {
                return (T) theirs.get(MINUTES, TimeUnit.MINUTES);
            } catch (TimeoutException e) {
                return work.run();
            } catch (ExecutionException e) {
                // Somebody at a screen gave up. That does not count for work that has to be done in any case.
                if (e.getCause() instanceof Limits.Busy && !Limits.PATIENCE.isBound()) continue;
                switch (e.getCause()) {
                    case IOException io -> throw io;
                    case RuntimeException r -> throw r;
                    default -> throw new Limits.Busy();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Stopped");
            }
        }
    }

    private static <T> T work(Key key, CompletableFuture<Object> mine, ToLongFunction<T> size, Limits.Work<T> work) throws IOException {
        Throwable problem = null;
        T value = null;
        try {
            value = work.run();
            return value;
        } catch (Throwable e) {
            problem = e;
            throw e;
        } finally {
            synchronized (known) {
                atWork.remove(key);
                if (problem == null) remember(key, new Result(value, 200 + (value == null ? 0 : size.applyAsLong(value))));
            }
            if (problem == null) mine.complete(value);
            else mine.completeExceptionally(problem);
        }
    }

    private static void remember(Key key, Result r) {
        // A single large one would push out all the others.
        if (r.bytes() > MOST / 4) return;
        Result before = known.put(key, r);
        bytes += r.bytes() - (before == null ? 0 : before.bytes());
        for (Iterator<Result> oldest = known.values().iterator(); bytes > MOST && oldest.hasNext(); oldest.remove()) bytes -= oldest.next().bytes();
    }

    /** What is known already, or null. This never waits. */
    @SuppressWarnings("unchecked")
    public static <T> T known(Object file, int page, String what) {
        synchronized (known) {
            Result r = known.get(new Key(file, page, what));
            return r == null ? null : (T) r.value();
        }
    }

    /** Forgets everything. It is only there to be faster. */
    public static void forget() {
        synchronized (known) {
            known.clear();
            bytes = 0;
        }
    }

    public static long size(BufferedImage image) {
        return (long) image.getWidth() * image.getHeight() * Math.max(1, image.getColorModel().getPixelSize() / 8);
    }
}
