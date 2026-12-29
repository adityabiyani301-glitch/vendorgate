package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.agent.AgentModel;
import com.vendorgate.agent.CaseTools;
import com.vendorgate.agent.Investigator;
import com.vendorgate.cases.Pipeline;
import com.vendorgate.cases.TrySamples;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lets the real Gemini investigate samples and writes down everything it saw and said, so that a person can compare the two.
 * This is not a test, and it only runs when it is asked to, because it needs a key and about five calls for each case.
 * Set INVESTIGATE to the samples, for example {@code EDGE-13,EDGE-08,EDGE-03,EDGE-12,TRY-06}, and GEMINI_API_KEY to your
 * key, and run {@code mvnw test -Dtest=RealInvestigations}. The answers are in target/investigations.
 */
@EnabledIfEnvironmentVariable(named = "INVESTIGATE", matches = ".+")
@SpringBootTest(properties = {"app.mail.api-key=", "app.reminders.max=0", "app.ai.daily-limit=200"})
class RealInvestigations {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired TrySamples samples;
    @Autowired CaseTools tools;
    @Autowired AgentModel model;
    @Autowired Pipeline pipeline;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate tx;
    @Autowired JsonMapper json;

    /** The conversation of the investigation that runs at the moment. */
    private volatile List<Object> said = List.of();

    @Test
    void investigate() throws Exception {
        String[] codes = System.getenv("INVESTIGATE").split(",");
        Map<String, UUID> ids = new LinkedHashMap<>();
        for (String code : codes) if (code.startsWith("EDGE")) ids.put(code, samples.run(code, false).id());
        if (List.of(codes).contains("TRY-06")) samples.runBatch();
        TestDb.waitFor("all samples", 120, () -> db.sql("select (select count(*) from runs where status in ('QUEUED','RUNNING')) + (select count(*) from uploads where status = 'SORTING')").query(Long.class).single() == 0);
        db.sql("select id from cases where sample = 'TRY-06'").query(UUID.class).list().forEach(id -> ids.put("TRY-06", id));
        long before = calls();
        Investigator investigator = new Investigator(db, tx, json, tools, new AgentModel() {
            @Override
            public String problem() {
                return model.problem();
            }

            @Override
            public List<JsonNode> next(Talk talk, boolean onlyFinish, long until) throws NoAnswer {
                try {
                    return model.next(talk, onlyFinish, until);
                } finally {
                    said = talk.input();
                }
            }
        }, pipeline, 100);
        Path out = Files.createDirectories(Path.of("target/investigations"));
        List<String> wrong = new ArrayList<>();
        for (var e : ids.entrySet()) {
            UUID one = investigator.start(e.getValue(), null, "Tester");
            TestDb.waitFor(e.getKey(), 120, () -> db.sql("select count(*) from investigations where id = :i and status in ('QUEUED', 'RUNNING')").param("i", one).query(Long.class).single() == 0);
            Map<String, Object> row = db.sql("select status, model, removed, ai_calls, problem, extract(epoch from finished_at - started_at)::float8 as seconds, steps::text as steps, sources::text as sources, report::text as report from investigations where id = :i").param("i", one).query().singleRow();
            for (String key : List.of("steps", "sources", "report")) row.put(key, row.get(key) == null ? null : json.readTree((String) row.get(key)));
            row.put("conversation", said);
            Files.writeString(out.resolve(e.getKey() + ".json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(row));
            if (!"DONE".equals(row.get("status"))) wrong.add(e.getKey() + ": " + row.get("status") + ", " + row.get("problem"));
        }
        investigator.stop();
        System.out.println("REAL CALLS " + (calls() - before));
        assertThat(wrong).isEmpty();
    }

    private long calls() {
        return db.sql("select count(*) from ai_calls").query(Long.class).single();
    }
}
