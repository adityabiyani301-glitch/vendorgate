package com.vendorgate.config;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * The usual database, and a reserve for the time when that one does not answer. A free one stops for the rest of the month
 * when its hours or its traffic are used up. The two do not hold the same cases, so the app never changes from one to the
 * other while it runs. It looks at its start which one to use, and Reserve decides when a new start is needed.
 */
public class TwoDatabases extends DelegatingDataSource implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(TwoDatabases.class);
    private static final Duration PAUSE = Duration.ofSeconds(2);
    /** A free server has so little of a processor that the first connection after its start takes long. */
    private static final String SECONDS_FOR_AN_ANSWER = "30";

    private final HikariDataSource usual, reserve;
    private final boolean onReserve;
    private volatile Instant trouble;

    /** @param patience how long the usual one may take, because it was asleep or is starting itself */
    public TwoDatabases(HikariDataSource usual, HikariDataSource reserve, Duration patience) {
        this.usual = usual;
        this.reserve = reserve;
        this.onReserve = !answersWithin(patience);
        setTargetDataSource(onReserve ? reserve : usual);
        if (onReserve) log.error("The usual database does not answer, so the app starts with the reserve");
    }

    private boolean answersWithin(Duration patience) {
        Instant until = Instant.now().plus(patience);
        while (!usualAnswers()) {
            if (Instant.now().plus(PAUSE).isAfter(until)) return false;
            try {
                Thread.sleep(PAUSE);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    /** Asks a database itself. The connections that are kept open may be broken, or all in use. */
    private static Connection open(HikariDataSource database) throws SQLException {
        Properties how = new Properties();
        if (database.getUsername() != null) how.setProperty("user", database.getUsername());
        if (database.getPassword() != null) how.setProperty("password", database.getPassword());
        for (String limit : new String[] {"loginTimeout", "connectTimeout", "socketTimeout"}) how.setProperty(limit, SECONDS_FOR_AN_ANSWER);
        return DriverManager.getConnection(database.getJdbcUrl(), how);
    }

    public boolean usualAnswers() {
        try (Connection c = open(usual)) {
            return c.isValid(Integer.parseInt(SECONDS_FOR_AN_ANSWER));
        } catch (SQLException e) {
            log.warn("The usual database does not answer: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Tries whether the reserve could take over, and says it in words. Otherwise a wrong address would be noticed on the day
     * when it is needed. Not for every minute, because that wakes it, and it has only so many hours in a month as well.
     */
    public String tryReserve() {
        if (samePlace(usual.getJdbcUrl(), reserve.getJdbcUrl())) {
            log.error("DATABASE_BACKUP_URL is the address of the usual database, so there is no reserve");
            return "the same as the usual database";
        }
        try (Connection c = open(reserve); Statement s = c.createStatement()) {
            // A new one is empty. The app makes the tables and the vendors when it starts with it.
            if (number(s, "select count(*) from pg_tables where schemaname = current_schema() and tablename = 'cases'") == 0) return "ready, still empty";
            long cases = number(s, "select count(*) from cases");
            return "ready, with " + cases + (cases == 1 ? " case" : " cases");
        } catch (SQLException e) {
            log.error("The reserve database does not answer, so it could not take over. Is DATABASE_BACKUP_URL right? {}", e.getMessage());
            return "does not answer";
        }
    }

    private static long number(Statement s, String question) throws SQLException {
        try (ResultSet r = s.executeQuery(question)) {
            r.next();
            return r.getLong(1);
        }
    }

    /** Neon has two addresses for every database. The one with "-pooler" in it leads to the same place. */
    static boolean samePlace(String one, String other) {
        return place(one).equals(place(other));
    }

    private static String place(String address) {
        return address.replaceFirst("\\?.*", "").replace("-pooler", "");
    }

    /** True while the reserve is in use. */
    public boolean onReserve() {
        return onReserve;
    }

    /** Since when nobody has got a connection any more. Null when nothing is wrong, or when nobody has asked for one. */
    public Instant trouble() {
        return trouble;
    }

    public void troubleIsOver() {
        trouble = null;
    }

    @Override
    public Connection getConnection() throws SQLException {
        try {
            Connection c = super.getConnection();
            trouble = null;
            return c;
        } catch (SQLException e) {
            if (trouble == null) trouble = Instant.now();
            throw e;
        }
    }

    @Override
    public void close() {
        usual.close();
        reserve.close();
    }
}
