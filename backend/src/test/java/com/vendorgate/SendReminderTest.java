package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.cases.Reminders;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** How long a case has been waiting for the vendor, and the button "Send reminder". */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=test-key", "app.mail.from=sender@demo.test", "app.mail.redirect-to=" + SendReminderTest.OWN,
        "app.reminders.after=3h", "app.reminders.max=5"})
@AutoConfigureMockMvc
class SendReminderTest {
    static final String OWN = "ravikumarsen205@demo.test";
    private static final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    private static HttpServer service;

    @DynamicPropertySource
    static void databaseAndEmailService(DynamicPropertyRegistry r) throws IOException {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
        service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        service.createContext("/", x -> {
            sent.add(JsonMapper.builder().build().readTree(x.getRequestBody().readAllBytes()));
            byte[] answer = "{\"messageId\":\"1\"}".getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(201, answer.length);
            x.getResponseBody().write(answer);
            x.close();
        });
        service.start();
        r.add("app.mail.base-url", () -> "http://localhost:" + service.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        service.stop(0);
    }

    @Autowired CaseService cases;
    @Autowired Reminders reminders;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        demo.reset();
        sent.clear();
    }

    private UUID submitted(byte[] pdf) {
        UUID id = cases.submit(List.of(new Upload("a.pdf", pdf)), null, false, null, "Test").id();
        TestDb.waitFor("the run", 30, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
        return id;
    }

    private JsonNode get(String url) throws Exception {
        return json.readTree(web.get().uri(url).exchange().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult press(UUID id, String name) {
        return web.post().uri("/api/cases/" + id + "/reminder").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("reviewer", name))).exchange();
    }

    private String message(org.springframework.test.web.servlet.assertj.MvcTestResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("message").asString();
    }

    private void minutesPass(UUID id, int minutes) {
        db.sql("update emails set created_at = created_at - make_interval(mins => :m) where case_id = :c").param("m", minutes).param("c", id).update();
    }

    private String mails(UUID id, String what) {
        return db.sql("select string_agg(" + what + ", '|' order by created_at) from emails where case_id = :c").param("c", id).query(String.class).single();
    }

    @Test
    void theButtonSendsTheUsualReminder() throws Exception {
        UUID id = submitted(PacketFactory.build(Scenario.MISSING_DOCUMENT, 1));
        minutesPass(id, 125);
        for (JsonNode c : List.of(get("/api/cases/" + id), get("/api/cases").path("rows").get(0))) {
            Duration waiting = Duration.between(Instant.parse(c.path("waitingSince").asString()), Instant.now());
            assertThat(waiting).isBetween(Duration.ofMinutes(125), Duration.ofMinutes(126));
            assertThat(c.path("remindersSent").asInt(-1)).isZero();
            assertThat(c.path("remindedAt").isNull()).isTrue();
            assertThat(c.path("remindersArrived").isNull()).as("there is none yet").isTrue();
        }

        var answer = press(id, "Asha Rao");
        assertThat(answer).hasStatusOk();
        String vendor = World.fresh(Scenario.MISSING_DOCUMENT, 1).email(), token = db.sql("select respond_token from cases where id = :c").param("c", id).query(String.class).single();
        assertThat(answer.getResponse().getContentAsString()).contains("Email delivered to " + vendor, "A copy goes to your inbox").doesNotContainIgnoringCase("ravikumarsen");
        assertThat(mails(id, "kind")).isEqualTo("INFO_NEEDED|REMINDER");
        assertThat(mails(id, "to_address")).isEqualTo(vendor + "|" + vendor);
        String body = db.sql("select body from emails where case_id = :c and kind = 'REMINDER'").param("c", id).query(String.class).single();
        assertThat(body).contains("We have not heard from you yet", "/respond/" + token, "Please send your");
        assertThat(db.sql("select subject from emails where case_id = :c and kind = 'REMINDER'").param("c", id).query(String.class).single()).startsWith("Reminder 1: we are still waiting");
        assertThat(db.sql("select actor || ': ' || detail from audit_log where case_id = :c and action = 'EMAIL_REMINDER'").param("c", id).query(String.class).single()).startsWith("Asha Rao: Email delivered to " + vendor);

        // The only real address it goes to is your own.
        TestDb.waitFor("both copies", 15, () -> sent.size() == 2);
        assertThat(sent).allSatisfy(m -> assertThat(m.path("to").findValuesAsString("email")).containsExactly(OWN));
        assertThat(sent).allSatisfy(m -> assertThat(m.has("cc") || m.has("bcc")).isFalse());

        // It has waited since the first request, and not since the reminder.
        JsonNode c = get("/api/cases/" + id);
        assertThat(Duration.between(Instant.parse(c.path("waitingSince").asString()), Instant.now())).isGreaterThan(Duration.ofMinutes(124));
        assertThat(c.path("remindersSent").asInt()).isEqualTo(1);
        assertThat(Duration.between(Instant.parse(c.path("remindedAt").asString()), Instant.now())).isLessThan(Duration.ofMinutes(1));
        assertThat(c.path("remindersArrived").asBoolean(false)).isTrue();
    }

    @Test
    void aDoubleClickSendsOne() throws Exception {
        UUID id = submitted(PacketFactory.build(Scenario.UNSIGNED, 0));
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Integer> answers = pool.invokeAll(java.util.Collections.nCopies(8, (Callable<Integer>) () -> press(id, "Asha").getResponse().getStatus())).stream().map(f -> f.resultNow()).sorted().toList();
            assertThat(answers).containsExactly(200, 409, 409, 409, 409, 409, 409, 409);
        }
        assertThat(message(press(id, "Asha"))).isEqualTo("A reminder went out less than a minute ago");
        assertThat(mails(id, "kind")).isEqualTo("INFO_NEEDED|REMINDER");
        db.sql("update emails set created_at = created_at - interval '61 seconds' where case_id = :c").param("c", id).update();
        assertThat(press(id, "Asha")).hasStatusOk();
        assertThat(mails(id, "split_part(subject, ':', 1)")).endsWith("|Reminder 1|Reminder 2");
    }

    /** They count as one of the five, and the clock for the next automatic one starts again. */
    @Test
    void theAutomaticRemindersKnowAboutIt() throws Exception {
        UUID id = submitted(PacketFactory.build(Scenario.UNSIGNED, 1));
        minutesPass(id, 170);
        assertThat(press(id, "Asha")).hasStatusOk();
        minutesPass(id, 20);
        assertThat(reminders.sendDue()).as("the last one was 20 minutes ago").isZero();
        for (int i = 2; i <= 5; i++) {
            minutesPass(id, 181);
            assertThat(reminders.sendDue()).isEqualTo(1);
        }
        assertThat(mails(id, "split_part(subject, ':', 1)")).endsWith("|Reminder 1|Reminder 2|Reminder 3|Reminder 4|Reminder 5");
        minutesPass(id, 181);
        reminders.sendDue();
        assertThat(get("/api/cases/" + id).path("owner").asString()).isEqualTo("REVIEWER");
        assertThat(message(press(id, "Asha"))).isEqualTo("This case is not waiting for the vendor any more, so no reminder was sent");
        assertThat(get("/api/cases/" + id).path("waitingSince").isNull()).isTrue();
    }

    @Test
    void onlyForCasesThatWaitForTheVendor() throws Exception {
        UUID approved = submitted(PacketFactory.build(Scenario.CLEAN, 1)), person = submitted(PacketFactory.build(Scenario.ACCOUNT_OTHER_BUSINESS, 1)), waiting = submitted(PacketFactory.build(Scenario.UNSIGNED, 2));
        for (UUID id : List.of(approved, person)) {
            var r = press(id, "Asha");
            assertThat(r).hasStatus(409);
            assertThat(message(r)).contains("not waiting for the vendor");
            assertThat(get("/api/cases/" + id).path("waitingSince").isNull()).isTrue();
        }
        assertThat(press(UUID.randomUUID(), "Asha")).hasStatus(404);
        assertThat(press(waiting, " ")).hasStatus(400);
        assertThat(press(waiting, "System")).hasStatus(400);
        assertThat(db.sql("select count(*) from emails where kind = 'REMINDER'").query(Long.class).single()).isZero();
        assertThat(db.sql("select count(*) from audit_log where action = 'EMAIL_REMINDER'").query(Long.class).single()).isZero();
        for (JsonNode c : get("/api/cases").path("rows")) assertThat(c.path("waitingSince").isNull()).isEqualTo(!c.path("id").asString().equals(waiting.toString()));
    }

    /** Nobody knows an address of this vendor. The email is written all the same, and the copy says so. */
    @Test
    void withoutAnAddressTheCopyStillComes() throws Exception {
        UUID id = submitted(TestPacket.pages(World.fresh(Scenario.CLEAN, 3), "BANK"));
        var r = press(id, "Asha");
        assertThat(r).hasStatusOk();
        assertThat(r.getResponse().getContentAsString()).contains("no address is known");
        assertThat(mails(id, "kind || ' ' || coalesce(to_address, 'nobody') || ' ' || status")).isEqualTo("INFO_NEEDED nobody RECORDED|REMINDER nobody RECORDED");
        for (JsonNode c : List.of(get("/api/cases/" + id), get("/api/cases").path("rows").get(0))) {
            assertThat(c.path("remindersArrived").asBoolean(true)).as("so the page does not say that it was sent").isFalse();
        }
        TestDb.waitFor("both copies", 15, () -> sent.size() == 2);
        assertThat(sent).allSatisfy(m -> assertThat(m.path("to").findValuesAsString("email")).containsExactly(OWN));
    }

    /** Checked again without anything new, the vendor gets no second request. So they have been waiting since the first one. */
    @Test
    void theClockStartsAgainWithEveryNewRequest() throws Exception {
        UUID id = submitted(PacketFactory.build(Scenario.UNSIGNED, 3));
        minutesPass(id, 300);
        cases.rerun(id, "Asha");
        TestDb.waitFor("the run", 30, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
        assertThat(Instant.parse(get("/api/cases/" + id).path("waitingSince").asString())).isBefore(Instant.now().minus(Duration.ofMinutes(299)));
        // The vendor sends something, but not what was asked for.
        cases.resubmit(id, List.of(new Upload("b.pdf", TestPacket.pages(World.fresh(Scenario.UNSIGNED, 3), "GST"))), "Vendor");
        TestDb.waitFor("the run", 30, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
        JsonNode c = get("/api/cases/" + id);
        assertThat(c.path("owner").asString()).isEqualTo("VENDOR");
        assertThat(Instant.parse(c.path("waitingSince").asString())).isAfter(Instant.now().minus(Duration.ofMinutes(1)));
        assertThat(c.path("remindersSent").asInt(-1)).isZero();
    }
}
