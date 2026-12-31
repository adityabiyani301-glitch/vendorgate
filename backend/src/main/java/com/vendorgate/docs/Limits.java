package com.vendorgate.docs;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.font.encoding.GlyphList;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps one file from taking the whole server. A file of one kilobyte can be built so that drawing it never ends, or
 * needs more memory than there is. So everything that opens a file runs here: on a few threads of its own, and only for a
 * limited time.
 */
public final class Limits {
    private Limits() {}

    private static final Logger log = LoggerFactory.getLogger(Limits.class);

    public static final String HEAVY = "takes far too much time or memory to open", DAMAGED = "is damaged";

    /** This program cannot read the file, so a person has to look at it. */
    public static class Unreadable extends RuntimeException {
        /** What is wrong with the file, as the rest of a sentence about it. */
        public final String is;

        Unreadable(String why, Throwable cause, String is) {
            super(why, cause, false, false);
            this.is = is;
        }
    }

    /** The file needs far more time or memory than a normal paper. */
    public static final class TooHeavy extends Unreadable {
        /** True when it would be the same the next time. A full memory can also be the fault of other files. */
        final boolean always;

        TooHeavy(String why, boolean always) {
            super(why, null, HEAVY);
            this.always = always;
        }

        static TooHeavy slow() {
            return new TooHeavy("It takes too long", true);
        }
    }

    /** So many files are waiting that nobody at a screen should wait for this one. */
    public static final class Busy extends RuntimeException {
        public Busy() {
            super("The server is busy", null, false, false);
        }
    }

    public interface Work<T> {
        T run() throws IOException;
    }

    /** How many seconds a person at a screen waits for a free place. Without this, work waits for as long as it takes. */
    public static final ScopedValue<Integer> PATIENCE = ScopedValue.newInstance();

    /** Time on the processor, not on the clock, so a busy server does not give up on good files. */
    public static final int SECONDS = 30;
    private static final long SECOND = 1_000_000_000L;
    /** With a full memory a thread hardly works at all, so the clock counts as well. */
    private static final int CLOCK = 8;
    private static final ThreadMXBean CPU = ManagementFactory.getThreadMXBean();
    /** Drawing needs memory, so a small server works on one file at a time. */
    private static final int THREADS = (int) Math.clamp(Math.min(Runtime.getRuntime().availableProcessors() / 2, Runtime.getRuntime().maxMemory() / (250L << 20)), 1, 6);
    private static final ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            Thread.ofPlatform().daemon().name("files-", 1).factory());
    /** Every file takes one place. A file that is tried again after the memory was full takes all of them. */
    private static final Semaphore places = new Semaphore(THREADS, true);
    private static final ThreadLocal<Job> current = new ThreadLocal<>();
    private static final Set<Job> running = ConcurrentHashMap.newKeySet();
    /** Work that could not be stopped, and since when nobody waits for it any more. */
    private static final Map<Job, Long> lost = new ConcurrentHashMap<>();

    private static final class Job {
        final long most;
        final byte[] file;
        /** True for the second try, with no other file beside it. */
        final boolean alone;
        final int places;
        volatile long thread = -1;
        volatile boolean unwanted;
        /** True when only this file can have filled the memory. */
        volatile boolean own;
        long begunCpu, begunBytes, begun, looked;
        boolean givenUp, done;

        Job(int seconds, byte[] file, boolean alone) {
            this.most = seconds * SECOND;
            this.file = file;
            this.alone = alone;
            this.places = alone ? THREADS : 1;
        }

        /** How much of its time is used, where 1 is all of it. */
        double used() {
            if (thread < 0) return 0;
            return Math.max((double) (CPU.getThreadCpuTime(thread) - begunCpu) / most, (double) (System.nanoTime() - begun) / most / CLOCK);
        }
    }

    /**
     * Runs work that opens a file and waits for it.
     *
     * @throws TooHeavy when it takes longer than this, or needs more memory than there is
     */
    public static <T> T within(int seconds, Work<T> work) throws IOException {
        return within(seconds, null, work);
    }

    /** @param file what is opened. It is blamed when the memory gets so full that the whole server has to start again */
    static <T> T within(int seconds, byte[] file, Work<T> work) throws IOException {
        if (current.get() != null) return work.run(); // a part of larger work, which has its own limit
        try {
            return run(new Job(seconds, file, false), work);
        } catch (TooHeavy e) {
            if (e.always) throw e;
            // The memory was full, and that can be the fault of others. So once more, with no other file beside it.
            return run(new Job(seconds, file, true), work);
        }
    }

    private static <T> T run(Job job, Work<T> work) throws IOException {
        long asked = System.nanoTime();
        Future<T> result = pool.submit(() -> {
            if (job.unwanted) return null;
            places.acquire(job.places);
            try {
                if (job.alone) {
                    System.gc();
                    job.own = inUse() < Runtime.getRuntime().maxMemory() / 2;
                }
                job.begun = System.nanoTime();
                job.begunCpu = CPU.getCurrentThreadCpuTime();
                job.thread = Thread.currentThread().threadId();
                job.begunBytes = allocated(job);
                current.set(job);
                running.add(job);
                return job.unwanted ? null : work.run();
            } finally {
                current.remove();
                finished(job);
            }
        });
        while (true) {
            try {
                return result.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                if (job.thread < 0 && PATIENCE.isBound() && System.nanoTime() - asked > PATIENCE.get() * SECOND) {
                    job.unwanted = true;
                    throw new Busy();
                }
                // It is far over its time and never came to a step where it could be stopped.
                if (job.used() > 1.25 && giveUp(job)) throw TooHeavy.slow();
            } catch (ExecutionException e) {
                switch (e.getCause()) {
                    case IOException io -> throw io;
                    case RuntimeException r -> throw r;
                    default -> { // full memory, or things inside things without end
                        log.warn("A file was given up: {}", e.getCause().toString());
                        throw new TooHeavy(MEMORY, job.own || e.getCause() instanceof StackOverflowError);
                    }
                }
            } catch (InterruptedException e) {
                job.unwanted = true;
                Thread.currentThread().interrupt();
                throw new IOException("Stopped");
            }
        }
    }

    /** Called at every small step, such as each letter that is drawn. */
    public static void check() {
        Job job = current.get();
        if (job == null) return;
        long now = System.nanoTime();
        if (now - job.looked < SECOND / 20) return;
        job.looked = now;
        if (job.unwanted || job.used() > 1) throw TooHeavy.slow();
        if (full()) throw new TooHeavy(MEMORY, job.own);
    }

    // ------------------------------------------------------------------ memory

    private static final String MEMORY = "It needs too much memory";
    /** The rest of the app needs what is left above this. When it finds nothing, it dies, and not the file. */
    private static final double FULL = 0.85;
    /** Where everything ends up that is needed for longer. */
    private static final MemoryPoolMXBean OLD = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(m -> m.getType() == MemoryType.HEAP && m.getCollectionUsage() != null && m.getName().matches(".*(Old|Tenured).*")).findFirst().orElse(null);

    /** True when the memory is nearly full of things that are really in use. */
    private static boolean full() {
        if (OLD == null || !fullAfterCleaning()) return false;
        Kept.forget();
        System.gc(); // the last cleaning may have been long ago, during another file
        return fullAfterCleaning();
    }

    private static boolean fullAfterCleaning() {
        return share(OLD.getCollectionUsage()) > FULL;
    }

    private static double share(MemoryUsage m) {
        return m.getMax() > 0 ? (double) m.getUsed() / m.getMax() : 0;
    }

    /** True when cleaning up does not help any more. Then the server does little else and answers nobody. */
    public static boolean choking() {
        if (OLD == null || share(OLD.getUsage()) < 0.95 || share(OLD.getCollectionUsage()) < 0.95) return false;
        Kept.forget();
        System.gc();
        return share(OLD.getCollectionUsage()) > 0.95;
    }

    private static long inUse() {
        return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    }

    private static long allocated(Job job) {
        return CPU instanceof com.sun.management.ThreadMXBean t ? t.getThreadAllocatedBytes(job.thread) : 0;
    }

    /** The file that has probably filled the memory. */
    public static Optional<byte[]> suspect() {
        return running.stream().filter(j -> j.file != null).max(Comparator.comparingLong(j -> allocated(j) - j.begunBytes)).map(j -> j.file);
    }

    /** The PDF library remembers every name and every word of every file for as long as the app runs. */
    private static final List<Map<?, ?>> MEMORIES = memories();

    private static List<Map<?, ?>> memories() {
        try {
            GlyphList more = Brakes.inside(PDFTextStripper.class.getSuperclass(), "GLYPHLIST", null);
            List<Map<?, ?>> all = new ArrayList<>(List.of(Brakes.<Map<?, ?>>inside(Operator.class, "operators", null)));
            for (GlyphList list : List.of(GlyphList.getAdobeGlyphList(), GlyphList.getZapfDingbats(), more)) all.add(Brakes.inside(GlyphList.class, "uniNameToUnicodeCache", list));
            return all;
        } catch (ReflectiveOperationException | RuntimeException e) {
            log.warn("The PDF library was changed, so it cannot be made to forget what it has read: {}", e.toString());
            return List.of();
        }
    }

    /** Only while no file is open, because a file that is being read looks for its words there. */
    private static void forget() {
        if (!places.tryAcquire(THREADS)) return;
        try {
            COSName.clearResources();
            MEMORIES.forEach(Map::clear);
        } finally {
            places.release(THREADS);
        }
    }

    // ----------------------------------------------------------------- stopping

    /** A thread cannot be killed. It is left alone, and another one takes its place. */
    private static boolean giveUp(Job job) {
        synchronized (job) {
            if (job.done) return false;
            job.givenUp = job.unwanted = true;
        }
        places.release(job.places);
        lost.put(job, System.nanoTime());
        resize();
        ThreadInfo at = CPU.getThreadInfo(job.thread, 12);
        log.error("Work on file {} cannot be stopped. {} threads are busy with such work, this one in {}", job.file == null ? "?" : Hashes.sha256(job.file), lost.size(), at == null ? "?" : List.of(at.getStackTrace()));
        return true;
    }

    private static void finished(Job job) {
        running.remove(job);
        boolean givenUp;
        synchronized (job) {
            job.done = true;
            givenUp = job.givenUp;
        }
        if (!givenUp) {
            places.release(job.places);
            forget();
            return;
        }
        lost.remove(job);
        resize();
    }

    private static synchronized void resize() {
        int size = THREADS + lost.size();
        if (size > pool.getMaximumPoolSize()) pool.setMaximumPoolSize(size);
        pool.setCorePoolSize(size);
        pool.setMaximumPoolSize(size);
    }

    /** How many files may be in the memory while they are read. Most of that time is spent waiting for AI. */
    public static int filesAtOnce(int most) {
        return (int) Math.clamp(Runtime.getRuntime().maxMemory() / (100L << 20), 1, most);
    }

    /** True when a thread has been busy for minutes with work that nobody waits for. Only a restart ends that. */
    public static boolean stuck() {
        long now = System.nanoTime();
        return lost.values().stream().anyMatch(since -> now - since > 180 * SECOND);
    }
}
