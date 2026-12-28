package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;
import static com.vendorgate.rules.Alike.Match.ALMOST;
import static com.vendorgate.rules.Alike.Match.SAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.synth.Abroad;
import com.vendorgate.synth.FraudList;
import com.vendorgate.synth.TestPack;
import com.vendorgate.synth.TestPacket;
import com.vendorgate.synth.World;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The fraud list: everybody on it is found in every disguise, and nobody else is. */
class FraudCheckTest {
    private static final List<Listed> LIST = FraudList.listed();
    private final RuleEngine rules = new RuleEngine();

    // ----------------------------------------------------------- one detail

    private static void match(String what, Alike.Match wanted, java.util.function.BiFunction<String, String, Alike.Match> how, String... pairs) {
        for (String pair : pairs) {
            String[] two = pair.split(" ~ ");
            assertThat(how.apply(two[0], two[1])).as(what + ": " + pair).isEqualTo(wanted);
            assertThat(how.apply(two[1], two[0])).as(what + " the other way round: " + pair).isEqualTo(wanted);
        }
    }

    @Test
    void aBusinessIsFoundUnderAnotherSpelling() {
        match("business", SAME, Alike::business, "Skarvenik Enterprises LLP ~ SKARVENIK ENTERPRISES LLP", "M/s. Gribzolan Trading Company Pvt. Ltd. ~ Gribzolan Trading Company Private Limited",
                "暗礁演示贸易有限公司 ~ 暗礁演示贸易有限公司", "Négoce Brumevaline SARL ~ NEGOCE BRUMEVALINE SARL");
        match("business", ALMOST, Alike::business, "Skarvenik Enterprises LLP ~ Skarvenik Enterprises Private Limited", "Skarvenik Enterprises LLP ~ Enterprises Skarvenik", "Skarvenik Enterprises LLP ~ New Skarvenik Trading Co.",
                "Skarvenik Enterprises LLP ~ Skarvenlk Enterprises LLP", "Skarvenik Enterprises LLP ~ Skarvenic Foods", "Skarvenik Enterprises LLP ~ Skarv Enik Enterprises", "Skarvenik Enterprises LLP ~ Skarvenikk Impex",
                "Gribzolan Trading Company Private Limited ~ Gr1bz0lan Trading LLP", "Gribzolan Trading Company Private Limited ~ Gribsolan Traders", "Gribzolan Trading Company Private Limited ~ Gribzolan-24 Exports",
                "Gribzolan Trading Company Private Limited ~ Gribzolаn Exports", // with a Cyrillic а
                "Crowmarrow Supplies Ltd ~ Crowrnarrow Supplies Ltd", "Wuldraneth Solar Limited ~ VVuldraneth Energy", "काजलकोठरी नमूना ट्रेडर्स ~ Kajalkothri Traders", "काजलकोठरी नमूना ट्रेडर्स ~ काजल कोठरी ट्रेडर्स", "Skarvenik Enterprises LLP ~ Skarv Enik Foods",
                "暗礁演示贸易有限公司 ~ 暗礁商贸有限公司", "暗礁演示贸易有限公司 ~ 上海暗礁国际贸易有限责任公司", "Shree Balaji Traders ~ Sri Balaji Traders", "Laxmi Textiles ~ Lakshmi Textile Pvt Ltd", "Distribuciones Valtorcaz S.L. ~ Valtorcaz Logística S.A.",
                "नीलकमल नमूना फ़र्नीचर प्राइवेट लिमिटेड ~ Nilkamal Furniture Traders", "नीलकमल फ़र्नीचर ~ Neelkamal Furniture", "गंगोत्री मुद्रण ~ Gangotri Printers", "Tannenfink Möbelbau GmbH ~ Tannenfinck Moebelbau Handels GmbH", "Transports Verdanelle SAS ~ Verdannel Logistique");
        match("business", null, Alike::business, "Skarvenik Enterprises LLP ~ Zyvora Enterprises LLP", "Shree Balaji Traders ~ Shree Balaji Textiles", "Asha Traders ~ Usha Traders", "Sharma Traders ~ Verma Traders",
                "Kota Stone Private Limited ~ Kota Marble Private Limited", "Pune Steel Tubes ~ Pune Steel Pipes", "ABC Foods ~ ABD Foods", "Gribzolan Trading Company Private Limited ~ Trading Company of India Private Limited",
                "暗礁演示贸易有限公司 ~ 云杉演示贸易有限公司", "上海国际贸易有限公司 ~ 北京国际贸易有限公司", "Müller GmbH ~ Schmidt GmbH", "Reliance Industries ~ Reliable Industries", "नमूना ज्योति पैकेजिंग ~ नमूना गंगोत्री पैकेजिंग",
                "Kubrandol Freight Carriers Private Limited ~ Freight Carriers Private Limited", "Sample Industries ~ Demo Industries",
                // The same consonants, but nobody would mix them up.
                "Oakenshade Print Ltd ~ Nadie Conocido S.L.", "Candela Lights ~ Kundli Lights", "Orbital Tools ~ Aravabatal Tools", "नीलकमल फ़र्नीचर ~ Anolakumol Foods");
    }

    @Test
    void aPersonIsFoundByFirstAndLastName() {
        match("person", SAME, Alike::person, "Girish Bahanewala ~ GIRISH BAHANEWALA", "Girish Bahanewala ~ Bahanewala, Girish", "Girish Bahanewala ~ Mr. Girish Bahanewala (Partner)", "假名远 ~ 假名远", "Rakesh Kumar ~ Rakesh Kumar", "Shri Rakesh Kumar ~ Kumar Rakesh");
        match("person", ALMOST, Alike::person, "Girish Bahanewala ~ Gireesh Bahanewala", "Girish Bahanewala ~ G. Bahanewala", "Girish Bahanewala ~ Girish R. Bahanewala", "Girish Bahanewala ~ Girish Ramesh Bahanewala",
                "Girish Bahanewala ~ Girish Bahanevala", "Savitri Naklikar ~ Savithri Naklikar", "देवराज नक़लीकर ~ Devraj Naklikar", "देवराज नक़लीकर ~ देवराज नकलीकर", "Harish Mukhotewala ~ Harish Mukhotewala Garments", "Lakshmi Iyer ~ Laxmi Iyer");
        match("person", null, Alike::person, "Girish Bahanewala ~ Leela Bahanewala", "Girish Bahanewala ~ Girish Testwala", "Ramesh Kumar ~ Rakesh Kumar", "Kiran Shah ~ Karan Shah", "Girish ~ Girish Bahanewala", "R. Kumar ~ Ramesh Kumar",
                "Amit Kumar ~ Amit Kumar Sharma", "Bahanewala ~ Bahanewala", "假名远 ~ 样小明", "Asha Testwala ~ Usha Testwala");
    }

    @Test
    void anAddressIsFoundHoweverItIsWritten() {
        String a = "Unit 407, Mirage Trade Tower, Phantom Lane, Pune - 411037";
        match("address", SAME, Alike::address, a + " ~ UNIT 407 MIRAGE TRADE TOWER PHANTOM LANE PUNE 411037", "虚拟省幻影市假设路72号 ~ 虚拟省 幻影市 假设路 72 号",
                "39, छलावा बाज़ार, दिखावा मार्ग, लखनऊ ~ ३९ छलावा बाजार, दिखावा मार्ग, लखनऊ");
        match("address", ALMOST, Alike::address, a + " ~ 407, Mirage Trade Twr, Phantom Ln, Pune", a + " ~ Phantom Lane, Mirage Trade Tower, 4th floor, 407, Pune, Maharashtra", a + " ~ Shop No. 407, Miraj Trade Tower, Phantom Lane, Pune - 411038",
                "218, Hollow Chambers, Pretend Cross Road, Bengaluru - 560068 ~ No 218 Hollow Chambers, Pretend Cross Rd, Bangalore", "Attrappenstraße 77, 00739 Scheinhausen ~ Attrappenstr. 77, 00739 Scheinhausen", "39, छलावा बाज़ार, दिखावा मार्ग, लखनऊ ~ 39 छलावा बाज़ार, लखनऊ",
                "86 Decoy Wharf, Shamford, ZZ9 4QX ~ Decoy Wharf 86, Shamford");
        match("address", null, Alike::address, a + " ~ Unit 408, Mirage Trade Tower, Phantom Lane, Pune - 411037", a + " ~ Unit 407, Mirage Trade Tower, Phantom Lane, Mumbai - 400001", a + " ~ 407, Some Other Building, Phantom Lane, Pune - 411037", a + " ~ Pune, Maharashtra - 411037",
                "12, MG Road, Pune ~ 12, MG Road, Bengaluru", "71, Sample Industrial Estate, Pune ~ 17, Sample Industrial Estate, Pune", "Plot 5, Industrial Area, Phase 2, Noida ~ Plot 5, Industrial Area, Phase 1, Noida", "Hauptstraße 12, 10115 Berlin ~ Hauptstraße 12, 80331 München",
                "虚拟省幻影市假设路72号 ~ 虚拟省幻影市假设路27号", "虚拟省幻影市假设路72号 ~ 示例省样本市测试路72号");
    }

    @Test
    void emailAndPhoneLeadToTheSameOwner() {
        match("email", SAME, Alike::mail, "accounts@skarvenik.example ~ Accounts@Skarvenik.Example", "girish.bahane@gmail.com ~ girishbahane+vendor@googlemail.com");
        match("email", ALMOST, Alike::mail, "accounts@skarvenik.example ~ billing@skarvenik.example", "accounts@skarvenik.example ~ accounts@skarvenik.co.in", "accounts@skarvenik.example ~ info@mail.skarvenik.com", "accounts@skarvenik.example ~ accounts@skarvenlk.example",
                "accounts@skarvenik.example ~ accounts@skar-venik.example", "accounts@skarvenik.example ~ skarvenik.llp@gmail.com", "girish.bahane@gmail.com ~ girish.bahane@yahoo.com", "girishbahane@outlook.com ~ girishbahame@outlook.com");
        match("email", null, Alike::mail, "accounts@skarvenik.example ~ accounts@zyvora.example", "rahul.sharma1@gmail.com ~ rahul.sharma2@gmail.com", "info@gmail.com ~ info@yahoo.com", "a@nilgiri.example.com ~ a@kaveri.example.com", "info@abc.com ~ info@abd.com", "x@web.de ~ y@web.de");
        for (String web : List.of("www.skarvenik.com", "https://shop.skarvenik.in/contact", "skarvenlk.co.in")) assertThat(Alike.site(web, "accounts@skarvenik.example")).as(web).isEqualTo(ALMOST);
        for (String web : List.of("www.zyvora.com", "none", "www.gmail.com")) assertThat(Alike.site(web, "accounts@skarvenik.example")).as(web).isNull();
        assertThat(Alike.site("www.gmail.com", "x@gmail.com")).isNull();
        match("phone", SAME, Alike::phone, "+91 00000 90211 ~ 00000-90211", "+91 00000 90211 ~ 0091 00000 90211", "+91 00000 90211 ~ +91 00000 11111 / +91 00000 90211", "+91 00000 90211 ~ ०००००९०२११", "+44 20 7946 0958 ~ 020 7946 0958", "+44 (0)20 7946 0958 ~ 020 7946 0958",
                "+91 00000 90211 ~ 00000 11111 00000 90211", "+91 00000 90211 ~ 00000 90211 00000 11111", "+91 00000 90211 ~ 00000 90211 ext. 12", "+91 00000 90211 ~ (91) 00000-90211");
        match("phone", null, Alike::phone, "+91 00000 90211 ~ +91 00000 90212", "+49 00000 90803 ~ +91 00000 90803", "90211 ~ +91 00000 90211", "none ~ none");
    }

    @Test
    void numbersMayHaveOneSlip() {
        match("code", SAME, Alike::code, "ZZTFS2903D ~ ZZTFS2903D");
        match("code", ALMOST, Alike::code, "ZZTFS2903D ~ ZZTFS2908D", "ZZTFS2903D ~ ZZTFS9203D", "ZZTFS2903D ~ ZZTFS29O3D", "ZZTFS2903D ~ ZZTFS290D");
        match("code", null, Alike::code, "ZZTFS2903D ~ ZZTFS2914D", "ZZTFS2903D ~ ZZAFU2910A", "1234567 ~ 1234568");
        match("account", SAME, Alike::account, "996645696284 ~ 996645696284", "996645696284 ~ 000996645696284", "DE26010439152910415873 ~ 10439152910415873", "123456 ~ 123456", "996645696284 ~ AC996645696284SAVINGS");
        match("account", ALMOST, Alike::account, "996645696284 ~ 996645696248", "996645696284 ~ 996645696285");
        match("account", null, Alike::account, "996645696284 ~ 996612345678", "12345 ~ 12345678", "9977 ~ 9977");
    }

    // -------------------------------------------------------- a whole submission

    private static Map<String, String> fields(Vendor v) {
        Map<String, String> f = new LinkedHashMap<>();
        for (String name : List.of("legalName", "tradeName", "entityType", "pan", "gstin", "state", "address", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc", "country", "taxNumber", "bankCode")) {
            if (RuleEngine.onFile(v, name) != null) f.put(name, RuleEngine.onFile(v, name));
        }
        f.put("signed", "yes");
        f.put("declaration", "yes");
        return f;
    }

    private static DocRead doc(DocType type, int page, Map<String, String> fields) {
        return new DocRead(type, "papers.pdf", page, fields, "good", null, "test");
    }

    private static Packet packet(DocRead... docs) {
        return new Packet(new ReadResult(List.of(docs), List.of(), List.of(), List.of(), "test"), Map.of());
    }

    private static Packet papers(Vendor v) {
        Map<String, String> all = fields(v);
        List<DocRead> docs = new ArrayList<>(List.of(doc(REGISTRATION_FORM, 1, all)));
        if (v.country() == null) {
            docs.add(doc(GST_CERTIFICATE, 2, only(all, "legalName", "tradeName", "gstin", "address", "state")));
            docs.add(doc(PAN_CARD, 3, only(all, "legalName", "pan")));
        } else docs.add(doc(TAX_DOCUMENT, 2, only(all, "legalName", "taxNumber", "address", "country")));
        docs.add(doc(BANK_PROOF, 4, only(all, "accountHolder", "accountNumber", "ifsc", "bankCode", "bankName")));
        return packet(docs.toArray(DocRead[]::new));
    }

    private static Map<String, String> only(Map<String, String> all, String... names) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String n : names) if (all.containsKey(n)) out.put(n, all.get(n));
        return out;
    }

    private List<Finding> check(Packet p) {
        return rules.fraud(p, LIST, Map.of());
    }

    /** Somebody with nothing in common with the list, and the changes. */
    private static Vendor honest(String... changes) {
        Vendor v = World.existing(0);
        Map<String, String> f = fields(v);
        for (int i = 0; i < changes.length; i += 2) f.put(changes[i], changes[i + 1]);
        return new Vendor(null, null, f.get("legalName"), f.get("tradeName"), f.get("entityType"), f.get("pan"), f.get("gstin"), f.get("state"), f.get("address"), f.get("contactName"), f.get("email"), f.get("phone"), f.get("bankName"),
                f.get("accountHolder"), f.get("accountNumber"), f.get("ifsc"), f.get("country"), f.get("taxNumber"), f.get("bankCode"));
    }

    @Test
    void nobodyElseIsTakenForOneOfThem() {
        List<Vendor> all = new ArrayList<>(World.vendors());
        all.addAll(World.applicants());
        for (Abroad a : List.of(Abroad.load(), Abroad.ofSamples())) {
            Stream.concat(a.vendors().stream(), a.applicants().stream()).forEach(b -> all.add(new Vendor(null, b.code(), b.legalName(), b.tradeName(), b.entityType(), b.pan(), b.gstin(), b.state(), b.address(), b.contactName(), b.email(), b.phone(),
                    b.bankName(), b.accountHolder(), b.accountNumber(), b.ifsc(), b.country(), b.taxNumber(), b.bankCode())));
        }
        for (int i = 0; i < 60; i++) all.add(TestPacket.unknown(i));
        // One sample is like the list on purpose, and so are some of the test files, see TestPackTest.
        Vendor sample = all.stream().filter(v -> "R-E13".equals(v.vendorCode())).findFirst().orElseThrow();
        assertThat(check(papers(sample))).singleElement().satisfies(f -> {
            assertThat(f.code()).isEqualTo(FraudCheck.SIMILAR);
            assertThat(FraudCheck.entry(f)).isEqualTo("F-0003");
        });
        all.remove(sample);
        Set<String> onPurpose = TestPack.likeTheFraudList();
        all.removeIf(v -> v.pan() != null && onPurpose.contains(v.pan()));
        assertThat(all).hasSizeGreaterThan(700);
        for (Vendor v : all) assertThat(check(papers(v))).as(v.legalName()).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
        // The new accounts of vendors who change theirs, and the holders of accounts that belong to somebody else.
        for (Vendor v : World.vendors()) assertThat(check(papers(honest("accountNumber", World.changedAccount(v))))).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
        World.bankRegistry().stream().filter(b -> !onPurpose.contains(b.accountNumber())).forEach(b -> assertThat(check(papers(honest("accountHolder", b.holderName(), "accountNumber", b.accountNumber(), "ifsc", b.ifsc())))).as(b.holderName()).extracting(Finding::code).containsExactly(FraudCheck.CLEAR));
    }

    @Test
    void everybodyOnTheListIsFoundAndNobodyIsLikeAnother() {
        for (Listed l : LIST) {
            List<Finding> found = check(papers(l.vendor()));
            assertThat(found).as(l.vendor().legalName()).hasSize(1);
            Finding f = found.getFirst();
            assertThat(f.code()).isEqualTo(FraudCheck.LISTED);
            assertThat(f.outcome()).isEqualTo(Outcome.REJECT);
            assertThat(f.group()).isEqualTo(Group.FRAUD);
            assertThat(f.vendorMessage()).isNull();
            assertThat(FraudCheck.entry(f)).isEqualTo(l.vendor().vendorCode());
            assertThat(f.evidence()).filteredOn(e -> e.match() != null).extracting(Evidence::match).allMatch(m -> m.equals("SAME") || m.equals("COMMON"));
            assertThat(rules.decide(found).status()).isEqualTo(Status.REJECTED);
        }
    }

    /** One detail of F-0003 on the papers of somebody else, and what has to come out. */
    @Test
    void oneDetailIsEnough() {
        String[][] cases = {
            {FraudCheck.LISTED, "pan", "ZZTFS2903D"}, {FraudCheck.LISTED, "accountNumber", "996645696284", "ifsc", "ZNDB0000111"}, {FraudCheck.LISTED, "accountNumber", "0099 6645 6962 84", "ifsc", "ZNDB0000903"},
            {FraudCheck.SIMILAR, "accountNumber", "996645696284", "ifsc", "ZSTB0000111"}, {FraudCheck.SIMILAR, "accountNumber", "996645696248", "ifsc", "ZNDB0000903"},
            {FraudCheck.SIMILAR, "pan", "ZZTFS2908D"}, {FraudCheck.SIMILAR, "legalName", "Skarvenik Foods Private Limited"}, {FraudCheck.SIMILAR, "tradeName", "Skarvenik"}, {FraudCheck.SIMILAR, "accountHolder", "SKARVENIK ENTERPRISES"},
            {FraudCheck.SIMILAR, "contactName", "Girish Bahanewala"}, {FraudCheck.SIMILAR, "phone", "00000 90211"}, {FraudCheck.SIMILAR, "email", "sales@skarvenik.in"}, {FraudCheck.SIMILAR, "address", "218 Hollow Chambers, Pretend Cross Road, Bangalore"},
            // The GSTIN of a listed business beside the own PAN: one of the two is not theirs.
            {FraudCheck.ON_PAPER, "gstin", "29ZZTFS2903D1ZX"}, {FraudCheck.SIMILAR, "gstin", "29ZZTFS2903D1Z"}};
        for (String[] c : cases) {
            Packet p = packet(doc(REGISTRATION_FORM, 1, fields(honest(Arrays.copyOfRange(c, 1, c.length)))));
            List<Finding> found = check(p);
            assertThat(found).as(String.join(" ", c)).hasSize(1);
            assertThat(found.getFirst().code()).as(String.join(" ", c)).isEqualTo(c[0]);
            assertThat(FraudCheck.entry(found.getFirst())).as(String.join(" ", c)).isEqualTo("F-0003");
            assertThat(found.getFirst().fields()).as(String.join(" ", c)).containsExactly("REGISTRATION_FORM." + c[1]);
            assertThat(RuleEngine.stops(found)).hasSize(1);
        }
    }

    @Test
    void theGstinAloneShowsThePan() {
        Map<String, String> f = fields(honest("gstin", "27ZZTFS2903D1ZV"));
        f.remove("pan");
        assertThat(check(packet(doc(REGISTRATION_FORM, 1, f)))).extracting(Finding::code).containsExactly(FraudCheck.LISTED);
    }

    @Test
    void whatIsOnlyOnAnotherPaperGoesToAPerson() {
        DocRead form = doc(REGISTRATION_FORM, 1, fields(honest()));
        Finding cheque = check(packet(form, doc(BANK_PROOF, 4, Map.of("accountHolder", "Zyvora", "accountNumber", "996645696284", "ifsc", "ZNDB0000903", "phone", "+91 00000 90211")))).getFirst();
        assertThat(cheque.code()).isEqualTo(FraudCheck.ON_PAPER);
        assertThat(cheque.outcome()).isEqualTo(Outcome.REVIEW);
        assertThat(cheque.fields()).containsExactly("BANK_PROOF.accountNumber"); // the phone number on a cheque is the one of the bank
        Finding invoice = check(packet(form, doc(OTHER, 5, Map.of("legalName", "Skarvenik Enterprises LLP", "phone", "+91 00000 90211")))).getFirst();
        assertThat(invoice.code()).isEqualTo(FraudCheck.SIMILAR);
        assertThat(invoice.fields()).containsExactlyInAnyOrder("OTHER 5 papers.pdf.legalName", "OTHER 5 papers.pdf.phone");
        // An older form was replaced by a clean one. What it said is not forgotten.
        DocRead first = new DocRead(REGISTRATION_FORM, "first.pdf", 1, fields(honest("pan", "ZZTFS2903D")), "good", null, "test");
        Finding old = check(packet(first, form)).getFirst();
        assertThat(old.code()).isEqualTo(FraudCheck.ON_PAPER);
        assertThat(old.fields()).containsExactly("OLD 1 first.pdf.pan");
        // Blank on the form, but shown by the paper that proves it: then it is the one that counts.
        Map<String, String> blank = fields(honest());
        List.of("accountNumber", "ifsc", "accountHolder").forEach(blank::remove);
        Finding taken = check(packet(doc(REGISTRATION_FORM, 1, blank), doc(BANK_PROOF, 4, Map.of("accountHolder", honest().legalName(), "accountNumber", "996645696284", "ifsc", "ZNDB0000903")))).getFirst();
        assertThat(taken.code()).isEqualTo(FraudCheck.LISTED);
        assertThat(taken.fields()).containsExactly("BANK_PROOF.accountNumber");
    }

    @Test
    void withoutAFormThePapersAreCompared() {
        assertThat(check(packet(doc(GST_CERTIFICATE, 1, Map.of("legalName", "Skarvenik Enterprises LLP", "gstin", "29ZZTFS2903D1ZX"))))).extracting(Finding::code).containsExactly(FraudCheck.LISTED);
        assertThat(check(packet(doc(OTHER, 1, Map.of("legalName", "Skarvenik Enterprises LLP"))))).extracting(Finding::code).containsExactly(FraudCheck.SIMILAR);
        List<Finding> nothing = check(packet(doc(OTHER, 1, Map.of())));
        assertThat(nothing).extracting(Finding::code).containsExactly(RuleEngine.NOT_CHECKED);
        assertThat(RuleEngine.stops(nothing)).isEmpty();
        assertThat(rules.fraud(papers(honest()), List.of(), Map.of())).extracting(Finding::code).containsExactly(RuleEngine.NOT_CHECKED);
    }

    /** A second phone number, a director or a website: nobody asks for them, but they can give somebody away. */
    @Test
    void theSmallestDetailsAreCompared() {
        String[][] found = {{"Alternate mobile", "00000 90211"}, {"Director", "Girish Bahanewala"}, {"Second email", "g.b@skarvenik.example"}, {"Website", "www.skarvenik.in"}, {"Branch office", "218 Hollow Chambers, Pretend Cross Rd, Bangalore 560068"},
            {"Earlier name", "Skarvenik Foods"}, {"PAN of the partner", "ZZTFS2903D"}, {"Other account", "9966 4569 6284"}, {"Remarks", "Please call Girish at +91 00000 90211"},
            {"Contact", "+91 00000 11111, info@zyvora.example, billing@skarvenik.example"}, {"Our numbers", "PAN ZZTFS2903D, GSTIN 27ABCDE1234F1Z5"}, {"Partners", "Asha Testwala, Girish Bahanewala"}, {"Home page", "https://www.skarvenik.com/contact?x=1"}};
        for (String[] d : found) {
            Finding f = check(look(d[0], d[1], "VENDOR")).getFirst();
            assertThat(FraudCheck.entry(f)).as(d[0]).isEqualTo("F-0003");
            assertThat(f.outcome()).as(d[0]).isEqualTo(Outcome.REVIEW);
            assertThat(f.fields()).as(d[0]).containsExactly("LOOK papers.pdf.0");
            assertThat(f.evidence()).as(d[0]).anyMatch(e -> e.source().equals(d[0]) && e.value().equals(d[1]) && e.match() != null);
        }
        for (String[] d : new String[][] {{"Capital", "9966 45,69,628"}, {"Vendor since", "2019"}, {"Turnover", "Rs 90,21,100"}, {"Remarks", "We deliver on time"}, {"Fax", "+91 00000 90212"}, {"Nature of business", "Trading and services"}}) {
            assertThat(check(look(d[0], d[1], "VENDOR"))).as(d[0]).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
        }
        // What the form says about the customer or the bank is not about the vendor.
        assertThat(check(look("Phone", "00000 90211", "CUSTOMER"))).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
        assertThat(check(look("Branch phone", "00000 90211", "BANK"))).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
    }

    /** Somebody who wants to hide a detail can write it into another box. */
    @Test
    void aDetailInTheWrongBoxIsFoundAsWell() {
        String[][] cases = {{"contactName", "Asha Testwala, +91 00000 90211", "the same phone number"}, {"address", "12, Sample Road, Pune (accounts@skarvenik.example)", "the same email address"},
            {"phone", "girish@skarvenik.example", "almost the same email address"}, {"tradeName", "www.skarvenik.com", "almost the same trading name"}, {"email", "00000 90211", "the same phone number"}};
        for (String[] c : cases) {
            Finding f = check(packet(doc(REGISTRATION_FORM, 1, fields(honest(c[0], c[1]))))).getFirst();
            assertThat(FraudCheck.entry(f)).as(c[1]).isEqualTo("F-0003");
            assertThat(f.fields()).as(c[1]).containsExactly("REGISTRATION_FORM." + c[0]);
            assertThat(f.explanation()).as(c[1]).startsWith("It has " + c[2] + " as Skarvenik Enterprises LLP. ");
        }
        assertThat(check(packet(doc(REGISTRATION_FORM, 1, fields(honest("contactName", "ZZTFS2903D")))))).extracting(Finding::code).containsExactly(FraudCheck.LISTED);
    }

    /** A text made to keep the server busy must not do so. */
    @Test
    void aVeryLongTextTakesNoTime() {
        for (String text : List.of("a".repeat(200_000), "1".repeat(200_000), "1 (".repeat(60_000), "a.".repeat(100_000), "x@".repeat(100_000), "ab ".repeat(60_000), "暗".repeat(100_000), "A1 ".repeat(60_000), "- ".repeat(100_000))) {
            assertTimeoutPreemptively(Duration.ofSeconds(20), () -> check(look("Remarks", text, "VENDOR")), text.substring(0, 6));
        }
    }

    private static Packet look(String label, String value, String whose) {
        return new Packet(new ReadResult(List.of(doc(REGISTRATION_FORM, 1, fields(honest()))), List.of(), List.of(), List.of(), "test",
                List.of(new Look("papers.pdf", List.of(new Detail(1, label, null, value, null, whose, "clear", null)), List.of(), "test"))), Map.of());
    }

    @Test
    void theSignatureAloneIsEnough() {
        Packet p = papers(honest());
        Finding f = rules.fraud(p, LIST, Map.of("F-0003", 87, "F-0001", 61)).getFirst();
        assertThat(f.code()).isEqualTo(FraudCheck.SIMILAR);
        assertThat(FraudCheck.entry(f)).isEqualTo("F-0003");
        assertThat(f.fields()).containsExactly("REGISTRATION_FORM.signed");
        assertThat(rules.fraud(p, LIST, Map.of("F-0003", 79))).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
    }

    /** A correction by a person does not make a paper disappear. */
    @Test
    void whatWasReadFirstStaysVisible() {
        ReadResult read = new ReadResult(List.of(doc(REGISTRATION_FORM, 1, fields(honest("pan", "ZZTFS2903D")))), List.of(), List.of(), List.of(), "test");
        assertThat(check(new Packet(read, Map.of("REGISTRATION_FORM.pan", honest().pan())))).extracting(Finding::code).containsExactly(FraudCheck.ON_PAPER);
    }

    /** Whoever adds an entry by hand may know only the name, and writes numbers with spaces and in small letters. */
    @Test
    void anEntryTypedByHandWorksAsWell() {
        Listed name = new Listed(new Vendor(1L, "F-0025", "Kaveri Textiles", null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null), "DEFAULTER", null, LocalDate.of(2026, 12, 1));
        assertThat(rules.fraud(packet(doc(REGISTRATION_FORM, 1, fields(honest("legalName", "Cauvery Textiles Pvt Ltd")))), List.of(name), Map.of())).extracting(Finding::code).containsExactly(FraudCheck.CLEAR);
        Finding f = rules.fraud(packet(doc(REGISTRATION_FORM, 1, fields(honest("legalName", "Kaveri Textile Pvt Ltd")))), List.of(name), Map.of()).getFirst();
        assertThat(f.code()).isEqualTo(FraudCheck.SIMILAR);
        assertThat(f.evidence()).extracting(Evidence::source).doesNotContain(FraudCheck.REASON);
        Vendor typed = new Vendor(2L, "F-0026", "Somebody", null, null, " zztfs 2903 d ", null, null, null, null, null, "0 00000 90211", null, null, "9966-4569-6284", " zndb0000903", null, null, null);
        for (String[] c : new String[][] {{"pan", "ZZTFS2903D"}, {"accountNumber", "996645696284"}, {"phone", "+91 00000 90211"}}) {
            assertThat(FraudCheck.isMatch(rules.fraud(packet(doc(REGISTRATION_FORM, 1, fields(honest(c)))), List.of(new Listed(typed, "FRAUD", "", LocalDate.now())), Map.of()).getFirst())).as(c[0]).isTrue();
        }
    }

    @Test
    void itIsMarkedInTheListOfDetailsAndLeadsTheSummary() {
        Packet p = packet(doc(REGISTRATION_FORM, 1, fields(honest("phone", "+91 00000 90211", "email", "sales@skarvenik.in", "ifsc", "ZNDB11"))));
        List<Finding> all = new ArrayList<>(rules.format(p));
        all.addAll(check(p));
        assertThat(rules.decide(all).summary()).startsWith("Similar to a vendor on the fraud list (+");
        assertThat(rules.decide(all).owner()).isEqualTo("REVIEWER");
        Sheet.Doc form = Sheet.of(p, all, null).getFirst();
        assertThat(form.boxes()).filteredOn(b -> b.state() == Sheet.State.FRAUD).extracting(Sheet.Box::field).containsExactly("email", "phone");
        assertThat(form.boxes()).filteredOn(b -> "phone".equals(b.field())).singleElement().satisfies(b -> assertThat(b.notes()).contains("The same as on the fraud list: F-0003, Skarvenik Enterprises LLP."));
        assertThat(form.boxes()).filteredOn(b -> "email".equals(b.field())).singleElement().satisfies(b -> assertThat(b.notes().getFirst()).startsWith("Almost the same as \"accounts@skarvenik.example\" on the fraud list: F-0003"));
    }
}
