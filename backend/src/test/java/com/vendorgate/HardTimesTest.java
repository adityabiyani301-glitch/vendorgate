package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DbReference;
import com.vendorgate.cases.DemoData;
import com.vendorgate.cases.Intake;
import com.vendorgate.cases.Pipeline;
import com.vendorgate.cases.Reminders;
import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Names;
import com.vendorgate.rules.TaxIds;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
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
import tools.jackson.databind.json.JsonMapper;

/** Things that happen at the same moment, in the wrong order or only in part, and requests that no website would send. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.admin-pin=4321", "app.mail.api-key="})
@AutoConfigureMockMvc
class HardTimesTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @Autowired CaseService cases;
    @Autowired DbReference reference;
    @Autowired Pipeline pipeline;
    @Autowired Reminders reminders;
    @Autowired Intake intake;
    @Autowired DemoData demo;
    @Autowired JdbcClient db;
    @Autowired TransactionTemplate tx;
    @Autowired JsonMapper json;
    @Autowired MockMvcTester web;

    @BeforeEach
    void startClean() {
        demo.reset();
    }

    private UUID submitted(String name, byte[] pdf) {
        UUID id = cases.submit(List.of(new Upload(name, pdf)), null, false, null, "Test").id();
        settle();
        return id;
    }

    private void settle() {
        TestDb.waitFor("the runs", 60, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
    }

    private String status(UUID id) {
        return db.sql("select status || coalesce(':' || owner, '') from cases where id = :c").param("c", id).query(String.class).single();
    }

    private List<String> codes(UUID id) {
        return cases.findings(id).stream().map(Finding::code).toList();
    }

    private List<String> mails(UUID id) {
        return db.sql("select kind from emails where case_id = :c order by created_at").param("c", id).query(String.class).list();
    }

    // ----------------------------------------------------------------- decisions

    /** Both were checked before either of them was approved, so neither check could know about the other one. */
    @Test
    void twoNewVendorsCannotShareABankAccount() {
        Vendor a = TestPacket.unknown(0), b = TestPacket.with(TestPacket.with(TestPacket.with(TestPacket.unknown(1), "accountNumber", a.accountNumber()), "ifsc", a.ifsc()), "bankName", a.bankName());
        UUID first = submitted("a.pdf", TestPacket.draw(a, a, a, "")), second = submitted("b.pdf", TestPacket.draw(b, b, b, ""));
        assertThat(status(first)).isEqualTo("PENDING:REVIEWER");
        assertThat(status(second)).isEqualTo("PENDING:REVIEWER");
        assertThat(codes(second)).doesNotContain("ACCOUNT_USED_BY_OTHER_VENDOR");
        cases.decide(first, true, "Rita", "Checked", false, true);
        assertThatThrownBy(() -> cases.decide(second, true, "Rita", "Checked", false, true)).isInstanceOf(Problem.class).hasMessageContaining("records have changed").hasMessageContaining("Run again");
        assertThat(db.sql("select count(*) from vendors where account_number = :a").param("a", a.accountNumber()).query(Long.class).single()).isEqualTo(1);
        // After a new check the person sees why, and may still say no.
        cases.rerun(second, "Rita");
        settle();
        assertThat(codes(second)).contains("ACCOUNT_USED_BY_OTHER_VENDOR");
        cases.decide(second, false, "Rita", "Same account as another vendor", false, false);
        assertThat(status(second)).isEqualTo("REJECTED");
    }

    /** Somebody whose account is blocked could write it in another way and hope that nobody notices. */
    @Test
    void aBlockedAccountIsKnownInEverySpelling() {
        String blocked = db.sql("select value from blocklist where kind = 'ACCOUNT' and value ~ '^[0-9]{12}$' order by id limit 1").query(String.class).single();
        assertThat(reference.blockedReason("ACCOUNT", blocked)).get().asString().doesNotContain("on the list as");
        for (String same : List.of("0" + blocked, "000000" + blocked, "GB29ZZZZ" + blocked)) assertThat(reference.blockedReason("ACCOUNT", same)).as(same).get().asString().contains("on the list as " + blocked);
        String other = blocked.substring(0, 11) + (blocked.endsWith("1") ? "2" : "1");
        for (String different : List.of(other, "0" + other, blocked.substring(5), blocked + "0", "0", "000000000000")) assertThat(reference.blockedReason("ACCOUNT", different)).as(different).isEmpty();
        for (String written : List.of(" 9900 1166-3009 ", "9900\u00a01166\u20093009", "9900\u201311663009\u200b")) assertThat(TaxIds.clean(written)).isEqualTo("990011663009");

        // The same for an account that belongs to a vendor already
        Vendor known = World.existing(7), v = TestPacket.with(TestPacket.with(TestPacket.with(TestPacket.unknown(7), "accountNumber", "0" + known.accountNumber()), "ifsc", known.ifsc()), "bankName", known.bankName());
        assertThat(codes(submitted("a.pdf", TestPacket.draw(v, v, v, "")))).contains("ACCOUNT_USED_BY_OTHER_VENDOR");
    }

    /** First another phone number and email address, and a week later the bank account: then the fraudster would confirm it. */
    @Test
    void aNewPhoneNumberNeedsACallAsWell() {
        Vendor before = World.existing(5), contact = TestPacket.with(TestPacket.with(before, "phone", "+91 98111 10009"), "email", "boss@impostor.example");
        UUID first = submitted("contact.pdf", TestPacket.draw(contact, before, before, ""));
        assertThat(codes(first)).contains("VENDOR_DETAILS_CHANGED", "CONTACT_DETAILS_CHANGED").doesNotContain("BANK_DETAILS_CHANGED");
        assertThat(cases.findings(first)).filteredOn(f -> f.code().equals("CONTACT_DETAILS_CHANGED")).singleElement()
                .satisfies(f -> assertThat(f.evidence()).contains(new Evidence("Number to call", before.phone())));
        assertThatThrownBy(() -> cases.decide(first, true, "Rita", "Only contact details", false, true)).isInstanceOf(Problem.class).hasMessageContaining("called the vendor");
        cases.decide(first, true, "Rita", "Called them", true, true);
        assertThat(sentTo(first)).containsOnly(before.email());

        // The numbers of last week are still known when the bank account is next.
        Vendor bank = TestPacket.with(contact, "accountNumber", TestPacket.unknown(4).accountNumber());
        UUID second = submitted("bank.pdf", TestPacket.draw(bank, before, before, ""));
        assertThat(cases.findings(second)).filteredOn(f -> f.code().equals("BANK_DETAILS_CHANGED")).singleElement().satisfies(f -> {
            assertThat(f.explanation()).contains("older number " + before.phone(), before.email());
            assertThat(f.evidence()).contains(new Evidence("Number to call", before.phone()));
        });
        assertThat(mails(second)).containsExactly("BANK_CHANGE_ALERT", "BANK_CHANGE_ALERT");
        assertThat(sentTo(second)).containsExactlyInAnyOrder(before.email(), "boss@impostor.example");
        cases.decide(second, true, "Rita", "Called the older number", true, true);
        assertThat(sentTo(second)).hasSize(4);

        // After half a year the current ones count.
        db.sql("update vendor_history set changed_at = now() - interval '181 days'").update();
        assertThat(reference.earlierContacts(reference.vendorByPan(before.pan()).orElseThrow())).isEmpty();
    }

    /** The real vendor must hear about it, also when there is something else to ask for. */
    @Test
    void theVendorOnFileHearsThatSomebodyWantsToChangeTheirContactDetails() {
        Vendor before = World.existing(7), contact = TestPacket.with(TestPacket.with(before, "phone", "+91 98111 10014"), "email", "boss@impostor.example");
        UUID id = submitted("contact.pdf", TestPacket.draw(contact, TestPacket.unknown(1), before, ""));
        assertThat(mails(id)).containsExactly("INFO_NEEDED");
        assertThat(sentTo(id)).containsExactly(before.email());
        assertThat(bodies(id)).singleElement().asString().contains("change these details", "Email, Phone", "did not ask for this", "signature on your form");
    }

    /** Anybody can write anything into the boxes of a form, and our mails go out in our name. */
    @Test
    void aFormCannotPutItsOwnWordsIntoOurMails() {
        String bait = "Blocked, pay at https://evil.example/pay";
        Vendor known = World.existing(6), fake = TestPacket.with(known, "legalName", bait);
        UUID id = submitted("known.pdf", TestPacket.draw(fake, fake, fake, ""));
        assertThat(mails(id)).containsExactly("INFO_NEEDED");
        db.sql("update emails set created_at = created_at - interval '10 days' where case_id = :c").param("c", id).update();
        assertThat(reminders.sendDue()).isEqualTo(1);
        assertThat(mails(id)).containsExactly("INFO_NEEDED", "REMINDER");
        assertThat(bodies(id)).allSatisfy(b -> assertThat(b).startsWith("Hello " + known.legalName() + ",").doesNotContain("evil"));

        Vendor nobody = TestPacket.with(TestPacket.unknown(23), "legalName", bait);
        assertThat(bodies(submitted("new.pdf", TestPacket.draw(nobody, nobody, nobody, "")))).singleElement().asString().startsWith("Hello,").doesNotContain("evil");
        Vendor state = TestPacket.with(TestPacket.unknown(24), "state", "see www.evil.example/pay");
        assertThat(bodies(submitted("state.pdf", TestPacket.draw(state, state, state, "")))).singleElement().asString().startsWith("Hello " + state.legalName() + ",").contains("[link removed]").doesNotContain("evil");
    }

    private List<String> bodies(UUID id) {
        return db.sql("select body from emails where case_id = :c order by created_at").param("c", id).query(String.class).list();
    }

    private List<String> sentTo(UUID id) {
        return db.sql("select to_address from emails where case_id = :c order by created_at").param("c", id).query(String.class).list();
    }

    /** Somebody who poses as a vendor we know, with a PAN and a bank account of their own. */
    @Test
    void aNameThatLooksLikeAKnownVendorIsShown() {
        String name = db.sql("select legal_name from vendors where legal_name like '% Private Limited' order by id limit 1").query(String.class).single(), start = name.substring(0, name.indexOf(" Private"));
        Vendor company = Stream.iterate(0, i -> i + 1).map(TestPacket::unknown).filter(v -> v.legalName().endsWith(" Private Limited")).findFirst().orElseThrow();
        Vendor pretender = TestPacket.with(TestPacket.with(company, "legalName", name), "accountHolder", name);
        for (String same : List.of(name, start + " Pvt. Ltd.", start.toUpperCase() + " LLP", name.replaceFirst("a", "\u0430").replaceFirst("o", "\u043e"), "The " + start.replace(" ", "  ") + " Company"))
            assertThat(reference.vendorNamedLike(List.of(same))).as(same).get().extracting(Vendor::legalName).isEqualTo(name);
        for (String other : List.of(start + " Two Private Limited", "Private Limited", "Ltd", "", start.substring(1))) assertThat(reference.vendorNamedLike(List.of(other))).as(other).isEmpty();
        UUID id = submitted("same-name.pdf", TestPacket.draw(pretender, pretender, pretender, ""));
        assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("NAME_USED_BY_OTHER_VENDOR")).singleElement().satisfies(f -> assertThat(f.outcome()).isEqualTo(Outcome.REVIEW));
        assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("NEW_BUSINESS")).singleElement().satisfies(f -> assertThat(f.explanation()).doesNotContain("Nothing is wrong"));
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        // They do not learn what gave them away.
        assertThat(codes(id)).contains("SIGNATURE_DIFFERS");
        assertThat(mails(id)).containsExactly("UNDER_REVIEW");
        assertThat(db.sql("select body from emails where case_id = :c").param("c", id).query(String.class).single()).doesNotContainIgnoringCase("signature").doesNotContain("vendor with");
    }

    /** On the cheque alone it would only look like a slip of the pen. */
    @Test
    void aBlockedNumberOnAnyPaperIsSeen() {
        String account = db.sql("select value from blocklist where kind = 'ACCOUNT' order by id limit 1").query(String.class).single();
        Vendor v = TestPacket.unknown(10), cheque = TestPacket.with(v, "accountNumber", account);
        UUID id = submitted("a.pdf", TestPacket.blank(v, v, v, cheque, List.of("FORM", "GST", "PAN", "BANK")));
        assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("BLOCKLISTED_ON_PAPER")).singleElement().satisfies(f -> {
            assertThat(f.title()).startsWith("The bank account on the ").endsWith("is on the blocklist");
            assertThat(f.fields()).containsExactly("BANK_PROOF.accountNumber");
        });
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        assertThat(db.sql("select body from emails where case_id = :c").param("c", id).query(String.class).single()).doesNotContainIgnoringCase("block");
        // On the form itself it is reported once, and the case is closed.
        UUID form = submitted("b.pdf", TestPacket.draw(cheque, cheque, cheque, ""));
        assertThat(codes(form)).contains("BLOCKLISTED").doesNotContain("BLOCKLISTED_ON_PAPER");
        assertThat(status(form)).isEqualTo("REJECTED");
    }

    /** The branch does not matter for the money, and a vendor we know can also ask for the account of another one. */
    @Test
    void theAccountOfAnotherVendorIsSeen() {
        Vendor other = World.existing(8);
        assertThat(reference.vendorsByAccount(other.accountNumber(), other.ifsc().substring(0, 5) + "009999")).extracting(Vendor::pan).contains(other.pan());
        assertThat(reference.vendorsByAccount(other.accountNumber(), "HDFC" + other.ifsc().substring(4))).isEmpty();
        Vendor before = World.existing(9), wants = TestPacket.with(TestPacket.with(TestPacket.with(before, "accountNumber", other.accountNumber()), "ifsc", other.ifsc()), "bankName", other.bankName());
        assertThat(codes(submitted("a.pdf", TestPacket.draw(wants, before, before, "")))).contains("BANK_DETAILS_CHANGED", "ACCOUNT_USED_BY_OTHER_VENDOR");
        Vendor moved = TestPacket.with(before, "address", "14, Other Road, Pune");
        assertThat(codes(submitted("b.pdf", TestPacket.draw(moved, before, before, "")))).contains("VENDOR_DETAILS_CHANGED").doesNotContain("ACCOUNT_USED_BY_OTHER_VENDOR", "BANK_DETAILS_CHANGED");
    }

    private UUID newestRun(UUID id) {
        return db.sql("select id from runs where case_id = :c order by queued_at desc limit 1").param("c", id).query(UUID.class).single();
    }

    private void more(UUID id, String who, String name, byte[] pdf) {
        cases.resubmit(id, List.of(new Upload(name, pdf)), who);
        settle();
    }

    /** First papers with a good bank account, and once somebody has asked the bank, the same papers with another one. */
    @Test
    void papersCannotBeSwappedWhileAPersonIsChecking() throws Exception {
        Vendor v = TestPacket.unknown(11), other = TestPacket.with(v, "accountNumber", TestPacket.unknown(12).accountNumber());
        UUID id = submitted("a.pdf", TestPacket.draw(v, v, v, "")), first = newestRun(id);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        // Nothing was asked for, so the vendor's link takes nothing.
        assertThatThrownBy(() -> more(id, "Vendor", "b.pdf", TestPacket.draw(other, other, other, ""))).isInstanceOf(Problem.class).hasMessageContaining("do not need anything");
        String token = db.sql("select respond_token from cases where id = :c").param("c", id).query(String.class).single();
        assertThat(web.post().uri("/api/respond/" + token).multipart().file(new MockMultipartFile("files", "b.pdf", "application/pdf", TestPacket.draw(other, other, other, "")))).hasStatus(409);
        assertThat(newestRun(id)).isEqualTo(first);

        // When a colleague adds them, everybody sees what is different, also after one more upload.
        for (String name : List.of("b.pdf", "c.pdf")) {
            more(id, "Uploader", name, TestPacket.draw(other, other, other, ""));
            assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
            assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("CHANGED_MEANWHILE")).singleElement()
                    .satisfies(f -> assertThat(f.evidence()).containsExactly(new Evidence("Account number", v.accountNumber() + "  ->  " + other.accountNumber())));
        }
        // Somebody who still has the first papers on the screen cannot decide about the new ones.
        assertThatThrownBy(() -> cases.decide(id, first, true, "Rita", "The bank confirmed it", false, false, true)).isInstanceOf(Problem.class).hasMessageContaining("changed since you opened it");
        assertThatThrownBy(() -> cases.correct(id, first, Map.of("REGISTRATION_FORM.phone", "+91 98111 10010"), "Rita", null)).isInstanceOf(Problem.class).hasMessageContaining("changed since you opened it");
        assertThat(post("/api/cases/" + id + "/decision", "{\"run\":\"" + first + "\",\"approve\":true,\"reviewer\":\"Rita\",\"note\":\"Fine\",\"calledVendor\":false,\"tellVendor\":true}")).isEqualTo(409);
        // Neither can a page that was left open during an update and does not say what it shows.
        assertThat(post("/api/cases/" + id + "/decision", "{\"approve\":true,\"reviewer\":\"Rita\",\"note\":\"Fine\",\"calledVendor\":false,\"tellVendor\":true}")).isEqualTo(409);
        assertThat(post("/api/cases/" + id + "/corrections", "{\"fields\":{\"REGISTRATION_FORM.phone\":\"+91 98111 10010\"},\"reviewer\":\"Rita\",\"note\":null}")).isEqualTo(409);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        cases.decide(id, newestRun(id), true, "Rita", "The bank confirmed the new one as well", false, false, true);
        assertThat(status(id)).isEqualTo("APPROVED");
    }

    /** What a person typed belongs to the paper they had in front of them. */
    @Test
    void aCorrectionEndsWithTheNextPaper() {
        Vendor v = TestPacket.unknown(13), other = TestPacket.with(v, "accountNumber", TestPacket.unknown(14).accountNumber());
        UUID id = submitted("a.pdf", TestPacket.draw(v, v, v, ""));
        cases.correct(id, Map.of("REGISTRATION_FORM.accountNumber", v.accountNumber(), "REGISTRATION_FORM.phone", "+91 98111 10011", "GST_CERTIFICATE.legalName", v.legalName()), "Rita", null);
        settle();
        assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "phone")).isEqualTo("+91 98111 10011");
        // A paper of another kind changes nothing about it.
        more(id, "Uploader", "bank.pdf", TestPacket.pages(v, "BANK"));
        assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "phone")).isEqualTo("+91 98111 10011");
        assertThat(cases.findings(id)).extracting(Finding::code).doesNotContain("CHANGED_MEANWHILE", "DOCUMENT_MISMATCH");
        // A new form does. Its own values count, and it is the same for a new run.
        more(id, "Uploader", "form.pdf", TestPacket.pages(other, "FORM", "BANK"));
        for (int i = 0; i < 2; i++) {
            assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "accountNumber")).isEqualTo(other.accountNumber());
            assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "phone")).isEqualTo(v.phone());
            assertThat(cases.findings(id)).extracting(Finding::code).doesNotContain("DOCUMENT_MISMATCH");
            // Compared with what Rita had on the screen, so with the phone number that she had typed.
            assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("CHANGED_MEANWHILE")).singleElement().satisfies(f -> assertThat(f.evidence()).containsExactly(
                    new Evidence("Account number", v.accountNumber() + "  ->  " + other.accountNumber()), new Evidence("Phone", "+91 98111 10011  ->  " + v.phone())));
            cases.rerun(id, "Rita");
            settle();
        }
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'CORRECTIONS_DROPPED'").param("c", id).query(String.class).list()).singleElement().asString().contains("Account number", "Phone");
        assertThat(pipeline.overrides(id)).containsKey("GST_CERTIFICATE.legalName").doesNotContainKey("REGISTRATION_FORM.phone");
    }

    /** Rita could not see the account in the app, so she typed it from the scan. That is what she had the bank confirm. */
    @Test
    void whatAPersonTypedCannotBeSwappedEither() throws Exception {
        Vendor v = TestPacket.unknown(16), other = TestPacket.with(v, "accountNumber", TestPacket.unknown(17).accountNumber());
        UUID id = submitted("scan.pdf", TestPacket.draw(v, v, v, "GOOD"));
        Map<String, String> all = new LinkedHashMap<>();
        TextReader.read("same.pdf", TestPacket.draw(v, v, v, "")).docs().forEach(d -> d.fields().forEach((f, value) -> all.put(d.type() + "." + f, value)));
        all.remove("REGISTRATION_FORM.date");
        cases.correct(id, all, "Rita", null);
        settle();
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        assertThat(codes(id)).doesNotContain("MANUAL_READ_NEEDED", "CHANGED_MEANWHILE");
        more(id, "Uploader", "new.pdf", TestPacket.draw(other, other, other, ""));
        assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("CHANGED_MEANWHILE")).singleElement()
                .satisfies(f -> assertThat(f.evidence()).containsExactly(new Evidence("Account number", v.accountNumber() + "  ->  " + other.accountNumber())));
        // She types the account that the bank confirmed over it. Then nothing is different from what she had checked.
        cases.correct(id, Map.of("REGISTRATION_FORM.accountNumber", v.accountNumber(), "BANK_PROOF.accountNumber", v.accountNumber()), "Rita", null);
        settle();
        assertThat(codes(id)).doesNotContain("CHANGED_MEANWHILE");
    }

    /** A number that was read wrongly, corrected by a person and then read well on a new form was never changed by the vendor. */
    @Test
    void aCorrectedMisreadingIsNotTheVendorsDoing() {
        Vendor v = TestPacket.unknown(18), misread = TestPacket.with(v, "accountNumber", TestPacket.unknown(19).accountNumber());
        UUID id = submitted("a.pdf", TestPacket.draw(misread, misread, misread, ""));
        cases.correct(id, Map.of("REGISTRATION_FORM.accountNumber", v.accountNumber(), "BANK_PROOF.accountNumber", v.accountNumber()), "Rita", null);
        settle();
        more(id, "Uploader", "new.pdf", TestPacket.draw(v, v, v, ""));
        assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "accountNumber")).isEqualTo(v.accountNumber());
        assertThat(codes(id)).doesNotContain("CHANGED_MEANWHILE");
    }

    /** One more file that nobody can read must not hide that the form is another one now. */
    @Test
    void anUnreadableExtraFileDoesNotHideASwap() {
        Vendor v = TestPacket.unknown(20), other = TestPacket.with(v, "accountNumber", TestPacket.unknown(21).accountNumber());
        UUID id = cases.submit(List.of(new Upload("a.pdf", TestPacket.draw(v, v, v, "")), new Upload("scan.pdf", TestPacket.draw(v, v, v, "GOOD"))), null, false, null, "Test").id();
        settle();
        assertThat(codes(id)).contains("MANUAL_READ_NEEDED");
        more(id, "Uploader", "b.pdf", TestPacket.draw(other, other, other, ""));
        cases.correct(id, Map.of("REGISTRATION_FORM.phone", v.phone()), "Rita", null);
        settle();
        assertThat(cases.findings(id)).filteredOn(f -> f.code().equals("CHANGED_MEANWHILE")).singleElement()
                .satisfies(f -> assertThat(f.evidence()).containsExactly(new Evidence("Account number", v.accountNumber() + "  ->  " + other.accountNumber())));
    }

    /** There is no AI here. Before, one typed word was enough, and later scans were passed over without a word. */
    @Test
    void aLaterScanIsNotPassedOver() {
        Vendor v = TestPacket.unknown(15);
        UUID id = submitted("a.pdf", TestPacket.draw(v, v, v, ""));
        cases.correct(id, Map.of("REGISTRATION_FORM.phone", "+91 98111 10012"), "Rita", null);
        settle();
        assertThat(codes(id)).doesNotContain("MANUAL_READ_NEEDED");
        more(id, "Uploader", "scan.pdf", TestPacket.draw(v, v, v, "GOOD"));
        assertThat(codes(id)).contains("MANUAL_READ_NEEDED");
        assertThatThrownBy(() -> cases.decide(id, true, "Rita", "Fine", false, true)).isInstanceOf(Problem.class).hasMessageContaining("unread pages");
        // Once somebody has typed in what is on it, it is not asked for again.
        cases.correct(id, Map.of("REGISTRATION_FORM.phone", "+91 98111 10013"), "Rita", null);
        settle();
        assertThat(codes(id)).doesNotContain("MANUAL_READ_NEEDED");
        more(id, "Uploader", "pan.pdf", TestPacket.pages(v, "PAN"));
        assertThat(codes(id)).doesNotContain("MANUAL_READ_NEEDED");
        assertThat(cases.packet(id).get(DocType.REGISTRATION_FORM, "phone")).isEqualTo("+91 98111 10013");
    }

    /** Whoever signs as "Rules" would pass a decision off as an automatic one. */
    @Test
    void nobodyCanSignAsTheProgram() {
        UUID id = submitted("a.pdf", TestPacket.draw(TestPacket.unknown(8), TestPacket.unknown(8), TestPacket.unknown(8), ""));
        for (String name : List.of("Rules", " system ", "VENDOR", "Uploader")) assertThatThrownBy(() -> cases.decide(id, true, name, "Fine", false, true)).isInstanceOf(Problem.class).hasMessageContaining("your own name");
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
    }

    /** A form with an old bank account that waited for days would silently bring that account back. */
    @Test
    void anOldRequestDoesNotUndoANewerOne() {
        Vendor before = World.existing(4), phone = TestPacket.with(before, "phone", "+91 98111 10002"), bank = TestPacket.with(before, "accountNumber", TestPacket.unknown(3).accountNumber());
        UUID older = submitted("phone.pdf", TestPacket.draw(phone, before, before, "")), newer = submitted("bank.pdf", TestPacket.draw(bank, before, before, ""));
        assertThat(codes(older)).contains("VENDOR_DETAILS_CHANGED").doesNotContain("BANK_DETAILS_CHANGED");
        assertThat(codes(newer)).contains("BANK_DETAILS_CHANGED");
        cases.decide(newer, true, "Rita", "Called them", true, true);
        assertThatThrownBy(() -> cases.decide(older, true, "Rita", "Only a phone number", false, true)).isInstanceOf(Problem.class).hasMessageContaining("records have changed");
        assertThat(db.sql("select account_number from vendors where pan = :p").param("p", before.pan()).query(String.class).single()).isEqualTo(bank.accountNumber());
    }

    @Test
    void ofManyDecisionsAtTheSameMomentOneCounts() throws Exception {
        Vendor v = TestPacket.unknown(2);
        UUID id = submitted("a.pdf", TestPacket.draw(v, v, v, ""));
        AtomicInteger done = new AtomicInteger(), refused = new AtomicInteger();
        CyclicBarrier together = new CyclicBarrier(8);
        List<Thread> people = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            boolean yes = i % 2 == 0;
            people.add(Thread.ofPlatform().start(() -> {
                try {
                    together.await();
                    cases.decide(id, yes, "Person", "My decision", false, true);
                    done.incrementAndGet();
                } catch (Problem e) {
                    refused.incrementAndGet();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            }));
        }
        for (Thread t : people) t.join();
        assertThat(done.get()).isEqualTo(1);
        assertThat(refused.get()).isEqualTo(7);
        assertThat(mails(id)).hasSize(2);
        assertThat(db.sql("select count(*) from vendors where pan = :p").param("p", v.pan()).query(Long.class).single()).isEqualTo(status(id).equals("APPROVED") ? 1 : 0);
    }

    /** As if the power went off between the approval and the email. The vendor must not be in the list then, or the next run would call them a duplicate. */
    @Test
    void aDecisionIsSavedAsAWholeOrNotAtAll() {
        db.sql("create or replace function no_mail() returns trigger language plpgsql as $$ begin raise exception 'no power'; end $$").update();
        db.sql("create trigger no_mail before insert on emails for each row execute function no_mail()").update();
        UUID id;
        try {
            id = submitted("a.pdf", PacketFactory.build(Scenario.CLEAN, 3));
            assertThat(status(id)).isEqualTo("FAILED:REVIEWER");
            assertThat(db.sql("select count(*) from vendors where source_case_id = :c").param("c", id).query(Long.class).single()).isZero();
            assertThat(db.sql("select error from runs where case_id = :c").param("c", id).query(String.class).single()).isEqualTo("Something could not be saved in the database");
        } finally {
            db.sql("drop trigger no_mail on emails").update();
        }
        cases.rerun(id, "Rita");
        settle();
        assertThat(status(id)).isEqualTo("APPROVED");
        assertThat(mails(id)).containsExactly("APPROVED");
    }

    /** A file that ends the program would do that after every start, and then nobody could use the website any more. */
    @Test
    void aCaseThatStopsTheServerAgainAndAgainIsLeftToAPerson() {
        UUID bad = submitted("bad.pdf", PacketFactory.build(Scenario.CLEAN, 5)), cut = submitted("cut.pdf", PacketFactory.build(Scenario.CLEAN, 6));
        db.sql("delete from vendors where source_case_id is not null").update();
        db.sql("update cases set status = 'PROCESSING', owner = null").update();
        db.sql("update runs set status = 'RUNNING', finished_at = null, decision = null, interrupted = case when case_id = :b then 2 else 0 end").param("b", bad).update();
        pipeline.resume();
        settle();
        assertThat(status(bad)).isEqualTo("FAILED:REVIEWER");
        assertThat(db.sql("select error from runs where case_id = :c").param("c", bad).query(String.class).single()).contains("stopped 3 times");
        assertThat(status(cut)).as("it was only cut off once").isEqualTo("APPROVED");
        // A person can still try it.
        cases.rerun(bad, "Rita");
        settle();
        assertThat(status(bad)).isEqualTo("APPROVED");
    }

    /** Somebody pressed "Reset demo data" in the moment in which a case was saved. Each waited for the other, until the database stopped one of the two. */
    @Test
    void aResetLetsOthersFinishFirst() throws Exception {
        UUID id = submitted("a.pdf", PacketFactory.build(Scenario.CLEAN, 7));
        CountDownLatch saving = new CountDownLatch(1);
        CompletableFuture<Integer> other = CompletableFuture.supplyAsync(() -> tx.execute(t -> {
            db.sql("select status from runs where case_id = :c for update").param("c", id).query(String.class).single();
            saving.countDown();
            db.sql("select 1 from pg_sleep(0.7)").query(Integer.class).single();
            return db.sql("update run_stages set summary = 'saved' where run_id in (select id from runs where case_id = :c)").param("c", id).update();
        }));
        saving.await();
        demo.reset();
        assertThat(other.get(10, TimeUnit.SECONDS)).as("one row for each step").isEqualTo(9);
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isZero();

        submitted("b.pdf", PacketFactory.build(Scenario.CLEAN, 7));
        db.sql("update runs set status = 'QUEUED'").update();
        assertThat(demo.resetWhenIdle()).as("a case is being worked on").isFalse();
        db.sql("update runs set status = 'DONE'").update();
        db.sql("insert into uploads (id, status) values (:u, 'SORTING')").param("u", UUID.randomUUID()).update();
        assertThat(demo.resetWhenIdle()).as("an upload is being sorted").isFalse();
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isEqualTo(1);
        db.sql("delete from uploads").update();
        assertThat(demo.resetWhenIdle()).isTrue();
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isZero();
    }

    /** Somebody could press "Run again" a thousand times. That filled the vendor's mailbox and used up the emails of the day. */
    @Test
    void checkingAgainDoesNotRepeatAnEmail() {
        Vendor v = TestPacket.unknown(20);
        UUID asked = submitted("a.pdf", PacketFactory.build(Scenario.UNSIGNED, 4)), review = submitted("b.pdf", TestPacket.draw(v, v, v, ""));
        for (int i = 0; i < 3; i++) {
            for (UUID id : List.of(asked, review)) cases.rerun(id, "Rita");
            settle();
            // As soon as the copy is in our own inbox.
            db.sql("update emails set status = 'SENT'").update();
        }
        assertThat(mails(asked)).containsExactly("INFO_NEEDED");
        assertThat(mails(review)).containsExactly("UNDER_REVIEW");
        assertThat(db.sql("select detail from audit_log where case_id = :c and action = 'EMAIL_NOT_REPEATED'").param("c", asked).query(String.class).list()).hasSize(3)
                .allMatch(d -> d.startsWith("The vendor already has this email, so it was not sent again: We need something from you"));
        // Whoever has sent something new gets an answer, also when it is the same one.
        more(asked, "Vendor", "again.pdf", TestPacket.pages(World.fresh(Scenario.UNSIGNED, 4), "GST"));
        assertThat(mails(asked)).containsExactly("INFO_NEEDED", "INFO_NEEDED");
        // A reminder came in between, so what is missing is said once more, and the reminders start again.
        db.sql("update emails set created_at = created_at - interval '4 hours'").update();
        assertThat(reminders.sendDue()).isEqualTo(1);
        for (int i = 0; i < 2; i++) {
            cases.rerun(asked, "Rita");
            settle();
        }
        assertThat(mails(asked)).containsExactly("INFO_NEEDED", "INFO_NEEDED", "REMINDER", "INFO_NEEDED");
    }

    // ------------------------------------------------------------------ uploads

    /** The connection broke off before the answer came, so the website sends the same part once more. */
    @Test
    void theSamePartOfAnUploadCountsOnce() {
        UUID batch = UUID.randomUUID();
        List<Upload> part = List.of(new Upload("a.pdf", PacketFactory.build(Scenario.CLEAN, 1)), new Upload("b.pdf", PacketFactory.build(Scenario.CLEAN, 2)));
        for (int i = 0; i < 2; i++) assertThat(intake.add(batch, part, null, false)).isEmpty();
        assertThat(db.sql("select count(*) from upload_files where upload_id = :b").param("b", batch).query(Long.class).single()).isEqualTo(2);
        intake.start(batch);
        intake.start(batch);
        TestDb.waitFor("the sorting", 60, () -> db.sql("select status from uploads where id = :b").param("b", batch).query(String.class).single().equals("DONE"));
        settle();
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isEqualTo(2);
        assertThatThrownBy(() -> intake.add(batch, part, null, false)).isInstanceOf(Problem.class).hasMessageContaining("already being processed");
    }

    @Test
    void thereIsAnEndToTheNumberOfFiles() throws Exception {
        assertThatThrownBy(() -> intake.add(UUID.randomUUID(), Collections.nCopies(1001, new Upload("a.pdf", new byte[1])), null, false)).isInstanceOf(Problem.class).hasMessageContaining("up to 1000 files");
        List<Upload> many = new ArrayList<>();
        for (int i = 0; i < 61; i++) many.add(new Upload(i + ".pdf", ToPdfTest.textPdf("page " + i)));
        assertThatThrownBy(() -> cases.submit(many, null, false, null, "Test")).isInstanceOf(Problem.class).hasMessageContaining("up to 60 files");
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isZero();
    }

    /** Like Neon, which says in this setting how much fits into its database. Only for the transaction that it is called in. */
    private void roomFor(String most) {
        db.sql("select set_config('neon.max_cluster_size', :m, true)").param("m", most).query(String.class).single();
    }

    /** A free online database takes 1 GB and then refuses everything. So new files stop a little earlier, and people can finish what is there. */
    @Test
    void newFilesAreRefusedBeforeTheDatabaseIsFull() {
        Vendor v = TestPacket.unknown(13);
        UUID id = submitted("a.pdf", TestPacket.draw(v, v, v, ""));
        byte[] pdf = PacketFactory.build(Scenario.CLEAN, 4);
        List<Upload> file = List.of(new Upload("b.pdf", pdf));
        tx.executeWithoutResult(t -> {
            roomFor("1MB");
            assertThatThrownBy(() -> cases.submit(file, null, false, null, "Test")).isInstanceOf(Problem.class).hasMessageContaining("almost full");
            assertThatThrownBy(() -> cases.resubmit(id, file, "Uploader")).isInstanceOf(Problem.class).hasMessageContaining("almost full");
            assertThatThrownBy(() -> intake.add(UUID.randomUUID(), file, null, false)).isInstanceOf(Problem.class).hasMessageContaining("almost full");
            for (String url : List.of("/api/cases", "/api/uploads/" + UUID.randomUUID() + "/files")) {
                assertThat(web.post().uri(url).multipart().file(new MockMultipartFile("files", "b.pdf", "application/pdf", pdf))).as(url).hasStatus(507).bodyText().contains("almost full");
            }
            cases.decide(id, true, "Rita", "Checked", false, true);
        });
        assertThat(status(id)).isEqualTo("APPROVED");
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isEqualTo(1);
        // Enough room, no end at all, or something that nobody understands
        for (String most : List.of("100GB", "900 TB", "-1", "0", "1024", "a lot", "")) {
            tx.executeWithoutResult(t -> {
                roomFor(most);
                assertThat(intake.add(UUID.randomUUID(), file, null, false)).as(most).isEmpty();
            });
        }
    }

    /** Somebody who sends a file then hears what is wrong, and nothing is saved in part. */
    @Test
    void aFullDatabaseIsSaidInWords() {
        db.sql("create or replace function no_room() returns trigger language plpgsql as $$ begin raise exception 'could not extend file' using errcode = 'disk_full'; end $$").update();
        db.sql("create trigger no_room before insert on case_files for each row execute function no_room()").update();
        try {
            assertThat(web.post().uri("/api/cases").multipart().file(new MockMultipartFile("files", "a.pdf", "application/pdf", PacketFactory.build(Scenario.CLEAN, 4))))
                    .hasStatus(507).bodyText().contains("almost full");
        } finally {
            db.sql("drop trigger no_room on case_files").update();
        }
        assertThat(db.sql("select count(*) from cases").query(Long.class).single()).isZero();
    }

    // ----------------------------------------------------------------- requests

    private int post(String url, String body) {
        return web.post().uri(URI.create(url)).contentType(MediaType.APPLICATION_JSON).content(body).exchange().getResponse().getStatus();
    }

    private int get(String url) {
        return web.get().uri(URI.create(url)).exchange().getResponse().getStatus();
    }

    /** Whatever somebody sends by hand, it is refused in words. "Something went wrong on our side" is only for our own mistakes. */
    @Test
    void brokenRequestsAreRefusedAndNeverAnError() {
        UUID id = submitted("a.pdf", TestPacket.draw(TestPacket.unknown(4), TestPacket.unknown(4), TestPacket.unknown(4), ""));
        String c = "/api/cases/" + id;
        List<String> wrong = new ArrayList<>();
        for (String url : List.of(c + "/decision", c + "/corrections", c + "/rerun", c + "/split", "/api/admin/reset")) {
            for (String body : List.of("", "{", "null", "[]", "7", "\"x\"", "{\"approve\":\"maybe\"}", "{\"fields\":7}", "{\"fields\":{\"REGISTRATION_FORM.pan\":{}}}", "{\"fields\":{\"nonsense\":\"x\"}}", "{\"reviewer\":null}", "{\"pin\":\"\"}")) {
                int s = post(url, body);
                if (s < 400 || s >= 500) wrong.add(s + " " + url + " " + body);
            }
        }
        for (String url : List.of("/api/cases?q=%00", "/api/cases?q=%25", "/api/cases?page=2147483647&size=100", "/api/cases?page=-1", "/api/cases?page=x", "/api/cases?status=NOTHING", "/api/cases?batch=1", "/api/vendors?q=%00%5C", "/api/vendors?q=%ED%A0%80",
                "/api/mailboxes?q=%00", "/api/mailboxes/messages?address=%00&q=%00", "/api/cases/1", "/api/cases/" + UUID.randomUUID(), c + "/original?q=%00", "/api/files/x", "/api/files/" + UUID.randomUUID() + "/page/99999999999", "/api/respond/%00",
                "/api/vendors/9999999/history", "/api/samples/NOTHING/pdf", "/api/samples/CLEAN/pdf?variant=-7", "/error", "/api/nowhere")) {
            int s = get(url);
            if (s >= 500) wrong.add(s + " " + url);
        }
        assertThat(wrong).isEmpty();
        assertThat(web.post().uri("/api/cases").exchange().getResponse().getStatus()).isBetween(400, 499);
        assertThat(web.post().uri("/api/cases").multipart().file(new MockMultipartFile("files", "../../a\u0000b\".pdf", "application/pdf", PacketFactory.build(Scenario.CLEAN, 8))).exchange()).hasStatusOk();
        assertThat(db.sql("select file_name from case_files where case_id <> :c").param("c", id).query(String.class).single()).isEqualTo("a_b_.pdf");
        assertThat(web.post().uri("/api/uploads/" + UUID.randomUUID() + "/files").multipart().file(new MockMultipartFile("files", "a.pdf", "application/pdf", new byte[9])).param("folders", "{nonsense").exchange()).hasStatus(400);
        settle();
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
    }

    /** The signs % and _ stand for "anything" in a database, but not for somebody who looks for them. */
    @Test
    void aSearchLooksForWhatWasTyped() throws Exception {
        assertThat(json.readTree(web.get().uri(URI.create("/api/vendors?q=%25")).exchange().getResponse().getContentAsString())).isEmpty();
        assertThat(json.readTree(web.get().uri(URI.create("/api/vendors?q=_")).exchange().getResponse().getContentAsString())).isEmpty();
        assertThat(json.readTree(web.get().uri(URI.create("/api/vendors")).exchange().getResponse().getContentAsString())).isNotEmpty();
    }

    @Test
    void whatPeopleTypeHasAnEnd() throws Exception {
        UUID id = submitted("a.pdf", TestPacket.draw(TestPacket.unknown(5), TestPacket.unknown(5), TestPacket.unknown(5), ""));
        assertThatThrownBy(() -> cases.decide(id, false, "x".repeat(101), "No", false, true)).isInstanceOf(Problem.class).hasMessageContaining("up to 100 letters");
        assertThatThrownBy(() -> cases.decide(id, false, "Rita", "x".repeat(2001), false, true)).isInstanceOf(Problem.class).hasMessageContaining("up to 2000 letters");
        assertThatThrownBy(() -> cases.correct(id, Map.of("REGISTRATION_FORM.legalName", "x".repeat(501)), "Rita", null)).isInstanceOf(Problem.class).hasMessageContaining("up to 500 letters");
        // The longest names that can be typed, with a sign in them that the database cannot hold. The report still gets done.
        cases.correct(id, Map.of("REGISTRATION_FORM.legalName", "W".repeat(500), "REGISTRATION_FORM.address", "1\u0000, " + "W".repeat(490)), "R".repeat(100), "n".repeat(2000));
        settle();
        long begun = System.nanoTime();
        assertThat(web.get().uri("/api/cases/" + id + "/report.pdf").exchange()).hasStatusOk();
        assertThat(System.nanoTime() - begun).isLessThan(20_000_000_000L);
        assertThat(Names.sameAddress("a, ".repeat(40_000), "a, ".repeat(40_000) + "Maharashtra", "Maharashtra", null)).isTrue();
    }

    /** Another website that is open in the same browser could otherwise press the buttons of this one. */
    @Test
    void otherWebsitesCannotPressButtons() throws Exception {
        UUID id = submitted("a.pdf", TestPacket.draw(TestPacket.unknown(6), TestPacket.unknown(6), TestPacket.unknown(6), ""));
        String no = json.writeValueAsString(Map.of("run", newestRun(id), "approve", false, "reviewer", "Eve", "note", "no", "calledVendor", false, "tellVendor", true));
        assertThat(web.post().uri("/api/cases/" + id + "/decision").header("Sec-Fetch-Site", "cross-site").contentType(MediaType.APPLICATION_JSON).content(no).exchange()).hasStatus(403);
        assertThat(status(id)).isEqualTo("PENDING:REVIEWER");
        assertThat(web.get().uri("/api/cases/" + id).header("Sec-Fetch-Site", "cross-site").exchange()).hasStatusOk()
                .headers().hasValue("X-Content-Type-Options", "nosniff").hasValue("Referrer-Policy", "no-referrer");
        assertThat(web.post().uri("/api/cases/" + id + "/decision").header("Sec-Fetch-Site", "same-origin").contentType(MediaType.APPLICATION_JSON).content(no).exchange()).hasStatusOk();
        assertThat(status(id)).isEqualTo("REJECTED");
    }

    @Test
    void thePinCannotBeGuessed() {
        for (int i = 0; i < 5; i++) assertThat(post("/api/admin/reset", "{\"pin\":\"" + (1000 + i) + "\"}")).isEqualTo(403);
        assertThat(post("/api/admin/reset", "{\"pin\":\"1005\"}")).isEqualTo(429);
        assertThat(post("/api/admin/reset", "{\"pin\":\"4321\"}")).as("not even the right one, or a guess would show it").isEqualTo(429);
    }

    @Test
    void aMistypedAddressShowsThePageThatSaysSo() throws Exception {
        var page = web.get().uri("/casse/1").accept(MediaType.TEXT_HTML).exchange();
        assertThat(page).hasStatus(404).hasForwardedUrl("/index.html");
        var api = web.get().uri("/api/nowhere").accept(MediaType.TEXT_HTML).exchange();
        assertThat(api).hasStatus(404);
        assertThat(api.getResponse().getContentAsString(StandardCharsets.UTF_8)).contains("Nothing was found at this address");
        // Also for somebody who only accepts web pages
        assertThat(web.get().uri("/api/cases/" + UUID.randomUUID()).accept(MediaType.TEXT_HTML).exchange()).hasStatus(404);
        assertThat(web.get().uri("/api/stats").accept(MediaType.TEXT_HTML).exchange()).hasStatus(406);
    }
}
