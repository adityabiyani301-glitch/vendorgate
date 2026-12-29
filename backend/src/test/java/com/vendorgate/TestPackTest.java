package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.SampleNamesTest;
import com.vendorgate.synth.TestPack;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The checklist that people test with has to be right. Runs every file that needs no AI, then sends back the corrected files. */
@SpringBootTest(properties = {"app.workers=4", "app.ai.api-key=", "app.mail.api-key="})
@AutoConfigureMockMvc
class TestPackTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired CaseService cases;
    @Autowired com.vendorgate.cases.Intake intake;
    @Autowired JdbcClient db;
    @Autowired MockMvc mvc;

    private String status(UUID id) {
        return db.sql("""
                select case status when 'APPROVED' then 'Approved' when 'REJECTED' then 'Rejected' when 'PENDING' then
                       case owner when 'VENDOR' then 'Pending: waiting for vendor' else 'Pending: needs a person' end else status end
                from cases where id = :c""").param("c", id).query(String.class).single();
    }

    private void finish() {
        TestDb.waitFor("all runs", 240, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
    }

    @Test
    void everyFileOfTheChecklistGetsTheAnswerWrittenThere() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TestPack.write(out);
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) files.put(e.getName(), zip.readAllBytes());
        }
        List<List<String>> rows = new String(files.get("test-cases.csv"), StandardCharsets.UTF_8).lines().skip(1)
                .map(l -> Pattern.compile("\"((?:[^\"]|\"\")*)\"").matcher(l).results().map(m -> m.group(1)).toList()).toList();
        assertThat(rows).hasSize(413);
        assertThat(rows.stream().map(r -> Integer.parseInt(r.get(0))).toList()).as("every file has its own number").isEqualTo(IntStream.rangeClosed(1, 413).boxed().toList());
        // The name of a file leads to its line and says nothing about what is in it. The folder and the checklist do that.
        for (List<String> r : rows) {
            if (r.get(2).startsWith("All")) continue;
            assertThat(r.get(2)).startsWith(String.format("%03d-", Integer.parseInt(r.get(0)))).matches("\\d{3}-[a-z0-9]+(-[a-z0-9]+)*\\.(pdf|jpg|png)").doesNotContainPattern(SampleNamesTest.TELLS);
            assertThat(files).containsKey(r.get(1) + "/" + r.get(2));
        }
        for (var same : rows.stream().filter(r -> !r.get(2).startsWith("All")).collect(java.util.stream.Collectors.groupingBy(r -> r.get(3))).entrySet())
            assertThat(same.getValue().stream().map(r -> r.get(2).substring(4)).distinct().count()).as("files of \"" + same.getKey() + "\" with a name of their own").isEqualTo(same.getValue().size());
        // The way a person uploads the whole folder. The app has to find out which files belong to one vendor.
        UUID batch = UUID.randomUUID();
        List<Upload> uploads = new ArrayList<>();
        List<String> folders = new ArrayList<>(), paths = new ArrayList<>(), refused = new ArrayList<>();
        int vendors = 0;
        for (List<String> r : rows) {
            if (r.get(7).equals("Yes")) continue;
            if (r.get(4).startsWith("Refused")) refused.add(r.get(2));
            else vendors++;
            files.forEach((name, content) -> {
                if (!name.equals(r.get(1) + "/" + r.get(2)) && !(r.get(2).startsWith("All") && name.startsWith(r.get(1) + "/"))) return;
                uploads.add(new Upload(name.replaceAll(".*/", ""), content));
                folders.add(name.replaceAll("/[^/]*$", ""));
            });
        }
        assertThat(intake.add(batch, uploads, folders, false).stream().map(CaseService.Refused::fileName).toList()).containsExactlyInAnyOrderElementsOf(refused);
        intake.start(batch);
        TestDb.waitFor("the sorting", 240, () -> db.sql("select status from uploads where id = :u").param("u", batch).query(String.class).single().equals("DONE"));
        finish();
        Map<UUID, List<String>> sent = new LinkedHashMap<>();
        for (List<String> r : rows) {
            if (r.get(7).equals("Yes") || r.get(4).startsWith("Refused")) continue;
            List<UUID> found = db.sql("select distinct case_id from audit_log where action = 'SUBMITTED' and detail like :d").param("d", (r.get(2).startsWith("All") ? r.get(1) : r.get(1) + "/" + r.get(2)) + "%")
                    .query(UUID.class).list();
            assertThat(found).as(r.toString()).hasSize(1);
            sent.put(found.getFirst(), r);
        }
        assertThat(sent).hasSize(vendors);
        assertThat(db.sql("select count(*) from cases").query(Integer.class).single()).isEqualTo(vendors);
        List<String> wrong = new ArrayList<>();
        sent.forEach((id, r) -> {
            List<Finding> findings = cases.findings(id);
            if (!status(id).equals(r.get(4))) wrong.add(r.get(2) + " -> " + status(id) + " " + RuleEngine.stops(findings).stream().map(f -> f.title() + f.evidence()).toList());
            boolean taken = findings.stream().anyMatch(f -> f.code().equals(RuleEngine.TAKEN));
            if (r.get(1).startsWith("1-") && taken != r.get(5).startsWith("Note: Blank on the form")) {
                wrong.add(r.get(2) + " taken from documents? " + findings.stream().map(Finding::code).toList());
            }
        });
        // A business that is in no record: the mistake has to be found on the papers alone, and its box has to be marked.
        JsonMapper json = new JsonMapper();
        int correct = 0, honestOnes = 0, ten = 0;
        for (var e : sent.entrySet()) {
            String file = e.getValue().get(2), expect = e.getValue().get(5), situation = e.getValue().get(3);
            boolean ours = e.getValue().get(1).startsWith("1-"), unknown = e.getValue().get(1).startsWith("10-"), list = e.getValue().get(1).startsWith("13-");
            if (!ours && !unknown && !list) continue;
            List<String> titles = cases.findings(e.getKey()).stream().map(Finding::title).toList();
            String mail = e.getValue().get(6), subject = db.sql("select subject from emails where case_id = :c order by created_at limit 1").param("c", e.getKey()).query(String.class).single();
            if ((unknown || list) && !subject.startsWith(String.join(" ", Stream.of(mail.split(" ")).limit(3).toList()))) wrong.add(file + " got the mail \"" + subject + "\", expected \"" + mail + "\"");
            if ((unknown || list) && titles.stream().noneMatch(t -> expect.equals(t) || expect.startsWith(t + ". "))) wrong.add(file + " misses \"" + expect + "\": " + titles);
            JsonNode sheet = json.readTree(mvc.perform(get("/api/cases/" + e.getKey() + "/sheet")).andReturn().getResponse().getContentAsString());
            List<String> marked = new ArrayList<>();
            for (JsonNode d : sheet.path("docs")) for (JsonNode b : d.path("boxes")) {
                String state = b.path("state").asString();
                if (!(list ? state.equals("FRAUD") : List.of("WRONG", "MISSING", "CHECK").contains(state))) continue;
                marked.add(state + " " + b.path("label").asString() + (b.path("box").isNull() ? " without a place" : ""));
            }
            // Without the fraud list, every one of them would have been approved.
            if (list && !situation.startsWith("F-0001 sends its own papers")) {
                List<String> others = RuleEngine.stops(cases.findings(e.getKey())).stream().map(Finding::code).filter(c -> !c.startsWith("FRAUD_")).toList();
                if (!others.equals(situation.contains("the signature is the one of F-0007") ? List.of("SIGNATURE_DIFFERS") : List.of())) wrong.add(file + " is also stopped by " + others);
            }
            boolean allCorrect = situation.equals("Complete and matches the original details") || situation.equals("Everything is right, but nobody knows this business yet"), honest = list && e.getValue().get(4).equals("Approved");
            if (allCorrect) correct++;
            if (honest) honestOnes++;
            boolean clean = ours || allCorrect || honest;
            if (clean ? marked.stream().anyMatch(m -> !m.startsWith("CHECK")) || allCorrect && !marked.isEmpty() : marked.isEmpty()) wrong.add(file + " marks " + marked + " " + titles);
            if (marked.stream().anyMatch(m -> m.endsWith("without a place"))) wrong.add(file + " has no place for " + marked);
            if (situation.startsWith("Ten things are wrong or missing")) {
                ten++;
                if (marked.size() < 10) wrong.add(file + " marks only " + marked);
            }
        }
        assertThat(List.of(correct, honestOnes, ten)).as("the files with rules of their own").isEqualTo(List.of(13, 4, 1));
        System.out.println("RESULT CHECKLIST: " + (sent.size() - wrong.size()) + " of " + sent.size() + " as written");
        assertThat(wrong).isEmpty();
        String log = mvc.perform(get("/api/mailboxes/messages?size=2000&batch=" + batch)).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(log).path("total").asInt()).isGreaterThanOrEqualTo(sent.size());
        assertThat(mvc.perform(get("/api/mailboxes?batch=" + UUID.randomUUID())).andReturn().getResponse().getContentAsString()).contains("\"total\":0");
        // Every vendor of a bulk upload gets a mail of their own, and the "nothing on the form" cases ask only for what no paper shows.
        assertThat(db.sql("select count(distinct case_id) from emails").query(Integer.class).single()).isEqualTo(sent.size());
        List<UUID> almostEmpty = sent.entrySet().stream().filter(e -> e.getValue().get(3).equals("Only the legal name is filled in")).map(Map.Entry::getKey).toList();
        assertThat(db.sql("select body from emails where case_id in (:c)").param("c", almostEmpty).query(String.class).list())
                .hasSize(4).allMatch(b -> b.contains("on the registration form: Contact person, Email, Phone."));

        int back = 0;
        for (var e : sent.entrySet()) {
            String corrected = e.getValue().get(8);
            if (corrected.isEmpty()) continue;
            cases.resubmit(e.getKey(), List.of(new Upload(corrected.replaceAll(".*/", ""), files.get(corrected))), "Vendor");
            back++;
        }
        finish();
        sent.forEach((id, r) -> {
            if (!r.get(8).isEmpty() && !status(id).equals("Approved")) wrong.add(r.get(8) + " -> " + status(id) + " " + RuleEngine.stops(cases.findings(id)).stream().map(Finding::title).toList());
        });
        System.out.println("RESULT CORRECTED: " + (back - wrong.size()) + " of " + back + " approved");
        assertThat(wrong).isEmpty();
    }
}
