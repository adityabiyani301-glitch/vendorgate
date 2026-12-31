package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.Names;
import com.vendorgate.rules.Names.Match;
import com.vendorgate.rules.TaxIds;
import com.vendorgate.synth.Abroad;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.World;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RulesTest {

    @Test
    void gstinCheckCharacterMatchesTheWidelyPublishedExample() {
        assertThat(TaxIds.gstinChecksumOk("27AAPFU0939F1ZV")).isTrue();
        assertThat(TaxIds.gstinChecksumOk("27AAPFU0938F1ZV")).isFalse();
        assertThat(TaxIds.gstinChecksumOk("27AAPFU0939F1Z")).isFalse();
        assertThat(TaxIds.gstinChecksumOk(null)).isFalse();
    }

    @Test
    void everySingleWrongDigitInAGstinIsCaught() {
        String good = World.existing(0).gstin();
        for (int i = 7; i <= 10; i++) {
            for (char c = '0'; c <= '9'; c++) {
                if (c == good.charAt(i)) continue;
                assertThat(TaxIds.gstinChecksumOk(good.substring(0, i) + c + good.substring(i + 1))).isFalse();
            }
        }
    }

    @Test
    void idFormats() {
        assertThat(TaxIds.isPan("ABCPK1234L")).isTrue();
        assertThat(TaxIds.isPan("ABCXK1234L")).isFalse();
        assertThat(TaxIds.isIfsc("ZNDB0000101")).isTrue();
        assertThat(TaxIds.isIfsc("ZNDB1000101")).isFalse();
        assertThat(TaxIds.isAccount("12345678")).isFalse();
        assertThat(TaxIds.clean(" 27 aapfu-0939f1zv ")).isEqualTo("27AAPFU0939F1ZV");
        String old = World.existing(0).accountNumber();
        String changed = World.bankRegistry().get(1).accountNumber();
        assertThat(TaxIds.isAccount(changed)).isTrue();
        assertThat(changed.substring(8)).isNotEqualTo(old.substring(8));
    }

    @Test
    void names() {
        assertThat(Names.compare("M/s. Nimbrix Tools Pvt. Ltd.", "NIMBRIX TOOLS PRIVATE LIMITED")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Rao & Sons", "Rao and Sons")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Velmira Packaging Private Limited", "Velmira Packagng Private Limited")).isEqualTo(Match.CLOSE);
        assertThat(Names.compare("Velmira Packaging LLP", "Kestrel Holdings LLP")).isEqualTo(Match.DIFFERENT);
        assertThat(Names.compare("Asha Verma", "Usha Verma")).isEqualTo(Match.DIFFERENT);
        assertThat(Names.compare("Nimbrix Tools", null)).isEqualTo(Match.DIFFERENT);
    }

    @Test
    void namesInOtherLanguagesAndAlphabets() {
        assertThat(Names.compare("Mühlbrück Werkzeugbau GmbH", "MUEHLBRUECK WERKZEUGBAU GMBH")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Mühlbrück Werkzeugbau GmbH", "Muhlbruck Werkzeugbau Gesellschaft mit beschränkter Haftung")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Électricité Montcernel S.A.R.L.", "ELECTRICITE MONTCERNEL SARL")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Talleres Riomadera S.L.", "Talleres Riomadera, Sociedad Limitada")).isEqualTo(Match.SAME);
        assertThat(Names.compare("Empaques Azul S.A. de C.V.", "Empaques Azul Sociedad Anónima de Capital Variable")).isEqualTo(Match.SAME);
        assertThat(Names.compare("सूर्यकिरण वस्त्र प्राइवेट लिमिटेड", "सूर्यकिरण वस्त्र प्रा. लि.")).isEqualTo(Match.SAME);
        assertThat(Names.compare("सूर्यकिरण वस्त्र", "चाँदनी प्रकाशन")).isEqualTo(Match.DIFFERENT);
        assertThat(Names.compare("青禾示范电子有限公司", "青禾示范电子有限公司 / Qinghe Shifan Electronics")).isEqualTo(Match.SAME);
        assertThat(Names.compare("青禾示范电子有限公司", "晨露模拟纸业有限公司")).isEqualTo(Match.DIFFERENT);
        assertThat(Names.compare("青禾示范电子有限公司", "Qinghe Shifan Electronics")).isEqualTo(Match.OTHER_SCRIPT);
        // One other character is another Chinese name, not a spelling slip.
        assertThat(Names.compare("青禾示范电子有限公司", "青木示范电子有限公司")).isEqualTo(Match.DIFFERENT);
        assertThat(Names.sameAddress("Musterweg 20, 00124 Musterstadt", "MUSTERWEG 20\n00124 Musterstadt")).isTrue();
        assertThat(Names.sameAddress("12 High Street", "72 High Street")).isFalse();
        assertThat(Names.sameAddress("21, Sample Estate, Noida, Uttar Pradesh", "21, Sample Estate, Noida", "Uttar Pradesh", null)).isTrue();
        assertThat(Names.sameAddress("21, Sample Estate, Noida, Kerala", "21, Sample Estate, Noida", "Uttar Pradesh", null)).isFalse();
        // Our record can be without the PIN code. Another PIN code is another place.
        assertThat(Names.sameAddress("21, Sample Estate, Noida, Uttar Pradesh - 201 301", "21, Sample Estate, Noida", "Uttar Pradesh", "India")).isTrue();
        assertThat(Names.sameAddress("21, Sample Estate, Noida", "21, Sample Estate, Noida 201301, Uttar Pradesh, India", "Uttar Pradesh", "India")).isTrue();
        assertThat(Names.sameAddress("21, Sample Estate, Noida - 201301", "22, Sample Estate, Noida", "Uttar Pradesh", "India")).isFalse();
        assertThat(Names.sameAddress("21, Sample Estate, Noida - 201301", "21, Sample Estate, Noida - 201307", "Uttar Pradesh", "India")).isFalse();
        assertThat(Names.sameAddress("21, Sample Estate, Noida - 201301", null, "Uttar Pradesh", "India")).isFalse();
        assertThat(Names.samePerson("मीना उदाहरणे", "मीना उदाहरण")).isTrue();
        assertThat(Names.samePerson("Rohan Mehta", "Rahul Mehra")).isFalse();
    }

    @Test
    void taxAndBankNumbersOfOtherCountries() {
        // The examples that python-stdnum publishes for its own checks.
        Map<String, String> real = Map.of("Germany", "DE136695976", "France", "FR40303265045", "United Kingdom", "GB980780684",
                "Spain", "J99216582", "China", "91350100M000100Y43");
        real.forEach((country, number) -> {
            assertThat(Countries.taxNumberOk(country, number)).as(country).isTrue();
            int at = country.equals("China") ? 5 : 6;
            String wrong = number.substring(0, at) + (number.charAt(at) - '0' + 1) % 10 + number.substring(at + 1);
            assertThat(Countries.taxNumberOk(country, wrong)).as(country + " with a wrong digit").isFalse();
        });
        assertThat(Countries.clabeOk("032180000118359719")).isTrue();
        assertThat(Countries.clabeOk("032180000118359718")).isFalse();
        assertThat(Countries.taxNumber("France", "FR 40 303 265 045")).isEqualTo(Countries.taxNumber("France", "303 265 045"));
        assertThat(Countries.taxNumber("United States", "00-1271765")).isEqualTo("001271765");
        assertThat(Countries.taxNumberOk("Japan", "anything")).as("a country without rules").isTrue();
        assertThat(Countries.bankCode("zzmbdeffxxx")).isEqualTo("ZZMBDEFF");
        // Right in every made-up record, so a test file can only fail for the reason it was made for.
        Abroad all = Abroad.load();
        all.applicants().stream().filter(b -> b.country() != null).forEach(b -> {
            assertThat(Countries.taxNumberOk(b.country(), b.taxNumber())).as(b.legalName()).isTrue();
            assertThat(TaxIds.isAccountAbroad(b.accountNumber())).as(b.legalName()).isTrue();
            Countries.Rule rule = Countries.rule(b.country());
            if (rule != null) assertThat(rule.bank().test(b.bankCode())).as(b.legalName()).isTrue();
        });
        all.applicants().stream().filter(b -> b.country() == null).forEach(b -> assertThat(TaxIds.isPan(b.pan()) && TaxIds.gstinChecksumOk(b.gstin())
                && TaxIds.isIfsc(b.ifsc()) && TaxIds.panInside(b.gstin()).equals(b.pan())).as(b.legalName()).isTrue());
    }

    @Test
    void theMadeUpWorldIsValidAndHasNoRepeats() {
        List<Vendor> all = new ArrayList<>(World.vendors());
        for (Scenario s : Scenario.values()) for (int i = 0; i < World.VARIANTS; i++) all.add(World.fresh(s, i));
        assertThat(all).hasSize(285).allMatch(v -> TaxIds.isPan(v.pan()) && TaxIds.gstinChecksumOk(v.gstin())
                && TaxIds.isIfsc(v.ifsc()) && TaxIds.isAccount(v.accountNumber()) && TaxIds.isEmail(v.email())
                && TaxIds.panLetterFor(v.entityType()) == v.pan().charAt(3));
        assertThat(all.stream().map(Vendor::pan).distinct()).hasSize(285);
        assertThat(all.stream().map(Vendor::accountNumber).distinct()).hasSize(285);
        assertThat(all.stream().map(Vendor::legalName).distinct()).hasSize(285);
    }

    @Test
    void readsACleanPdfExactly() throws Exception {
        for (int variant = 0; variant < World.VARIANTS; variant++) {
            Vendor v = World.fresh(Scenario.CLEAN, variant);
            var r = TextReader.read("x.pdf", PacketFactory.build(Scenario.CLEAN, variant));
            assertThat(r.docs()).extracting(DocRead::type).containsExactly(DocType.REGISTRATION_FORM, DocType.GST_CERTIFICATE,
                    DocType.PAN_CARD, DocType.BANK_PROOF);
            assertThat(r.complete()).isTrue();
            DocRead f = r.docs().getFirst(), bank = r.docs().getLast();
            assertThat(f.get("legalName")).isEqualTo(v.legalName());
            assertThat(f.get("tradeName")).isEqualTo(v.tradeName());
            assertThat(f.get("entityType")).isEqualTo(v.entityType());
            assertThat(f.get("requestType")).isEqualTo("New vendor");
            assertThat(f.get("address")).isEqualTo(v.address());
            assertThat(f.get("state")).isEqualTo(v.state());
            assertThat(f.get("pan")).isEqualTo(v.pan());
            assertThat(f.get("gstin")).isEqualTo(v.gstin());
            assertThat(f.get("email")).isEqualTo(v.email());
            assertThat(f.get("phone")).isEqualTo(v.phone());
            assertThat(f.get("accountNumber")).isEqualTo(v.accountNumber());
            assertThat(f.get("signed")).isEqualTo("yes");
            assertThat(f.get("stamped")).isEqualTo(variant % 4 != 3 ? "yes" : "no");
            assertThat(f.get("declaration")).isEqualTo("yes");
            assertThat(bank.get("accountHolder")).isEqualTo(v.accountHolder());
            assertThat(bank.get("accountNumber")).isEqualTo(v.accountNumber());
            assertThat(bank.get("ifsc")).isEqualTo(v.ifsc());
        }
    }

    @Test
    void noticesAnEmptySignatureBox() throws Exception {
        var form = TextReader.read("x.pdf", PacketFactory.build(Scenario.UNSIGNED, 0)).docs().getFirst();
        assertThat(form.get("signed")).isEqualTo("no");
        assertThat(form.get("stamped")).isEqualTo("no");
    }

    @Test
    void scansHoldNoTextAndSamplesAreRepeatable() throws Exception {
        byte[] a = PacketFactory.build(Scenario.CLEAN_SCAN, 1);
        assertThat(TextReader.read("x.pdf", a).picturePages()).containsExactly(1, 2, 3, 4);
        assertThat(PacketFactory.build(Scenario.CLEAN_SCAN, 1)).isEqualTo(a);
        assertThat(PacketFactory.build(Scenario.CLEAN, 1)).isEqualTo(PacketFactory.build(Scenario.CLEAN, 1));
    }
}
