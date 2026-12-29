package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.agent.ReportCheck;
import com.vendorgate.agent.ReportCheck.Checked;
import com.vendorgate.agent.ReportCheck.Known;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a report of the Case Investigator may say. */
class ReportCheckTest {
    private final JsonMapper json = new JsonMapper();

    private static Map<String, Object> report(String summary, String next, String question, Map<?, ?>... findings) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("summary", summary);
        out.put("findings", List.of(findings));
        out.put("nextStep", next);
        out.put("vendorQuestion", question);
        return out;
    }

    private static Map<String, Object> point(String kind, String text, String... sources) {
        return Map.of("kind", kind, "text", text, "sources", List.of(sources));
    }

    private Checked checked(String told, Set<String> others, Map<String, Object> report) {
        return ReportCheck.check(json.valueToTree(report), new Known(Set.of("S1", "S2"), told, "phone 98765 43210, account ends 5678, Zorvane", others));
    }

    private String question(String q) {
        Checked c = checked("PAN ABCPK1234L, account ends 5678, phone 98765 43210, on file 91234 56789", Set.of("Palm Grove Foods Pvt Ltd", "上海示例有限公司 / Shanghai Shili Co., Ltd."), report("a", "b", q, point("UNCLEAR", "c", "S1")));
        return c.report().vendorQuestion() == null ? c.report().leftOut() : "asked";
    }

    @Test
    void aNumberHasToComeFromTheResults() {
        String told = "{\"PAN\":\"ABCPK1234L\",\"phone\":\"+91 98765-43210\",\"address\":\"12 MG Road, Pune 411014\",\"since\":\"28 April 2025\",\"account\":\"ends 5678\"}";
        for (String good : List.of("The PAN ABCPK1234L is there.", "The PAN is abcpk1234l.", "Phone 98765 43210, or +919876543210.", "On the list since 28 April 2025.", "The account ends 5678.", "The PIN code (411014) fits.", "Page 4 of 12 has 3 lines."))
            assertThat(checked(told, Set.of(), report("a", "b", null, point("MATCHES", good, "S1"))).removed()).as(good).isZero();
        for (String bad : List.of("The PAN is ABCPK1234M.", "Phone 98765 43211.", "Since 28 April 2024.", "The account ends 5679.", "The PIN code is 411015.")) {
            Checked c = checked(told, Set.of(), report("a", "b", null, point("MATCHES", bad, "S1"), point("UNCLEAR", "This one stays.", "S2")));
            assertThat(c.removed()).as(bad).isEqualTo(1);
            assertThat(c.good()).isTrue();
            assertThat(c.report().findings()).extracting(ReportCheck.Point::text).containsExactly("This one stays.");
            assertThat(checked(told, Set.of(), report(bad, "b", null, point("MATCHES", "x", "S1"))).report().summary()).isNull();
            assertThat(checked(told, Set.of(), report("a", bad, null, point("MATCHES", "x", "S1"))).report().nextStep()).isNull();
        }
    }

    @Test
    void onlyThePersonDecides() {
        for (String bad : List.of("Approve this vendor.", "Reject the case.", "You can approve it.", "This should be rejected.", "I recommend approval.", "It is safe to proceed.", "The case can be approved after a call.", "Do not approve this vendor.", "Accept the application.", "Go ahead with the registration.")) {
            assertThat(checked("", Set.of(), report("a", bad, null, point("MATCHES", "x", "S1"))).report().nextStep()).as(bad).isNull();
            assertThat(checked("", Set.of(), report(bad, "b", null, point("MATCHES", "x", "S1"))).report().summary()).as(bad).isNull();
        }
        for (String good : List.of("Call the vendor on the number on file before you approve or reject.", "Compare page 1 with page 4 before approving.", "The person has to decide whether to approve it.", "The other case was rejected in the past.", "The earlier case is approved already.",
                "Ask the bank whose account it is.", "Look at both cases before you decide.")) {
            assertThat(checked("", Set.of(), report("a", good, null, point("MATCHES", "x", "S1"))).report().nextStep()).as(good).isEqualTo(good);
        }
    }

    @Test
    void theVendorLearnsNothing() {
        for (String good : List.of("Which bank account should we use for you, and whose name is it in?", "Is 98765 43210 still your phone number?", "Could you please sign the registration form again?", "Your account ends 5678. Is that right?", "What is the reason for the note on your form?"))
            assertThat(question(good)).as(good).isEqualTo("asked");
        for (String bad : List.of("Why are you on the fraud list?", "Do you know Palm Grove Foods?", "Are you related to PALM GROVE FOODS PVT. LTD.?", "What is your link to 上海示例有限公司?", "Is F-0003 you?", "Do you know V-2012?", "Did you send VO-2026-0007?", "Our records say another number. Which is right?",
                "The tax registry has another name for you. Why?", "Was this file edited?", "Is there another vendor with your account?", "This looks suspicious. Can you explain?", "Is your phone number not 91234 56789?", "Were you blacklisted before?"))
            assertThat(question(bad)).as(bad).isEqualTo("TOO_MUCH");
        assertThat(question("Is ABCPK9999Z your PAN?")).isEqualTo("NUMBER");
        for (String none : Arrays.asList(null, "null", "None.", " ")) assertThat(question(none)).isNull();
    }

    @Test
    void anUntidyReportIsMadeTidy() {
        Map<String, Object> odd = new LinkedHashMap<>(report("word ".repeat(400), "b", null, point("GOOD", "First.", "S1", "S1", "S2"), point("MATCHES", "x".repeat(900), "S2")));
        Checked c = checked("", Set.of(), odd);
        assertThat(c.report().summary().length()).isLessThanOrEqualTo(600);
        assertThat(c.report().summary()).endsWith("word…");
        assertThat(c.report().findings().get(0)).isEqualTo(new ReportCheck.Point("UNCLEAR", "First.", List.of("S1", "S2")));
        assertThat(c.report().findings().get(1).text().length()).isLessThanOrEqualTo(400);
        // Something else than what was asked for.
        for (String broken : List.of("{}", "[]", "\"approve\"", "{\"findings\":\"none\",\"summary\":7,\"nextStep\":{},\"vendorQuestion\":[]}", "{\"findings\":[null,1,{\"text\":null},{\"text\":\"x\",\"sources\":\"S1\"}]}")) {
            Checked none = ReportCheck.check(json.readTree(broken), new Known(Set.of("S1"), "", "", Set.of()));
            assertThat(none.good()).as(broken).isFalse();
            assertThat(none.report().findings()).isEmpty();
            assertThat(none.problems()).isNotEmpty();
        }
        assertThat(checked("", Set.of(), report("a", "b", null, java.util.stream.IntStream.range(0, 20).mapToObj(n -> point("MATCHES", "Finding", "S1")).toArray(Map[]::new))).report().findings()).hasSize(8);
    }
}
