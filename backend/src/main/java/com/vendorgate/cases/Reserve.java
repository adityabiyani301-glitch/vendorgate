package com.vendorgate.cases;

import com.vendorgate.config.TwoDatabases;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Starts the app again when it needs the other database: with the reserve when the usual one is gone for minutes, and with
 * the usual one as soon as that is back. Does nothing when there is only one, as on your own computer.
 */
@Component
public class Reserve {
    private static final Logger log = LoggerFactory.getLogger(Reserve.class);
    /** A database that only starts again itself is back long before that. */
    static final Duration GIVE_UP = Duration.ofMinutes(3);
    /** So long after the last check of a case nobody is in the middle of something any more. */
    static final Duration QUIET = Duration.ofMinutes(10);
    /** Every look wakes the usual database, which has only so many hours in a month. */
    static final Duration LOOK_EVERY = Duration.ofMinutes(10);

    private final TwoDatabases databases;
    private final BooleanSupplier busy;
    private final Supplier<Instant> lastFinished;
    private final Runnable startAgain;
    private Instant looked = Instant.MIN;
    private volatile String state;

    @Autowired
    Reserve(DataSource source, Pipeline pipeline, Intake intake) {
        this(source instanceof TwoDatabases two ? two : null, () -> pipeline.busy() || intake.busy(), pipeline::lastFinished, LastResort::stop);
    }

    Reserve(TwoDatabases databases, BooleanSupplier busy, Supplier<Instant> lastFinished, Runnable startAgain) {
        this.databases = databases;
        this.busy = busy;
        this.lastFinished = lastFinished;
        this.startAgain = startAgain;
        this.state = databases == null ? "none" : on() ? "in use" : "not tried yet";
    }

    /** True while the website works with the reserve, which may not have every case. */
    public boolean on() {
        return databases != null && databases.onReserve();
    }

    /** In words, for a person who wants to know whether the reserve could take over today. */
    public String state() {
        return state;
    }

    /** At a fixed rate, because then it has a thread of its own. Waiting for a database that is away would hold up everything else. */
    @Scheduled(initialDelay = 2, fixedRate = 24 * 60, timeUnit = TimeUnit.MINUTES)
    void practise() {
        if (databases != null && !on()) state = databases.tryReserve();
    }

    @Scheduled(initialDelay = 30, fixedDelay = 30, timeUnit = TimeUnit.SECONDS)
    void look() {
        look(Instant.now());
    }

    void look(Instant now) {
        if (databases == null) return;
        if (on()) back(now);
        else away(now);
    }

    private void away(Instant now) {
        Instant since = databases.trouble();
        if (since == null) return; // nobody has complained, so it can go on sleeping
        if (databases.usualAnswers()) {
            databases.troubleIsOver();
        } else if (since.isBefore(now.minus(GIVE_UP))) {
            log.error("The database has been away since {}, so the app starts again with the reserve", since);
            startAgain.run();
        }
    }

    private void back(Instant now) {
        if (busy.getAsBoolean() || lastFinished.get().isAfter(now.minus(QUIET)) || looked.isAfter(now.minus(LOOK_EVERY))) return;
        looked = now;
        if (!databases.usualAnswers()) return;
        log.warn("The usual database is back, so the app starts again with it");
        startAgain.run();
    }
}
