package com.vendorgate.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.TestDb;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.config.AppProperties;
import com.vendorgate.config.TwoDatabases;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The usual database is gone, for example because its free hours of the month are used up. The website goes on with a second one. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"app.ai.api-key=", "app.mail.api-key=", "app.database-patience=1s"})
class ReserveTest {
    private static String working;

    @DynamicPropertySource
    static void databases(DynamicPropertyRegistry r) {
        working = TestDb.start();
        // Nobody listens on port 9.
        r.add("app.database-url", () -> "jdbc:postgresql://127.0.0.1:9/postgres?user=postgres");
        r.add("DATABASE_BACKUP_URL", () -> working);
    }

    @LocalServerPort int port;
    @Autowired CaseService cases;
    @Autowired JdbcClient db;
    @Autowired Reserve reserve;

    @Test
    void theWholeAppStartsWithTheReserve() throws Exception {
        assertThat(reserve.on()).isTrue();
        var status = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/status")).build(), BodyHandlers.ofString());
        assertThat(status.body()).as("the website says so").contains("\"onReserve\":true", "\"reserve\":\"in use\"");
        assertThat(db.sql("select count(*) from vendors").query(Long.class).single()).as("the vendors are there").isGreaterThan(50);
        UUID id = cases.submit(List.of(new Upload("a.pdf", PacketFactory.build(Scenario.CLEAN, 4))), null, false, null, "Test").id();
        TestDb.waitFor("the decision", 60, () -> db.sql("select status from cases where id = :c").param("c", id).query(String.class).single().equals("APPROVED"));
    }

    /** The way to a database, which can be cut and mended. */
    private static final class Line implements AutoCloseable {
        final int port, to;
        final AtomicInteger calls = new AtomicInteger();
        private final Set<Socket> open = ConcurrentHashMap.newKeySet();
        private ServerSocket door;

        Line(int to) throws IOException {
            this.to = to;
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            port = door.getLocalPort();
            listen(door);
        }

        private void listen(ServerSocket at) {
            Thread.startVirtualThread(() -> {
                while (true) try {
                    Socket in = at.accept(), out = new Socket(InetAddress.getLoopbackAddress(), to);
                    calls.incrementAndGet();
                    open.add(in);
                    open.add(out);
                    Thread.startVirtualThread(() -> pass(in, out));
                    Thread.startVirtualThread(() -> pass(out, in));
                } catch (IOException e) {
                    return;
                }
            });
        }

        private static void pass(Socket from, Socket to) {
            try (from; to) {
                from.getInputStream().transferTo(to.getOutputStream());
            } catch (IOException e) {
                // cut
            }
        }

        void cut() throws IOException {
            door.close();
            for (Socket s : open) s.close();
            open.clear();
        }

        void mend() throws IOException {
            door = new ServerSocket(port, 50, InetAddress.getLoopbackAddress());
            listen(door);
        }

        HikariDataSource pool() {
            return pool("/postgres");
        }

        HikariDataSource pool(String database) {
            return ReserveTest.pool("jdbc:postgresql://127.0.0.1:" + port + database + "?user=postgres");
        }

        @Override
        public void close() throws IOException {
            cut();
        }
    }

    private static HikariDataSource pool(String url) {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(url);
        ds.setMaximumPoolSize(2);
        ds.setMinimumIdle(0);
        ds.setConnectionTimeout(300);
        return ds;
    }

    private static Line line() throws IOException {
        return new Line(URI.create(working.substring("jdbc:".length())).getPort());
    }

    private static void ask(TwoDatabases two) throws SQLException {
        try (Connection c = two.getConnection()) {
            assertThat(c.isValid(5)).isTrue();
        }
    }

    /** Somebody opens a page again and again. The first time may still get a connection that was open before. */
    private static void waitForTrouble(TwoDatabases two) {
        TestDb.waitFor("the trouble", 20, () -> {
            try (Connection c = two.getConnection()) {
                return !c.isValid(5) && two.trouble() != null;
            } catch (SQLException e) {
                return two.trouble() != null;
            }
        });
    }

    @Test
    void aShortBreakChangesNothingAndALongOneStartsTheAppAgain() throws Exception {
        try (Line line = line(); TwoDatabases two = new TwoDatabases(line.pool(), pool(working), Duration.ofSeconds(20))) {
            AtomicInteger starts = new AtomicInteger();
            Reserve look = new Reserve(two, () -> false, Instant::now, starts::incrementAndGet);
            Instant now = Instant.now();
            assertThat(look.on()).isFalse();
            ask(two);
            assertThat(two.trouble()).isNull();

            int calls = line.calls.get();
            for (int i = 0; i < 50; i++) look.look(now.plus(Duration.ofMinutes(i)));
            assertThat(line.calls).as("while nothing is wrong the database can sleep").hasValue(calls);

            line.cut();
            waitForTrouble(two);
            assertThatThrownBy(() -> ask(two)).isInstanceOf(SQLException.class);
            assertThat(two.trouble()).isNotNull();
            look.look(now.plus(Duration.ofMinutes(2)));
            assertThat(starts).as("after two minutes").hasValue(0);
            line.mend();
            look.look(now.plus(Duration.ofMinutes(10)));
            assertThat(starts).as("it was only a break").hasValue(0);
            assertThat(two.trouble()).isNull();
            ask(two);

            line.cut();
            waitForTrouble(two);
            look.look(now.plus(Duration.ofMinutes(4)));
            assertThat(starts).as("gone for more than three minutes").hasValue(1);
        }
    }

    @Test
    void whenTheUsualOneIsBackTheAppReturnsInAQuietMoment() throws Exception {
        try (Line line = line()) {
            line.cut();
            try (TwoDatabases two = new TwoDatabases(line.pool(), pool(working), Duration.ofMillis(10))) {
                AtomicInteger starts = new AtomicInteger();
                Instant start = Instant.now();
                boolean[] busy = {true};
                Instant[] last = {start};
                Reserve look = new Reserve(two, () -> busy[0], () -> last[0], starts::incrementAndGet);
                assertThat(look.on()).isTrue();
                ask(two);
                look.look(start.plus(Duration.ofMinutes(30)));
                line.mend();
                int calls = line.calls.get();
                look.look(start.plus(Duration.ofMinutes(60)));
                assertThat(starts).as("a case is being checked").hasValue(0);
                busy[0] = false;
                look.look(start.plus(Duration.ofMinutes(9)));
                assertThat(starts).as("somebody was here a moment ago").hasValue(0);
                assertThat(line.calls).as("and nobody has woken the usual one for that").hasValue(calls);
                line.cut();
                look.look(start.plus(Duration.ofMinutes(61)));
                line.mend();
                look.look(start.plus(Duration.ofMinutes(62)));
                assertThat(starts).as("it is only asked every ten minutes").hasValue(0);
                look.look(start.plus(Duration.ofMinutes(72)));
                assertThat(starts).as("back again").hasValue(1);
            }
        }
    }

    /** A wrong address has to be noticed at once, and not on the day when the reserve is needed. */
    @Test
    void theReserveIsTriedBeforeItIsNeeded() throws Exception {
        try (Line usual = line(); Line line = line(); TwoDatabases two = new TwoDatabases(usual.pool(), line.pool("/postgres"), Duration.ofSeconds(20))) {
            int asked = usual.calls.get();
            Reserve look = new Reserve(two, () -> false, Instant::now, () -> {
                throw new AssertionError("started again");
            });
            assertThat(look.on()).isFalse();
            assertThat(look.state()).isEqualTo("not tried yet");
            for (int i = 0; i < 50; i++) look.look(Instant.now().plus(Duration.ofMinutes(i)));
            assertThat(line.calls).as("until then it can sleep").hasValue(0);

            cases.submit(List.of(new Upload("b.pdf", PacketFactory.build(Scenario.CLEAN, 5))), null, false, null, "Test");
            long there = db.sql("select count(*) from cases").query(Long.class).single();
            look.practise();
            assertThat(look.state()).isEqualTo("ready, with " + there + (there == 1 ? " case" : " cases"));
            assertThat(line.calls).as("one question a day").hasValue(1);

            line.cut();
            look.practise();
            assertThat(look.state()).isEqualTo("does not answer");
            line.mend();
            look.practise();
            assertThat(look.state()).startsWith("ready");
            assertThat(usual.calls).as("the usual one can sleep meanwhile").hasValue(asked);
        }
    }

    @Test
    void aNewReserveIsEmptyAndTheFirstDatabaseIsNone() throws Exception {
        db.sql("create database nothing_in_it").update();
        try (Line line = line(); TwoDatabases two = new TwoDatabases(pool(working), line.pool("/nothing_in_it"), Duration.ofSeconds(20))) {
            assertThat(two.tryReserve()).isEqualTo("ready, still empty");
        }
        try (TwoDatabases twice = new TwoDatabases(pool(working), pool(working), Duration.ofSeconds(20))) {
            assertThat(twice.tryReserve()).as("the address of the first one was pasted twice").isEqualTo("the same as the usual database");
        }
    }

    @Test
    void withOneDatabaseNothingHappens() {
        Reserve look = new Reserve(null, () -> false, Instant::now, () -> {
            throw new AssertionError("started again");
        });
        look.look();
        look.practise();
        assertThat(look.on()).isFalse();
        assertThat(look.state()).isEqualTo("none");
    }

    /** Without the beginning, no link in an email would work. And the button that deletes everything would not ask for a PIN. */
    @Test
    void anAddressWithoutItsBeginningIsStillOnline() {
        assertThat(new AppProperties("", "sentinel.up.railway.app", "", 1, 15, 25, null, null, null)).satisfies(p -> {
            assertThat(p.publicUrl()).isEqualTo("https://sentinel.up.railway.app");
            assertThat(p.online()).isTrue();
        });
        assertThat(new AppProperties("", "http://localhost:8080", "", 1, 15, 25, null, null, null).online()).isFalse();
        assertThat(new AppProperties("", " https://sentinel.example/ ", "", 1, 15, 25, null, null, null).publicUrl()).as("links in emails add a slash of their own").isEqualTo("https://sentinel.example");
        assertThat(new AppProperties("", "", "", 1, 15, 25, null, null, null).publicUrl()).isEmpty();
    }
}
