package com.vendorgate.docs;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sheet;
import com.vendorgate.synth.TestPacket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A scan on which the cheque shows another account number than the form, in two swapped digits. The real AI often read
 * the number of the form on the cheque as well, and three of twelve such papers were approved.
 */
class TwoLooksTest {
    private static final String ON_THE_FORM = "990010570187", ON_THE_CHEQUE = "990010507187";
    private static final RuleEngine RULES = new RuleEngine();
    private static byte[] scan;
    private static List<DocRead> papers;

    @BeforeAll
    static void draw() throws IOException {
        Vendor v = TestPacket.with(TestPacket.unknown(3), "accountNumber", ON_THE_FORM), other = TestPacket.with(v, "accountNumber", ON_THE_CHEQUE);
        byte[] pdf = TestPacket.blank(v, v, v, other, List.of("FORM", "GST", "PAN", "BANK"));
        papers = TextReader.read("a.pdf", pdf).docs().stream().map(d -> new DocRead(d.type(), d.fileName(), d.page(), d.fields(), "good", null, "AI")).toList();
        scan = ToPdf.asSeen(pdf);
        assertThat(account(papers, REGISTRATION_FORM)).isEqualTo(ON_THE_FORM);
        assertThat(account(papers, BANK_PROOF)).isEqualTo(ON_THE_CHEQUE);
        assertThat(TextReader.read("a.pdf", scan).docs()).as("a scan has no text inside").isEmpty();
    }

    /** What the AI of this test sees. A page that is asked for alone is written down. */
    private static final class Eyes implements AiReader {
        final List<Integer> alone = new ArrayList<>();
        final String readsOnCheque, looksAtCheque, seesAlone;
        String whose = "VENDOR";
        boolean secondLookFails;

        Eyes(String readsOnCheque, String looksAtCheque, String seesAlone) {
            this.readsOnCheque = readsOnCheque;
            this.looksAtCheque = looksAtCheque;
            this.seesAlone = seesAlone;
        }

        @Override
        public boolean available() {
            return true;
        }

        @Override
        public String name() {
            return "AI";
        }

        @Override
        public List<DocRead> read(String fileName, byte[] pdf) {
            return papers.stream().map(d -> d.type() == BANK_PROOF ? cheque(d, readsOnCheque) : d).toList();
        }

        @Override
        public Look inspect(String fileName, byte[] pdf, int pages) throws Unavailable {
            if (secondLookFails) throw new Unavailable("Gemini did not answer in time");
            return list();
        }

        Look list() {
            List<Detail> all = new ArrayList<>(TestPacket.sameAgain("a.pdf", papers).details());
            all.removeIf(d -> d.page() == 4 && d.field().equals("accountNumber"));
            if (looksAtCheque != null) all.add(new Detail(4, "Account no.", null, looksAtCheque, "accountNumber", whose, "clear", null));
            return new Look("a.pdf", all, List.of(), "AI");
        }

        @Override
        public List<DocRead> readAlone(String fileName, byte[] pdf, int page) throws Unavailable {
            alone.add(page);
            if (seesAlone == null) throw new Unavailable("Gemini did not answer in time");
            return List.of(cheque(papers.getLast(), seesAlone));
        }
    }

    private static DocRead cheque(DocRead d, String account) {
        Map<String, String> fields = new LinkedHashMap<>(d.fields());
        fields.put("accountNumber", account);
        return new DocRead(d.type(), d.fileName(), d.page(), fields, d.legibility(), d.note(), d.readBy());
    }

    private static Detail detail(int page, String label, String value) {
        return new Detail(page, label, null, value, "accountNumber", "VENDOR", "clear", null);
    }

    private static String account(List<DocRead> docs, DocType type) {
        return docs.stream().filter(d -> d.type() == type).map(d -> d.get("accountNumber")).findFirst().orElse(null);
    }

    private static ReadResult read(Eyes ai) throws IOException {
        return read(ai, scan);
    }

    private static ReadResult read(Eyes ai, byte[] pdf) throws IOException {
        return new DocumentReader(ai).read(List.of(new InputFile("a.pdf", pdf, false)), false);
    }

    private static Map<String, Outcome> found(ReadResult r) {
        Packet p = new Packet(r, Map.of());
        List<Finding> all = new ArrayList<>(RULES.format(p, LocalDate.of(2026, 12, 27)));
        all.addAll(RULES.crossCheck(p));
        Map<String, Outcome> out = new HashMap<>();
        RuleEngine.stops(all).forEach(f -> out.put(f.code(), f.outcome()));
        return out;
    }

    @Test
    void anotherNumberOnTheChequeIsNotReadAway() throws IOException {
        Eyes ai = new Eyes(ON_THE_FORM, ON_THE_CHEQUE, ON_THE_CHEQUE);
        ReadResult r = read(ai);
        assertThat(ai.alone).as("only the page in doubt").containsExactly(4);
        assertThat(account(r.docs(), REGISTRATION_FORM)).isEqualTo(ON_THE_FORM);
        assertThat(account(r.docs(), BANK_PROOF)).isEqualTo(ON_THE_CHEQUE);
        assertThat(found(r)).containsEntry("DOCUMENT_MISMATCH", Outcome.VENDOR_ACTION).doesNotContainKey("READ_TWO_WAYS");
    }

    /** The daily limit may be used up, or the third look sees something else again. */
    @Test
    void withoutAThirdLookAPersonDecides() throws IOException {
        for (String alone : Arrays.asList(null, "990010500000")) {
            ReadResult r = read(new Eyes(ON_THE_FORM, ON_THE_CHEQUE, alone));
            assertThat(account(r.docs(), BANK_PROOF)).isEqualTo(ON_THE_FORM);
            assertThat(found(r)).containsEntry("READ_TWO_WAYS", Outcome.REVIEW);
            assertThat(r.notes()).hasSize(alone == null ? 1 : 0).allMatch(n -> n.equals("No third AI reading of page 4 of a.pdf: Gemini did not answer in time."));
        }
    }

    @Test
    void aMisreadingOfTheSecondLookBothersNobody() throws IOException {
        ReadResult r = read(new Eyes(ON_THE_CHEQUE, ON_THE_FORM, ON_THE_CHEQUE));
        assertThat(account(r.docs(), BANK_PROOF)).isEqualTo(ON_THE_CHEQUE);
        assertThat(found(r)).containsEntry("DOCUMENT_MISMATCH", Outcome.VENDOR_ACTION).doesNotContainKey("READ_TWO_WAYS");
        // The list of details on the page of the case says the same as the checks.
        assertThat(r.looks().getFirst().details()).filteredOn(d -> d.field().equals("accountNumber")).extracting(Detail::value).containsExactly(ON_THE_FORM, ON_THE_CHEQUE);
    }

    /**
     * "Customer name" stood on the cheque, so AI said that the account belongs to a customer, and what it had seen did not
     * count. A paper with another account number was approved that way.
     */
    @Test
    void onAChequeTheCustomerIsTheVendor() throws IOException {
        for (String whose : List.of("CUSTOMER", "AUTHORITY", "OFFICE_USE", "BANK")) {
            Eyes ai = new Eyes(ON_THE_FORM, ON_THE_CHEQUE, ON_THE_CHEQUE);
            ai.whose = whose;
            ReadResult r = read(ai);
            assertThat(ai.alone).as(whose).containsExactly(4);
            assertThat(account(r.docs(), BANK_PROOF)).isEqualTo(ON_THE_CHEQUE);
            assertThat(found(r)).containsEntry("DOCUMENT_MISMATCH", Outcome.VENDOR_ACTION);
        }
        DocRead cheque = new DocRead(BANK_PROOF, "a.pdf", 2, Map.of(), "good", null, "AI"), invoice = new DocRead(DocType.OTHER, "a.pdf", 1, Map.of(), "good", "an invoice", "AI"), tax = new DocRead(DocType.GST_CERTIFICATE, "a.pdf", 4, Map.of(), "good", null, "AI");
        Look look = look(new Detail(1, "Bill to", null, "A", "legalName", "CUSTOMER", "clear", null), new Detail(2, "Customer", null, "B", "accountHolder", "CUSTOMER", "clear", null), new Detail(3, "Customer no.", null, "C", null, "CUSTOMER", "clear", null),
                new Detail(4, "GSTIN", null, "D", "gstin", "AUTHORITY", "clear", null), new Detail(4, "Tax office", null, "E", "address", "AUTHORITY", "clear", null));
        assertThat(Readings.owned(look, List.of(invoice, cheque, tax)).details()).extracting(Detail::whose).containsExactly("CUSTOMER", "VENDOR", "VENDOR", "VENDOR", "AUTHORITY");
    }

    /** The calls of the day can be used up between the two looks. Then nobody has confirmed what the first one saw. */
    @Test
    void aSingleLookIsNotEnough() throws IOException {
        Eyes ai = new Eyes(ON_THE_FORM, null, null);
        ai.secondLookFails = true;
        ReadResult r = read(ai);
        assertThat(ai.alone).as("it would fail as well").isEmpty();
        assertThat(found(r)).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
        Finding f = RULES.format(new Packet(r, Map.of()), LocalDate.of(2026, 12, 27)).stream().filter(x -> x.code().equals(Readings.UNCONFIRMED)).findFirst().orElseThrow();
        assertThat(f.fields()).contains("REGISTRATION_FORM.accountNumber", "BANK_PROOF.accountNumber", "BANK_PROOF.ifsc", "GST_CERTIFICATE.gstin", "PAN_CARD.pan");
        assertThat(f.evidence()).extracting(e -> e.source() + " = " + e.value()).contains("Account number on page 4 of a.pdf = " + ON_THE_FORM);
        // A minute later the second look works. If it sees the same, nothing is open any more, and otherwise it says so.
        for (String later : List.of(ON_THE_FORM, ON_THE_CHEQUE)) {
            ReadResult now = new ReadResult(r.docs(), r.conflicts(), r.notes(), r.unreadPages(), r.method(), List.of(new Eyes(ON_THE_FORM, later, null).list()));
            if (later.equals(ON_THE_FORM)) assertThat(found(now)).doesNotContainKeys(Readings.UNCONFIRMED, "READ_TWO_WAYS");
            else assertThat(found(now)).containsEntry("READ_TWO_WAYS", Outcome.REVIEW).doesNotContainKey(Readings.UNCONFIRMED);
        }
        // What a person has typed needs no second look.
        assertThat(RULES.format(new Packet(r, Map.of("BANK_PROOF.accountNumber", ON_THE_CHEQUE)), LocalDate.of(2026, 12, 27))).extracting(Finding::code).doesNotContain(Readings.UNCONFIRMED);
    }

    /** It read everything else on the cheque, but says nothing about the account number, or names a completely different one. */
    @Test
    void aSecondLookThatSaysNothingConfirmsNothing() throws IOException {
        Eyes same = new Eyes(ON_THE_CHEQUE, null, ON_THE_CHEQUE), another = new Eyes(ON_THE_FORM, null, ON_THE_CHEQUE), blind = new Eyes(ON_THE_FORM, null, null);
        assertThat(found(read(same))).containsEntry("DOCUMENT_MISMATCH", Outcome.VENDOR_ACTION).doesNotContainKeys("READ_TWO_WAYS", Readings.UNCONFIRMED);
        assertThat(found(read(another))).containsEntry("READ_TWO_WAYS", Outcome.REVIEW);
        assertThat(found(read(blind))).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
        assertThat(List.of(same.alone, another.alone, blind.alone)).allMatch(List.of(4)::equals);

        ReadResult r = read(new Eyes(ON_THE_FORM, "123456789012", "123456789012"));
        assertThat(account(r.docs(), BANK_PROOF)).as("two of three").isEqualTo("123456789012");
        assertThat(found(read(new Eyes(ON_THE_FORM, "123456789012", null)))).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
    }

    /** Scanners put invisible text behind their pictures, and so can anybody else. It confirms nothing. */
    @Test
    void theNumberOfTheFormHiddenBehindTheChequeDoesNotHelp() throws IOException {
        byte[] hidden;
        try (PDDocument doc = Loader.loadPDF(scan); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            try (PDPageContentStream c = new PDPageContentStream(doc, doc.getPage(3), AppendMode.APPEND, true, true)) {
                c.beginText();
                c.setFont(new PDType1Font(FontName.HELVETICA), 11);
                c.setRenderingMode(RenderingMode.NEITHER);
                c.newLineAtOffset(60, 600);
                c.showText("Cancelled cheque Account number " + ON_THE_FORM);
                c.endText();
            }
            doc.save(out);
            hidden = out.toByteArray();
        }
        Eyes ai = new Eyes(ON_THE_FORM, ON_THE_CHEQUE, ON_THE_CHEQUE);
        ReadResult r = read(ai, hidden);
        assertThat(ai.alone).containsExactly(4);
        assertThat(account(r.docs(), BANK_PROOF)).isEqualTo(ON_THE_CHEQUE);
        assertThat(found(read(new Eyes(ON_THE_FORM, null, null), hidden))).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
    }

    @Test
    void nothingIsAskedTwiceWithoutAReason() throws IOException {
        Eyes ai = new Eyes(ON_THE_CHEQUE, "A/c " + ON_THE_CHEQUE, null);
        read(ai);
        assertThat(ai.alone).isEmpty();
        // The number is printed in the file, so there is nothing to ask.
        List<Integer> asked = new ArrayList<>();
        DocRead cheque = new DocRead(BANK_PROOF, "a.pdf", 4, Map.of("accountNumber", ON_THE_CHEQUE), "good", null, "AI");
        BothAnswers.Agreed both = BothAnswers.agreed(List.of(cheque), look(detail(4, "Account no.", ON_THE_FORM)), List.of("", "", "", "A/c " + ON_THE_CHEQUE), 4, p -> { asked.add(p); return List.of(); });
        assertThat(asked).isEmpty();
        assertThat(both.look().details()).extracting(Detail::value).containsExactly(ON_THE_CHEQUE);
        // A letter that can only be a digit at this place is no doubt.
        List<DocRead> branch = List.of(new DocRead(BANK_PROOF, "a.pdf", 1, Map.of("ifsc", "ZNDB0000303"), "good", null, "AI"));
        assertThat(BothAnswers.agreed(branch, look(new Detail(1, "IFSC", null, "ZNDBO000303", "ifsc", "BANK", "clear", null)), List.of(), 1, p -> { asked.add(p); return List.of(); }).docs()).isEqualTo(branch);
        assertThat(asked).isEmpty();
        // A file full of doubts does not use up the calls of the whole day.
        List<DocRead> many = new ArrayList<>();
        List<Detail> doubts = new ArrayList<>();
        for (int page = 1; page <= 15; page++) {
            many.add(new DocRead(BANK_PROOF, "a.pdf", page, Map.of("accountNumber", ON_THE_FORM), "good", null, "AI"));
            doubts.add(detail(page, "Account no.", ON_THE_CHEQUE));
        }
        List<DocRead> open = BothAnswers.agreed(many, look(doubts.toArray(Detail[]::new)), List.of(), 15, p -> { asked.add(p); return List.of(); }).docs();
        assertThat(asked).containsExactly(1, 2, 3, 4);
        assertThat(open).as("and none of them counts").allMatch(d -> "accountNumber".equals(d.get(Readings.SEEN_ONCE)));
    }

    /** Then both looks see the form and the cheque side by side, and both may take one number for the other. */
    @Test
    void aFormInTheMiddleOfTheFileIsNoHidingPlace() {
        DocRead certificate = new DocRead(DocType.GST_CERTIFICATE, "a.pdf", 1, Map.of(), "good", null, "AI"), form = new DocRead(REGISTRATION_FORM, "a.pdf", 2, Map.of("accountNumber", ON_THE_FORM), "good", null, "AI"),
                cheque = new DocRead(BANK_PROOF, "a.pdf", 4, Map.of("accountNumber", ON_THE_FORM), "good", null, "AI");
        List<DocRead> docs = List.of(certificate, form, cheque);
        Look same = look(detail(2, "Account number", ON_THE_FORM), detail(4, "Account no.", ON_THE_FORM));
        for (String alone : List.of(ON_THE_CHEQUE, ON_THE_FORM)) {
            List<Integer> asked = new ArrayList<>();
            BothAnswers.Agreed both = BothAnswers.agreed(docs, same, List.of(), 4, p -> { asked.add(p); return List.of(cheque(cheque, alone)); });
            assertThat(asked).containsExactly(4);
            Map<String, Outcome> found = found(new ReadResult(both.docs(), List.of(), List.of(), List.of(), "AI", List.of(both.look())));
            if (alone.equals(ON_THE_CHEQUE)) assertThat(found).containsEntry("READ_TWO_WAYS", Outcome.REVIEW);
            else assertThat(found).doesNotContainKeys("READ_TWO_WAYS", Readings.UNCONFIRMED);
        }
        BothAnswers.Agreed noThird = BothAnswers.agreed(docs, same, List.of(), 4, p -> List.of());
        assertThat(found(new ReadResult(noThird.docs(), List.of(), List.of(), List.of(), "AI", List.of(noThird.look())))).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
        // The usual order: the form was shown alone, so the second look is worth something by itself.
        List<Integer> asked = new ArrayList<>();
        DocRead first = new DocRead(REGISTRATION_FORM, "a.pdf", 1, Map.of("accountNumber", ON_THE_FORM), "good", null, "AI");
        BothAnswers.agreed(List.of(first, cheque), look(detail(1, "Account number", ON_THE_FORM), detail(4, "Account no.", ON_THE_FORM)), List.of(), 4, p -> { asked.add(p); return List.of(); });
        assertThat(asked).isEmpty();
    }

    /** A reader with fixed answers. */
    private record Fixed(List<DocRead> first, Look second, List<DocRead> third, List<Integer> alone) implements AiReader {
        @Override
        public boolean available() {
            return true;
        }

        @Override
        public String name() {
            return "AI";
        }

        @Override
        public List<DocRead> read(String fileName, byte[] pdf) {
            return first;
        }

        @Override
        public Look inspect(String fileName, byte[] pdf, int pages) {
            return second;
        }

        @Override
        public List<DocRead> readAlone(String fileName, byte[] pdf, int page) throws Unavailable {
            alone.add(page);
            if (third == null) throw new Unavailable("Gemini did not answer in time");
            return third.stream().filter(d -> d.page() == page).toList();
        }

        ReadResult read() throws IOException {
            return new DocumentReader(this).read(List.of(new InputFile("a.pdf", scan, false)), false);
        }
    }

    private static DocRead paper(DocType type, int page, String legibility, Map<String, String> fields) {
        return new DocRead(type, "a.pdf", page, fields, legibility, null, "AI");
    }

    private static Detail said(int page, String field, String value) {
        return new Detail(page, field, null, value, field, "VENDOR", "clear", null);
    }

    /**
     * Four pages that were too blurred for anybody. The real AI read nothing on them, but its list had whole companies with
     * an email address and a bank account, and the letter with the private link went to that address.
     */
    @Test
    void nothingIsMadeUpAboutPagesThatNobodyCanRead() throws IOException {
        Map<String, String> nothing = Map.of("signed", "no", "language", "English");
        List<DocRead> blurred = java.util.stream.IntStream.rangeClosed(1, 4).mapToObj(p -> paper(REGISTRATION_FORM, p, "poor", nothing)).toList();
        Look madeUp = look(said(1, "tradeName", "Froggy Frog Pty Ltd"), said(1, "email", "sales@froggyfrog.example"), said(1, "accountNumber", "987654321"), said(2, "taxNumber", "TX-9081726"), said(3, "accountHolder", "Apex Logistics Inc."),
                said(4, "contactName", "Jane Smith"), said(4, "email", "jsmith@apex.example"));
        Fixed ai = new Fixed(blurred, madeUp, List.of(), new ArrayList<>());
        ReadResult r = ai.read();
        assertThat(ai.alone).as("there is nothing to ask about").isEmpty();
        assertThat(r.docs()).hasSize(4).allMatch(d -> d.legibility().equals("unreadable")).allMatch(d -> d.fields().equals(nothing));
        assertThat(r.looks()).allMatch(l -> l.details().isEmpty());
        Packet p = new Packet(r, Map.of());
        assertThat(p.about("email")).as("nobody gets a letter").isNull();
        assertThat(RuleEngine.stops(RULES.reading(p))).extracting(Finding::title).containsExactly("Vendor registration form is not readable");
        assertThat(RuleEngine.stops(RULES.completeness(p))).extracting(Finding::code).as("what cannot be read is not called unsigned").doesNotContain("NOT_SIGNED", "FIELDS_NOT_READABLE", "MISSING_FIELDS");

        // Why there was nothing to compare is said as it is.
        Map<List<DocRead>, String> why = new LinkedHashMap<>();
        why.put(papers.subList(0, 1), "there is no other document yet");
        why.put(java.util.stream.Stream.concat(papers.stream().limit(1), papers.stream().skip(1).map(d -> paper(d.type(), d.page(), "unreadable", Map.of()))).toList(), "the other documents cannot be read");
        why.put(java.util.stream.Stream.concat(java.util.stream.Stream.of(paper(REGISTRATION_FORM, 1, "unreadable", Map.of())), papers.stream().skip(1)).toList(), "the form cannot be read");
        why.put(papers.subList(1, 4), "there is no registration form");
        why.forEach((docs, reason) -> assertThat(RULES.crossCheck(new Packet(new ReadResult(docs, List.of(), List.of(), List.of(), "AI"), Map.of()))).filteredOn(f -> f.code().equals(RuleEngine.NOT_CHECKED))
                .extracting(Finding::title).containsExactly("Nothing to compare: " + reason));

        // One such page takes nothing away from the others, and an empty form is not a blurred one.
        List<DocRead> mixed = List.of(papers.getFirst(), paper(BANK_PROOF, 4, "poor", Map.of()));
        assertThat(BothAnswers.readable(look(said(1, "email", "a@b.example"), said(3, "legalName", "On the second page of the form"), said(4, "accountNumber", "987654321")), mixed.stream().map(BothAnswers::judged).toList()).details())
                .extracting(Detail::page).containsExactly(1, 3);
        assertThat(BothAnswers.judged(paper(REGISTRATION_FORM, 1, "good", nothing)).legibility()).isEqualTo("good");
        assertThat(BothAnswers.judged(paper(REGISTRATION_FORM, 1, "poor", Map.of("legalName", "Zyvora Ceramics LLP"))).legibility()).isEqualTo("poor");
        for (String note : List.of("a photo of a shop", "electricity bill", "handwritten note")) assertThat(BothAnswers.judged(noted(1, "poor", note)).legibility()).as(note).isEqualTo("poor");
    }

    /** The real AI answered "India" about papers on which it had read nothing. The site listed that as a detail that is right. */
    @Test
    void theCountryOfAPageThatNobodyCanReadIsAGuess() {
        Map<String, String> guess = Map.of("country", "Germany", "state", "Berlin", "entityType", "GmbH", "language", "German", "signed", "yes");
        List<DocRead> scan = List.of(paper(REGISTRATION_FORM, 1, "unreadable", guess), paper(TAX_DOCUMENT, 2, "unreadable", guess), new DocRead(DocType.OTHER, "a.pdf", 3, guess, "unreadable", "blurred", "AI"));
        Packet p = new Packet(new ReadResult(scan, List.of(), List.of(), List.of(), "AI"), Map.of());
        assertThat(p.foreign()).as("good enough to ask for the right papers").isTrue();
        assertThat(RuleEngine.documentsFor(p)).containsExactly(REGISTRATION_FORM, TAX_DOCUMENT, BANK_PROOF);
        assertThat(listed(p, 0)).as("a signature can be seen on a blurred page").containsExactly("signed");
        assertThat(listed(p, 1)).isEmpty();
        assertThat(listed(p, 2)).isEmpty();

        // The same for a copy that was replaced by a better one.
        List<DocRead> twice = List.of(paper(REGISTRATION_FORM, 1, "unreadable", guess), new DocRead(REGISTRATION_FORM, "b.pdf", 1, papers.getFirst().fields(), "good", null, "AI"));
        assertThat(listed(new Packet(new ReadResult(twice, List.of(), List.of(), List.of(), "AI"), Map.of()), 4)).containsExactly("signed");

        // Without a form, its list says what the other papers show.
        Packet noForm = new Packet(new ReadResult(scan.subList(1, 3), List.of(), List.of(), List.of(), "AI"), Map.of());
        assertThat(noForm.foreign()).isTrue();
        assertThat(Sheet.of(noForm, List.of(), null)).filteredOn(d -> d.type() == REGISTRATION_FORM).singleElement()
                .satisfies(d -> assertThat(d.boxes()).filteredOn(b -> b.field().equals("country")).singleElement().satisfies(b -> assertThat(b.notes()).containsExactly("No document shows it.")));

        // With anything read on it, the country can follow from that.
        Map<String, String> more = new HashMap<>(guess);
        more.put("legalName", "Zyvora Keramik GmbH");
        Packet some = new Packet(new ReadResult(List.of(paper(REGISTRATION_FORM, 1, "unreadable", more)), List.of(), List.of(), List.of(), "AI"), Map.of());
        assertThat(listed(some, 0)).contains("legalName", "country", "state", "entityType");
        // The same when a person has typed something in.
        assertThat(listed(new Packet(p.read, Map.of("REGISTRATION_FORM.legalName", "Zyvora Keramik GmbH")), 0)).contains("legalName", "country", "state", "entityType");
    }

    private static List<String> listed(Packet p, int doc) {
        return Sheet.of(p, List.of(), null).get(doc).boxes().stream().map(Sheet.Box::field).toList();
    }

    private static DocRead noted(int page, String legibility, String note) {
        return new DocRead(DocType.OTHER, "a.pdf", page, Map.of("language", "English"), legibility, note, "AI");
    }

    /** The real AI called three pages full of scanner noise "a blank document". They are not blank, and nobody knows what they are. */
    @Test
    void pagesOfNoiseAreNotCalledBlank() throws IOException {
        DocRead form = paper(REGISTRATION_FORM, 1, "poor", Map.of("signed", "no", "language", "English"));
        Look madeUp = look(said(2, "bankName", "Bank of Froggy"), said(3, "accountNumber", "987654321"));
        List<DocRead> scan = List.of(form, noted(2, "poor", "blank document"), noted(3, "poor", ""), noted(4, "poor", "An unreadable page"));
        ReadResult r = new Fixed(scan, madeUp, List.of(), new ArrayList<>()).read();
        assertThat(r.docs()).hasSize(4).allMatch(d -> d.legibility().equals("unreadable"));
        assertThat(r.looks()).allMatch(l -> l.details().isEmpty());
        Packet p = new Packet(r, Map.of());
        assertThat(RuleEngine.stops(RULES.reading(p))).extracting(Finding::title, Finding::vendorMessage).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Vendor registration form is not readable", "Please send a clearer copy of the vendor registration form (page 1)."),
                org.assertj.core.groups.Tuple.tuple("3 pages are not readable", "Please send a clearer copy of pages 2, 3 and 4."));
        assertThat(RuleEngine.stops(RULES.completeness(p))).extracting(Finding::vendorMessage)
                .containsExactly("Please send your GST registration certificate.", "Please send your PAN record.", "Please send your cancelled cheque or bank letter.");
        assertThat(RULES.reading(p).get(1).explanation()).isEqualTo("Pages 2, 3 and 4 of a.pdf are too faint, blurred or noisy to say what is on them. They may be what is missing.");
        assertThat(RuleEngine.describe(r.docs().get(1))).isEqualTo("an unknown page");

        // A paper that can be told apart is still called by its name, and only the other page is asked for again.
        List<DocRead> mixed = List.of(papers.getFirst(), noted(2, "good", "electricity bill"), BothAnswers.judged(noted(3, "poor", "blurry image")),
                new DocRead(BANK_PROOF, "b.pdf", 1, papers.getLast().fields(), "good", null, "AI"));
        Packet two = new Packet(new ReadResult(mixed, List.of(), List.of(), List.of(), "AI"), Map.of());
        assertThat(RuleEngine.stops(RULES.reading(two))).extracting(Finding::title, Finding::vendorMessage).containsExactly(org.assertj.core.groups.Tuple.tuple("A page is not readable", "Please send a clearer copy of page 3 of a.pdf."));
        assertThat(RuleEngine.stops(RULES.completeness(two))).filteredOn(f -> f.code().equals("WRONG_DOCUMENT")).extracting(Finding::vendorMessage)
                .containsExactly("Please send your GST registration certificate. Page 2 is an electricity bill, which we cannot accept in its place.", "Please send your PAN record.");

        // When every paper is here, one more page that nobody can read does not matter.
        Packet complete = new Packet(new ReadResult(java.util.stream.Stream.concat(papers.stream(), java.util.stream.Stream.of(noted(5, "unreadable", "blank page"))).toList(), List.of(), List.of(), List.of(), "AI"), Map.of());
        assertThat(RuleEngine.stops(RULES.reading(complete))).isEmpty();
    }

    /** Now and then the real AI writes the word "null" instead of leaving a value out. It was even compared with the fraud list. */
    @Test
    void theWordNullIsNotAValue() {
        var json = tools.jackson.databind.json.JsonMapper.builder().build();
        Look look = GeminiReader.details("a.pdf", json.readTree("""
                {"details": [{"page": 2, "label": "Bank Name", "english": "null", "value": "null", "field": "bankName", "whose": "BANK", "writing": "empty", "box": [100, 300, 140, 400]},
                             {"page": 2, "label": "null", "value": " NULL ", "field": "null", "whose": "BANK", "writing": "clear"},
                             {"page": 3, "label": "Trading name", "value": "Null Tools", "field": "tradeName", "whose": "VENDOR", "writing": "clear"}],
                 "misspelt": [{"page": 2, "word": "null", "correct": "nil"}]}"""), 2, 4, "AI");
        assertThat(look.details()).extracting(Detail::label, Detail::value, Detail::writing)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Bank Name", null, "empty"), org.assertj.core.groups.Tuple.tuple("Trading name", "Null Tools", "clear"));
        assertThat(look.details().getFirst().english()).isNull();
        assertThat(look.slips()).isEmpty();
        DocRead form = GeminiReader.parse("a.pdf", json.readTree("""
                {"messages": [], "documents": [{"type": "REGISTRATION_FORM", "page": 1, "legibility": "poor", "note": "null", "legalName": "null", "pan": "Null", "language": "English"}]}"""), "model").getFirst();
        assertThat(form.fields()).containsOnlyKeys("language");
        assertThat(BothAnswers.judged(form).legibility()).isEqualTo("unreadable");
    }

    /**
     * The real AI made up such a list as well, which took up to three minutes, and then nobody used it. A second model was
     * asked about these pages too, and what it makes up would have counted.
     */
    @Test
    void nobodyWaitsForAListOfPagesThatNobodyCanRead() throws Exception {
        List<DocRead> blurred = papers.stream().map(d -> paper(d.type(), d.page(), "poor", Map.of())).toList();
        assertThat(blurred).extracting(DocRead::page).containsExactly(1, 2, 3, 4);
        CountDownLatch told = new CountDownLatch(1);
        AtomicInteger again = new AtomicInteger();
        AiReader ai = new AiReader() {
            @Override
            public boolean available() {
                return true;
            }

            @Override
            public String name() {
                return "AI";
            }

            @Override
            public List<DocRead> read(String fileName, byte[] pdf) {
                return blurred;
            }

            @Override
            public List<DocRead> readAgain(String fileName, byte[] pdf, String firstReader) {
                again.incrementAndGet();
                return papers;
            }

            @Override
            public Look inspect(String fileName, byte[] pdf, int pages, CompletableFuture<?> notNeeded) {
                try {
                    notNeeded.get(20, TimeUnit.SECONDS);
                    told.countDown();
                } catch (InterruptedException | ExecutionException | TimeoutException e) {
                    // Nobody said it, so this is an answer that somebody waits for.
                }
                return look(said(1, "legalName", "Acme Inc."));
            }
        };
        ReadResult r = new DocumentReader(ai).read(List.of(new InputFile("a.pdf", scan, false)), false);
        assertThat(told.await(5, TimeUnit.SECONDS)).as("the question was ended").isTrue();
        assertThat(again).as("asked another model").hasValue(0);
        assertThat(r.docs()).hasSize(4).allMatch(d -> d.legibility().equals("unreadable") && d.fields().isEmpty());
        assertThat(r.looks()).isEmpty();
        assertThat(r.notes()).as("nothing is missing").isEmpty();

        // The list is still waited for when a single page can be read, and for a page that nobody said anything about.
        List<DocRead> unreadable = blurred.stream().map(BothAnswers::judged).toList();
        assertThat(BothAnswers.blurred(unreadable, 4)).isTrue();
        assertThat(BothAnswers.blurred(List.of(unreadable.getFirst()), 4)).as("a form of four pages").isTrue();
        assertThat(BothAnswers.blurred(List.of(unreadable.getFirst(), papers.getLast()), 4)).isFalse();
        assertThat(BothAnswers.blurred(unreadable.subList(1, 4), 4)).isFalse();
        assertThat(BothAnswers.blurred(List.of(), 4)).isFalse();
    }

    /** The first look was not certain and left it out. That the list agrees with itself proves nothing. */
    @Test
    void whatOnlyTheListHasNeedsAThirdLook() throws IOException {
        Map<String, String> without = new LinkedHashMap<>(papers.getFirst().fields());
        String email = without.remove("email");
        without.remove("accountNumber");
        List<DocRead> first = new ArrayList<>(papers);
        first.set(0, paper(REGISTRATION_FORM, 1, "poor", without));
        List<Detail> all = new ArrayList<>(TestPacket.sameAgain("a.pdf", papers).details());
        all.add(said(1, "email", email));
        Look list = look(all.toArray(Detail[]::new));

        Fixed same = new Fixed(first, list, List.of(papers.getFirst()), new ArrayList<>());
        ReadResult r = same.read();
        assertThat(same.alone).as("one question for both").containsExactly(1);
        assertThat(account(r.docs(), REGISTRATION_FORM)).isEqualTo(ON_THE_FORM);
        assertThat(r.docs().getFirst().get("email")).isEqualTo(email);
        assertThat(found(r)).doesNotContainKeys(Readings.UNCONFIRMED, "READ_TWO_WAYS");

        // It is not certain either, so a person looks at the number, and no letter goes to an address that may be wrong.
        r = new Fixed(first, list, List.of(first.getFirst()), new ArrayList<>()).read();
        assertThat(account(r.docs(), REGISTRATION_FORM)).isEqualTo(ON_THE_FORM);
        assertThat(found(r)).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
        assertThat(r.docs().getFirst().get("email")).isNull();

        // Without a third look the address stays, because the letter is all that the vendor gets.
        r = new Fixed(first, list, null, new ArrayList<>()).read();
        assertThat(r.docs().getFirst().get("email")).isEqualTo(email);
        assertThat(found(r)).containsEntry(Readings.UNCONFIRMED, Outcome.REVIEW);
    }

    private static Look look(Detail... details) {
        return new Look("a.pdf", List.of(details), List.of(), "AI");
    }

    /** On one picture with the cheque, AI would see the number of the form there again. */
    @Test
    void theFormIsShownApartFromTheOtherPapers() {
        assertThat(parts(1)).containsExactly("1-1");
        assertThat(parts(2)).containsExactly("1-1", "2-2");
        assertThat(parts(4)).containsExactly("1-1", "2-4");
        assertThat(parts(5)).containsExactly("1-1", "2-4", "5-5");
        assertThat(parts(15)).containsExactly("1-1", "2-4", "5-7", "8-10", "11-13", "14-15");
    }

    private static List<String> parts(int pages) {
        return GeminiReader.parts(pages).stream().map(p -> p[0] + "-" + p[1]).toList();
    }
}
