package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;
import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.rules.Sorter.Item;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SorterTest {
    private static final String[] A = {"legalName", "Aarkova Tools Limited", "pan", "ZZACA1001A", "gstin", "27ZZACA1001A1ZX", "accountNumber", "990000000001", "accountHolder", "Aarkova Tools Limited"},
            B = {"legalName", "Brindex Foods LLP", "pan", "ZZBFB1002B", "gstin", "29ZZBFB1002B1ZX", "accountNumber", "990000000002", "accountHolder", "Brindex Foods LLP"};

    private static DocRead doc(DocType type, String... fields) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < fields.length; i += 2) m.put(fields[i], fields[i + 1]);
        return new DocRead(type, "x.pdf", 1, m, "good", null, "PDF text");
    }

    private static DocRead part(DocType type, String[] all, String... keys) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < all.length; i += 2) if (List.of(keys).contains(all[i])) out.addAll(List.of(all[i], all[i + 1]));
        return doc(type, out.toArray(String[]::new));
    }

    private static Item form(String folder, String[] v) {
        return new Item(folder, List.of(doc(REGISTRATION_FORM, v)));
    }

    private static Item gst(String folder, String[] v) {
        return new Item(folder, List.of(part(GST_CERTIFICATE, v, "legalName", "gstin")));
    }

    private static Item pan(String folder, String[] v) {
        return new Item(folder, List.of(part(PAN_CARD, v, "legalName", "pan")));
    }

    private static Item bank(String folder, String[] v) {
        return new Item(folder, List.of(part(BANK_PROOF, v, "accountHolder", "accountNumber")));
    }

    private static Item packet(String folder, String[] v) {
        return new Item(folder, List.of(doc(REGISTRATION_FORM, v), gst(folder, v).docs().getFirst(), pan(folder, v).docs().getFirst(), bank(folder, v).docs().getFirst()));
    }

    private static Item invoice(String folder) {
        return new Item(folder, List.of(doc(OTHER)));
    }

    @Test
    void theFilesOfOneVendorStayTogether() {
        assertThat(Sorter.vendors(List.of(bank(null, A), form(null, A), gst(null, A), pan(null, A)), true)).containsExactly(List.of(0, 1, 2, 3));
        // A paper of somebody else is a mistake that the rules report, not another vendor.
        assertThat(Sorter.vendors(List.of(form(null, A), gst(null, B), pan(null, A), bank(null, A)), true)).containsExactly(List.of(0, 1, 2, 3));
        assertThat(Sorter.vendors(List.of(gst(null, A), pan(null, B)), true)).containsExactly(List.of(0, 1));
        // A second form of the same business, with a mistyped PAN on the first one.
        Item typo = form(null, new String[] {"legalName", "Aarkova Tools Limited", "pan", "ZZACA1010A"});
        assertThat(Sorter.vendors(List.of(typo, form(null, A)), true)).containsExactly(List.of(0, 1));
    }

    @Test
    void severalVendorsInOneUploadAreSeparated() {
        assertThat(Sorter.vendors(List.of(packet(null, B), bank(null, A), form(null, A), gst(null, A), pan(null, A)), true))
                .containsExactly(List.of(0), List.of(1, 2, 3, 4));
        // A paper that names nobody goes to the only vendor who still has to send something.
        assertThat(Sorter.vendors(List.of(packet(null, B), form(null, A), gst(null, A), pan(null, A), invoice(null)), true))
                .containsExactly(List.of(0), List.of(1, 2, 3, 4));
        // With nobody waiting for a paper it is a case of its own.
        assertThat(Sorter.vendors(List.of(packet(null, B), invoice(null), packet(null, A)), true)).containsExactly(List.of(0), List.of(2), List.of(1));
    }

    @Test
    void everyFormInAFolderIsASubmission() {
        // The same business twice is not hidden: the rules reject the second one.
        assertThat(Sorter.vendors(List.of(packet("", A), packet("", A), packet("", B)), false)).containsExactly(List.of(0), List.of(1), List.of(2));
        assertThat(Sorter.vendors(List.of(packet("", A), invoice(""), invoice("")), false)).containsExactly(List.of(0), List.of(1), List.of(2));
    }

    @Test
    void loosePapersFindTheirForm() {
        List<Item> mixed = List.of(form("one", A), form("two", B), bank("two", B), gst("one", A), pan("", A), gst("two", B), pan("two", B), bank("one", A));
        assertThat(Sorter.vendors(mixed, false)).containsExactly(List.of(0, 3, 4, 7), List.of(1, 2, 5, 6));
        // The certificate of another business lies in this vendor's folder, so it is reported there.
        assertThat(Sorter.vendors(List.of(form("one", A), gst("one", B), pan("one", A), bank("one", A), packet("two", A)), false))
                .containsExactly(List.of(0, 1, 2, 3), List.of(4));
        // The same names in two folders: each paper stays in its own.
        assertThat(Sorter.vendors(List.of(form("one", A), bank("one", A), form("two", A), bank("two", A)), false)).containsExactly(List.of(0, 1), List.of(2, 3));
    }

    @Test
    void papersWithoutAFormAreGroupedByBusinessOrFolder() {
        assertThat(Sorter.vendors(List.of(gst("", A), gst("", B), pan("", A), bank("", B)), false)).containsExactly(List.of(0, 2), List.of(1, 3));
        Item blurred = new Item("three", List.of(new DocRead(OTHER, "x.jpg", 1, Map.of(), "unreadable", "blurred document", "Gemini")));
        assertThat(Sorter.vendors(List.of(blurred, blurred, blurred, packet("", A)), false)).containsExactly(List.of(3), List.of(0, 1, 2));
        assertThat(Sorter.vendors(List.of(invoice(""), invoice("")), false)).hasSize(2);
        assertThat(Sorter.vendors(List.of(new Item(null, List.of()), new Item(null, List.of())), false)).hasSize(2);
    }

    /** AI was not there, so only the number of pages is known. A vendor who sends single papers also sends some of one page. */
    @Test
    void thickFilesThatNobodyCouldReadAreAVendorEach() {
        Item thick = new Item("one", List.of(), 4), three = new Item("one", List.of(), 3), thin = new Item("one", List.of(), 1);
        assertThat(Sorter.vendors(List.of(thick, three, thick), false)).containsExactly(List.of(0), List.of(1), List.of(2));
        assertThat(Sorter.vendors(List.of(thick, three, thin, thin), false)).containsExactly(List.of(0, 1, 2, 3));
        assertThat(Sorter.vendors(List.of(thin, thin, thin, thin), false)).containsExactly(List.of(0, 1, 2, 3));
        // One of them could be read, and it is the paper of one vendor.
        assertThat(Sorter.vendors(List.of(gst("one", A), thick, thick), false)).containsExactly(List.of(0, 1, 2));
        // The person said that it is one vendor.
        assertThat(Sorter.vendors(List.of(thick, thick), true)).containsExactly(List.of(0, 1));
    }

    @Test
    void businessesAbroadAreToldApartByTheirTaxNumber() {
        String[] de = {"legalName", "Tannenfink Möbelbau GmbH", "taxNumber", "DE013511138", "country", "Germany"}, es = {"legalName", "Muebles Campoespino S.L.", "taxNumber", "B00022079", "country", "Spain"};
        Item paper = new Item(null, List.of(doc(TAX_DOCUMENT, "taxNumber", "013511138")));
        assertThat(Sorter.vendors(List.of(form(null, de), form(null, es), paper), true)).containsExactly(List.of(0, 2), List.of(1));
        assertThat(Sorter.businesses(List.of(doc(REGISTRATION_FORM, de), doc(REGISTRATION_FORM, es), doc(REGISTRATION_FORM, de)))).hasSize(2);
        // One name in two alphabets with the same number is one business.
        assertThat(Sorter.businesses(List.of(doc(REGISTRATION_FORM, "legalName", "नीलकमल नमूना", "pan", "ZZMCN2038G"), doc(REGISTRATION_FORM, "legalName", "Neelkamal Namuna", "pan", "ZZMCN2038G")))).hasSize(1);
    }
}
