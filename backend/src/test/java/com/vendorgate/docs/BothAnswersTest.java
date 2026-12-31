package com.vendorgate.docs;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import com.vendorgate.rules.Sorter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What one answer of AI has and the other one lacks, in layouts that are not ours. */
class BothAnswersTest {
    private static DocRead doc(DocType t, int page, String note, String... fields) {
        Map<String, String> f = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) f.put(fields[i], fields[i + 1]);
        return new DocRead(t, "a.pdf", page, f, "good", note, "AI");
    }

    private static Detail seen(int page, String label, String value, String field, String whose) {
        return new Detail(page, label, null, value, field, whose, "clear", null);
    }

    private static Look look(Detail... details) {
        return new Look("a.pdf", List.of(details), List.of(), "AI");
    }

    @Test
    void theSecondPageOfAFormIsNotAPaperFromTheBank() {
        DocRead form = doc(REGISTRATION_FORM, 1, null, "legalName", "Zyvora Ceramics LLP", "email", "a@zyvora.example"), overleaf = doc(BANK_PROOF, 2, null, "accountHolder", "Rohan Fictori", "accountNumber", "990010000019", "ifsc", "ZNDB0000311"),
                cheque = doc(BANK_PROOF, 3, "cancelled cheque", "accountHolder", "Zyvora Ceramics LLP", "accountNumber", "990010000019");
        Look confirms = look(seen(1, "Email", "a@zyvora.example", "email", "VENDOR"), seen(2, "Is everything true?", "Yes, it is", "declaration", "VENDOR"), seen(2, "Signature", "scribble", "signed", "VENDOR"), seen(3, "For", "scribble", "signed", "VENDOR"));
        List<DocRead> joined = BothAnswers.together(List.of(form, overleaf, cheque), confirms, List.of("", "", ""));
        assertThat(joined).extracting(DocRead::type).containsExactly(REGISTRATION_FORM, BANK_PROOF);
        assertThat(joined.getFirst().fields()).containsEntry("accountHolder", "Rohan Fictori").containsEntry("signed", "yes").containsEntry("declaration", "yes");
        assertThat(joined.getLast().page()).isEqualTo(3);
        // Questions that go on counting say the same.
        Look counts = look(seen(1, "7. Phone", "1", "phone", "VENDOR"), seen(1, "8. Email", "a", "email", "VENDOR"), seen(2, "9. Bank", "b", "bankName", "VENDOR"));
        assertThat(BothAnswers.joined(List.of(form, overleaf, cheque), counts)).hasSize(2);
        // A cheque right after the form stays a cheque, also when somebody signed it.
        assertThat(BothAnswers.joined(List.of(form, cheque), look(seen(1, "I declare", "yes", "declaration", "VENDOR"), seen(3, "For", "scribble", "signed", "VENDOR")))).hasSize(2);
        // A form that has its bank details needs no second page.
        DocRead whole = doc(REGISTRATION_FORM, 1, null, "accountNumber", "990010000019");
        assertThat(BothAnswers.joined(List.of(whole, overleaf), confirms)).hasSize(2);
    }

    @Test
    void aLetterStandsInForAFormButAnInvoiceDoesNot() {
        String[] all = {"legalName", "Zyvora Ceramics LLP", "address", "1, Sample Road, Pune", "pan", "ZZZFZ1000A", "gstin", "27ZZZFZ1000A1Z5", "contactName", "Asha Testwala", "phone", "1", "accountNumber", "990010000019", "ifsc", "ZNDB0000311"};
        Look look = look(seen(1, "Signature", "scribble", "signed", "VENDOR"), seen(1, "Email", "a@zyvora.example", "email", "VENDOR"));
        DocRead letter = doc(OTHER, 1, "letter to the accounts department", all), invoice = doc(OTHER, 1, "tax invoice", all), certificate = doc(GST_CERTIFICATE, 2, null, "gstin", "27ZZZFZ1000A1Z5");
        DocRead form = BothAnswers.standIn(List.of(letter, certificate), List.of(look)).getFirst();
        assertThat(form.type()).isEqualTo(REGISTRATION_FORM);
        assertThat(form.standsIn()).isTrue();
        assertThat(form.fields()).containsEntry("signed", "yes").containsEntry("declaration", "no").containsEntry("email", "a@zyvora.example");
        assertThat(BothAnswers.standIn(List.of(invoice), List.of(look)).getFirst().type()).isEqualTo(OTHER);
        // Any paper with a total is about a sale, whatever AI calls it.
        assertThat(BothAnswers.standIn(List.of(letter), List.of(look(seen(1, "Total", "100.00", "total", "DOCUMENT")))).getFirst().type()).isEqualTo(OTHER);
        // A name and an address alone are no registration.
        assertThat(BothAnswers.standIn(List.of(doc(OTHER, 1, "letter", "legalName", "A", "address", "B", "phone", "1", "requestType", "New vendor")), List.of()).getFirst().type()).isEqualTo(OTHER);
        // With a real form, the letter is only a letter.
        assertThat(BothAnswers.standIn(List.of(letter, doc(REGISTRATION_FORM, 2, null)), List.of(look)).getFirst().type()).isEqualTo(OTHER);
    }

    @Test
    void aLetterBesideAFormIsNotASecondVendor() {
        DocRead real = doc(REGISTRATION_FORM, 1, null, "legalName", "Zyvora Ceramics LLP", "pan", "ZZZFZ1000A"), letter = doc(REGISTRATION_FORM, 1, DocRead.STANDS_IN + "letter", "legalName", "Zyvora Ceramics LLP", "pan", "ZZZFZ1000A"),
                other = doc(REGISTRATION_FORM, 1, DocRead.STANDS_IN + "letter", "legalName", "Mirelle Tools LLP", "pan", "ZZZFM1001B");
        assertThat(Sorter.vendors(List.of(new Sorter.Item("", List.of(real)), new Sorter.Item("", List.of(letter)), new Sorter.Item("", List.of(other))), false)).containsExactly(List.of(0, 1), List.of(2));
        assertThat(Sorter.vendors(List.of(new Sorter.Item("", List.of(letter)), new Sorter.Item("", List.of(other))), false)).hasSize(2);
    }

    @Test
    void checkDigitsAndPrintedTextDecideBetweenTwoReadings() {
        String right = "27ZZVCV2307R1ZB", misread = "27ZZVCV2307RIZB";
        assertThat(settled("gstin", misread, right, "")).isEqualTo(right);
        assertThat(settled("gstin", right, misread, "")).isEqualTo(right);
        // The number is printed like this, so it is wrong on the page and stays wrong.
        assertThat(settled("gstin", misread, right, "GSTIN " + misread)).isEqualTo(misread);
        assertThat(settled("accountNumber", "990010000019", "990010000079", "A/c 990010000079")).isEqualTo("990010000079");
        // Nothing says which one is right.
        assertThat(settled("accountNumber", "990010000019", "990010000079", "")).isEqualTo("990010000019");
        assertThat(settled("ifsc", "ZNDB0000303", "ZNDBO000303", "")).isEqualTo("ZNDB0000303");
        // It wrote a zero, but a letter belongs there. The digits after it are the printed ones.
        assertThat(settled("pan", "ZZTCO3205D", "ZZTC02305D", "PAN ZZTCO2305D")).isEqualTo("ZZTCO2305D");
        // A gap is filled, but not from two different places and not with what belongs to a customer.
        DocRead empty = doc(REGISTRATION_FORM, 1, null);
        assertThat(BothAnswers.together(List.of(empty), look(seen(1, "Tel.", "+91 1", "phone", "VENDOR"), seen(1, "Mail", "a@b.example", "email", "CUSTOMER"), seen(1, "Name", "A", "contactName", "VENDOR"), seen(1, "Name", "B", "contactName", "VENDOR")), List.of("")).getFirst().fields())
                .containsOnly(Map.entry("phone", "+91 1"));
    }

    @Test
    void twoTicksInTheTextAreNotOverlooked() {
        Look one = look(seen(1, "Type", "Private Limited", "entityType", "VENDOR"), seen(1, "Name", "Zyvora Private Limited", "legalName", "VENDOR"));
        for (String line : List.of("संगठन / Type ☑ Private Limited   ☑ Proprietor   ☐ LLP", "[x] Private Limited [ ] LLP [X] Proprietor")) {
            assertThat(BothAnswers.ticked(one, List.of("Name\n" + line + "\n☑ I declare that all details are true")).details()).extracting(Detail::value).containsExactly("Private Limited + Proprietor", "Zyvora Private Limited");
        }
        // One tick, a list of what each kind of business has to send, and a picture without text change nothing.
        for (String text : List.of("☒ Private Limited   ☐ LLP   ☐ Proprietor\n☒ I declare", "☑ Private Limited: certificate of incorporation\n☑ LLP: partnership deed", "")) {
            assertThat(BothAnswers.ticked(one, List.of(text)).details()).isEqualTo(one.details());
        }
    }

    private static String settled(String field, String first, String second, String text) {
        return BothAnswers.together(List.of(doc(REGISTRATION_FORM, 1, null, field, first)), look(seen(1, field, second, field, "VENDOR")), List.of(text)).getFirst().get(field);
    }
}
