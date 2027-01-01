package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What the pages of the website ask for: filters, the papers in a file, and who else has the same bank account. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=", "app.reminders.max=0"})
@AutoConfigureMockMvc
class ScreensTest {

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
    @Autowired TransactionTemplate tx;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private UUID submitted(String name, byte[] pdf) {
        UUID id = cases.submit(List.of(new Upload(name, pdf)), null, false, null, "Test").id();
        settle();
        return id;
    }

    private UUID submit(Scenario s, int variant) {
        return submitted(PacketFactory.fileName(s, variant), PacketFactory.build(s, variant));
    }

    private void settle() {
        TestDb.waitFor("all runs", 60, () -> db.sql("select (select count(*) from runs where status in ('QUEUED','RUNNING')) + (select count(*) from uploads where status = 'SORTING')").query(Long.class).single() == 0);
    }

    private JsonNode get(String url, Object... values) throws Exception {
        return read(web.get().uri(url, values).exchange());
    }

    private JsonNode read(org.springframework.test.web.servlet.assertj.MvcTestResult r) throws Exception {
        assertThat(r).hasStatusOk();
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private String ref(UUID id) {
        return db.sql("select ref from cases where id = :c").param("c", id).query(String.class).single();
    }

    /** The numbers are kept for a moment, so an earlier answer may still be there. */
    private JsonNode stats(int cases) throws Exception {
        TestDb.waitFor("the new numbers", 10, () -> {
            try {
                return get("/api/stats").path("total").asInt() == cases;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        return get("/api/stats");
    }

    // ---------------------------------------------------------------- dashboard

    @Test
    void aReasonOnTheDashboardShowsExactlyItsCases() throws Exception {
        submit(Scenario.UNSIGNED, 0);
        submit(Scenario.UNSIGNED, 1);
        submit(Scenario.MISSING_DOCUMENT, 0);
        submit(Scenario.GSTIN_TYPO, 0);
        submit(Scenario.SHARED_ACCOUNT, 0);
        submit(Scenario.CLEAN, 0);
        JsonNode reasons = stats(6).path("reasons");
        assertThat(reasons.size()).isGreaterThanOrEqualTo(4);
        for (JsonNode r : reasons) {
            JsonNode found = get("/api/cases?reason={r}", r.path("title").asString());
            assertThat(found.path("total").asInt()).as(r.toString()).isEqualTo(r.path("count").asInt()).isEqualTo(found.path("rows").size());
        }
        assertThat(get("/api/cases?reason={r}", "The form is not signed").path("total").asInt()).isEqualTo(2);
        assertThat(get("/api/cases?reason={r}&status=PENDING&owner=REVIEWER", "The form is not signed").path("total").asInt()).isZero();
        // A note or a passed check holds nothing up, and a strange text finds nothing and breaks nothing.
        for (String nothing : List.of("No company stamp", "' or 1=1 --", "%", "\"title\":\"")) assertThat(get("/api/cases?reason={r}", nothing).path("total").asInt()).as(nothing).isZero();
        assertThat(get("/api/cases?reason=").path("total").asInt()).isEqualTo(6);
    }

    /** Numbers that took long to count are shown for longer. After a reset, the old ones would stand above an empty list. */
    @Test
    void afterAResetTheOldNumbersAreGone() throws Exception {
        submit(Scenario.CLEAN, 0);
        var held = new CountDownLatch(1);
        Thread other = Thread.ofVirtual().start(() -> tx.executeWithoutResult(t -> {
            db.sql("lock table cases in access exclusive mode").update();
            held.countDown();
            db.sql("select pg_sleep(1)").query().singleRow();
        }));
        held.await();
        assertThat(stats(1).path("approved").asInt()).isEqualTo(1);
        other.join();
        assertThat(web.post().uri("/api/admin/reset").contentType(MediaType.APPLICATION_JSON).content("{}")).hasStatusOk();
        assertThat(get("/api/stats").path("total").asInt()).isZero();
    }

    @Test
    void theTabsAddUpAlsoWithACaseThatStopped() throws Exception {
        UUID broken = submit(Scenario.UNSIGNED, 2);
        submit(Scenario.UNSIGNED, 3);
        submit(Scenario.SHARED_ACCOUNT, 1);
        submit(Scenario.CLEAN, 1);
        submit(Scenario.GST_CANCELLED, 1);
        db.sql("update cases set status = 'FAILED', owner = 'REVIEWER' where id = :c").param("c", broken).update();
        stats(5);
        TestDb.waitFor("the new numbers", 10, () -> {
            try {
                return get("/api/stats").path("waitingReviewer").asInt() == 2;
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        JsonNode s = get("/api/stats");
        int person = get("/api/cases?status=PENDING&owner=REVIEWER").path("total").asInt(), vendor = get("/api/cases?status=PENDING&owner=VENDOR").path("total").asInt(),
                yes = get("/api/cases?status=APPROVED").path("total").asInt(), no = get("/api/cases?status=REJECTED").path("total").asInt();
        assertThat(List.of(person, vendor, yes, no)).containsExactly(s.path("waitingReviewer").asInt(), s.path("waitingVendor").asInt(), s.path("approved").asInt(), s.path("rejected").asInt())
                .containsExactly(2, 1, 1, 1);
        assertThat(person + vendor + yes + no).isEqualTo(s.path("total").asInt());
        assertThat(get("/api/cases?status=PENDING&owner=REVIEWER").path("rows").findValuesAsString("ref")).contains(ref(broken));
    }

    // ------------------------------------------- the same at somebody else

    /** The other side of a comparison, by the name of the detail. */
    private static String match(JsonNode one, String detail) {
        for (JsonNode r : one.path("rows")) if (r.path("source").asString().equals(detail)) return r.path("match").asString();
        return "none";
    }

    private JsonNode row(UUID id) throws Exception {
        for (JsonNode r : get("/api/cases?size=100").path("rows")) if (r.path("id").asString().equals(id.toString())) return r;
        throw new AssertionError("The case is not in the list");
    }

    @Test
    void aSharedBankAccountNamesTheOtherVendorAndComparesBoth() throws Exception {
        UUID id = submit(Scenario.SHARED_ACCOUNT, 0), clean = submit(Scenario.CLEAN, 3);
        Vendor other = World.existing(World.EXISTING - 1);
        JsonNode like = get("/api/cases/" + id + "/like");
        assertThat(like.path("list").size()).isEqualTo(1);
        assertThat(like.path("more").asInt()).isZero();
        JsonNode one = like.path("list").get(0);
        assertThat(one.path("vendorCode").asString()).isEqualTo(other.vendorCode());
        assertThat(one.path("name").asString()).isEqualTo(other.legalName());
        assertThat(one.path("shared").toString()).isEqualTo("[\"bank account\"]");
        assertThat(one.path("checks").toString()).contains("Bank account already belongs to another vendor");
        assertThat(match(one, "Account number")).isEqualTo("SAME");
        assertThat(match(one, "PAN")).isEqualTo("DIFFERENT");
        JsonNode named = row(id).path("like");
        assertThat(named.path("code").asString()).isEqualTo(other.vendorCode());
        assertThat(named.path("shared").asString()).isEqualTo("bank account");

        // Everybody else has no such comparison, also not with the record that was made of the case itself.
        assertThat(get("/api/cases/" + clean + "/like").path("list").size()).isZero();
        assertThat(row(clean).path("like").isNull()).isTrue();
        // It only looks. The case is the same as before.
        assertThat(db.sql("select status || ':' || owner from cases where id = :c").param("c", id).query(String.class).single()).isEqualTo("PENDING:REVIEWER");
        assertThat(web.get().uri("/api/cases/" + UUID.randomUUID() + "/like").exchange()).hasStatus(404);
    }

    /** Vendors of other countries have a letter in their number. */
    @Test
    void aVendorFromAnotherCountryIsFoundByItsNumber() throws Exception {
        UUID id = submit(Scenario.SHARED_ACCOUNT, 2);
        String code = World.existing(World.EXISTING - 3).vendorCode(), abroad = "V-F907";
        db.sql("update vendors set vendor_code = :n where vendor_code = :o").param("n", abroad).param("o", code).update();
        db.sql("update runs set findings = replace(findings::text, :o, :n)::jsonb where case_id = :c").param("n", abroad).param("o", code).param("c", id).update();
        assertThat(get("/api/cases/" + id + "/like").path("list").get(0).path("code").asString()).isEqualTo(abroad);
        assertThat(row(id).path("like").path("code").asString()).isEqualTo(abroad);
    }

    @Test
    void twoVendorsOfOneUploadWithTheSameAccountNameEachOther() throws Exception {
        var r = web.post().uri("/api/try-samples/batch").exchange();
        assertThat(r).hasStatusOk();
        settle();
        UUID palm = db.sql("select id from cases where sample = 'TRY-06'").query(UUID.class).single(), redwood = db.sql("select id from cases where sample = 'TRY-07'").query(UUID.class).single();
        for (UUID[] pair : new UUID[][] {{palm, redwood}, {redwood, palm}}) {
            JsonNode one = get("/api/cases/" + pair[0] + "/like").path("list").get(0);
            assertThat(one.path("code").asString()).isEqualTo(ref(pair[1]));
            assertThat(one.path("caseId").asString()).isEqualTo(pair[1].toString());
            assertThat(match(one, "Account number")).isEqualTo("SAME");
            assertThat(row(pair[0]).path("like").path("code").asString()).isEqualTo(ref(pair[1]));
        }
    }

    @Test
    void theSameFileAgainNamesTheFirstCaseOnce() throws Exception {
        UUID first = submit(Scenario.CLEAN, 4), again = submit(Scenario.CLEAN, 4);
        JsonNode list = get("/api/cases/" + again + "/like").path("list");
        assertThat(list.size()).as(list.toString()).isEqualTo(1);
        assertThat(list.get(0).path("code").asString()).isEqualTo(ref(first));
        assertThat(list.get(0).path("shared").toString()).contains("file");
        assertThat(list.get(0).path("rows").findValuesAsString("match")).isNotEmpty().contains("SAME").allMatch(m -> m.equals("SAME") || m.equals("COMMON") || m.equals("NOT_ON_LIST"));
        assertThat(get("/api/cases/" + first + "/like").path("list").size()).isZero();
        // The first one is gone after a clean start of the demo. The page still opens.
        db.sql("update runs set findings = replace(findings::text, :o, 'VO-1999-0001')::jsonb where case_id = :c").param("o", ref(first)).param("c", again).update();
        JsonNode gone = get("/api/cases/" + again + "/like").path("list").get(0);
        assertThat(gone.path("code").asString()).isEqualTo("VO-1999-0001");
        assertThat(gone.path("rows").size()).isZero();
        assertThat(get("/api/cases").path("total").asInt()).isEqualTo(2);
    }

    // ----------------------------------------------------------- new submission

    private JsonNode recognise(byte[] file, String name) throws Exception {
        return read(web.post().uri("/api/recognise").multipart().file(new MockMultipartFile("file", name, "application/octet-stream", file)).exchange());
    }

    @Test
    void thePapersInAFileAreRecognisedBeforeItIsSent() throws Exception {
        assertThat(recognise(PacketFactory.build(Scenario.CLEAN, 0), "a.pdf").path("papers").findValuesAsString("type")).containsExactly("REGISTRATION_FORM", "GST_CERTIFICATE", "PAN_CARD", "BANK_PROOF");
        assertThat(recognise(PacketFactory.build(Scenario.MISSING_DOCUMENT, 0), "a.pdf").path("papers").findValuesAsString("type")).containsExactly("REGISTRATION_FORM", "GST_CERTIFICATE", "PAN_CARD");
        assertThat(recognise(TestPacket.pages(World.fresh(Scenario.CLEAN, 1), "PAN"), "a.pdf").path("papers").findValuesAsString("type")).containsExactly("PAN_CARD");
        // Pictures are only read after sending, and the page says so.
        JsonNode scan = recognise(PacketFactory.build(Scenario.CLEAN_SCAN, 0), "a.pdf");
        assertThat(scan.path("papers").size()).isZero();
        assertThat(scan.path("unsure").asInt()).isPositive();
        for (byte[] bad : new byte[][] {{1, 2, 3}, {}, "%PDF-1.7 nothing here".getBytes(StandardCharsets.UTF_8)})
            assertThat(web.post().uri("/api/recognise").multipart().file(new MockMultipartFile("file", "bad.pdf", "application/pdf", bad)).exchange()).hasStatus(400);
        assertThat(db.sql("select (select count(*) from cases) + (select count(*) from case_files) + (select count(*) from upload_files)").query(Long.class).single()).as("nothing is kept").isZero();
    }

    // ------------------------------------------------------------------ vendors

    @Test
    void vendorsCanBeFilteredByCountryAndFoundByAnyNumber() throws Exception {
        JsonNode countries = get("/api/vendors/countries");
        int all = db.sql("select count(*) from vendors").query(Integer.class).single(), sum = 0;
        assertThat(countries.findValuesAsString("country")).contains("India").hasSizeGreaterThan(1).doesNotHaveDuplicates();
        for (JsonNode c : countries) {
            assertThat(get("/api/vendors?country={c}", c.path("country").asString()).size()).as(c.toString()).isEqualTo(c.path("count").asInt());
            sum += c.path("count").asInt();
        }
        assertThat(sum).isEqualTo(all).isEqualTo(get("/api/vendors").size()).isEqualTo(get("/api/vendors?country=").size());
        assertThat(get("/api/vendors?country=Atlantis").size()).isZero();
        Vendor v = World.existing(8);
        assertThat(get("/api/vendors?q={q}", v.gstin()).findValuesAsString("vendorCode")).containsExactly(v.vendorCode());
        assertThat(get("/api/vendors?q={q}&country=India", v.vendorCode()).size()).isEqualTo(1);
        String abroad = db.sql("select tax_number from vendors where tax_number is not null limit 1").query(String.class).single();
        assertThat(get("/api/vendors?q={q}", abroad).size()).isEqualTo(1);
        assertThat(get("/api/vendors?q={q}&country=India", abroad).size()).isZero();
    }

    // --------------------------------------------------------------- case page

    /** The page draws the part of the document that a problem is about. For that it needs the right box. */
    @Test
    void everyProblemLeadsToItsBoxesOnThePage() throws Exception {
        for (Scenario s : List.of(Scenario.GSTIN_TYPO, Scenario.SHARED_ACCOUNT, Scenario.UNSIGNED)) {
            JsonNode sheet = get("/api/cases/" + submit(s, 5) + "/sheet");
            List<String> boxes = new ArrayList<>(), without = new ArrayList<>();
            for (JsonNode d : sheet.path("docs")) for (JsonNode b : d.path("boxes")) boxes.add(b.path("key").asString());
            assertThat(sheet.path("findings").size()).isPositive();
            for (JsonNode f : sheet.path("findings")) {
                if (f.path("keys").isEmpty()) without.add(f.path("code").asString());
                for (JsonNode k : f.path("keys")) assertThat(boxes).as(f.toString()).contains(k.asString());
            }
            assertThat(without).as(s.name()).doesNotContain("GSTIN_CHECKSUM", "DOCUMENT_MISMATCH", "ACCOUNT_USED_BY_OTHER_VENDOR", "NOT_SIGNED");
        }
    }

    @Test
    void aSampleKnowsItsCorrectedFileWhateverItsFileIsCalled() throws Exception {
        String id = read(web.post().uri("/api/samples/UNSIGNED/run?variant=3").exchange()).path("id").asString();
        settle();
        JsonNode c = get("/api/cases/" + id);
        assertThat(c.path("sampleVariant").asInt(-1)).isEqualTo(3);
        assertThat(c.path("files").get(0).path("fileName").asString()).isEqualTo(PacketFactory.fileName(Scenario.UNSIGNED, 3));
        // A case from before the files got the names of their vendors
        db.sql("update case_files set file_name = 'unsigned-07.pdf' where case_id = cast(:c as uuid)").param("c", id).update();
        assertThat(get("/api/cases/" + id).path("sampleVariant").asInt(-1)).isEqualTo(6);
        var file = web.get().uri("/api/samples/UNSIGNED/pdf?variant=3&corrected=true").exchange();
        assertThat(file).hasStatusOk();
        assertThat(file.getResponse().getHeader("Content-Disposition")).contains("corrected-" + PacketFactory.fileName(Scenario.UNSIGNED, 3));
        cases.resubmit(UUID.fromString(id), List.of(new Upload("back.pdf", file.getResponse().getContentAsByteArray())), "Vendor");
        settle();
        assertThat(get("/api/cases/" + id).path("status").asString()).isEqualTo("APPROVED");
        assertThat(get("/api/cases/" + submit(Scenario.UNSIGNED, 4)).path("sampleVariant").isNull()).as("an upload is no sample").isTrue();
    }

    @Test
    void searchesWithStrangeLettersBreakNothing() throws Exception {
        for (String q : List.of("%", "_", "\\", "'", "\"", "()", "नमूना", "a".repeat(500))) {
            get("/api/vendors?q={q}", q);
            get("/api/cases?q={q}", q);
            assertThat(web.get().uri("/api/vendors?country=" + URLEncoder.encode(q, StandardCharsets.UTF_8)).exchange()).hasStatusOk();
        }
    }
}
