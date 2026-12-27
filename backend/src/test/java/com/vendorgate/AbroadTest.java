package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.Hashes;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.TestPacket;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends in every made-up file from other countries and in other languages, and compares the decision with the expected one.
 *
 * AI is replaced by a reader that knows what is printed, so this measures the process and the rules, not Gemini.
 */
@SpringBootTest(properties = {"app.workers=4", "app.ai.api-key="})
class AbroadTest {
    private static final JsonNode ANSWERS = json("/abroad-answers.json");
    /** Where Gemini saw the signature and the stamp on these forms, in thousandths of the page. */
    private static final JsonNode MARKS = json("/foreign-marks.json");

    private static JsonNode json(String name) {
        try (InputStream in = AbroadTest.class.getResourceAsStream(name)) {
            return JsonMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @TestConfiguration
    static class PerfectAi {
        @Bean
        @Primary
        AiReader perfectReader() {
            return new AiReader() {
                @Override
                public boolean available() {
                    return true;
                }

                @Override
                public String name() {
                    return "Perfect test reader";
                }

                @Override
                public List<DocRead> read(String fileName, byte[] pdf) throws Unavailable {
                    JsonNode papers = ANSWERS.path("papers").path(fileName.replaceFirst("\\.\\w+$", ""));
                    if (papers.isMissingNode()) throw new Unavailable("not a test file: " + fileName);
                    List<DocRead> docs = new ArrayList<>();
                    for (JsonNode p : papers) {
                        Map<String, String> fields = new LinkedHashMap<>();
                        p.properties().forEach(e -> {
                            if (!List.of("type", "page", "legibility", "note").contains(e.getKey())) fields.put(e.getKey(), e.getValue().asString());
                        });
                        docs.add(new DocRead(DocType.valueOf(p.path("type").asString()), fileName, p.path("page").asInt(), fields,
                                p.path("legibility").asString(), p.path("note").asString(null), "Gemini"));
                    }
                    return docs;
                }

                @Override
                public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
                    return TestPacket.sameAgain(fileName, read(fileName, pdf));
                }

                @Override
                public Map<String, double[]> findMarks(byte[] pdf, int page) throws Unavailable {
                    JsonNode known = MARKS.path(Hashes.sha256(pdf));
                    if (known.path("page").asInt() != page) throw new Unavailable("no places known for this page");
                    Map<String, double[]> places = new LinkedHashMap<>();
                    for (String mark : List.of("signed", "stamped")) {
                        JsonNode box = known.path(mark);
                        if (box.isArray()) places.put(mark, IntStream.range(0, 4).mapToDouble(i -> box.get(i).asDouble() / 1000).toArray());
                    }
                    return places;
                }
            };
        }
    }

    @Autowired CaseService cases;
    @Autowired com.vendorgate.cases.Intake intake;
    @Autowired JdbcClient db;
    @Autowired com.vendorgate.cases.CaseQueries queries;

    private static Map<String, byte[]> files() throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(AbroadTest.class.getResourceAsStream("/samples/foreign-test-cases.zip"))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) if (!e.isDirectory()) out.put(e.getName(), zip.readAllBytes());
        }
        return out;
    }

    private void finish() {
        TestDb.waitFor("all runs", 240, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
    }

    private String status(UUID id) {
        var row = db.sql("select status, owner from cases where id = :id").param("id", id).query().singleRow();
        return switch (row.get("status") + " " + row.get("owner")) {
            case "APPROVED null" -> "Approved";
            case "REJECTED null" -> "Rejected";
            case "PENDING VENDOR" -> "Pending: waiting for vendor";
            case "PENDING REVIEWER" -> "Pending: needs a person";
            default -> row.toString();
        };
    }

    @Test
    void everyForeignSubmissionGetsTheExpectedDecision() throws Exception {
        Map<String, byte[]> files = files();
        UUID batch = UUID.randomUUID();
        Map<UUID, JsonNode> sent = new LinkedHashMap<>();
        // All of them as one folder. The app has to put the papers of each vendor together.
        List<Upload> uploads = new ArrayList<>();
        List<String> folders = new ArrayList<>();
        for (JsonNode c : ANSWERS.path("cases")) {
            for (JsonNode f : c.path("files")) {
                String folder = c.path("folder").asString() + (c.path("alone").asBoolean() ? "" : "/" + c.path("name").asString()), path = folder + "/" + f.asString();
                assertThat(files).containsKey(path);
                uploads.add(new Upload(f.asString(), files.get(path)));
                folders.add(folder);
            }
        }
        assertThat(intake.add(batch, uploads, folders, false)).isEmpty();
        intake.start(batch);
        TestDb.waitFor("the sorting", 240, () -> db.sql("select status from uploads where id = :u").param("u", batch).query(String.class).single().equals("DONE"));
        finish();
        for (JsonNode c : ANSWERS.path("cases")) {
            List<String> names = new ArrayList<>();
            c.path("files").forEach(f -> names.add(f.asString()));
            List<UUID> found = db.sql("select distinct case_id from case_files where file_name in (:n)").param("n", names).query(UUID.class).list();
            assertThat(found).as(names.toString()).hasSize(1);
            sent.put(found.getFirst(), c);
        }
        assertThat(sent).hasSize(58);
        assertThat(db.sql("select count(*) from cases").query(Integer.class).single()).isEqualTo(58);
        List<String> wrong = new ArrayList<>();
        sent.forEach((id, c) -> {
            List<Finding> findings = cases.findings(id);
            TreeSet<String> stops = new TreeSet<>(), expected = new TreeSet<>();
            RuleEngine.stops(findings).forEach(f -> stops.add(f.code()));
            c.path("stops").forEach(s -> expected.add(s.asString()));
            boolean named = expected.isEmpty() || findings.stream().anyMatch(f -> f.title().startsWith(c.path("expect").asString()));
            if (!status(id).equals(c.path("status").asString()) || !stops.equals(expected) || !named) {
                wrong.add(c.path("id").asString() + " " + c.path("name").asString() + " -> " + status(id) + " " + stops + " " + RuleEngine.stops(findings).stream()
                        .map(f -> f.title() + f.evidence()).toList());
            }
        });
        System.out.println("RESULT ABROAD: " + (sent.size() - wrong.size()) + " of " + sent.size() + " decisions as expected");
        wrong.forEach(w -> System.out.println("WRONG " + w));
        assertThat(wrong).isEmpty();

        // The signature and stamp are shown as they look on the form, also when the database holds none to compare with.
        sent.forEach((id, c) -> {
            if (c.path("id").asString().equals("01")) {
                assertThat(queries.marksOnForm(id)).containsOnlyKeys("signed", "stamped").allSatisfy((k, v) -> assertThat(v).startsWith("data:image/png;base64,"));
            }
            if (c.path("id").asString().equals("22")) {
                assertThat(queries.original(id, null).get("marks").toString()).contains("NOT_RECORDED", "data:image/png").doesNotContain("form=null");
            }
            if (c.path("id").asString().equals("27")) assertThat(queries.marksOnForm(id)).containsOnlyKeys("stamped"); // not signed
        });

        // The GSTIN is blank on this form. It comes from the certificate, and nobody is asked for it.
        UUID blank = sent.entrySet().stream().filter(e -> e.getValue().path("id").asString().equals("37")).findFirst().orElseThrow().getKey();
        assertThat(cases.packet(blank).takenFrom("gstin")).isEqualTo(DocType.GST_CERTIFICATE);
        assertThat(db.sql("select gstin from vendors where source_case_id = :c").param("c", blank).query(String.class).single()).isEqualTo("08ZZLCH2037Z1ZG");

        // The papers with everything right, sent back through the link in the mail, lead to an approval.
        Map<UUID, String> again = new LinkedHashMap<>();
        sent.forEach((id, c) -> {
            String name = c.path("corrected").asString("");
            if (name.isEmpty()) return;
            cases.resubmit(id, List.of(new Upload(name, files.get("corrected-files/" + name))), "Vendor");
            again.put(id, name);
        });
        assertThat(again).hasSize(18);
        finish();
        again.forEach((id, name) -> {
            if (!status(id).equals("Approved")) wrong.add(name + " -> " + status(id) + " " + RuleEngine.stops(cases.findings(id)).stream().map(Finding::title).toList());
        });
        wrong.forEach(w -> System.out.println("WRONG " + w));
        assertThat(wrong).isEmpty();
        assertThat(db.sql("""
                select count(*) from emails where body ilike '%blocklist%' or body ilike '%fraud%' or body ilike '%another vendor%'
                or body ilike '%different business%' or body ilike '%hidden text%'""").query(Long.class).single()).isZero();
    }
}
