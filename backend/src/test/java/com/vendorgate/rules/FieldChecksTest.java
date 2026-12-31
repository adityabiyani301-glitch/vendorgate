package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Slip;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** One right form, and one change at a time. Nothing here needs a database: this is what is left for a business nobody knows. */
class FieldChecksTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);
    private static final RuleEngine RULES = new RuleEngine();
    private static final String PAN = "ZZZCZ1000A", GSTIN = "27" + PAN + "1Z" + TaxIds.checkChar("27" + PAN + "1Z");

    private static Map<String, String> indian() {
        Map<String, String> f = new LinkedHashMap<>(Map.of("legalName", "Zyvora Ceramics Private Limited", "entityType", "Private Limited", "address", "690, Sample Industrial Estate, Pune - 411001",
                "state", "Maharashtra", "pan", PAN, "gstin", GSTIN, "contactName", "Asha Testwala", "email", "accounts@zyvoraceramics.example", "phone", "+91 98200 12345", "requestType", "New vendor"));
        f.putAll(Map.of("bankName", "HDFC Bank", "accountHolder", "Zyvora Ceramics Private Limited", "accountNumber", "990010000019", "ifsc", "HDFC0000123", "signed", "yes", "stamped", "yes", "declaration", "yes", "date", "15 December 2026"));
        return f;
    }

    private static Map<String, String> german() {
        Map<String, String> f = new LinkedHashMap<>(Map.of("legalName", "Lindquell Technik GmbH", "entityType", "GmbH", "address", "Musterweg 20, 00124 Musterstadt", "country", "Deutschland", "taxNumber", "DE136695976",
                "contactName", "Anke Testhoff", "email", "einkauf@lindquell-technik.example", "phone", "+49 30 23125177"));
        f.putAll(Map.of("bankName", "Musterbank", "accountHolder", "Lindquell Technik GmbH", "accountNumber", "DE89370400440532013000", "bankCode", "COBADEFFXXX", "signed", "yes", "declaration", "yes", "date", "14.12.2026"));
        return f;
    }

    private static DocRead doc(DocType t, int page, Map<String, String> fields) {
        return new DocRead(t, "a.pdf", page, fields, "good", null, "PDF text");
    }

    private static Map<String, String> pick(Map<String, String> all, String... names) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String n : names) if (all.containsKey(n)) out.put(n, all.get(n));
        return out;
    }

    /** All papers show the right details, and the form shows the changed ones. */
    private static Packet packet(Map<String, String> right, Map<String, String> change, List<Look> looks) {
        Map<String, String> form = new LinkedHashMap<>(right);
        change.forEach((k, v) -> { if (v == null) form.remove(k); else form.put(k, v); });
        List<DocRead> docs = new ArrayList<>(List.of(doc(REGISTRATION_FORM, 1, form)));
        if (right.containsKey("pan")) {
            docs.add(doc(GST_CERTIFICATE, 2, pick(right, "legalName", "gstin", "address", "state", "entityType")));
            docs.add(doc(PAN_CARD, 3, pick(right, "legalName", "pan")));
        } else docs.add(doc(TAX_DOCUMENT, 2, pick(right, "legalName", "taxNumber", "address", "country")));
        docs.add(doc(BANK_PROOF, 4, pick(right, "accountHolder", "accountNumber", "ifsc", "bankCode", "bankName")));
        return new Packet(new ReadResult(docs, List.of(), List.of(), List.of(), "test", looks), Map.of());
    }

    private static List<Finding> check(Packet p) {
        List<Finding> out = new ArrayList<>(RULES.completeness(p));
        out.addAll(RULES.format(p, TODAY));
        out.addAll(RULES.crossCheck(p));
        return out;
    }

    private static List<Finding> india(String... change) {
        Map<String, String> c = new LinkedHashMap<>();
        for (int i = 0; i < change.length; i += 2) c.put(change[i], change[i + 1]);
        return check(packet(indian(), c, List.of()));
    }

    private static List<Finding> germany(String... change) {
        Map<String, String> c = new LinkedHashMap<>();
        for (int i = 0; i < change.length; i += 2) c.put(change[i], change[i + 1]);
        return check(packet(german(), c, List.of()));
    }

    private static List<String> problems(List<Finding> all) {
        return all.stream().filter(f -> f.outcome() != Outcome.PASS && !List.of("FOREIGN_BUSINESS", "NO_STAMP").contains(f.code())).map(Finding::code).toList();
    }

    private static String why(List<Finding> all, String code) {
        return all.stream().filter(f -> f.code().equals(code)).map(f -> f.title() + ". " + f.explanation() + " " + f.evidence()).findFirst().orElse("nothing of " + problems(all));
    }

    @Test
    void aRightFormHasNoProblems() {
        assertThat(problems(india())).isEmpty();
        assertThat(problems(germany())).isEmpty();
        // Written in another way, but right.
        assertThat(problems(india("phone", "09820012345"))).isEmpty();
        assertThat(problems(india("phone", "98200 12345 / 022 2345 6789"))).isEmpty();
        assertThat(problems(india("phone", "020-24441234"))).isEmpty();
        assertThat(problems(india("address", "690, Sample Industrial Estate, Pune 411 001", "state", "MH"))).isEmpty();
        assertThat(problems(india("date", "15/12/2026"))).isEmpty();
        assertThat(problems(india("date", "2026-12-15"))).isEmpty();
        assertThat(problems(india("contactName", "Dr. A. P. Testwala"))).isEmpty();
        assertThat(problems(india("bankName", "HDFC Bank Ltd., Pune Main Branch"))).isEmpty();
        assertThat(problems(india("legalName", "ZYVORA CERAMICS PVT. LTD."))).isEmpty();
        assertThat(problems(germany("phone", "030 23125177"))).isEmpty();
        assertThat(problems(germany("accountNumber", "DE89 3704 0044 0532 0130 00"))).isEmpty();
    }

    @Test
    void whatIsImpossibleIsFoundWithoutAnyRecord() {
        assertThat(why(india("phone", "+91 98200 1234"), "PHONE_FORMAT")).contains("9 digits");
        assertThat(why(india("phone", "accounts@zyvora.example"), "PHONE_FORMAT")).contains("email address");
        assertThat(problems(india("email", "accounts@gmial.com"))).containsExactly("EMAIL_TYPO");
        assertThat(why(india("email", "accounts@gmail.con"), "EMAIL_TYPO")).contains("accounts@gmail.com");
        assertThat(problems(india("email", "accounts@@zyvora.example"))).contains("EMAIL_FORMAT");
        assertThat(problems(india("contactName", "9820012345"))).containsExactly("CONTACT_NAME_ODD");
        assertThat(problems(india("contactName", "Manager"))).containsExactly("CONTACT_NAME_ODD");
        assertThat(problems(india("state", "Westeria"))).contains("STATE_UNKNOWN");
        assertThat(why(india("state", "Pune"), "STATE_UNKNOWN")).contains("city in Maharashtra");
        assertThat(problems(india("address", "690, Sample Industrial Estate, Pune - 41100"))).contains("PIN_CODE_LENGTH");
        assertThat(why(india("address", "690, Sample Industrial Estate, Pune - 560001"), "PIN_OTHER_STATE")).contains("Karnataka");
        assertThat(problems(india("address", "Pune"))).contains("ADDRESS_SHORT");
        assertThat(problems(india("date", "31 November 2026"))).containsExactly("DATE_IMPOSSIBLE");
        assertThat(problems(india("date", "12 December 2062"))).containsExactly("DATE_IN_FUTURE");
        assertThat(problems(india("date", "12 December 2022"))).containsExactly("DATE_OLD");
        assertThat(problems(india("entityType", "Private Limited + Sole Proprietor"))).contains("TWO_BOXES_TICKED");
        assertThat(problems(india("accountNumber", "9820012345"))).contains("ACCOUNT_IS_PHONE");
        assertThat(problems(india("accountNumber", "0000000000"))).containsAnyOf("ACCOUNT_DUMMY", "MISSING_FIELDS", "TAKEN_FROM_DOCUMENTS");
        assertThat(problems(india("accountNumber", "1234567890"))).contains("ACCOUNT_DUMMY");
    }

    /** The user's own words: "some word may be misspelt", "bank number and their number". */
    @Test
    void differencesAndSlipsAreNamedExactly() {
        assertThat(why(india("accountNumber", "990010000079"), "DOCUMENT_MISMATCH")).contains("Digit 11 is 7 on the form and 1 on the");
        assertThat(why(india("accountNumber", "990010000091"), "DOCUMENT_MISMATCH")).containsIgnoringCase("swapped");
        assertThat(why(india("accountNumber", "99001000019"), "DOCUMENT_MISMATCH")).contains("missing on the form");
        assertThat(why(india("ifsc", "HDFCO000123"), "IFSC_FORMAT")).contains("letter O");
        assertThat(why(india("pan", "ZZZCZ1OO0A"), "PAN_FORMAT")).contains("letter O");
        assertThat(why(india("legalName", "Zyvora Ceramics Privte Limited"), "SPELLING")).contains("Privte  ->  Private");
        assertThat(why(india("address", "690, Sample Industrail Estate, Pune - 411001"), "SPELLING")).contains("Industrail  ->  Industrial");
        assertThat(why(india("state", "Maharastra"), "SPELLING")).contains("Maharashtra");
        assertThat(problems(india("state", "Maharastra"))).containsExactly("SPELLING");
    }

    @Test
    void valuesHaveToFitEachOther() {
        assertThat(problems(india("ifsc", "SBIN0000123"))).contains("IFSC_OTHER_BANK", "DOCUMENT_MISMATCH");
        assertThat(problems(india("state", "Karnataka"))).contains("GSTIN_STATE_MISMATCH");
        assertThat(problems(india("legalName", "Zyvora Ceramics LLP"))).contains("NAME_ENTITY_MISMATCH");
        assertThat(problems(india("country", "Germany"))).contains("COUNTRY_TAX_ID");
        assertThat(problems(germany("bankCode", "BNPAFRPPXXX"))).contains("BANK_CODE_OTHER_COUNTRY");
        assertThat(problems(germany("accountNumber", "DE89370400440532013001"))).contains("ACCOUNT_FORMAT");
        assertThat(why(germany("taxNumber", "FR40303265045"), "TAX_NUMBER_FORMAT")).contains("tax number of France");
        assertThat(problems(germany("phone", "+33 1 99 00 12 34"))).containsExactly("PHONE_OTHER_COUNTRY");
    }

    @Test
    void wordsThatSayNothingCountAsEmpty() {
        for (String nothing : List.of("N/A", "n.a.", "xxx", "-", "nil", "not applicable", "TBD", "....")) {
            List<Finding> found = india("contactName", nothing);
            assertThat(problems(found)).as(nothing).contains("MISSING_FIELDS");
        }
    }

    // ------------------------------------------------------- what AI saw in other layouts

    private static Detail seen(String label, String value, String field, String whose, String writing) {
        return new Detail(1, label, null, value, field, whose, writing, new double[] {0.1, 0.1, 0.12, 0.3});
    }

    private static List<Finding> looking(List<Slip> slips, Detail... details) {
        return check(packet(indian(), Map.of(), List.of(new Look("a.pdf", List.of(details), slips, "Gemini"))));
    }

    @Test
    void otherLinesOnTheFormAreCheckedToo() {
        assertThat(problems(looking(List.of(), seen("CIN", "U26900MH2019PTC123456", null, "VENDOR", "clear"), seen("Udyam Registration No.", "UDYAM-MH-01-0001234", null, "VENDOR", "clear"),
                seen("TAN", "PNEZ01234A", null, "VENDOR", "clear"), seen("MICR", "411240002", null, "BANK", "clear"), seen("Tank size", "500", null, "VENDOR", "clear")))).isEmpty();
        assertThat(problems(looking(List.of(), seen("CIN", "U26900MH2019", null, "VENDOR", "clear")))).containsExactly("EXTRA_NUMBER_ODD");
        assertThat(problems(looking(List.of(), seen("MICR code", "41124", null, "BANK", "clear")))).containsExactly("EXTRA_NUMBER_ODD");
        assertThat(problems(looking(List.of(), seen("Valid until", "31.03.2024", null, "DOCUMENT", "clear")))).containsExactly("DOCUMENT_EXPIRED");
        assertThat(problems(looking(List.of(), seen("Valid until", "31.03.2029", null, "DOCUMENT", "clear")))).isEmpty();
        // The customer's numbers are not ours to judge.
        assertThat(problems(looking(List.of(), seen("CIN", "U26900MH2019", null, "CUSTOMER", "clear")))).isEmpty();
    }

    @Test
    void anAccountThatWasWrittenOverGoesToAPerson() {
        List<Finding> found = looking(List.of(), seen("Account number", "990010000019", "accountNumber", "VENDOR", "overwritten"));
        assertThat(problems(found)).containsExactly("WRITTEN_OVER");
        assertThat(found.stream().filter(f -> f.code().equals("WRITTEN_OVER")).findFirst().orElseThrow().outcome()).isEqualTo(Outcome.REVIEW);
        assertThat(looking(List.of(), seen("Contact", "Asha Testwala", "contactName", "VENDOR", "overwritten")).stream().filter(f -> f.code().equals("WRITTEN_OVER")).findFirst().orElseThrow().outcome()).isEqualTo(Outcome.NOTE);
    }

    /** AI also misreads. A slip only counts when the first reading has the same word. */
    @Test
    void aSlipHasToBeInTheText() {
        assertThat(problems(looking(List.of(new Slip(1, "Sampel", "Sample")), seen("Address", "690", "address", "VENDOR", "clear")))).isEmpty();
        List<Finding> found = check(packet(indian(), Map.of("address", "690, Smaple Industrial Estate, Pune - 411001"),
                List.of(new Look("a.pdf", List.of(seen("Address", "690", "address", "VENDOR", "clear")), List.of(new Slip(1, "Smaple", "Sample")), "Gemini"))));
        assertThat(why(found, "SPELLING")).contains("Smaple  ->  Sample");
    }

    @Test
    void anInvoiceIsAddedUp() {
        DocRead invoice = new DocRead(DocType.OTHER, "i.pdf", 1, Map.of("legalName", "Huff-Bryan"), "good", "Invoice", "Gemini");
        for (String[] t : new String[][] {{"196.09 USD", "wrong"}, {"185.10 USD", "right"}, {"1.234,56", "wrong"}}) {
            Look look = new Look("i.pdf", List.of(seen("SUB_TOTAL", "189.21 USD", "subtotal", "DOCUMENT", "clear"), seen("DISCOUNT(2.17%)", "(-) 4.11", "discount", "DOCUMENT", "clear"),
                    seen("TOTAL", t[0], "total", "DOCUMENT", "clear")), List.of(), "Gemini");
            List<Finding> found = check(new Packet(new ReadResult(List.of(invoice), List.of(), List.of(), List.of(), "test", List.of(look)), Map.of()));
            if (t[1].equals("wrong")) assertThat(why(found, "TOTAL_WRONG")).contains("185.10");
            else assertThat(problems(found)).doesNotContain("TOTAL_WRONG");
        }
    }

    // ------------------------------------------------------------------- the sheet

    private static Sheet.Box box(Packet p, DocType t, String field) {
        return Sheet.of(p, check(p), null).stream().filter(d -> d.type() == t && d.used()).flatMap(d -> d.boxes().stream()).filter(b -> field.equals(b.field())).findFirst().orElseThrow();
    }

    @Test
    void everyDetailHasAState() {
        Packet right = packet(indian(), Map.of(), List.of());
        assertThat(Sheet.of(right, check(right), null)).allSatisfy(d -> assertThat(d.boxes()).allSatisfy(b -> assertThat(b.state()).isIn(Sheet.State.RIGHT, Sheet.State.READ, Sheet.State.BLANK)));
        assertThat(box(right, REGISTRATION_FORM, "accountNumber").notes().toString()).contains("The same is on the cancelled cheque");

        Packet wrong = packet(indian(), new LinkedHashMap<>(Map.of("accountNumber", "990010000091", "gstin", GSTIN.substring(0, 14), "phone", "N/A", "signed", "no", "tradeName", "")), List.of());
        assertThat(box(wrong, REGISTRATION_FORM, "accountNumber").state()).isEqualTo(Sheet.State.WRONG);
        assertThat(box(wrong, BANK_PROOF, "accountNumber").state()).as("either of the two can be wrong").isEqualTo(Sheet.State.WRONG);
        assertThat(box(wrong, REGISTRATION_FORM, "gstin").state()).isEqualTo(Sheet.State.WRONG);
        assertThat(box(wrong, GST_CERTIFICATE, "gstin").state()).as("only the form's is impossible").isEqualTo(Sheet.State.RIGHT);
        assertThat(box(wrong, REGISTRATION_FORM, "phone")).satisfies(b -> {
            assertThat(b.state()).isEqualTo(Sheet.State.MISSING);
            assertThat(b.notes().toString()).contains("\"N/A\" is written here");
        });
        assertThat(box(wrong, REGISTRATION_FORM, "signed").state()).isEqualTo(Sheet.State.MISSING);
        assertThat(box(wrong, REGISTRATION_FORM, "tradeName").state()).isEqualTo(Sheet.State.BLANK);

        Map<String, String> noAccount = new LinkedHashMap<>();
        noAccount.put("accountNumber", null);
        Packet taken = packet(indian(), noAccount, List.of());
        assertThat(box(taken, REGISTRATION_FORM, "accountNumber")).satisfies(b -> {
            assertThat(b.state()).isEqualTo(Sheet.State.TAKEN);
            assertThat(b.notes().toString()).contains("990010000019");
        });
    }

    /** An invoice instead of a form: what is on it is listed, and so is everything that a registration still needs. */
    @Test
    void withoutAFormTheSheetSaysWhatIsMissing() {
        DocRead invoice = new DocRead(DocType.OTHER, "i.pdf", 1, Map.of("legalName", "Huff-Bryan", "country", "United States"), "good", "Invoice", "Gemini");
        Look look = new Look("i.pdf", List.of(seen("Company", "Huff-Bryan", "legalName", "VENDOR", "clear"), seen("Due Date", "26-Oct-2012", null, "DOCUMENT", "clear"),
                seen("BILL_TO", "Krystal Cole", null, "CUSTOMER", "clear")), List.of(), "Gemini");
        Packet p = new Packet(new ReadResult(List.of(invoice), List.of(), List.of(), List.of(), "test", List.of(look)), Map.of());
        List<Sheet.Doc> sheet = Sheet.of(p, check(p), null);
        assertThat(sheet.getFirst().boxes()).extracting(Sheet.Box::value).contains("Huff-Bryan", "26-Oct-2012", "Krystal Cole");
        Sheet.Doc form = sheet.stream().filter(d -> d.type() == REGISTRATION_FORM).findFirst().orElseThrow();
        assertThat(form.read()).isNull();
        assertThat(form.boxes()).allMatch(b -> b.state() == Sheet.State.MISSING).extracting(Sheet.Box::field).contains("taxNumber", "accountNumber", "signed").doesNotContain("pan", "gstin", "ifsc");
        assertThat(sheet.stream().filter(d -> d.read() == null).map(Sheet.Doc::type)).contains(TAX_DOCUMENT, BANK_PROOF);
    }

    /** The usual reading puts things right without saying so. The list of details shows what is really on the page. */
    @Test
    void whatIsReallyInTheBoxCounts() {
        assertThat(problems(looking(List.of(), seen("STATE", "Pune", "state", "VENDOR", "clear")))).containsExactly("STATE_IS_CITY");
        assertThat(problems(looking(List.of(), seen("STATE", "Maharastra", "state", "VENDOR", "clear")))).containsExactly("SPELLING");
        assertThat(problems(looking(List.of(), seen("State", "MH", "state", "VENDOR", "clear"), seen("राज्य", "महाराष्ट्र", "state", "VENDOR", "clear")))).isEmpty();
        assertThat(problems(looking(List.of(), seen("Type", "Private Limited, Proprietor", "entityType", "VENDOR", "clear")))).containsExactly("TWO_BOXES_TICKED");
        // A misspelling that AI alone claims to see is not enough. The first reading has the word right.
        assertThat(problems(looking(List.of(new Slip(1, "Estatte", "Estate")), seen("Address", "690, Sample Industrial Estatte, Pune - 411001", null, "VENDOR", "clear")))).isEmpty();
        // All choices in a row are the question, not the answer.
        assertThat(problems(looking(List.of(), seen("Type", "Private Limited / LLP / Proprietor", "entityType", "VENDOR", "clear")))).isEmpty();
        assertThat(problems(looking(List.of(), seen("Name", "Zyvora Ceramics Privte Limited", "legalName", "VENDOR", "clear")))).containsExactly("SPELLING");
        List<Finding> more = looking(List.of(), seen("CIN", "U27310MH2017PT30606", "taxNumber", "VENDOR", "clear"), seen("ISO valid until", "30 June 2025", null, "VENDOR", "clear"));
        assertThat(problems(more)).containsExactlyInAnyOrder("EXTRA_NUMBER_ODD", "DOCUMENT_EXPIRED");
        // The form only mentions that certificate. It is not a paper that we asked for.
        assertThat(RuleEngine.stops(more)).isEmpty();
    }

    @Test
    void twoReadingsOfOneNumberArePointedOut() {
        assertThat(problems(looking(List.of(), seen("IFSC", "HDFCO000123", "ifsc", "BANK", "clear")))).containsExactly("READ_TWO_WAYS");
        // The first reading fits the cheque, but AI may have taken the number from there. So a person compares it with the page.
        List<Finding> found = looking(List.of(), seen("A/c", "990010000079", "accountNumber", "VENDOR", "clear"));
        assertThat(problems(found)).containsExactly("READ_TWO_WAYS");
        assertThat(RuleEngine.stops(found)).extracting(Finding::outcome).containsExactly(Outcome.REVIEW);
        assertThat(RuleEngine.stops(looking(List.of(), seen("A/c", "99001000001", "accountNumber", "VENDOR", "clear")))).as("a digit is missing").hasSize(1);
        assertThat(RuleEngine.stops(looking(List.of(), seen("PAN", "ZZZCZ1001A", "pan", "VENDOR", "clear")))).hasSize(1);
        // A letter in the name of a person decides nothing.
        found = looking(List.of(), seen("Contact", "Asha Testvala", "contactName", "VENDOR", "clear"));
        assertThat(problems(found)).containsExactly("READ_TWO_WAYS");
        assertThat(RuleEngine.stops(found)).isEmpty();
        // The check character only fits in one of them.
        assertThat(problems(looking(List.of(), seen("GSTIN", GSTIN.substring(0, 14) + "?", "gstin", "VENDOR", "clear")))).isEmpty();
        assertThat(problems(looking(List.of(), seen("PAN", PAN.replace('0', 'O'), "pan", "VENDOR", "clear"), seen("Tel.", "098200 12345", "phone", "VENDOR", "clear"),
                seen("A/c", "110010000019 990010000019", "accountNumber", "VENDOR", "clear"), seen("GSTIN", GSTIN, "gstin", "CUSTOMER", "clear")))).isEmpty();
    }

    @Test
    void theBoxForThePinCodeIsChecked() {
        Look box = new Look("a.pdf", List.of(seen("6. PIN CODE", "41100", null, "VENDOR", "clear")), List.of(), "Gemini"), good = new Look("a.pdf", List.of(seen("PIN", "411 001", null, "VENDOR", "clear")), List.of(), "Gemini"),
                far = new Look("a.pdf", List.of(seen("PIN", "560001", null, "VENDOR", "clear")), List.of(), "Gemini");
        Map<String, String> without = Map.of("address", "690, Sample Industrial Estate, Pune");
        assertThat(problems(check(packet(indian(), without, List.of(box))))).contains("PIN_CODE_LENGTH");
        assertThat(problems(check(packet(indian(), without, List.of(good))))).doesNotContain("PIN_CODE_LENGTH", "PIN_OTHER_STATE");
        assertThat(problems(check(packet(indian(), without, List.of(far))))).contains("PIN_OTHER_STATE");
        // The real AI read 41100 in the box, and in the address it wrote the 411001 of the certificate.
        assertThat(problems(check(packet(indian(), Map.of(), List.of(box))))).contains("PIN_CODE_LENGTH");
        assertThat(problems(check(packet(indian(), Map.of(), List.of(good))))).doesNotContain("PIN_CODE_LENGTH", "PIN_OTHER_STATE");
        // With a second box, for example of a branch, nobody knows which one belongs to this address. What a person has typed counts as well.
        assertThat(problems(check(packet(indian(), Map.of(), List.of(new Look("a.pdf", List.of(seen("PIN of the branch", "560001", null, "VENDOR", "clear"), seen("PIN", "411001", null, "VENDOR", "clear")), List.of(), "Gemini")))))).doesNotContain("PIN_OTHER_STATE");
        assertThat(problems(check(new Packet(packet(indian(), Map.of(), List.of(box)).read, Map.of("REGISTRATION_FORM.address", "690, Sample Industrial Estate, Pune - 411001"))))).doesNotContain("PIN_CODE_LENGTH");
        assertThat(problems(india("address", "Pune, Maharashtra - 411001"))).contains("ADDRESS_SHORT");
        assertThat(problems(india("phone", "0000031105"))).isEmpty();
    }

    @Test
    void anotherPaperOfTheSameBusinessIsCompared() {
        Packet p = packet(indian(), Map.of(), List.of());
        List<DocRead> docs = new ArrayList<>(p.read.docs());
        docs.add(new DocRead(DocType.OTHER, "b.pdf", 1, Map.of("legalName", "Zyvora Ceramics Pvt Ltd", "accountNumber", "880010000019"), "good", "invoice", "AI"));
        docs.add(new DocRead(DocType.OTHER, "c.pdf", 1, Map.of("legalName", "Mirelle Tools LLP", "accountNumber", "770010000019"), "good", "invoice", "AI"));
        List<Finding> found = check(new Packet(new ReadResult(docs, List.of(), List.of(), List.of(), "AI"), Map.of()));
        assertThat(problems(found)).containsExactly("OTHER_PAPER_DIFFERS");
        assertThat(RuleEngine.stops(found)).isEmpty();
    }
}
