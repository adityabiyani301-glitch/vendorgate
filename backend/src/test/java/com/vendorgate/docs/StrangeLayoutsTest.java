package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.TestDb;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.cases.Sheets;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Slip;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Forms that look like nothing we know: a letter, a chat, handwriting, a photo taken upside down and so on.
 *
 * The answers were given by the real Gemini on 27 December 2026 and are played back here, with everything it got wrong.
 */
@SpringBootTest(properties = {"app.workers=4", "app.ai.api-key=", "app.mail.api-key="})
@AutoConfigureMockMvc
class StrangeLayoutsTest {
    private static final JsonNode ANSWERS = answers();

    /** Every box that has to be marked, and no others. "nowhere" is a detail that is not on any page. */
    private static final Map<String, List<String>> MARKED = Map.ofEntries(
            Map.entry("01", List.of("form CHECK Legal name of business", "form WRONG Phone", "form WRONG Account number", "GST CHECK Legal name of business", "PAN CHECK Legal name of business",
                    "bank WRONG Account number")),
            Map.entry("02", List.of("form WRONG Email", "form CHECK Account number")),
            Map.entry("03", List.of("form WRONG Registered address", "form MISSING Email", "form CHECK IFSC code", "form MISSING Declaration ticked nowhere", "form MISSING Signature nowhere")),
            Map.entry("04", List.of("form CHECK State", "form MISSING Signature")),
            Map.entry("05", List.of("form WRONG Registered address", "form WRONG 6. PIN CODE", "form WRONG PAN", "form WRONG GSTIN", "PAN WRONG PAN")),
            Map.entry("06", List.of("form CHECK Bank code", "form CHECK CIN", "form CHECK TAN", "form CHECK ISO 9001 valid until")),
            Map.entry("07", List.of("form WRONG Phone")),
            Map.entry("08", List.of("form WRONG Registered address", "form WRONG State", "form WRONG GSTIN", "form WRONG Date",
                    // Not a mistake of the vendor. One reading said "Pictori", the other one "Fictori".
                    "form CHECK Contact person")),
            Map.entry("09", List.of("form WRONG Business type", "form WRONG Bank name", "form WRONG IFSC code", "bank CHECK Bank name")),
            Map.entry("10", List.of("other CHECK GSTIN", "other CHECK Valid until", "other CHECK Total")),
            Map.entry("11", List.of("form WRONG Contact person", "form WRONG Account holder name", "bank WRONG Account holder name")));

    private static JsonNode answers() {
        try (InputStream in = StrangeLayoutsTest.class.getResourceAsStream("/strange-answers.json")) {
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static volatile boolean busy;
    /** Papers that a test has made itself. They are read without a mistake. */
    private static final Map<String, List<DocRead>> made = new ConcurrentHashMap<>();
    /** What AI lists on them, if that is something else than what it read. */
    private static final Map<String, List<Detail>> listed = new ConcurrentHashMap<>();
    /** Where the marks are, or null when nobody can say it. */
    private static volatile Map<String, double[]> places;
    private static final List<Integer> askedForMarksOnPage = new CopyOnWriteArrayList<>();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @TestConfiguration
    static class Recorded {
        @Bean
        @Primary
        AiReader recordedReader() {
            return new AiReader() {
                @Override
                public boolean available() {
                    return true;
                }

                @Override
                public String name() {
                    return "Recorded answers";
                }

                @Override
                public List<DocRead> read(String fileName, byte[] pdf) throws Unavailable {
                    if (made.containsKey(fileName)) return made.get(fileName);
                    JsonNode a = ANSWERS.path(fileName);
                    if (a.isMissingNode()) throw new Unavailable("not recorded: " + fileName);
                    return GeminiReader.parse(fileName, a.path("read"), a.path("by").asString());
                }

                @Override
                public List<DocRead> readAgain(String fileName, byte[] pdf, String firstReader) {
                    JsonNode a = ANSWERS.path(fileName);
                    return a.has("again") ? GeminiReader.parse(fileName, a.path("again"), a.path("againBy").asString()) : List.of();
                }

                @Override
                public Map<String, double[]> findMarks(byte[] pdf, int page) throws Unavailable {
                    askedForMarksOnPage.add(page);
                    if (places == null) throw new Unavailable("not recorded");
                    return places;
                }

                @Override
                public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
                    if (busy) throw new Unavailable("Google is busy");
                    if (listed.containsKey(fileName)) return new Look(fileName, listed.get(fileName), List.of(), name());
                    if (made.containsKey(fileName)) return TestPacket.sameAgain(fileName, made.get(fileName));
                    List<Detail> details = new ArrayList<>();
                    List<Slip> slips = new ArrayList<>();
                    ANSWERS.path(fileName).path("looks").properties().forEach(e -> {
                        String[] part = e.getKey().split("-");
                        Look l = GeminiReader.details(fileName, e.getValue(), Integer.parseInt(part[0]), Integer.parseInt(part[1]), name());
                        details.addAll(l.details());
                        slips.addAll(l.slips());
                    });
                    return new Look(fileName, details, slips, name());
                }
            };
        }
    }

    @Autowired CaseService cases;
    @Autowired Sheets sheets;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        busy = false;
        places = null;
        askedForMarksOnPage.clear();
        demo.reset();
    }

    private static Map<String, byte[]> files() throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(StrangeLayoutsTest.class.getResourceAsStream("/samples/strange-layouts.zip"))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) if (!e.isDirectory()) out.put(e.getName(), zip.readAllBytes());
        }
        return out;
    }

    private UUID send(String name, byte[] content) {
        return cases.submit(List.of(new Upload(name, content)), null, false, null, "Test").id();
    }

    private void finish() {
        TestDb.waitFor("all runs", 240, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
    }

    private String status(UUID id) {
        return db.sql("select case status when 'PENDING' then 'Pending: ' || case owner when 'VENDOR' then 'waiting for vendor' else 'needs a person' end else status end from cases where id = :c")
                .param("c", id).query(String.class).single();
    }

    private JsonNode get(String url) throws Exception {
        var r = web.get().uri(url).exchange();
        assertThat(r).as(url).hasStatusOk();
        return json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static TreeSet<String> marked(JsonNode sheet) {
        TreeSet<String> out = new TreeSet<>();
        for (JsonNode d : sheet.path("docs")) {
            // Without a form there is no page to mark. What is missing on it is then a list.
            if (d.path("missing").asBoolean()) continue;
            String paper = switch (d.path("type").asString()) {
                case "REGISTRATION_FORM" -> "form";
                case "GST_CERTIFICATE" -> "GST";
                case "PAN_CARD" -> "PAN";
                case "BANK_PROOF" -> "bank";
                default -> "other";
            };
            for (JsonNode b : d.path("boxes")) {
                String state = b.path("state").asString();
                if (List.of("WRONG", "MISSING", "CHECK").contains(state)) out.add(paper + " " + state + " " + b.path("label").asString() + (b.path("box").isNull() ? " nowhere" : ""));
            }
        }
        return out;
    }

    @Test
    void everyPlantedMistakeIsFoundAndMarked() throws Exception {
        Map<String, byte[]> files = files();
        JsonNode expected = json.readTree(files.remove("answers.json"));
        assertThat(files).hasSize(11);
        Map<UUID, String> sent = new LinkedHashMap<>();
        files.forEach((name, content) -> sent.put(send(name, content), name));
        finish();
        List<String> wrong = new ArrayList<>();
        for (var e : sent.entrySet()) {
            String name = e.getValue();
            JsonNode sheet = get("/api/cases/" + e.getKey() + "/sheet");
            if (!status(e.getKey()).equals(expected.path(name).get(1).asString())) wrong.add(name + " is " + status(e.getKey()));
            TreeSet<String> should = new TreeSet<>(MARKED.get(name.substring(0, 2)));
            if (!marked(sheet).equals(should)) wrong.add(name + " marks " + marked(sheet) + ", expected " + should);
            for (JsonNode d : sheet.path("docs")) for (JsonNode b : d.path("boxes")) {
                if (name.startsWith("01") && b.path("notes").toString().contains("Privte") && !b.path("notes").toString().contains("should probably be \\\"Private\\\"")) wrong.add(name + " does not name the word: " + b);
                // The name of the account is beside the account number, not in the title of the poster.
                if (name.startsWith("08") && b.path("field").asString("").equals("accountHolder") && !b.path("printed").asString("").equals("PAY TO")) wrong.add(name + " account holder: " + b);
            }
            String mail = expected.path(name).get(3).asString();
            boolean delivered = db.sql("select to_address is not null from emails where case_id = :c").param("c", e.getKey()).query(Boolean.class).single();
            if (delivered == mail.startsWith("Saved in the case")) wrong.add(name + " mail delivered: " + delivered);
            // The report shows the same boxes on the pages.
            var report = web.get().uri("/api/cases/" + e.getKey() + "/report.pdf").exchange();
            assertThat(report).hasStatusOk();
            try (var pdf = Loader.loadPDF(report.getResponse().getContentAsByteArray())) {
                int pictures = 0;
                for (var page : pdf.getPages()) for (var x : page.getResources().getXObjectNames()) if (page.getResources().isImageXObject(x)) pictures++;
                int pages = sheet.path("files").get(0).path("pages").asInt();
                if (pictures < pages) wrong.add(name + " report shows " + pictures + " of " + pages + " pages");
            }
        }
        System.out.println("RESULT STRANGE LAYOUTS: " + (sent.size() - wrong.size()) + " of " + sent.size() + " as written");
        assertThat(wrong).isEmpty();
    }

    /** Google was too busy for the list of every detail. It is asked again by itself, and what it shows then still counts. */
    @Test
    void theListOfDetailsIsAskedForAgain() throws Exception {
        String name = "09-hindi-and-english-mixed.pdf", twoTypes = "More than one business type is ticked";
        busy = true;
        UUID id = send(name, files().get(name));
        finish();
        assertThat(cases.findings(id).stream().map(Finding::title)).doesNotContain(twoTypes);
        assertThat(get("/api/cases/" + id + "/sheet").path("short").get(0).asString()).isEqualTo(name);
        db.sql("update runs set finished_at = now() - interval '3 minutes'").update();
        sheets.catchUp();
        assertThat(get("/api/cases/" + id + "/sheet").path("short")).as("still busy").hasSize(1);

        busy = false;
        sheets.catchUp();
        finish();
        assertThat(cases.findings(id).stream().map(Finding::title)).contains(twoTypes);
        assertThat(get("/api/cases/" + id + "/sheet").path("short")).isEmpty();
        assertThat(db.sql("select action from audit_log where case_id = :c").param("c", id).query(String.class).list()).contains("DETAILS_LISTED", "RUN_AGAIN");
        int runs = db.sql("select count(*) from runs").query(Integer.class).single();
        db.sql("update runs set finished_at = now() - interval '3 minutes'").update();
        sheets.catchUp();
        assertThat(db.sql("select count(*) from runs").query(Integer.class).single()).as("only once").isEqualTo(runs);
    }

    /** The calls of the day can be used up between the two looks. Right papers then wait, and are approved by themselves as soon as the second look works. */
    @Test
    void theNumbersOfAScanWaitForTheSecondLook() throws Exception {
        String name = "right-papers.pdf";
        byte[] pdf = PacketFactory.build(Scenario.CLEAN, 4);
        made.put(name, TextReader.read(name, pdf).docs().stream().map(d -> new DocRead(d.type(), name, d.page(), d.fields(), "good", null, "Recorded answers")).toList());
        places = Map.of("signed", new double[] {0.838, 0.093, 0.872, 0.246}, "stamped", new double[] {0.829, 0.605, 0.882, 0.731});
        busy = true;
        UUID id = send(name, ToPdf.asSeen(pdf));
        finish();
        assertThat(status(id)).isEqualTo("Pending: needs a person");
        assertThat(RuleEngine.stops(cases.findings(id))).extracting(Finding::code).containsExactly(Readings.UNCONFIRMED);

        busy = false;
        db.sql("update runs set finished_at = now() - interval '3 minutes'").update();
        sheets.catchUp();
        finish();
        assertThat(status(id)).as(RuleEngine.stops(cases.findings(id)) + " " + db.sql("select action || ' ' || detail from audit_log where case_id = :c order by id").param("c", id).query(String.class).list()).isEqualTo("APPROVED");
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'RUN_AGAIN'").param("c", id).query(String.class).list()).containsExactly("A second look has now confirmed the numbers");
        assertThat(db.sql("select count(*) from vendors where source_case_id = :c").param("c", id).query(Integer.class).single()).isEqualTo(1);
    }

    /**
     * On pages of pure noise the real AI listed "Acme Inc., 123 Main Street", and the page showed all of it after a click
     * on the button. It also called every box empty that nobody can read, and said that two of the papers are from India.
     */
    @Test
    void nothingIsListedFromPagesThatNobodyCanRead() throws Exception {
        String blurred = "blurred.pdf", half = "half-blurred.pdf";
        byte[] pdf = PacketFactory.build(Scenario.CLEAN, 4), scan = ToPdf.asSeen(pdf);
        List<DocRead> right = TextReader.read(half, pdf).docs().stream().map(d -> new DocRead(d.type(), half, d.page(), d.fields(), "good", null, "Recorded answers")).toList();
        made.put(blurred, right.stream().map(d -> new DocRead(d.type(), blurred, d.page(), Map.of("signed", "no", "country", "India", "language", "English"), "poor", null, "Recorded answers")).toList());
        listed.put(blurred, List.of(new Detail(1, "Company", null, "Acme Inc.", "legalName", "VENDOR", "clear", null), new Detail(4, "Address", null, "123 Main Street, Anytown", "address", "VENDOR", "clear", null)));
        UUID id = send(blurred, scan);
        finish();
        assertThat(status(id)).isEqualTo("Pending: waiting for vendor");
        // It said "All documents and fields are present" with a green tick, and "there is no other document yet".
        assertThat(db.sql("select s.status || ': ' || s.summary from run_stages s join runs r on r.id = s.run_id where r.case_id = :c order by s.idx").param("c", id).query(String.class).list())
                .contains("SKIPPED: Every document is here, but the form cannot be read", "SKIPPED: Nothing to check: the form cannot be read", "SKIPPED: Nothing to compare: the form cannot be read",
                        "SKIPPED: Nothing to look up: the form cannot be read");
        JsonNode sheet = get("/api/cases/" + id + "/sheet");
        assertThat(sheet.path("short")).as("no button").isEmpty();
        assertThat(sheet.path("docs")).hasSize(4).allMatch(d -> d.path("blurred").asBoolean() && d.path("boxes").isEmpty());
        assertThat(sheet.path("counts").toString()).as("one for each paper that has to come again").isEqualTo("{\"MISSING\":4}");
        var refused = web.post().uri("/api/cases/" + id + "/look").exchange();
        assertThat(refused).hasStatus(409);
        assertThat(refused.getResponse().getContentAsString()).contains("too blurred or noisy to read");
        assertThat(get("/api/cases/" + id + "/sheet").toString()).doesNotContain("Acme");
        JsonNode detail = get("/api/cases/" + id);
        assertThat(detail.path("blurredForm").asBoolean()).isTrue();
        assertThat(detail.path("comparison")).as("nobody can say that it is not signed").isNotEmpty().allMatch(r -> r.path("form").isNull() && r.path("documents").isEmpty());
        var report = web.get().uri("/api/cases/" + id + "/report.pdf").exchange();
        assertThat(report).hasStatusOk();
        try (var file = Loader.loadPDF(report.getResponse().getContentAsByteArray())) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(file)).contains("Too blurred or noisy to read.", "Form: (not readable)").doesNotContain("(blank)", "Acme", "India");
        }
        // A person who can read the form types it in. From then on it is a form like any other.
        cases.correct(id, Map.of("REGISTRATION_FORM.legalName", right.getFirst().get("legalName")), "Reviewer", null);
        finish();
        JsonNode form = get("/api/cases/" + id + "/sheet").path("docs").get(0);
        assertThat(form.path("blurred").asBoolean()).isFalse();
        assertThat(get("/api/cases/" + id).path("blurredForm").asBoolean()).isFalse();
        assertThat(form.path("boxes").valueStream().filter(b -> b.path("state").asString().equals("MISSING")).count()).isGreaterThan(5);

        // Only the last page is blurred. The others are listed, and what is made up about the last one is left out.
        made.put(half, java.util.stream.Stream.concat(right.stream().limit(3), java.util.stream.Stream.of(new DocRead(right.getLast().type(), half, 4, Map.of(), "poor", null, "Recorded answers"))).toList());
        List<Detail> all = new ArrayList<>(TestPacket.sameAgain(half, right).details());
        assertThat(all).extracting(Detail::page).contains(1, 2, 3, 4);
        listed.put(half, all);
        busy = true;
        UUID other = send(half, scan);
        finish();
        assertThat(get("/api/cases/" + other + "/sheet").path("short").get(0).asString()).isEqualTo(half);
        busy = false;
        assertThat(web.post().uri("/api/cases/" + other + "/look").exchange()).hasStatusOk();
        assertThat(db.sql("select distinct (d ->> 'page')::int from runs r, jsonb_path_query(r.read_result, '$.looks[*].details[*]') d where r.case_id = :c order by 1").param("c", other).query(Integer.class).list()).containsExactly(1, 2, 3);
    }

    /** AI says too easily that a form is signed. So it has to point at the signature, and what is there must not be typed. This form is signed overleaf. */
    @Test
    void theSignatureHasToBeOnThePage() throws Exception {
        String name = "11-spread-over-two-pages.pdf";
        byte[] file = files().get(name);
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("nothing", List.of("SIGNATURE_NOT_FOUND"));
        expected.put("the name of the bank", List.of("SIGNATURE_LOOKS_TYPED"));
        expected.put("the signature", List.of());
        for (var e : expected.entrySet()) {
            startClean();
            places = switch (e.getKey()) {
                case "nothing" -> Map.of();
                case "the signature" -> Map.of("signed", new double[] {0.46, 0.13, 0.499, 0.344});
                default -> Map.of("signed", new double[] {0.13, 0.128, 0.146, 0.342});
            };
            UUID id = send(name, file);
            finish();
            assertThat(cases.findings(id).stream().map(Finding::code).filter(c -> c.startsWith("SIGNATURE_") && !c.equals("SIGNATURE_NOT_ON_FILE"))).as(e.getKey()).isEqualTo(e.getValue());
            // It has no stamp, which is then looked for on its first page as well.
            assertThat(askedForMarksOnPage).as(e.getKey()).startsWith(2);
        }
    }

    /** The button on a case that was checked before every detail was listed. */
    @Test
    void thePersonCanAskForTheList() throws Exception {
        String name = "06-a-spreadsheet-with-extra-lines.pdf";
        busy = true;
        UUID id = send(name, files().get(name));
        finish();
        var failed = web.post().uri("/api/cases/" + id + "/look").exchange();
        assertThat(failed).hasStatus(503);
        assertThat(failed.getResponse().getContentAsString()).contains("Google is busy");
        busy = false;
        String before = status(id);
        assertThat(web.post().uri("/api/cases/" + id + "/look").exchange()).hasStatusOk();
        assertThat(marked(get("/api/cases/" + id + "/sheet"))).containsAll(MARKED.get("06"));
        assertThat(status(id)).isEqualTo(before);
    }
}
