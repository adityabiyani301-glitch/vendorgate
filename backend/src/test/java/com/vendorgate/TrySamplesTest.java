package com.vendorgate;

import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.cases.TrySamples;
import com.vendorgate.docs.Hashes;
import com.vendorgate.docs.SavedReadings;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The buttons under "Try a sample". They have to give the same result every time, also on a computer without a key. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=", "app.reminders.max=0"})
@AutoConfigureMockMvc
class TrySamplesTest {

    /** Status, who acts next, and every reason that holds the vendor up. A right answer for a wrong reason is a failure. */
    static final Map<String, String> EXPECTED = Map.ofEntries(
            entry("TRY-01", "APPROVED []"),
            entry("TRY-02", "PENDING:VENDOR [WRONG_DOCUMENT]"),
            entry("TRY-03", "PENDING:VENDOR [GSTIN_PAN_MISMATCH]"),
            entry("TRY-05", "REJECTED [BLOCKLISTED]"),
            entry("EDGE-01", "APPROVED []"),
            entry("EDGE-02", "PENDING:VENDOR [DOCUMENT_MISMATCH, GSTIN_CHECKSUM, MISSING_DOCUMENT]"),
            entry("EDGE-03", "PENDING:REVIEWER [ORIGINAL_DIFFERS]"),
            entry("EDGE-04", "REJECTED [GST_CANCELLED]"),
            entry("EDGE-05", "APPROVED []"),
            entry("EDGE-06", "APPROVED []"),
            entry("EDGE-08", "PENDING:REVIEWER [SIGNATURE_DIFFERS]"),
            entry("EDGE-09", "APPROVED []"),
            entry("EDGE-10", "PENDING:VENDOR [DATE_IMPOSSIBLE, DECLARATION_NOT_TICKED, DOCUMENT_MISMATCH, ENTITY_TYPE_MISMATCH, GSTIN_PAN_MISMATCH, IFSC_FORMAT, PHONE_FORMAT, PIN_CODE_LENGTH, TWO_BOXES_TICKED]"),
            entry("EDGE-11", "APPROVED []"),
            entry("EDGE-12", "PENDING:REVIEWER [ACCOUNT_NOT_CONFIRMED, DOCUMENT_MISMATCH, ORDERS_TO_COMPUTER, ORIGINAL_DIFFERS]"),
            entry("EDGE-13", "PENDING:REVIEWER [FRAUD_SIMILAR]"));

    /** The five vendors of the batch. The last two are only held up because they are in the same upload. */
    static final Map<String, String> IN_BATCH = Map.of("TRY-01", EXPECTED.get("TRY-01"), "TRY-02", EXPECTED.get("TRY-02"), "TRY-05", EXPECTED.get("TRY-05"),
            "TRY-06", "PENDING:REVIEWER [ACCOUNT_SHARED_IN_UPLOAD]", "TRY-07", "PENDING:REVIEWER [ACCOUNT_OTHER_BUSINESS, ACCOUNT_SHARED_IN_UPLOAD]");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired CaseService cases;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private JsonNode post(String url) throws Exception {
        var r = web.post().uri(url).exchange();
        assertThat(r).hasStatusOk();
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private UUID click(String code) throws Exception {
        return UUID.fromString(post("/api/try-samples/" + code).get("id").asString());
    }

    private void settle() {
        TestDb.waitFor("all runs", 60, () -> db.sql("select (select count(*) from runs where status in ('QUEUED','RUNNING')) + (select count(*) from uploads where status = 'SORTING')").query(Long.class).single() == 0);
    }

    private String result(UUID id) {
        return db.sql("select status || coalesce(':' || owner, '') from cases where id = :c").param("c", id).query(String.class).single()
                + " " + new TreeSet<>(RuleEngine.stops(cases.findings(id)).stream().map(Finding::code).toList());
    }

    private Map<String, UUID> clickAll() throws Exception {
        Map<String, UUID> out = new LinkedHashMap<>();
        for (String code : new TreeSet<>(EXPECTED.keySet())) out.put(code, click(code));
        settle();
        return out;
    }

    private Map<String, UUID> clickBatch() throws Exception {
        UUID batch = UUID.fromString(post("/api/try-samples/batch").get("batch").asString());
        settle();
        Map<String, UUID> out = new TreeMap<>();
        db.sql("select sample, id from cases where batch_id = :b").param("b", batch).query((rs, i) -> out.put(rs.getString(1), rs.getObject(2, UUID.class))).list();
        return out;
    }

    private Map<String, String> results(Map<String, UUID> ids) {
        Map<String, String> out = new TreeMap<>();
        ids.forEach((code, id) -> out.put(code, result(id)));
        return out;
    }

    private long count(String what) {
        return db.sql("select count(*) from " + what).query(Long.class).single();
    }

    @Test
    void everySampleGivesItsResultAndTheSameOneAgain() throws Exception {
        long vendors = count("vendors");
        Map<String, UUID> first = clickAll();
        assertThat(results(first)).isEqualTo(new TreeMap<>(EXPECTED));
        List<String> trail = trail();
        long added = count("vendors") - vendors;

        Map<String, UUID> second = clickAll();
        assertThat(results(second)).isEqualTo(new TreeMap<>(EXPECTED));
        // Not only the same decision: every check says the same, word for word.
        first.forEach((code, id) -> assertThat(cases.findings(second.get(code))).as(code).isEqualTo(cases.findings(id)));
        assertThat(count("vendors") - vendors).as("one record for each approved sample, as after the first time").isEqualTo(added);
        assertThat(trail()).as("the audit trail only grows").startsWith(trail.toArray(String[]::new));
        assertThat(count("ai_calls")).isZero();
    }

    private List<String> trail() {
        return db.sql("select id || ' ' || coalesce(case_id::text, '') || ' ' || at || ' ' || actor || ' ' || action || ' ' || coalesce(detail, '') from audit_log order by id").query(String.class).list();
    }

    /** A double click, or two people at the same time. Then the second run starts before the first one has added its vendor. */
    @Test
    void severalClicksInARowGiveTheSameResult() throws Exception {
        List<UUID> all = new ArrayList<>();
        for (int i = 0; i < 4; i++) for (String code : List.of("EDGE-01", "TRY-01")) all.add(click(code));
        settle();
        assertThat(all).allSatisfy(id -> assertThat(result(id)).isEqualTo("APPROVED []"));
        assertThat(count("vendors where legal_name ilike 'Tamrelle%'")).isEqualTo(1);
        assertThat(count("vendors where legal_name ilike 'Nilgiri%'")).isEqualTo(1);
    }

    @Test
    void theBatchComparesItsVendorsWithEachOther() throws Exception {
        for (int i = 0; i < 2; i++) {
            Map<String, UUID> batch = clickBatch();
            assertThat(results(batch)).isEqualTo(new TreeMap<>(IN_BATCH));
            String other = db.sql("select ref from cases where id = :c").param("c", batch.get("TRY-07")).query(String.class).single();
            Finding shared = cases.findings(batch.get("TRY-06")).stream().filter(f -> f.code().equals("ACCOUNT_SHARED_IN_UPLOAD")).findFirst().orElseThrow();
            assertThat(shared.evidence().toString()).contains("Case " + other, "Redwood Packaging Private Limited", "900010006677");
            assertThat(shared.vendorMessage()).as("the vendor is not told").isNull();
        }
        // Together with single clicks, before and after.
        assertThat(result(clickAndWait("TRY-01"))).isEqualTo("APPROVED []");
        assertThat(results(clickBatch())).isEqualTo(new TreeMap<>(IN_BATCH));
    }

    private UUID clickAndWait(String code) throws Exception {
        UUID id = click(code);
        settle();
        return id;
    }

    /** Only the record that the same sample has added is cleared. */
    @Test
    void nobodyElsesRecordIsTouched() throws Exception {
        UUID mine = cases.submit(List.of(new Upload("a.pdf", PacketFactory.build(Scenario.CLEAN, 2))), null, false, null, "Uploader").id();
        settle();
        clickAndWait("EDGE-06");
        UUID first = clickAndWait("EDGE-01");
        List<String> others = db.sql("select vendor_code || legal_name || onboarded_at from vendors where source_case_id is distinct from :c order by id").param("c", first).query(String.class).list();
        String old = db.sql("select vendor_code from vendors where source_case_id = :c").param("c", first).query(String.class).single();
        // Somebody has changed that vendor meanwhile. What is known about the change stays.
        db.sql("insert into vendor_history (vendor_id, field, old_value, new_value, case_id, actor) select id, 'phone', '1', '2', :c, 'Asha' from vendors where source_case_id = :c").param("c", first).update();

        UUID second = clickAndWait("EDGE-01");
        assertThat(result(second)).isEqualTo("APPROVED []");
        assertThat(db.sql("select vendor_code || legal_name || onboarded_at from vendors where source_case_id is distinct from :c order by id").param("c", second).query(String.class).list()).isEqualTo(others);
        assertThat(count("vendors where source_case_id = '" + mine + "'")).isEqualTo(1);
        assertThat(db.sql("select actor from vendor_history where vendor_id is null").query(String.class).list()).containsExactly("Asha");
        assertThat(result(first)).as("the earlier case stays as it was").isEqualTo("APPROVED []");

        String ref = "select ref from cases where id = '";
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'EARLIER_RECORD_CLEARED'").param("c", second).query(String.class).single())
                .contains(old, db.sql(ref + first + "'").query(String.class).single());
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'VENDOR_RECORD_CLEARED'").param("c", first).query(String.class).single())
                .contains(old, db.sql(ref + second + "'").query(String.class).single());
        assertThat(count("audit_log where action = 'EARLIER_RECORD_CLEARED'")).isEqualTo(1);
    }

    /** The button "Fetch original details" for a vendor abroad. It finds a business by its bank account as well, and then the tax number can be another one. */
    @Test
    void theOriginalDetailsOfAVendorAbroad() throws Exception {
        UUID id = clickAndWait("EDGE-09");
        String form = cases.packet(id).get(DocType.REGISTRATION_FORM, "taxNumber");
        assertThat(original(id).path("table").asString()).as("not the copy this case made").isEqualTo("applicant_records");
        assertThat(state(id)).isEqualTo("SAME");
        assertThat(db.sql("update applicant_records set tax_number = '91310115MA1K4XQT27' where tax_number = :t").param("t", form).update() + db.sql("update vendors set tax_number = '91310115MA1K4XQT27' where tax_number = :t").param("t", form).update()).isPositive();
        assertThat(state(id)).isEqualTo("DIFFERENT");
    }

    private JsonNode original(UUID id) throws Exception {
        return json.readTree(web.get().uri("/api/cases/" + id + "/original").exchange().getResponse().getContentAsString());
    }

    private String state(UUID id) throws Exception {
        return original(id).path("fields").path("taxNumber").path("state").asString();
    }

    /** Files that somebody uploads are still compared with everything that came before. */
    @Test
    void anUploadByHandIsStillADuplicate() throws Exception {
        clickAndWait("TRY-01");
        UUID byHand = cases.submit(List.of(new Upload("copy.pdf", file("numbered/01-nilgiri-office-supplies.pdf"))), null, false, null, "Uploader").id();
        settle();
        assertThat(result(byHand)).startsWith("REJECTED").contains("DUPLICATE_FILE");
        assertThat(result(clickAndWait("TRY-01"))).isEqualTo("APPROVED []");
    }

    /** The same comparison for files that somebody uploads, also when they were sent as one vendor. */
    @Test
    void oneAccountForTwoVendorsOfAnyUploadGoesToAPerson() {
        UUID first = cases.submit(List.of(new Upload("a.pdf", file("numbered/06-palm-grove-foods.pdf")), new Upload("b.pdf", file("numbered/07-redwood-packaging.pdf"))), null, false, null, "Uploader").id();
        settle();
        List<UUID> both = db.sql("select id from cases where batch_id = (select batch_id from cases where id = :c) order by ref").param("c", first).query(UUID.class).list();
        assertThat(both).hasSize(2).allSatisfy(id -> assertThat(result(id)).startsWith("PENDING:REVIEWER").contains("ACCOUNT_SHARED_IN_UPLOAD"));

        // On its own, the first one has nothing to do with it.
        demo.reset();
        UUID alone = cases.submit(List.of(new Upload("a.pdf", file("numbered/06-palm-grove-foods.pdf"))), null, false, null, "Uploader").id();
        settle();
        assertThat(result(alone)).isEqualTo("APPROVED []");
    }

    @Test
    void thePageSaysWhereTheReadingCameFrom() throws Exception {
        Set<String> withAi = Set.of("TRY-01", "TRY-02", "TRY-03", "TRY-05", "EDGE-05", "EDGE-09", "EDGE-11", "EDGE-12");
        for (var c : clickAll().entrySet()) {
            JsonNode read = json.readTree(web.get().uri("/api/cases/" + c.getValue()).exchange().getResponse().getContentAsString(StandardCharsets.UTF_8)).path("runs").get(0).path("read");
            boolean saved = read.path("notes").valueStream().anyMatch(n -> n.asString().startsWith("Read from saved result"));
            assertThat(saved).as(c.getKey()).isEqualTo(withAi.contains(c.getKey()));
            assertThat(read.path("method").asString()).as(c.getKey()).contains(saved ? "saved result" : "PDF text");
        }
        for (UUID id : clickBatch().values()) {
            assertThat(db.sql("select read_result::text from runs where case_id = :c").param("c", id).query(String.class).single()).contains(SavedReadings.NOTE);
        }
    }

    @Test
    void theLockedFileIsRefusedAndMakesNoCase() throws Exception {
        var r = web.post().uri("/api/try-samples/EDGE-07").exchange();
        assertThat(r).hasStatus(400);
        assertThat(json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("message").asString()).contains("quintharo-media.pdf", "password").doesNotContain("07-");
        assertThat(count("cases")).isZero();
        for (String unknown : List.of("TRY-04", "TRY-06", "EDGE-14", "CLEAN", "x")) assertThat(web.post().uri("/api/try-samples/" + unknown)).as(unknown).hasStatus(404);
    }

    /** The descriptions must not give the answer away. */
    @Test
    void noTileRevealsTheResult() {
        List<TrySamples.Tile> tiles = TrySamples.tiles();
        assertThat(tiles.stream().map(TrySamples.Tile::code)).containsExactly("TRY-01", "TRY-02", "TRY-03", "TRY-05", "BATCH", "EDGE-01", "EDGE-02", "EDGE-03", "EDGE-04", "EDGE-05",
                "EDGE-06", "EDGE-07", "EDGE-08", "EDGE-09", "EDGE-10", "EDGE-11", "EDGE-12", "EDGE-13");
        assertThat(tiles).allSatisfy(t -> assertThat(t.title() + " " + t.description()).doesNotContainPattern(
                "(?i)approv|reject|pending|review|refus|block|cancel|fraud|fake|forged|mismatch|duplicate|invoice|wrong|incorrect|expected|same account|needs a person"));
        // The edge cases ask what will happen. The others are one short sentence about the vendor, like in the design.
        assertThat(tiles).allSatisfy(t -> assertThat(t.description()).endsWith(t.group().equals("EDGE") ? "?" : ".").hasSizeLessThan(t.group().equals("EDGE") ? 140 : 80));
    }

    /** Answers about files that are not there any more would only make the app larger. */
    @Test
    void everySavedAnswerIsAboutASample() throws IOException {
        Set<String> files;
        try (Stream<Path> all = Files.walk(Path.of("src/main/resources/samples"), 2)) {
            files = all.filter(p -> p.toString().endsWith(".pdf")).map(p -> Hashes.sha256(read(p))).collect(Collectors.toSet());
        }
        try (InputStream in = getClass().getResourceAsStream("/samples/readings.json")) {
            assertThat(json.readTree(in)).hasSizeGreaterThan(20).allSatisfy(a -> assertThat(files).contains(a.path("sha256").asString()));
        }
    }

    private static byte[] read(Path p) {
        try {
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    static byte[] file(String name) {
        return read(Path.of("src/main/resources/samples").resolve(name));
    }
}
