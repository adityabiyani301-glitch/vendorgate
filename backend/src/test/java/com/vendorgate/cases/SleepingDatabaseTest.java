package com.vendorgate.cases;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.vendorgate.TestDb;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Look;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A free online database only goes to sleep when nobody asks it anything. What the app does by itself all day has to leave it alone. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key="})
class SleepingDatabaseTest {
    private static final Instant BEFORE_THE_START = Instant.now();
    private static final Duration LATE = Duration.ofHours(2), MOMENT = Duration.ofMillis(1);
    /** Per thread, because the app goes on with its own work during a test. */
    private static final ThreadLocal<Integer> queries = ThreadLocal.withInitial(() -> 0);
    private static final AtomicInteger askedForDetails = new AtomicInteger();
    /** Right papers. */
    private static final byte[] PDF = PacketFactory.build(Scenario.CLEAN, 4);

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        // With "localhost" in it the reminders take it for the database on your own computer and look every 20 seconds.
        String url = TestDb.start().replace("localhost", "127.0.0.1");
        r.add("app.database-url", () -> url);
    }

    @TestConfiguration
    static class Watched {
        @Bean
        JdbcClient counted(DataSource source) {
            JdbcClient real = JdbcClient.create(source);
            return sql -> {
                queries.set(queries.get() + 1);
                return real.sql(sql);
            };
        }

        /** Google is too busy for the list of every detail, so there is always something to catch up on. */
        @Bean
        @Primary
        AiReader busy() throws IOException {
            List<DocRead> right = TextReader.read("a.pdf", PDF).docs();
            return new AiReader() {
                @Override
                public boolean available() {
                    return true;
                }

                @Override
                public String name() {
                    return "Busy";
                }

                @Override
                public List<DocRead> read(String fileName, byte[] pdf) {
                    return right.stream().map(d -> new DocRead(d.type(), fileName, d.page(), d.fields(), "good", null, name())).toList();
                }

                @Override
                public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
                    askedForDetails.incrementAndGet();
                    throw new Unavailable("busy");
                }
            };
        }
    }

    @Autowired CaseService cases;
    @Autowired Sheets sheets;
    @Autowired Pipeline pipeline;
    @Autowired Intake intake;
    @Autowired Reminders reminders;
    @Autowired Awake awake;
    @Autowired Reserve reserve;
    @Autowired JdbcClient db;
    @Autowired DemoData demo;
    @Autowired ScheduledAnnotationBeanPostProcessor scheduled;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private static int queries(Runnable work) {
        int before = queries.get();
        work.run();
        return queries.get() - before;
    }

    @Test
    void missingDetailsAreOnlyLookedForTwoHoursAfterAStartOrARun() throws Exception {
        Instant start = pipeline.lastFinished();
        assertThat(start).isBetween(BEFORE_THE_START, Instant.now());
        assertThat(queries(() -> sheets.catchUp(start.plus(LATE).plus(MOMENT)))).as("more than two hours after a start").isZero();
        assertThat(queries(() -> sheets.catchUp(start))).as("after a start").isEqualTo(1);
        assertThat(queries(() -> sheets.catchUp(start))).as("when there was no run for hours, once is enough").isZero();
        assertThat(queries(() -> sheets.catchUp(start.plus(LATE)))).as("two hours later").isZero();
        assertThat(queries(() -> sheets.catchUp(start.plus(Duration.ofDays(3))))).as("days later").isZero();

        cases.submit(List.of(new Upload("a.pdf", PDF)), null, true, null, "Test");
        TestDb.waitFor("the run", 60, () -> pipeline.lastFinished().isAfter(start));
        assertThat(db.sql("update runs set finished_at = now() - interval '3 minutes' where status = 'DONE'").update()).isEqualTo(1);

        Instant end = pipeline.lastFinished();
        int asked = askedForDetails.get();
        assertThat(queries(() -> sheets.catchUp(end.plus(LATE).plus(MOMENT)))).as("too late after the run").isZero();
        assertThat(askedForDetails).as("too late after the run").hasValue(asked);
        // Without the run it would be too late by now.
        assertThat(queries(() -> sheets.catchUp(end.plus(LATE)))).as("in time after the run").isPositive();
        assertThat(askedForDetails).as("in time after the run").hasValueGreaterThan(asked);
    }

    @Test
    void whatElseRunsByItselfAsksNothingWhenNothingWaits() {
        assertThat(scheduled.getScheduledTasks()).as("a new one needs a check here").extracting(t -> t.toString().replaceAll(".*\\.(\\w+\\.\\w+)$", "$1"))
                .containsExactlyInAnyOrder("Sheets.catchUp", "Pipeline.goOn", "Intake.goOn", "Reminders.check", "Awake.stay", "Reserve.look", "Reserve.practise");
        assertThat(queries(pipeline::goOn)).isZero();
        assertThat(queries(intake::goOn)).isZero();
        assertThat(queries(awake::stay)).isZero();
        assertThat(queries(reserve::look)).isZero(); // with two databases, see ReserveTest
        assertThat(queries(reserve::practise)).isZero();
        // Online it looks every half an hour, and the database can sleep in between.
        reminders.check();
        assertThat(queries(reminders::check)).isZero();
    }

    /** The server itself falls asleep as well, after 15 minutes without a visitor. */
    @Test
    void theServerOpensItsOwnWebsiteOnlyWhileItHasWork() throws Exception {
        List<String> opened = new CopyOnWriteArrayList<>();
        HttpServer site = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        site.createContext("/", x -> {
            opened.add(x.getRequestURI().toString());
            x.sendResponseHeaders(200, -1);
            x.close();
        });
        site.start();
        String address = "http://localhost:" + site.getAddress().getPort();
        try {
            Awake here = new Awake(pipeline, intake, address);
            here.stay();
            assertThat(opened).as("nothing to do").isEmpty();

            // With a pause at each step, so there is time to look.
            cases.submit(List.of(new Upload("a.pdf", PDF)), null, false, null, "Test", true);
            assertThat(pipeline.busy()).isTrue();
            here.stay();
            assertThat(opened).as("while a case is checked").containsExactly("/api/version");
            new Awake(pipeline, intake, "").stay(); // on your own computer
            TestDb.waitFor("the run", 60, () -> !pipeline.busy());

            UUID upload = UUID.randomUUID();
            intake.add(upload, List.of(new Upload("b.pdf", PDF), new Upload("c.pdf", PacketFactory.build(Scenario.CLEAN, 5))), null, false);
            assertThat(intake.busy()).as("before the last part has arrived").isFalse();
            intake.start(upload);
            assertThat(intake.busy() || pipeline.busy()).as("while files are sorted").isTrue();
            TestDb.waitFor("the upload", 60, () -> !intake.busy() && !pipeline.busy());
            here.stay();
            assertThat(opened).as("all done").hasSize(1);
        } finally {
            site.stop(0);
        }
        // Nobody answers. Then there is one line in the log, and nothing else.
        new Awake(() -> true, address).stay();
    }
}
