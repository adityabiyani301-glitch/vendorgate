package com.vendorgate.config;

import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.function.Predicate;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Accepts the connection text exactly as Neon shows it (postgresql://user:password@host/db). */
@Configuration
public class DatabaseConfig {

    /**
     * @param reserve  the address of a second database, or nothing. Written like the first one
     * @param patience how long the first one may take for its first answer before the reserve is used
     */
    @Bean
    DataSource dataSource(AppProperties props, @Value("${DATABASE_BACKUP_URL:}") String reserve, @Value("${app.database-patience:60s}") Duration patience) {
        String url = props.databaseUrl();
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("DATABASE_URL is not set. To run on your own computer use start.cmd, "
                    + "which starts a local database for you.");
        }
        return reserve.isBlank() ? pool(url) : new TwoDatabases(pool(url), pool(reserve), patience);
    }

    private static HikariDataSource pool(String url) {
        HikariDataSource ds = new HikariDataSource();
        if (url.startsWith("jdbc:")) {
            ds.setJdbcUrl(url);
        } else {
            URI u = URI.create(url.trim());
            String[] login = u.getRawUserInfo().split(":", 2);
            ds.setUsername(decode(login[0]));
            ds.setPassword(login.length > 1 ? decode(login[1]) : "");
            ds.setJdbcUrl("jdbc:postgresql://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "") + u.getPath()
                    + "?sslmode=require");
        }
        // Few connections, and none kept open when idle, so the free online database can go to sleep.
        ds.setMaximumPoolSize(6);
        ds.setMinimumIdle(0);
        ds.setIdleTimeout(60_000);
        ds.setConnectionTimeout(30_000);
        // It may be asleep or starting itself while the app starts. Giving up at the first try would only mean another start.
        ds.setInitializationFailTimeout(90_000);
        return ds;
    }

    /** True when the database could not be reached, or had no free connection. Trying again later helps. */
    public static boolean gone(Throwable e) {
        // 08 is a broken connection, 57P a database that is stopping or starting.
        return any(e, s -> s instanceof SQLTransientConnectionException || state(s).startsWith("08") || state(s).startsWith("57P"));
    }

    /** For somebody who sends files, and that can also be a vendor. */
    public static final String FULL = "Our database is almost full, so it cannot take new files at the moment";

    /** True when nothing more fits into the database, or on the disk that it is on. */
    public static boolean full(Throwable e) {
        return any(e, s -> state(s).equals("53100"));
    }

    /** True for text that a database cannot hold, such as a zero character in the middle of a word. */
    public static boolean badLetters(Throwable e) {
        return any(e, s -> state(s).equals("22021") || state(s).equals("22P05"));
    }

    private static String state(SQLException e) {
        return e.getSQLState() == null ? "" : e.getSQLState();
    }

    private static boolean any(Throwable e, Predicate<SQLException> which) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof SQLException s && which.test(s)) return true;
        return false;
    }

    private static String decode(String s) {
        return URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8);
    }
}
