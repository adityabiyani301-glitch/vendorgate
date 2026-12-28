package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.TrySamples;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.rules.RuleEngine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the samples of the upload page with the real AI and saves its answers for the app. This is not a test, and it only
 * runs when it is asked to, because it needs a key and about 40 calls. Do it again after the questions in GeminiReader or
 * the sample files have changed:
 *
 * <ol><li>Delete src/main/resources/samples/readings.json.
 * <li>Set RECORD_SAMPLES to yes and GEMINI_API_KEY to your key, and run {@code mvnw test -Dtest=RecordSamples}.
 * <li>Run TrySamplesTest, which works without a key.</ol>
 */
@EnabledIfEnvironmentVariable(named = "RECORD_SAMPLES", matches = "yes")
@SpringBootTest(properties = {"app.mail.api-key=", "app.reminders.max=0", "app.ai.daily-limit=200"})
class RecordSamples {
    private static final Path FILE = Path.of("src/main/resources/samples/readings.json");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired TrySamples samples;
    @Autowired CaseService cases;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;

    @Test
    void readTheSamples() throws Exception {
        assertThat(FILE).as("delete it first, or the old answers are used again").doesNotExist();
        Map<UUID, String> expected = new LinkedHashMap<>();
        for (String code : new TreeSet<>(TrySamplesTest.EXPECTED.keySet())) expected.put(samples.run(code, false).id(), TrySamplesTest.EXPECTED.get(code));
        UUID batch = samples.runBatch();
        TestDb.waitFor("all samples", 600, () -> db.sql("select (select count(*) from runs where status in ('QUEUED','RUNNING')) + (select count(*) from uploads where status = 'SORTING')").query(Long.class).single() == 0);
        db.sql("select id, sample from cases where batch_id = :b").param("b", batch).query((rs, i) -> expected.put(rs.getObject(1, UUID.class), TrySamplesTest.IN_BATCH.get(rs.getString(2)))).list();

        List<String> wrong = new ArrayList<>();
        expected.forEach((id, right) -> {
            String is = db.sql("select status || coalesce(':' || owner, '') from cases where id = :c").param("c", id).query(String.class).single()
                    + " " + new TreeSet<>(RuleEngine.stops(cases.findings(id)).stream().map(Finding::code).toList());
            String sample = db.sql("select sample from cases where id = :c").param("c", id).query(String.class).single();
            if (!is.equals(right)) wrong.add(sample + ": " + is + " and not " + right);
        });
        // The key of a saved answer ends with the name of the model.
        List<Map<String, Object>> answers = db.sql("select sha256, model, result::text as result from read_cache order by created_at, sha256, model").query((rs, i) -> {
            String key = rs.getString("model");
            int model = key.lastIndexOf(", ") + 2;
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("sha256", rs.getString("sha256"));
            a.put("question", key.substring(0, model));
            a.put("model", key.substring(model));
            a.put("result", json.readTree(rs.getString("result")));
            return a;
        }).list();
        Path out = wrong.isEmpty() ? FILE : Path.of("target/readings.json");
        Files.writeString(out, "[\n" + String.join(",\n", answers.stream().map(json::writeValueAsString).toList()) + "\n]\n");
        System.out.println("SAVED " + answers.size() + " answers in " + out);
        assertThat(wrong).as("the answers are in target/readings.json, so that you can look at them").isEmpty();
    }
}
