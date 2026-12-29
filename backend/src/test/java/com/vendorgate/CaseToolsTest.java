package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.agent.CaseTools;
import com.vendorgate.agent.CaseTools.Accounts;
import com.vendorgate.agent.CaseTools.OpenCase;
import com.vendorgate.agent.CaseTools.Result;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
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

/** The tools of the Case Investigator: what they say, and what they never say. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=", "app.reminders.max=0"})
@AutoConfigureMockMvc
class CaseToolsTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired CaseService cases;
    @Autowired CaseTools tools;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private void settle() {
        TestDb.waitFor("all runs", 60, () -> db.sql("select (select count(*) from runs where status in ('QUEUED','RUNNING')) + (select count(*) from uploads where status = 'SORTING')").query(Long.class).single() == 0);
    }

    private UUID sample(String code) throws Exception {
        var r = web.post().uri("/api/try-samples/" + code).exchange();
        assertThat(r).hasStatusOk();
        settle();
        return UUID.fromString(json.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("id").asString());
    }

    private UUID batch(String code) throws Exception {
        assertThat(web.post().uri("/api/try-samples/batch").exchange()).hasStatusOk();
        settle();
        return db.sql("select id from cases where sample = :s").param("s", code).query(UUID.class).single();
    }

    private UUID run(UUID id) {
        return db.sql("select id from runs where case_id = :c order by queued_at desc limit 1").param("c", id).query(UUID.class).single();
    }

    /** Every tool with every choice. */
    static final List<Map.Entry<String, Map<String, Object>>> EVERYTHING = new ArrayList<>();

    static {
        List<String> papers = List.of("REGISTRATION_FORM", "GST_CERTIFICATE", "PAN_CARD", "BANK_PROOF", "TAX_DOCUMENT", "OTHER");
        for (String d : papers) EVERYTHING.add(Map.entry("read_document", Map.of("document", d, "reason", "x")));
        EVERYTHING.add(Map.entry("compare_details", Map.of("reason", "x")));
        for (String f : List.of("PAN", "GSTIN", "TAX_NUMBER", "BANK_ACCOUNT", "PHONE", "EMAIL", "NAME")) for (String d : papers) EVERYTHING.add(Map.entry("search_records", Map.of("field", f, "document", d, "reason", "x")));
        EVERYTHING.add(Map.entry("check_registers", Map.of("reason", "x")));
        EVERYTHING.add(Map.entry("compare_fraud_list", Map.of("reason", "x")));
        for (int n = 0; n <= 12; n++) EVERYTHING.add(Map.entry("compare_fraud_list", Map.of("code", "F-%04d".formatted(n), "reason", "x")));
        for (String b : List.of("BUSINESS_NUMBER", "BANK_ACCOUNT", "NAME", "SAME_FILE", "SAME_UPLOAD", "FRAUD_ENTRY")) EVERYTHING.add(Map.entry("find_related_cases", Map.of("by", b, "reason", "x")));
    }

    /** All of them on every kind of case that there is. */
    @Test
    void noBankAccountAndNoLinkOfAVendorLeavesTheServer() throws Exception {
        for (String code : List.of("EDGE-02", "EDGE-03", "EDGE-08", "EDGE-09", "EDGE-10", "EDGE-11", "EDGE-12", "EDGE-13")) web.post().uri("/api/try-samples/" + code).exchange();
        web.post().uri("/api/try-samples/batch").exchange();
        Map<Scenario, UUID> made = new EnumMap<>(Scenario.class);
        for (Scenario s : Scenario.values()) if (!s.name().contains("SCAN")) made.put(s, cases.submit(List.of(new Upload(s.name().toLowerCase() + ".pdf", PacketFactory.build(s, 1))), null, false, null, "Test").id());
        settle();
        // No paper of this one shows a PAN or a GSTIN any more. Its bank account still leads to another vendor.
        UUID noNumber = made.get(Scenario.SHARED_ACCOUNT);
        db.sql("update runs set read_result = replace(replace(read_result::text, '\"pan\"', '\"none\"'), '\"gstin\"', '\"none as well\"')::jsonb where case_id = :c").param("c", noNumber).update();
        Set<String> accounts = new TreeSet<>();
        for (String from : List.of("vendors", "applicant_records", "fraud_vendors", "bank_registry", "bank_registry_abroad")) accounts.addAll(db.sql("select account_number from " + from + " where account_number is not null").query(String.class).list());
        accounts.addAll(db.sql("select value from blocklist where kind = 'ACCOUNT'").query(String.class).list());
        accounts.addAll(db.sql("select pay_account from cases where pay_account is not null").query(String.class).list());
        List<UUID> all = db.sql("select id from cases order by ref").query(UUID.class).list();
        for (UUID id : all) for (DocRead d : cases.packet(id).read.docs()) if (d.get("accountNumber") != null) accounts.add(d.get("accountNumber"));
        List<String> bare = accounts.stream().map(a -> a.replaceAll("[\\s-]", "").toUpperCase()).filter(a -> a.length() >= 6 && a.matches(".*\\d.*")).distinct().toList();
        assertThat(bare).hasSizeGreaterThan(150);
        List<String> tokens = db.sql("select respond_token from cases").query(String.class).list();
        int results = 0, endings = 0;
        for (UUID id : all) {
            OpenCase c = tools.open(id, run(id));
            String form = cases.packet(id).get(DocType.REGISTRATION_FORM, "phone");
            StringBuilder seen = new StringBuilder();
            List<Result> each = new ArrayList<>(List.of(c.opened()));
            assertThat(each.getFirst().told().length()).isLessThanOrEqualTo(16_000);
            for (var e : EVERYTHING) {
                Result r = c.run(e.getKey(), json.valueToTree(e.getValue()));
                assertThat(r.told().length()).as(e + "").isLessThanOrEqualTo(4000);
                assertThat(json.readTree(r.told()).isObject()).isTrue();
                assertThat(r.ok()).as(e + " " + r.said()).isTrue();
                each.add(r);
            }
            Set<String> given = new TreeSet<>(c.sources().stream().map(CaseTools.Source::id).toList());
            for (Result r : each) {
                assertThat(given).containsAll(r.sources());
                seen.append(r.told()).append(r.title()).append(' ').append(r.said()).append('\n');
                results++;
            }
            seen.append(json.writeValueAsString(c.sources().stream().map(CaseTools.Source::label).toList()));
            String text = seen.toString().toUpperCase().replaceAll("[\\s-]", "");
            String ref = db.sql("select ref from cases where id = :c").param("c", id).query(String.class).single();
            // Without a number of its own, nobody can say that the other one is different.
            if (id.equals(noNumber)) assertThat(seen.toString()).contains("unclear, because one of the two has no PAN").doesNotContain("it has another PAN");
            for (String a : bare) assertThat(text.contains(a)).as("account %s in %s", a, ref).isFalse();
            for (String t : tokens) assertThat(seen.toString()).doesNotContain(t);
            assertThat(seen.toString()).doesNotContain("/respond/", "vendorMessage", "noreply");
            if (seen.indexOf("ends ") > 0) endings++;
            // A phone number is no secret, and has to stay readable.
            if (form != null && form.replaceAll("\\D", "").length() >= 10) assertThat(text).contains(form.toUpperCase().replaceAll("[\\s-]", ""));
        }
        assertThat(results).isGreaterThan(1500);
        assertThat(endings).isGreaterThan(all.size() / 2);
    }

    private JsonNode told(OpenCase c, String tool, Object... input) {
        Map<String, Object> in = new LinkedHashMap<>(Map.of("reason", "x"));
        for (int n = 0; n < input.length; n += 2) in.put((String) input[n], input[n + 1]);
        return json.readTree(c.run(tool, json.valueToTree(in)).told());
    }

    @Test
    void theToolsSayWhatIsInTheRecords() throws Exception {
        // It shares its account with another vendor of the same upload.
        UUID palm = batch("TRY-06");
        OpenCase c = tools.open(palm, run(palm));
        JsonNode opened = json.readTree(c.opened().told());
        assertThat(opened.path("checksThatStoppedIt").get(0).path("title").asString()).isEqualTo("Another vendor in the same upload has the same bank account");
        assertThat(opened.path("documents")).hasSize(4);
        assertThat(opened.path("documents").get(0).path("file").asString()).isEqualTo("palm-grove-foods.pdf");
        assertThat(opened.path("case").path("status").asString()).isEqualTo("A person needs to decide");
        for (String by : List.of("BANK_ACCOUNT", "SAME_UPLOAD")) {
            JsonNode r = told(c, "find_related_cases", "by", by);
            JsonNode redwood = r.path("cases").valueStream().filter(x -> x.path("vendor").asString().startsWith("Redwood")).findFirst().orElseThrow();
            assertThat(redwood.path("theSame").toString()).contains("bank account", "upload").doesNotContain("PAN", "file");
            assertThat(redwood.path("sameBusiness").asString()).startsWith("no");
        }
        assertThat(told(c, "find_related_cases", "by", "SAME_UPLOAD").has("notRun")).as("done already").isTrue();
        assertThat(told(c, "find_related_cases", "by", "BUSINESS_NUMBER").path("answer").asString()).isEqualTo("There is no other case with the same PAN.");
        assertThat(told(c, "find_related_cases", "by", "FRAUD_ENTRY").path("answer").asString()).startsWith("This case is not like any entry");
        assertThat(c.known().others()).anyMatch(n -> n.startsWith("Redwood")).noneMatch(n -> n.startsWith("Palm Grove"));

        // Like a vendor on the fraud list.
        UUID like = sample("EDGE-13");
        String code = db.sql("select fraud_code from cases where id = :c").param("c", like).query(String.class).single();
        c = tools.open(like, run(like));
        JsonNode r = told(c, "compare_fraud_list");
        assertThat(r.path("like").get(0).path("code").asString()).isEqualTo(code);
        assertThat(r.path("like").get(0).path("SAME").size() + r.path("like").get(0).path("ALMOST").size()).isPositive();
        JsonNode beside = told(c, "compare_fraud_list", "code", code.toLowerCase());
        assertThat(beside.path("sideBySide").findValuesAsString("is")).contains("DIFFERENT").allMatch(w -> List.of("SAME", "ALMOST", "COMMON", "DIFFERENT").contains(w));
        assertThat(told(c, "compare_fraud_list", "code", "F-9999").path("answer").asString()).isEqualTo("This code is not on the list.");
        String nobody = db.sql("select fraud_code from fraud_vendors where fraud_code <> :c order by id limit 1").param("c", code).query(String.class).single();
        assertThat(told(c, "compare_fraud_list", "code", nobody).path("entry").path("remark").asString()).isEqualTo("This case is not like this entry.");

        // The form differs from the original details.
        UUID differs = sample("EDGE-03");
        c = tools.open(differs, run(differs));
        r = told(c, "compare_details").path("notTheSame");
        assertThat(r).hasSize(1);
        assertThat(r.get(0).path("detail").asString()).isEqualTo("Email");
        JsonNode record = r.get(0).path("elsewhere").valueStream().filter(x -> x.path("is").asString().equals("different")).findFirst().orElseThrow();
        assertThat(record.path("on").asString()).isEqualTo("the original details of this business in our records");
        assertThat(record.path("value").asString()).isNotEqualTo(r.get(0).path("onTheForm").asString()).endsWith(".example");
        assertThat(c.sources()).anyMatch(s -> s.id().equals(record.path("id").asString()) && s.kind().equals("RECORD"));
        r = told(c, "search_records", "field", "PAN", "document", "REGISTRATION_FORM");
        assertThat(r.path("found").asInt()).isEqualTo(1);
        assertThat(r.path("records").get(0).path("what").asString()).startsWith("the original details");
        assertThat(r.path("records").get(0).path("sameBusiness").asString()).startsWith("yes");
        assertThat(r.path("records").get(0).path("comparedWithThisCase").path("PAN").asString()).isEqualTo("the same");
        assertThat(told(c, "search_records", "field", "TAX_NUMBER", "document", "REGISTRATION_FORM").path("answer").asString()).startsWith("This paper does not show it");
        assertThat(told(c, "search_records", "field", "PHONE", "document", "BANK_PROOF").path("answer").asString()).contains("belong to the bank");
        assertThat(told(c, "read_document", "document", "TAX_DOCUMENT").path("answer").asString()).isEqualTo("This paper was not sent.");

        // Signatures are only repeated.
        UUID signed = sample("EDGE-08");
        c = tools.open(signed, run(signed));
        r = told(c, "compare_details");
        assertThat(r.path("signatureAndStamp").findValuesAsString("check")).contains("Signature is not the one on file");
        assertThat(r.path("remark").asString()).startsWith("You cannot see signatures");
        assertThat(r.path("notTheSame")).isEmpty();
        r = told(c, "check_registers");
        assertThat(r.path("answers").get(0).path("registration").asString()).isEqualToIgnoringCase("Active");
        assertThat(r.path("answers").get(0).path("theNameIs").asString()).isEqualTo("the same");
        assertThat(r.path("answers").get(1).path("answer").asString()).isEqualTo("found");
        assertThat(r.path("answers").get(2).path("answer").asString()).isEqualTo("none of the numbers is on it");

        // Nobody knows this company. That is not the same as wrong.
        UUID unknown = sample("EDGE-10");
        c = tools.open(unknown, run(unknown));
        assertThat(told(c, "compare_details").path("ourRecords").asString()).isEqualTo("We hold nothing about this business, so only the papers were compared.");
        r = told(c, "check_registers");
        assertThat(r.toString()).contains("not found", "It does not mean that the number is wrong").doesNotContain("\"different\"");
        assertThat(told(c, "search_records", "field", "BANK_ACCOUNT", "document", "REGISTRATION_FORM").path("answer").asString()).isEqualTo("Nobody in our records has it. That does not mean that it is wrong.");
    }

    @Test
    void aVendorOfAnotherCountryIsLookedUpByItsTaxNumber() throws Exception {
        UUID china = sample("EDGE-09");
        OpenCase c = tools.open(china, run(china));
        assertThat(json.readTree(c.opened().told()).path("case").path("country").asString()).isEqualTo("China");
        JsonNode r = told(c, "check_registers");
        assertThat(r.path("answers").get(0).path("askedFor").asString()).startsWith("Tax number ");
        assertThat(r.path("answers").get(0).path("answer").asString()).isEqualTo("found");
        assertThat(told(c, "compare_details").path("notTheSame").findValuesAsString("detail")).doesNotContain("Tax number");
        r = told(c, "search_records", "field", "TAX_NUMBER", "document", "REGISTRATION_FORM");
        assertThat(r.path("found").asInt()).isEqualTo(1);
        assertThat(told(c, "read_document", "document", "REGISTRATION_FORM").path("papers").get(0).path("values").size()).isGreaterThan(8);
    }

    @Test
    void anAccountIsHiddenHoweverItIsWritten() {
        Accounts a = new Accounts();
        a.add("5020 0012 3456 78");
        a.notOne("+91 98765 43210");
        a.notOne("DE123456789");
        assertThat(a.hide("Account 50200012345678, or 5020-0012-3456-78, or 0050200012345678.")).isEqualTo("Account ends 5678, or ends 5678, or ends 5678.");
        assertThat(a.hide("Call +91 98765 43210 or 098765-43210 or 9876543210.")).isEqualTo("Call +91 98765 43210 or 098765-43210 or 9876543210.");
        assertThat(a.hide("VAT DE123456789, PAN ABCPK1234L, GSTIN 29ABCPK1234L1Z5, IFSC HDFC0001234, case VO-2026-12345, UDYAM-TN-01-0012345")).isEqualTo("VAT DE123456789, PAN ABCPK1234L, GSTIN 29ABCPK1234L1Z5, IFSC HDFC0001234, case VO-2026-12345, UDYAM-TN-01-0012345");
        a.notOne("+91 00000 5407");
        assertThat(a.hide("Call +91 00000 5407")).as("a digit is missing").isEqualTo("Call +91 00000 5407");
        // Nobody has said that these are accounts.
        assertThat(a.hide("Please pay to 9182 7364 5546 instead")).isEqualTo("Please pay to ends 5546 instead");
        assertThat(a.hide("IBAN DE89 3704 0044 0532 0130 00 at the BANK")).isEqualTo("IBAN ends 3000 at the BANK");
        assertThat(a.hide("DE89370400440532013000")).isEqualTo("ends 3000");
        assertThat(a.hide("Konto ५०२०००१२३४५६७८")).as("Hindi digits").isEqualTo("Konto ends 5678");
        // Two that only end the same must not look like one.
        a.add("918273645678");
        assertThat(a.hide("50200012345678 and 918273645678")).isEqualTo("ends 5678 and ends 5678 (another account that only ends the same)");
        assertThat(a.hide(null)).isNull();
        assertThat(a.hide("Plot 12, 3rd Cross, Bengaluru 560001")).isEqualTo("Plot 12, 3rd Cross, Bengaluru 560001");
        // A short account of another country, and the same digits inside another number.
        a.add("31926819");
        assertThat(a.hide("Account 31926819, invoice X31926819Y")).isEqualTo("Account ends 6819, invoice X31926819Y");
        assertThat(Accounts.same("00050200012345678", "50200012345678")).isTrue();
        assertThat(Accounts.same("DE89370400440532013000", "0532013000")).isTrue();
        assertThat(Accounts.same("12345", "012345")).isFalse();
    }
}
