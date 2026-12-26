package com.vendorgate;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.function.BooleanSupplier;

/** A fresh PostgreSQL for one test class. */
public final class TestDb {
    private TestDb() {}

    public static String start() {
        try {
            File dir = new File("target/pg").getAbsoluteFile();
            dir.mkdirs();
            return EmbeddedPostgres.builder().setOverrideWorkingDirectory(dir).start().getJdbcUrl("postgres", "postgres");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static void waitFor(String what, int seconds, BooleanSupplier done) {
        long end = System.currentTimeMillis() + seconds * 1000L;
        while (!done.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("Timed out waiting for " + what);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
    }
}
