package com.vendorgate.cases;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.TestDb;
import com.vendorgate.ToPdfTest;
import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.docs.Marks;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.FraudList;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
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
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The fraud list in the running app: from a submission to the decision, the emails and the screens. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=", "app.reminders.max=0"})
@AutoConfigureMockMvc
class FraudListTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired CaseService cases;
    @Autowired Sheets sheets;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private static Vendor listed(String code) {
        return FraudList.listed().stream().map(l -> l.vendor()).filter(v -> v.vendorCode().equals(code)).findFirst().orElseThrow();
    }

    /** Everything about this vendor is in order, so whatever stops it comes from the fraud list. */
    private static final Vendor HONEST = World.fresh(Scenario.CLEAN, 6);

    private UUID submitted(byte[] pdf) {
        UUID id = cases.submit(List.of(new Upload("a.pdf", pdf)), null, false, null, "Test").id();
        settle();
        return id;
    }

    private void settle() {
        TestDb.waitFor("the run", 40, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
    }

    private String status(UUID id) {
        return db.sql("select status || coalesce(':' || owner, '') || ' ' || coalesce(fraud || ' ' || fraud_code, 'not flagged') from cases where id = :c").param("c", id).query(String.class).single();
    }

    private List<String> stops(UUID id) {
        return RuleEngine.stops(cases.findings(id)).stream().map(Finding::code).toList();
    }

    private Finding match(UUID id) {
        return cases.findings(id).stream().filter(FraudCheck::isMatch).findFirst().orElseThrow();
    }

    private String stage(UUID id) {
        return db.sql("select status || ': ' || summary from run_stages where code = 'FRAUD' and run_id = (select id from runs where case_id = :c order by queued_at desc limit 1)").param("c", id).query(String.class).single();
    }

    private String mails(UUID id) {
        return db.sql("select string_agg(kind || ' ' || to_address || ' ' || subject || ' ' || body, '|' order by created_at) from emails where case_id = :c").param("c", id).query(String.class).single();
    }

    private JsonNode get(String url, Object... values) throws Exception {
        var r = web.get().uri(url, values).exchange();
        assertThat(r).hasStatusOk();
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MvcTestResult decide(UUID id, Map<String, Object> more) throws Exception {
        Map<String, Object> body = new HashMap<>(Map.of("run", get("/api/cases/" + id).path("runs").get(0).path("id").asString(), "approve", true, "reviewer", "Rita", "note", "Looked at both", "calledVendor", false, "tellVendor", false));
        body.putAll(more);
        return web.post().uri("/api/cases/" + id + "/decision").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)).exchange();
    }

    /** The honest vendor with one other detail, on the form and in our records. */
    private byte[] with(String column, String field, String value) {
        db.sql("update applicant_records set " + column + " = :v where pan = :p").param("v", value).param("p", HONEST.pan()).update();
        Vendor v = TestPacket.with(HONEST, field, value);
        return TestPacket.draw(v, v, v, "");
    }

    @Test
    void theListIsInTheDatabase() throws Exception {
        JsonNode all = get("/api/fraud-list");
        assertThat(all.size()).isEqualTo(24);
        assertThat(all.get(23).path("code").asString()).isEqualTo("F-0001");
        assertThat(all.get(23).path("since").asString()).matches("\\d{4}-\\d\\d-\\d\\d");
        assertThat(all.get(23).path("cases").asInt()).isZero();
        assertThat(db.sql("select count(*) from fraud_vendors where kind = 'DEFAULTER'").query(Integer.class).single()).isEqualTo(8);
        for (String q : List.of("skarvenik", "F-0003", "ZZTFS2903D", "90211", "Hollow Chambers", "996645696284")) {
            JsonNode found = get("/api/fraud-list?q={q}", q);
            assertThat(found.size()).as(q).isEqualTo(1);
            assertThat(found.get(0).path("legalName").asString()).as(q).isEqualTo("Skarvenik Enterprises LLP");
        }
        for (String q : List.of("100%", "F_0003")) assertThat(get("/api/fraud-list?q={q}", q).size()).as(q).isZero();
        var picture = web.get().uri("/api/fraud-list/F-0003/signature").exchange();
        assertThat(picture).hasStatusOk().hasContentType(MediaType.IMAGE_PNG);
        assertThat(Marks.image(picture.getResponse().getContentAsByteArray()).getWidth()).isGreaterThan(40);
        // The ones from abroad have none.
        for (String code : List.of("F-0019", "F-0999", "'; drop table fraud_vendors; --")) assertThat(web.get().uri("/api/fraud-list/{c}/signature", code).exchange()).as(code).hasStatus(404);
        assertThat(web.get().uri("/fraud-list").exchange()).hasStatusOk();
        // The numbers start again with the data, and go on after the last one for whoever adds a vendor.
        demo.reset();
        assertThat(db.sql("insert into fraud_vendors (legal_name) values ('Somebody Else') returning fraud_code || ' ' || kind").query(String.class).single()).isEqualTo("F-0025 FRAUD");
    }

    @Test
    void aVendorOnTheListIsRejectedAndNotToldWhy() throws Exception {
        Vendor f = listed("F-0003");
        UUID id = submitted(TestPacket.draw(f, f, f, ""));
        assertThat(status(id)).isEqualTo("REJECTED LISTED F-0003");
        assertThat(stops(id)).contains(FraudCheck.LISTED);
        assertThat(stage(id)).isEqualTo("ATTENTION: This vendor is on the fraud list");
        assertThat(match(id).evidence()).filteredOn(e -> e.source().equals("Signature")).singleElement().satisfies(e -> assertThat(e.match()).isEqualTo("SAME"));
        assertThat(db.sql("select summary from cases where id = :c").param("c", id).query(String.class).single()).startsWith("This vendor is on the fraud list");
        assertThat(mails(id)).startsWith("REJECTED accounts@skarvenik.example ").contains("If you have questions, please call your usual contact")
                .doesNotContainIgnoringCase("fraud").doesNotContain("F-0003", "on the list", "apply again", "Reason");
        assertThatThrownBy(() -> cases.decide(id, null, true, "Rita", "I know them", true, true, false)).isInstanceOf(Problem.class).hasMessageContaining("already closed");

        JsonNode row = get("/api/cases?fraud=any").path("rows").get(0);
        assertThat(row.path("fraud").asString() + row.path("fraudCode").asString()).isEqualTo("LISTEDF-0003");
        assertThat(get("/api/cases?fraud=F-0003").path("total").asInt()).isEqualTo(1);
        assertThat(get("/api/cases?fraud=F-0004").path("total").asInt()).isZero();
        assertThat(get("/api/stats").path("fraud").asInt()).isEqualTo(1);
        assertThat(get("/api/fraud-list?q=F-0003").get(0).path("cases").asInt()).isEqualTo(1);

        JsonNode sheet = get("/api/cases/" + id + "/sheet");
        List<String> marked = StreamSupport.stream(sheet.path("docs").get(0).path("boxes").spliterator(), false).filter(b -> b.path("state").asString().equals("FRAUD")).map(b -> b.path("field").asString()).toList();
        assertThat(marked).contains("legalName", "pan", "gstin", "address", "contactName", "email", "phone", "accountHolder", "accountNumber", "signed").doesNotContain("bankName", "state", "entityType");
        var report = web.get().uri("/api/cases/" + id + "/report.pdf").exchange();
        assertThat(report).hasStatusOk();
        try (var pdf = Loader.loadPDF(report.getResponse().getContentAsByteArray())) {
            assertThat(new PDFTextStripper().getText(pdf).replaceAll("\\s+", " ")).contains("This vendor is on the fraud list", "F-0003, Skarvenik Enterprises LLP", "on the fraud list: ZZTFS2903D THE SAME", "FRAUD LIST");
        }
    }

    /** Nothing that a listed vendor could do better next time. */
    @Test
    void aListedVendorIsNotInvitedToTryAgain() {
        Vendor f = listed("F-0001");
        UUID id = submitted(TestPacket.pages(f, "FORM", "GST"));
        assertThat(status(id)).isEqualTo("REJECTED LISTED F-0001");
        assertThat(stops(id)).contains("MISSING_DOCUMENT");
        assertThat(mails(id)).doesNotContain("correct this first", "apply again", "cheque");
    }

    @Test
    void oneSharedDetailGoesToAPerson() throws Exception {
        UUID id = submitted(with("phone", "phone", "+91 00000 90211"));
        assertThat(stops(id)).containsExactly(FraudCheck.SIMILAR);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER SIMILAR F-0003");
        assertThat(match(id).evidence()).contains(new Evidence("Phone", "+91 00000 90211", "+91 00000 90211", "SAME", null));
        assertThat(mails(id)).startsWith("UNDER_REVIEW").doesNotContainIgnoringCase("fraud").doesNotContain("F-0003", "Skarvenik");
        String token = db.sql("select respond_token from cases where id = :c").param("c", id).query(String.class).single();
        assertThat(get("/api/respond/" + token).toString()).doesNotContainIgnoringCase("fraud").doesNotContain("F-0003", "Skarvenik");

        // Nobody can approve it without having compared the two, also not from a page that was opened before the update.
        assertThat(decide(id, Map.of())).hasStatus(409).bodyText().contains("Compare the vendor with F-0003 on the fraud list");
        assertThat(decide(id, Map.of("somebodyElse", false))).hasStatus(409);
        assertThat(db.sql("select count(*) from vendors where pan = :p").param("p", HONEST.pan()).query(Integer.class).single()).isZero();
        assertThat(decide(id, Map.of("somebodyElse", true))).hasStatusOk();
        // It is no open alarm any more, but whoever looks up F-0003 still finds it.
        assertThat(status(id)).isEqualTo("APPROVED CLEARED F-0003");
        assertThat(get("/api/stats").path("fraud").asInt()).isZero();
        assertThat(get("/api/cases?fraud=any").path("total").asInt()).isZero();
        assertThat(get("/api/cases?fraud=F-0003").path("rows").get(0).path("fraud").asString()).isEqualTo("CLEARED");
        assertThat(get("/api/fraud-list?q=F-0003").get(0).path("cases").asInt()).isEqualTo(1);
        assertThat(db.sql("select actor || ': ' || detail from audit_log where case_id = :c and action = 'DECISION_APPROVED'").param("c", id).query(String.class).single())
                .isEqualTo("Rita: Looked at both (compared with F-0003 on the fraud list, and it is somebody else)");
        assertThat(db.sql("select count(*) from vendors where pan = :p").param("p", HONEST.pan()).query(Integer.class).single()).isEqualTo(1);
    }

    /** Whoever sends a better form afterwards cannot hide the first one. */
    @Test
    void aFormThatWasReplacedIsMarkedAsWell() throws Exception {
        Vendor f = listed("F-0008");
        UUID id = submitted(TestPacket.afterAnOlderForm(HONEST, TestPacket.with(TestPacket.with(HONEST, "accountNumber", f.accountNumber()), "ifsc", f.ifsc())));
        assertThat(stops(id)).containsExactly(FraudCheck.ON_PAPER);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER SIMILAR F-0008");
        JsonNode sheet = get("/api/cases/" + id + "/sheet");
        assertThat(sheet.path("counts").path("FRAUD").asInt()).isEqualTo(1);
        JsonNode old = StreamSupport.stream(sheet.path("docs").spliterator(), false).filter(d -> !d.path("used").asBoolean()).findFirst().orElseThrow();
        assertThat(StreamSupport.stream(old.path("boxes").spliterator(), false).filter(b -> b.path("state").asString().equals("FRAUD")).map(b -> b.path("field").asString()).toList()).containsExactly("accountNumber");
    }

    @Test
    void aPersonCanAlsoRejectIt() throws Exception {
        UUID id = submitted(with("address", "address", "218 Hollow Chambers, Pretend Cross Rd, Bangalore"));
        assertThat(stops(id)).containsExactly(FraudCheck.SIMILAR);
        assertThat(match(id).explanation()).startsWith("It has almost the same address as Skarvenik Enterprises LLP.");
        assertThat(decide(id, Map.of("approve", false, "note", "Same office as Skarvenik"))).hasStatusOk();
        assertThat(status(id)).isEqualTo("REJECTED SIMILAR F-0003");
        assertThat(mails(id)).doesNotContain("Skarvenik", "Same office");
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'DECISION_REJECTED'").param("c", id).query(String.class).single()).isEqualTo("Same office as Skarvenik");
    }

    @Test
    void theSignatureOfSomebodyOnTheListIsRecognised() {
        // We hold the same one for this vendor, so nothing else is wrong.
        db.sql("update specimens set image = (select signature from fraud_vendors where fraud_code = 'F-0007') where pan = :p and kind = 'SIGNATURE'").param("p", HONEST.pan()).update();
        UUID id = submitted(TestPacket.draw(HONEST, listed("F-0007"), HONEST, ""));
        assertThat(stops(id)).containsExactly(FraudCheck.SIMILAR);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER SIMILAR F-0007");
        assertThat(match(id).explanation()).startsWith("The signature looks like the one of Harish Mukhotewala (Pashkrivo Garments), to ");
        assertThat(match(id).fields()).containsExactly("REGISTRATION_FORM.signed");
    }

    /** Whoever adds a vendor in the database needs no restart, and a picture that is none does not stop everybody else. */
    @Test
    void whatSomebodyTypesIntoTheTableCountsAtOnce() {
        db.sql("update fraud_vendors set signature = 'hello' where fraud_code = 'F-0001'").update();
        db.sql("update fraud_vendors set signature = '' where fraud_code = 'F-0002'").update();
        UUID before = submitted(TestPacket.draw(HONEST, HONEST, HONEST, ""));
        assertThat(status(before)).isEqualTo("APPROVED not flagged");
        assertThat(stage(before)).startsWith("PASSED: Compared with all 24 fraud and defaulter vendors on the list: legal name, ").contains("signature");

        List<Vendor> companies = IntStream.range(7, 15).mapToObj(i -> World.fresh(Scenario.CLEAN, i)).filter(v -> v.legalName().endsWith("Limited")).toList();
        Vendor next = companies.get(0), last = companies.get(1);
        String brand = next.legalName().split(" ")[0];
        db.sql("insert into fraud_vendors (legal_name, kind, reason) values (:n, 'DEFAULTER', '')").param("n", brand + " Somewhere Else").update();
        UUID after = submitted(TestPacket.draw(next, next, next, ""));
        assertThat(status(after)).isEqualTo("PENDING:REVIEWER SIMILAR F-0025");
        assertThat(match(after).evidence()).contains(new Evidence("Why it is there", "Defaulter")).noneMatch(e -> e.source().equals("What happened"));

        db.sql("delete from fraud_vendors").update();
        UUID nobody = submitted(TestPacket.draw(last, last, last, ""));
        assertThat(status(nobody)).isEqualTo("APPROVED not flagged");
        assertThat(stage(nobody)).startsWith("SKIPPED: The fraud list is empty");
    }

    @Test
    void anEntryThatComesLaterStopsTheApproval() throws Exception {
        Vendor v = TestPacket.unknown(3);
        UUID id = submitted(TestPacket.draw(v, v, v, ""));
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER not flagged");
        db.sql("insert into fraud_vendors (legal_name, phone) values ('Somebody Else', :p)").param("p", v.phone()).update();
        assertThat(decide(id, Map.of("somebodyElse", true))).hasStatus(409).bodyText().contains("Our records have changed", "Similar to a vendor on the fraud list");
        cases.rerun(id, "Rita");
        settle();
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER SIMILAR F-0025");
        // Then somebody finds out more about that entry.
        db.sql("update fraud_vendors set pan = :p where fraud_code = 'F-0025'").param("p", v.pan()).update();
        assertThat(decide(id, Map.of("somebodyElse", true))).hasStatus(409).bodyText().contains("This vendor is on the fraud list");
        cases.rerun(id, "Rita");
        settle();
        assertThat(status(id)).isEqualTo("REJECTED LISTED F-0025");
        // It was a mistake, so it comes off the list. The next submission is not flagged any more.
        db.sql("delete from fraud_vendors where fraud_code = 'F-0025'").update();
        Vendor w = TestPacket.with(v, "contactName", v.contactName().toUpperCase());
        assertThat(status(submitted(TestPacket.draw(w, w, w, "")))).isEqualTo("PENDING:REVIEWER not flagged");
    }

    /** AI could not read anything. Nothing passes, and what a person types is compared like everything else. */
    @Test
    void whatAPersonTypesIsComparedAsWell() throws Exception {
        UUID id = submitted(ToPdfTest.textPdf("Tarnwick Fasteners Co.", "905 Foundry Lane, Toledo, OH 43612", "INVOICE TF-41421", "Total due USD 3,450.00"));
        assertThat(stage(id)).startsWith("SKIPPED: ");
        cases.correct(id, new HashMap<>(Map.of("REGISTRATION_FORM.legalName", "Honest Foods", "REGISTRATION_FORM.accountNumber", "9966 4569 6284", "REGISTRATION_FORM.ifsc", "ZNDB0000903")), "Rita", "From the paper");
        settle();
        assertThat(status(id)).isEqualTo("REJECTED LISTED F-0003");
        assertThat(match(id).title()).isEqualTo("The bank account belongs to a vendor on the fraud list");
    }

    /** Google was too busy at first. When its list of every detail comes a minute later, the case may already be approved. */
    @Test
    void whatIsFoundAfterTheDecisionFlagsTheCase() throws Exception {
        UUID id = submitted(TestPacket.draw(HONEST, HONEST, HONEST, ""));
        assertThat(status(id)).isEqualTo("APPROVED not flagged");
        Look late = new Look("a.pdf", List.of(new Detail(1, "Alternate mobile", null, "00000 90211", null, "VENDOR", "clear", null)), List.of(), "AI");
        db.sql("update runs set read_result = jsonb_set(read_result, '{looks}', cast(:l as jsonb)) where case_id = :c").param("l", json.writeValueAsString(List.of(late))).param("c", id).update();
        for (int i = 0; i < 2; i++) sheets.checkAgain(id);
        assertThat(status(id)).isEqualTo("APPROVED SIMILAR F-0003");
        assertThat(cases.findings(id)).filteredOn(FraudCheck::isMatch).hasSize(1);
        assertThat(db.sql("select string_agg(detail, '|') from audit_log where case_id = :c and action = 'FOUND_AFTER_THE_DECISION'").param("c", id).query(String.class).single()).isEqualTo("Similar to a vendor on the fraud list (F-0003)");
        assertThat(get("/api/cases/" + id).path("fraudCode").asString()).isEqualTo("F-0003");

        UUID open = submitted(TestPacket.draw(TestPacket.unknown(5), TestPacket.unknown(5), TestPacket.unknown(5), ""));
        db.sql("update runs set read_result = jsonb_set(read_result, '{looks}', cast(:l as jsonb)) where case_id = :c").param("l", json.writeValueAsString(List.of(late))).param("c", open).update();
        sheets.checkAgain(open);
        settle();
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'RUN_AGAIN'").param("c", open).query(String.class).single()).contains("shows something new: Similar to a vendor on the fraud list");
    }
}
