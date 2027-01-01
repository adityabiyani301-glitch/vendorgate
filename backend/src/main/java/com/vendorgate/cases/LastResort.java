package com.vendorgate.cases;

import com.vendorgate.docs.Hashes;
import com.vendorgate.docs.Limits;
import com.vendorgate.docs.SafePdf;
import jakarta.annotation.PostConstruct;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Remembers files that must not be opened again, and ends the program when it looks alive but is not: when a full memory
 * has killed a part of it that it cannot work without, or when it does not get free of a file. The hosting service starts
 * it again within seconds, and so does start.cmd. Work that was not finished goes on after the start.
 */
@Component
class LastResort {
    private static final Logger log = LoggerFactory.getLogger(LastResort.class);
    private static final int EVERY_SECONDS = 5, CHOKING_SECONDS = 20, SECONDS_TO_SAVE = 10;
    /** The file that tells start.cmd to start the app again. */
    private static final Path NOTE = System.getenv("START_AGAIN") == null ? null : Path.of(System.getenv("START_AGAIN"));
    /** With a full memory not even the shortest message can be written. So a little is kept back for the last moment. */
    private static volatile byte[] reserve = new byte[4 << 20];

    private final JdbcClient db;
    private final CountDownLatch end = new CountDownLatch(1);

    LastResort(JdbcClient db) {
        this.db = db;
    }

    @PostConstruct
    void start() {
        // After a month they get another chance, because the program may have learned to read them.
        SafePdf.known(db.sql("select sha256 from heavy_files where times >= 2 and found_at > now() - interval '30 days' limit 5000").query(String.class).list(),
                sha -> Thread.startVirtualThread(() -> remember(sha, 2)));
        // With a full memory it is too late to make a new thread, so these two wait from the beginning. Whatever goes wrong in them, the program ends.
        Thread.ofPlatform().daemon().name("last-resort-1").start(() -> {
            try {
                boolean full = memoryWasFull();
                reserve = null;
                // It may have been the fault of something else, so once is not enough to refuse a file for good.
                if (full) Limits.suspect().ifPresent(file -> remember(Hashes.sha256(file), 1));
            } finally {
                stop();
            }
        });
        Thread.ofPlatform().daemon().name("last-resort-2").start(() -> {
            try {
                end.await();
                Thread.sleep(SECONDS_TO_SAVE * 1000L);
            } catch (InterruptedException e) {
                // Nobody does that.
            } finally {
                stop();
            }
        });
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            // Every request of the website has a thread of its own, and when that one ends, nothing else is lost.
            if (e instanceof OutOfMemoryError && !thread.isVirtual()) end.countDown();
            try {
                log.error("The thread {} has ended", thread.getName(), e);
            } catch (OutOfMemoryError full) {
                // The app starts again in a moment.
            }
        });
    }

    private void remember(String sha, int times) {
        try {
            db.sql("""
                    insert into heavy_files (sha256, times) values (:s, :t)
                    on conflict (sha256) do update set times = heavy_files.times + :t, found_at = now()""").param("s", sha).param("t", times).update();
        } catch (RuntimeException e) {
            log.warn("Could not save which file is too heavy: {}", e.toString());
        }
    }

    /** Comes back only when the program has to end. */
    private boolean memoryWasFull() {
        int choking = 0;
        while (true) {
            try {
                if (end.await(EVERY_SECONDS, TimeUnit.SECONDS)) return true;
                choking = Limits.choking() ? choking + EVERY_SECONDS : 0;
                if (choking >= CHOKING_SECONDS) {
                    end.countDown();
                    log.error("The memory stays full, so the app starts again");
                    return true;
                }
                if (Limits.stuck()) {
                    end.countDown();
                    log.error("Work on a file has gone on for minutes and cannot be stopped, so the app starts again");
                    return false;
                }
            } catch (OutOfMemoryError e) {
                choking += EVERY_SECONDS;
            } catch (InterruptedException e) {
                // Nobody does that.
            }
        }
    }

    /** Ends the program at once. The hosting service starts it again, and so does start.cmd. */
    static void stop() {
        reserve = null;
        try {
            if (NOTE != null) Files.writeString(NOTE, "The app ended itself. See its log");
        } catch (Throwable e) {
            // Then somebody has to start it by hand.
        } finally {
            Runtime.getRuntime().halt(3);
        }
    }
}
