package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.Abroad;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Runs all 225 made-up submissions as one bulk upload and compares each decision with the expected one.
 *
 * AI is replaced by a perfect reader here, so this measures the process and the rules.
 * It does NOT measure how accurately Gemini reads scans.
 */
@SpringBootTest(properties = {"app.workers=4", "app.ai.api-key="})
class AllScenariosTest {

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
                    for (Scenario s : Scenario.values()) {
                        for (int v = 0; v < World.VARIANTS; v++) {
                            if (PacketFactory.fileName(s, v).equals(fileName)) return see(s, v, fileName);
                        }
                    }
                    throw new Unavailable("not a test file");
                }

                @Override
                public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
                    return TestPacket.sameAgain(fileName, read(fileName, pdf));
                }

                private List<DocRead> see(Scenario s, int v, String fileName) {
                    try {
                        return TextReader.read(fileName, PacketFactory.buildUnscanned(s, v)).docs().stream().map(d -> new DocRead(
                                d.type(), fileName, d.page(), s == Scenario.UNREADABLE_SCAN ? Map.of() : d.fields(),
                                s == Scenario.UNREADABLE_SCAN ? "unreadable" : "good",
                                d.type() == DocType.OTHER ? "an electricity bill" : null, "Gemini")).toList();
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }
            };
        }
    }

    @Autowired CaseService cases;
    @Autowired JdbcClient db;

    /** Every reason that should hold a file up, and no others. A right answer for a wrong reason is a failure. */
    private static Set<String> expectedStops(Scenario s) {
        return switch (s) {
            case CLEAN, TRADE_NAME_ACCOUNT, CLEAN_SCAN -> Set.of();
            case GSTIN_TYPO -> Set.of("GSTIN_CHECKSUM", "DOCUMENT_MISMATCH");
            case SHARED_ACCOUNT -> Set.of("ACCOUNT_USED_BY_OTHER_VENDOR", "ACCOUNT_OTHER_BUSINESS", "ORIGINAL_DIFFERS");
            default -> Set.of(s.expectedCode);
        };
    }

    @Test
    void everySubmissionGetsTheExpectedDecision() {
        UUID batch = UUID.randomUUID();
        Map<UUID, Scenario> sent = new LinkedHashMap<>();
        int kinds = Scenario.values().length;
        List<Upload> files = IntStream.range(0, kinds * World.VARIANTS).parallel().mapToObj(i -> {
            Scenario s = Scenario.values()[i % kinds];
            return new Upload(PacketFactory.fileName(s, i / kinds), PacketFactory.build(s, i / kinds));
        }).toList();
        for (int i = 0; i < files.size(); i++) {
            sent.put(cases.submit(List.of(files.get(i)), batch, false, null, "Test").id(), Scenario.values()[i % kinds]);
        }
        assertThat(sent).hasSize(225);
        TestDb.waitFor("all runs", 240, () ->
                db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);

        List<String> wrong = new ArrayList<>();
        sent.forEach((id, s) -> {
            var row = db.sql("select ref, status, owner, summary from cases where id = :id").param("id", id).query().singleRow();
            List<String> codes = cases.findings(id).stream().map(Finding::code).toList();
            Set<String> stops = RuleEngine.stops(cases.findings(id)).stream().map(Finding::code).collect(Collectors.toSet());
            if (!s.expected.name().equals(row.get("status")) || !java.util.Objects.equals(s.expectedOwner, row.get("owner"))
                    || !codes.contains(s.expectedCode) || !stops.equals(expectedStops(s))) {
                wrong.add(s + " -> " + row + " " + codes);
            }
        });
        System.out.println("RESULT: " + (sent.size() - wrong.size()) + " of " + sent.size() + " decisions as expected");
        assertThat(wrong).isEmpty();

        // Approved vendors are on file exactly once, and nobody else was added.
        long approved = db.sql("select count(*) from cases where status = 'APPROVED'").query(Long.class).single();
        assertThat(db.sql("select count(*) from vendors").query(Long.class).single()).isEqualTo(World.EXISTING + Abroad.load().vendors().size() + approved);
        // Every case ended with exactly one email, and no bank details were changed without a person.
        assertThat(db.sql("select count(*) from emails").query(Long.class).single()).isEqualTo(225);
        assertThat(db.sql("select count(*) from vendor_history").query(Long.class).single()).isZero();
        // Internal suspicions never reach the vendor.
        assertThat(db.sql("""
                select count(*) from emails where body ilike '%blocklist%' or body ilike '%fraud%' or body ilike '%another vendor%'
                or body ilike '%different business%'""").query(Long.class).single()).isZero();
    }
}
