package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.MailService;
import com.vendorgate.cases.MailService.Message;
import com.vendorgate.config.AppProperties;
import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Original;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.ReferenceData.InUpload;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Any detail can be missing, on the papers and in our records. The page of a case then once said "null  ->  Kiranext Traders". */
class EmptyValuesTest {
    private static final RuleEngine RULES = new RuleEngine();
    /** An email is only written here, so nothing that would send or save it is needed. */
    private static final MailService MAIL = new MailService(new AppProperties("", "http://localhost:8080", "", 1, 15, 25, null, null, null), null, null);
    private static final Pattern NULL = Pattern.compile("\\bnull\\b");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);
    private static final List<String> FIELDS = List.of("legalName", "tradeName", "entityType", "pan", "gstin", "state", "address", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc",
            "country", "taxNumber", "bankCode");
    private static final String PAN = "ZZZCZ1000A", GSTIN = gstin(PAN);
    private static final Vendor INDIAN = Vendor.indian(1L, "V-1", "Zyvora Ceramics Private Limited", "Zyvora Tiles", "Private Limited", PAN, GSTIN, "Maharashtra", "690, Sample Industrial Estate, Pune - 411001", "Asha Testwala",
            "accounts@zyvoraceramics.example", "+91 98200 12345", "HDFC Bank", "Zyvora Ceramics Private Limited", "990010000019", "HDFC0000123");
    private static final Vendor OTHER_INDIAN = Vendor.indian(2L, "V-2", "Kiranext Traders LLP", "Kiranext", "LLP", "ZZZFK2000B", gstin("ZZZFK2000B"), "Karnataka", "12, Testing Road, Bengaluru - 560001", "Rohan Samplekar",
            "office@kiranext.example", "+91 98111 54321", "ICICI Bank", "Kiranext Traders LLP", "990010000027", "ICIC0000456");
    private static final Vendor GERMAN = new Vendor(3L, "V-3", "Lindquell Technik GmbH", "Lindquell", "GmbH", null, null, "Berlin", "Musterweg 20, 00124 Musterstadt", "Anke Testhoff", "einkauf@lindquell-technik.example",
            "+49 30 23125177", "Musterbank", "Lindquell Technik GmbH", "DE89370400440532013000", null, "Germany", "DE136695976", "COBADEFFXXX");
    private static final Vendor OTHER_GERMAN = new Vendor(4L, "V-4", "Bergfalter Verpackungen GmbH", "Bergfalter", "GmbH", null, null, "Hamburg", "Beispielallee 4, 00200 Beispielstadt", "Jan Probe", "info@bergfalter.example",
            "+49 40 23125188", "Probebank", "Bergfalter Verpackungen GmbH", "DE75512108001245126199", null, "Germany", "DE811907980", "DEUTDEFF500");

    private static String gstin(String pan) {
        return "27" + pan + "1Z" + TaxIds.checkChar("27" + pan + "1Z");
    }

    private static Vendor without(Vendor v, String field) {
        try {
            var parts = Vendor.class.getRecordComponents();
            Object[] values = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) values[i] = parts[i].getName().equals(field) ? null : parts[i].getAccessor().invoke(v);
            return Vendor.class.getDeclaredConstructor(Arrays.stream(parts).map(c -> (Class<?>) c.getType()).toArray(Class<?>[]::new)).newInstance(values);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** @param only the details that this kind of paper shows, or none for all of them */
    private static DocRead paper(DocType type, int page, Vendor v, Map<String, String> change, String... only) {
        Map<String, String> fields = new LinkedHashMap<>();
        for (String f : only.length == 0 ? FIELDS : List.of(only)) {
            String value = change.containsKey(f) ? change.get(f) : RuleEngine.onFile(v, f);
            if (value != null) fields.put(f, value);
        }
        if (type == REGISTRATION_FORM) for (String f : List.of("signed", "stamped", "declaration")) fields.put(f, "yes");
        return new DocRead(type, "a.pdf", page, fields, "good", null, "AI");
    }

    /** @param everywhere the same change on all papers, and not only on the form */
    private static Packet packet(Vendor v, Map<String, String> change, boolean everywhere) {
        Map<String, String> others = everywhere ? change : Map.of();
        List<DocRead> docs = new ArrayList<>(List.of(paper(REGISTRATION_FORM, 1, v, change)));
        if (v.pan() != null) docs.addAll(List.of(paper(GST_CERTIFICATE, 2, v, others, "legalName", "tradeName", "gstin", "state", "address"), paper(PAN_CARD, 3, v, others, "legalName", "pan"),
                paper(BANK_PROOF, 4, v, others, "bankName", "accountHolder", "accountNumber", "ifsc")));
        else docs.addAll(List.of(paper(TAX_DOCUMENT, 2, v, others, "legalName", "address", "country", "taxNumber"), paper(BANK_PROOF, 3, v, others, "bankName", "accountHolder", "accountNumber", "bankCode")));
        return new Packet(new ReadResult(docs, List.of(), List.of(), List.of(), "AI"), Map.of());
    }

    /** Every question gets the same answer: this vendor, as one we work with or one who has applied, and somebody else who shares something with it. */
    private static ReferenceData records(Vendor v, boolean known, Vendor other) {
        return (ReferenceData) Proxy.newProxyInstance(ReferenceData.class.getClassLoader(), new Class<?>[] {ReferenceData.class}, (self, method, args) -> switch (method.getName()) {
            case "known", "vendorByPan", "vendorByTaxNumber" -> known ? Optional.of(v) : Optional.empty();
            case "applicant", "applicantByTaxNumber", "anyRecord" -> Optional.of(v);
            case "vendorsByAccount", "vendorsByContact" -> List.of(other);
            case "vendorNamedLike" -> Optional.of(other);
            case "taxRecord", "taxRecordAbroad" -> Optional.of(new TaxRecord(other.gstin(), other.pan(), other.legalName(), other.tradeName(), "Karnataka", "ACTIVE"));
            case "bankRecord", "bankRecordAbroad" -> Optional.of(new BankRecord(other.ifsc(), "990010000027", other.legalName(), other.bankName()));
            default -> method.getReturnType() == Optional.class ? Optional.empty() : List.of();
        });
    }

    @Test
    void noTextSaysNull() {
        TreeSet<String> wrong = new TreeSet<>();
        // The database only insists on the legal name.
        List<String> notRecorded = Stream.concat(Stream.of("nothing"), FIELDS.stream().filter(f -> !f.equals("legalName"))).toList();
        int[] cases = {0};
        for (List<Vendor> pair : List.of(List.of(INDIAN, OTHER_INDIAN), List.of(GERMAN, OTHER_GERMAN))) {
            Vendor us = pair.getFirst(), them = pair.getLast();
            List<Map<String, String>> changes = new ArrayList<>(List.of(Map.of()));
            for (String f : FIELDS) {
                Map<String, String> left = new LinkedHashMap<>();
                left.put(f, null);
                changes.add(left);
                if (RuleEngine.onFile(them, f) != null) changes.add(Map.of(f, RuleEngine.onFile(them, f)));
            }
            for (Map<String, String> change : changes) for (boolean everywhere : new boolean[] {false, true}) for (String missing : notRecorded) for (boolean known : new boolean[] {true, false}) {
                // What one paper leaves out matters together with the same detail in our record, and an account together with its bank code.
                if (!change.isEmpty() && !change.containsKey(missing) && !List.of("nothing", "tradeName", "ifsc", "bankCode").contains(missing)) continue;
                Packet p = packet(us, change, everywhere);
                // Everything else that the two records say differs, so that every detail is compared.
                for (Vendor onFile : List.of(without(us, missing), without(them, missing))) {
                    cases[0]++;
                    List<Finding> found = Stream.of(RULES.reading(p), RULES.completeness(p), RULES.format(p, TODAY), RULES.crossCheck(p), RULES.fraud(p, List.of(new Listed(onFile, "FRAUD", missing.equals("nothing") ? "Did not pay" : null, TODAY)), Map.of()),
                            RULES.database(p, records(onFile, known, without(them, missing)), List.of(), List.of(new InUpload("VO-2026-0001", null)))).flatMap(List::stream).toList();
                    found.forEach(f -> look(f.code(), texts(f), wrong));
                    for (Sheet.Doc d : Sheet.of(p, found, onFile)) {
                        look("Details of " + d.key(), Stream.of(d.title()), wrong);
                        for (Sheet.Box b : d.boxes()) look("Detail " + b.key(), Stream.concat(Stream.of(b.label(), Objects.toString(b.printed(), ""), Objects.toString(b.english(), ""), Objects.toString(b.value(), "")), b.notes().stream()), wrong);
                    }
                    Decision rules = RULES.decide(found);
                    look("Reason", Stream.of(rules.summary()), wrong);
                    for (Decision d : List.of(rules, new Decision(Status.APPROVED, null, ""), new Decision(Status.REJECTED, null, ""))) {
                        Message m = MAIL.compose("VO-2026-0002", "token", p.about("legalName"), p.get(REGISTRATION_FORM, "email"), known ? onFile : null, known ? null : new Original(onFile, "applicant_records", "PAN"), d, found, null);
                        look("Email " + m.kind(), Stream.of(m.subject(), m.body()), wrong);
                    }
                }
            }
        }
        assertThat(cases[0]).isGreaterThan(1000);
        assertThat(wrong).isEmpty();
    }

    private static void look(String where, Stream<String> texts, Set<String> wrong) {
        texts.filter(t -> NULL.matcher(t).find()).forEach(t -> wrong.add(where + ": " + t));
    }

    /** A value that is really missing is fine, the page shows it as blank. */
    private static Stream<String> texts(Finding f) {
        return Stream.concat(Stream.of(f.title(), f.explanation(), Objects.toString(f.vendorMessage(), "")),
                f.evidence().stream().flatMap(e -> Stream.of(e.source(), Objects.toString(e.value(), ""), Objects.toString(e.listed(), ""), Objects.toString(e.note(), ""))));
    }

    @Test
    void whatOurRecordDoesNotHaveIsCalledNotRecorded() {
        Finding known = only(RULES.database(packet(INDIAN, Map.of(), false), records(without(INDIAN, "tradeName"), true, OTHER_INDIAN), List.of()), "VENDOR_DETAILS_CHANGED");
        assertThat(known.evidence()).singleElement().satisfies(e -> assertThat(e.source() + ": " + e.value()).isEqualTo("Trading name: Not recorded  ->  Zyvora Tiles"));
        Finding applied = only(RULES.database(packet(INDIAN, Map.of(), false), records(without(INDIAN, "tradeName"), false, OTHER_INDIAN), List.of()), "ORIGINAL_DIFFERS");
        assertThat(applied.evidence()).isEqualTo(known.evidence());

        Map<String, String> account = new LinkedHashMap<>(Map.of("accountNumber", OTHER_INDIAN.accountNumber()));
        account.put("ifsc", null);
        Finding bank = only(RULES.database(packet(INDIAN, account, true), records(INDIAN, true, OTHER_INDIAN), List.of()), "BANK_DETAILS_CHANGED");
        assertThat(bank.evidence().stream().map(e -> e.source() + ": " + e.value())).contains("Account on file: 990010000019 / HDFC0000123", "Account requested: 990010000027");
    }

    private static Finding only(List<Finding> all, String code) {
        return all.stream().filter(f -> f.code().equals(code)).reduce((a, b) -> { throw new AssertionError("twice: " + code); }).orElseThrow(() -> new AssertionError(code + " is not in " + all));
    }
}
