package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Alike.Match;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Compares every detail of a submission with every business on the fraud list.
 *
 * The same PAN, tax number or bank account is the same business, so it is rejected. Anything else that is the same or
 * nearly the same can be the same people under a new name or a coincidence, so a person compares the two. The vendor is
 * never told about either of them.
 */
public final class FraudCheck {
    private FraudCheck() {}

    /** It is one of them. */
    public static final String LISTED = "FRAUD_LISTED";
    /** One of its papers belongs to one of them. */
    public static final String ON_PAPER = "FRAUD_LISTED_ON_PAPER";
    /** Something about it is the same as at one of them. */
    public static final String SIMILAR = "FRAUD_SIMILAR";
    public static final String CLEAR = "FRAUD_CLEAR";

    /** Percent of likeness from which two signatures are from the same hand. Those of 690 other businesses stayed below 77, also on noisy scans, and another one of the same person was always above 85. */
    public static final int SAME_HAND = 80;
    /** More than that nobody reads. The worst ones come first. */
    private static final int MOST = 5;

    /** What is compared. The branch of a bank, the city or the type of business is the same for very many vendors, so those are only shown. */
    private static final List<String> COMPARED = List.of("legalName", "tradeName", "contactName", "pan", "gstin", "taxNumber", "address", "phone", "email", "accountHolder", "accountNumber"),
            SHOWN = List.of("legalName", "tradeName", "entityType", "contactName", "pan", "gstin", "taxNumber", "country", "address", "state", "phone", "email", "bankName", "accountHolder", "accountNumber", "ifsc", "bankCode"),
            NAMES = List.of("legalName", "tradeName", "accountHolder"), A_NAME = List.of("legalName", "tradeName", "accountHolder", "contactName"), BANKS_OWN = List.of("contactName", "address", "phone", "email");
    /** The labels of the lines that say who on the list it is. */
    public static final String WHO = "On the fraud list", KIND = "Why it is there", SINCE = "Since", REASON = "What happened";

    /**
     * One value of the submission.
     *
     * @param field  the kind of detail, or null for one that nobody asked for
     * @param label  what it is called
     * @param key    the box it stands in, for {@link Finding#fields()}
     * @param place  where that is, or null for its own box on the form
     * @param counts true for the value that the other checks go by, and not one on a paper beside it
     * @param bank   which bank the account is at, or null
     * @param inside everything that can be found in the text
     */
    private record Seen(String field, String label, String value, String key, String place, boolean counts, String bank, Inside inside) {
        Seen(String field, String label, String value, String key, String place, boolean counts, String bank) {
            this(field, label, value, key, place, counts, bank, Inside.of(value));
        }
    }

    /**
     * @param listed   the value on the list
     * @param type     what kind of detail that is there
     * @param note     what else there is to know about it, or null
     * @param business true when only one business can have it
     */
    private record Hit(Seen seen, Match match, String listed, String type, String note, boolean business) {
        /** What the two have in common: the name of the box, unless something else was written into it. */
        String what() {
            return name(seen.field() == null || !type.equals(seen.field()) && !(A_NAME.contains(type) && A_NAME.contains(seen.field())) ? type : seen.field());
        }

        /** Where it stands and what it is on the list, as far as that is not clear from the row it is shown in. */
        String remark() {
            String there = note != null ? note : type.equals(seen.field()) ? null : "On the list it is the " + name(type) + ".";
            return seen.place() == null ? there : there == null ? seen.place() : seen.place() + ". " + there;
        }
    }

    /** The details of one entry in the form in which they are compared. */
    private record Entry(Listed listed, String pan, String gstin, String tax, String account, String bank, boolean person) {
        static Entry of(Listed l) {
            Vendor v = l.vendor();
            String gstin = blank(TaxIds.clean(v.gstin())), pan = blank(TaxIds.clean(v.pan()));
            if (pan == null && TaxIds.isGstinShape(gstin)) pan = TaxIds.panInside(gstin);
            boolean person = TaxIds.isPerson(pan) || v.entityType() != null && v.entityType().toLowerCase(Locale.ROOT).matches(".*(propriet|individual|freelanc|einzelunter|auto-?entrepreneur|autónomo).*");
            return new Entry(l, pan, gstin, blank(Countries.taxNumber(TaxIds.country(v.country()), v.taxNumber())), blank(TaxIds.clean(v.accountNumber())), FraudCheck.bank(v.ifsc(), v.bankCode()), person);
        }

        Vendor vendor() {
            return listed.vendor();
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    /** The first four letters of an IFSC are the bank, whichever branch it is. */
    private static String bank(String ifsc, String code) {
        String i = blank(TaxIds.clean(ifsc)), c = blank(Countries.bankCode(code));
        return TaxIds.isIfsc(i) ? i.substring(0, 4) : c;
    }

    /**
     * @param hands how much the signature on the form looks like the one of an entry, in percent, by the number of that
     *              entry. Entries without a signature are not in here
     */
    static List<Finding> check(Packet p, List<Listed> list, Map<String, Integer> hands) {
        if (list.isEmpty()) {
            return List.of(new Finding(RuleEngine.NOT_CHECKED, Group.FRAUD, Outcome.NOTE, "The fraud list is empty, so there was nothing to compare with", "Nobody is on it at the moment.", List.of(), null));
        }
        List<Seen> all = seen(p);
        record Result(Finding finding, int weight) {}
        List<Result> found = new ArrayList<>();
        for (Listed l : list) {
            Entry e = Entry.of(l);
            List<Hit> hits = new ArrayList<>(all.stream().map(s -> hit(s, e, p)).filter(Objects::nonNull).toList());
            Integer hand = hands.get(l.vendor().vendorCode());
            boolean sameHand = hand != null && hand >= SAME_HAND;
            if (hits.isEmpty() && !sameHand) continue;
            Finding f = finding(p, e, hits, hand);
            int weight = hits.stream().mapToInt(h -> h.match() == Match.SAME ? 2 : 1).sum() + (sameHand ? 2 : 0);
            found.add(new Result(f, weight + (f.outcome() == Outcome.REJECT ? 2000 : f.code().equals(ON_PAPER) ? 1000 : 0)));
        }
        if (!found.isEmpty()) return found.stream().sorted(Comparator.comparingInt(Result::weight).reversed()).limit(MOST).map(Result::finding).toList();
        List<String> compared = new ArrayList<>(COMPARED.stream().filter(f -> all.stream().anyMatch(s -> f.equals(s.field()))).map(FraudCheck::name).toList());
        if (!hands.isEmpty()) compared.add("signature");
        if (compared.isEmpty()) {
            return List.of(new Finding(RuleEngine.NOT_CHECKED, Group.FRAUD, Outcome.NOTE, "Nothing to compare with the fraud list: no name or number was found", "It is compared once there is one.", List.of(), null));
        }
        return List.of(new Finding(CLEAR, Group.FRAUD, Outcome.PASS, "Nothing is like a vendor on the fraud list",
                "Compared with " + (list.size() == 1 ? "the one fraud or defaulter vendor" : "all " + list.size() + " fraud and defaulter vendors") + " on the list: " + String.join(", ", compared) + ".", List.of(), null));
    }

    // ------------------------------------------------------- what the papers say

    private static List<Seen> seen(Packet p) {
        List<Seen> out = new ArrayList<>();
        Set<String> told = new HashSet<>();
        boolean form = p.has(REGISTRATION_FORM);
        for (String f : COMPARED) {
            DocType on = form ? FieldChecks.doc(p, f) : first(p, f);
            String v = form ? p.get(REGISTRATION_FORM, f) : on == null ? null : p.written(on, f);
            if (v != null) add(out, told, new Seen(f, RuleEngine.label(f), v, on + "." + f, on == REGISTRATION_FORM ? null : "On " + RuleEngine.called(on), true, bankOn(p.doc(on))));
        }
        // The papers with the corrections of a person, then all of them as they came, also the copies that were replaced.
        List<DocRead> papers = new ArrayList<>();
        for (DocType t : DocType.values()) if (t != DocType.OTHER && p.has(t)) papers.add(p.doc(t));
        papers.addAll(p.read.docs());
        for (DocRead d : papers) {
            boolean old = d.type() != DocType.OTHER && !same(d, p.doc(d.type()));
            String key = old ? Sheet.oldKey(d) : FieldChecks.key(d), place = (old ? "On an older copy: page " : "On " + FieldChecks.the(d) + ", page ") + d.page() + " of " + d.fileName();
            for (String f : COMPARED) {
                String v = d.get(f);
                // On a bank letter these are the ones of the bank.
                if (v == null || Packet.placeholder(v) || d.type() == BANK_PROOF && BANKS_OWN.contains(f)) continue;
                add(out, told, new Seen(f, RuleEngine.label(f), v, key + "." + f, place, false, bankOn(d)));
            }
        }
        for (Look l : p.read.looks()) {
            for (int i = 0; i < l.details().size(); i++) {
                Detail x = l.details().get(i);
                if (x.value() == null || !FieldChecks.theirs(x) || x.whose().equals("BANK") && !"accountNumber".equals(x.field()) && !"accountHolder".equals(x.field())) continue;
                if (x.field() != null && !COMPARED.contains(x.field())) continue;
                String label = x.english() != null ? x.english() : x.label();
                add(out, told, new Seen(x.field(), x.field() == null ? label : RuleEngine.label(x.field()), x.value(), "LOOK " + l.fileName() + "." + i,
                        "\"" + label.strip().replaceFirst("[:：]$", "") + "\" on page " + x.page() + " of " + l.fileName(), false, null));
            }
        }
        return out;
    }

    private static void add(List<Seen> out, Set<String> told, Seen s) {
        if (told.add(s.field() + " " + Alike.bare(s.value()))) out.add(s);
    }

    /** Without a form, the first paper that says it. */
    private static DocType first(Packet p, String field) {
        for (DocType t : DocType.values()) if (!(t == BANK_PROOF && BANKS_OWN.contains(field)) && t != DocType.OTHER && p.written(t, field) != null) return t;
        return null;
    }

    private static boolean same(DocRead a, DocRead b) {
        return b != null && a.page() == b.page() && a.fileName().equals(b.fileName());
    }

    private static String bankOn(DocRead d) {
        return d == null ? null : bank(d.get("ifsc"), d.get("bankCode"));
    }

    // ------------------------------------------------------------ one by one

    private static Hit hit(Seen s, Entry e, Packet p) {
        Hit own = s.field() == null ? null : itself(s, e, p);
        return own != null ? own : anything(s, e, p);
    }

    /** A detail and the same detail on the list. */
    private static Hit itself(Seen s, Entry e, Packet p) {
        Vendor v = e.vendor();
        return switch (s.field()) {
            case "pan" -> pan(s, TaxIds.clean(s.value()), e, p);
            case "gstin" -> gstin(s, TaxIds.clean(s.value()), e, p);
            case "taxNumber" -> tax(s, e, p);
            case "accountNumber" -> account(s, TaxIds.clean(s.value()), e);
            case "phone" -> hit(s, Alike.phone(s.value(), v.phone()), v.phone(), "phone");
            case "email" -> hit(s, Alike.mail(s.value(), v.email()), v.email(), "email");
            case "address" -> hit(s, Alike.address(s.value(), v.address()), v.address(), "address");
            case "contactName" -> person(s, e);
            default -> name(s, e);
        };
    }

    private static Hit hit(Seen s, Match m, String listed, String type) {
        return m == null ? null : new Hit(s, m, listed, type, null, false);
    }

    private static Hit pan(Seen s, String code, Entry e, Packet p) {
        if (TaxIds.isGstinShape(code)) return gstin(s, code, e, p);
        Match m = Alike.code(code, e.pan());
        return m == null ? null : new Hit(s, m, e.pan(), "pan", null, m == Match.SAME);
    }

    /** The PAN is a part of it. With another state in front it is still the same business. */
    private static Hit gstin(Seen s, String code, Entry e, Packet p) {
        if (!TaxIds.isGstinShape(code)) return hit(s, e.gstin() == null || code == null || code.length() < 13 || Typos.distance(code, e.gstin()) > 2 ? null : Match.ALMOST, e.gstin(), "gstin");
        String pan = TaxIds.panInside(code);
        Match m = Alike.code(pan, e.pan());
        if (m == null) return null;
        // Beside a valid PAN of somebody else, one of the two numbers is not theirs, and a person has to find out which.
        String own = p.code(REGISTRATION_FORM, "pan");
        boolean counts = s.counts() && (!TaxIds.isPan(own) || own.equals(pan));
        Seen seen = new Seen(s.field(), s.label(), s.value(), s.key(), s.place(), counts, s.bank(), s.inside());
        if (e.gstin() == null) return new Hit(seen, Match.ALMOST, e.pan(), "gstin", "The list has only the PAN, which is a part of the GSTIN.", m == Match.SAME);
        return new Hit(seen, code.equals(e.gstin()) ? Match.SAME : Match.ALMOST, e.gstin(), "gstin", m == Match.SAME && !code.equals(e.gstin()) ? "The PAN inside is the same." : null, m == Match.SAME);
    }

    private static Hit tax(Seen s, Entry e, Packet p) {
        String country = TaxIds.country(e.vendor().country()), here = p.country();
        if (e.tax() == null) return null;
        Match m = Alike.code(Countries.taxNumber(country, s.value()), e.tax());
        boolean sameCountry = country == null || here == null || country.equals(here);
        // Another country can give out the same few digits.
        return m == null || !sameCountry && (m == Match.ALMOST || e.tax().length() < 9) ? null : new Hit(s, m, e.vendor().taxNumber(), "taxNumber", null, m == Match.SAME && sameCountry);
    }

    private static Hit account(Seen s, String code, Entry e) {
        Match m = Alike.account(code, e.account());
        boolean otherBank = s.bank() != null && e.bank() != null && !s.bank().equals(e.bank()) && !TaxIds.isIbanShape(code);
        return m == null || otherBank && m == Match.ALMOST ? null : new Hit(s, m, e.vendor().accountNumber(), "accountNumber", otherBank ? "On the list it is at another bank." : null, m == Match.SAME && !otherBank);
    }

    /** The people on the list: whoever is to be contacted, and the owner when the business is one person. */
    private static Hit person(Seen s, Entry e) {
        Hit best = null;
        for (String f : List.of("contactName", "legalName", "accountHolder")) {
            String who = RuleEngine.onFile(e.vendor(), f);
            if (who == null || !f.equals("contactName") && !e.person() && known(e)) continue;
            best = better(best, hit(s, Alike.person(s.value(), who), who, f), s);
        }
        return best;
    }

    private static boolean known(Entry e) {
        return e.vendor().entityType() != null || e.pan() != null;
    }

    /** A business can hide behind any of its names: under a trading name, or as the owner of the account. */
    private static Hit name(Seen s, Entry e) {
        Hit best = person(s, e);
        for (String f : NAMES) {
            String who = RuleEngine.onFile(e.vendor(), f);
            // The name of a person is compared as one. Two strangers can have the same surname.
            if (who == null || e.person() && !f.equals("tradeName")) continue;
            best = better(best, hit(s, Alike.business(s.value(), who), who, f), s);
        }
        return best;
    }

    /** The same detail on both sides says more than another one that happens to fit as well. */
    private static Hit better(Hit a, Hit b, Seen s) {
        if (a == null || b == null) return a == null ? b : a;
        if (a.match() != b.match()) return a.match() == Match.SAME ? a : b;
        return !a.type().equals(s.field()) && b.type().equals(s.field()) ? b : a;
    }

    /**
     * What a text can hold besides the detail it stands for: a second phone number, a website, the name of a director, or a
     * number in the wrong box.
     *
     * @param codes   PANs and GSTINs
     * @param numbers phone numbers and accounts, digits only
     */
    private record Inside(List<String> mails, List<String> webs, List<String> codes, List<String> numbers, boolean name, boolean address) {
        // Every one of them starts only where a word starts. Otherwise a very long text without spaces takes forever.
        private static final Pattern MAIL = Pattern.compile("(?<![^\\s,;:<>()@])[^\\s,;:<>()@]++@[^\\s,;:<>()@]+"), CODE = Pattern.compile("(?<![A-Z0-9])(\\d{2})?[A-Z]{5}\\d{4}[A-Z]([1-9A-Z]Z[0-9A-Z])?(?![A-Z0-9])"),
                WEB = Pattern.compile("(?i)https?://\\S+|(?<![@\\p{L}\\d.-])[\\p{L}\\d-]{3,}+(\\.[\\p{L}\\d-]{2,}+)++(?!@)"), NUMBER = Pattern.compile("\\+?\\d[\\d\\s().-]{6,}\\d");

        static Inside of(String text) {
            long letters = text.codePoints().filter(Character::isLetter).count();
            boolean digits = text.codePoints().anyMatch(Character::isDigit);
            return new Inside(all(MAIL, text), all(WEB, text), all(CODE, text.toUpperCase(Locale.ROOT)), all(NUMBER, text), letters >= 3 && !digits && text.indexOf('@') < 0 && text.length() <= 120, letters >= 3 && digits && text.length() >= 12);
        }

        private static List<String> all(Pattern p, String text) {
            return p.matcher(text).results().map(MatchResult::group).distinct().limit(20).toList();
        }
    }

    private static Hit anything(Seen s, Entry e, Packet p) {
        Vendor v = e.vendor();
        Inside in = s.inside();
        Hit best = null;
        for (String x : in.codes()) best = better(best, pan(s, x, e, p), s);
        for (String x : in.numbers()) {
            best = better(best, hit(s, Alike.phone(x, v.phone()), v.phone(), "phone"), s);
            // Any number with one other digit would be too much: nobody says that it is an account.
            Hit account = account(s, x.replaceAll("\\D", ""), e);
            if (account != null && account.match() == Match.SAME) best = better(best, account, s);
        }
        for (String x : in.mails()) best = better(best, hit(s, Alike.mail(x, v.email()), v.email(), "email"), s);
        for (String x : in.webs()) {
            Match m = Alike.site(x, v.email());
            if (m != null) best = better(best, new Hit(s, m, v.email(), "website", "On the list it is in the email address.", false), s);
        }
        if (in.name()) best = better(best, name(s, e), s);
        if (in.address()) best = better(best, hit(s, Alike.address(s.value(), v.address()), v.address(), "address"), s);
        return best;
    }

    // ------------------------------------------------------------- in words

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private static Finding finding(Packet p, Entry e, List<Hit> hits, Integer hand) {
        List<Hit> its = hits.stream().filter(h -> h.business() && h.seen().counts()).toList(), papers = hits.stream().filter(h -> h.business() && !h.seen().counts()).toList();
        Vendor v = e.vendor();
        String who = v.legalName() + (v.tradeName() == null || Names.compare(v.legalName(), v.tradeName()) == Names.Match.SAME ? "" : " (" + v.tradeName() + ")"), kind = e.listed().kind().equals("DEFAULTER") ? "Defaulter" : "Fraud";
        String code, title, why;
        if (!its.isEmpty()) {
            boolean onlyAccount = its.stream().allMatch(h -> h.type().equals("accountNumber"));
            code = LISTED;
            title = onlyAccount ? "The bank account belongs to a vendor on the fraud list" : "This vendor is on the fraud list";
            why = "It has the same " + said(its) + " as " + who + "." + (onlyAccount ? " Whatever the business calls itself, the money would go to the same people." : "");
        } else if (!papers.isEmpty()) {
            code = ON_PAPER;
            title = "One of the papers belongs to a vendor on the fraud list";
            why = "One of the papers has the same " + said(papers) + " as " + who + ". It is not the one that counts for this case, but the two may belong together. A person has to find out what they have to do with each other.";
        } else {
            code = SIMILAR;
            title = "Similar to a vendor on the fraud list";
            List<Hit> same = hits.stream().filter(h -> h.match() == Match.SAME).toList(), almost = hits.stream().filter(h -> h.match() == Match.ALMOST).toList();
            why = (hits.isEmpty() ? "" : "It has " + (same.isEmpty() ? "almost the same " + said(almost) + " as " + who : "the same " + said(same) + " as " + who + (almost.isEmpty() ? "" : ", and almost the same " + said(almost))) + ". ")
                    + (hand != null && hand >= SAME_HAND ? "The signature looks like the one of " + who + ", to " + hand + "%. " : "")
                    + "It can be the same people under a new name, or a coincidence. Compare the two before you decide.";
        }
        List<Evidence> evidence = new ArrayList<>(List.of(new Evidence(WHO, v.vendorCode() + ", " + who), new Evidence(KIND, kind)));
        if (e.listed().since() != null) evidence.add(new Evidence(SINCE, DAY.format(e.listed().since())));
        if (e.listed().reason() != null && !e.listed().reason().isBlank()) evidence.add(new Evidence(REASON, e.listed().reason()));
        evidence.addAll(table(p, e, hits, hand));
        Set<String> fields = new LinkedHashSet<>();
        hits.forEach(h -> fields.add(h.seen().key()));
        if (hand != null && hand >= SAME_HAND) fields.add(REGISTRATION_FORM + ".signed");
        return new Finding(code, Group.FRAUD, code.equals(LISTED) ? Outcome.REJECT : Outcome.REVIEW, title, why, evidence, null, List.copyOf(fields));
    }

    /** "PAN, phone number and address" */
    private static String said(List<Hit> hits) {
        List<String> what = hits.stream().map(Hit::what).distinct().toList();
        return what.size() == 1 ? what.getFirst() : String.join(", ", what.subList(0, what.size() - 1)) + " and " + what.getLast();
    }

    /** What a detail is called inside a sentence. */
    private static String name(String field) {
        return switch (field) {
            case "pan" -> "PAN";
            case "gstin" -> "GSTIN";
            case "phone" -> "phone number";
            case "email" -> "email address";
            case "website" -> "web address";
            case "address" -> "address";
            case "accountHolder" -> "account holder";
            case "accountNumber" -> "bank account";
            default -> RuleEngine.label(field).toLowerCase(Locale.ROOT).replace(" of business", "");
        };
    }

    /** Every detail side by side, also the ones that differ, so that a person can judge without looking anything up. */
    private static List<Evidence> table(Packet p, Entry e, List<Hit> hits, Integer hand) {
        List<Evidence> out = new ArrayList<>();
        Map<String, Hit> best = new LinkedHashMap<>();
        for (Hit h : hits) if (h.seen().field() != null) best.merge(h.seen().field(), h, (a, b) -> b.business() && !a.business() || b.business() == a.business() && b.match() == Match.SAME && a.match() == Match.ALMOST ? b : a);
        boolean form = p.has(REGISTRATION_FORM);
        for (String f : SHOWN) {
            Hit h = best.get(f);
            DocType on = form ? FieldChecks.doc(p, f) : first(p, f);
            String here = h != null ? h.seen().value() : form ? p.get(REGISTRATION_FORM, f) : on == null ? null : p.written(on, f), there = h != null ? h.listed() : blank(RuleEngine.onFile(e.vendor(), f));
            if (here == null && there == null) continue;
            String match = h != null ? h.match().name() : here == null || there == null ? null : equal(f, here, there) ? "COMMON" : "DIFFERENT", note = null;
            if (h != null) note = h.remark();
            else if (here != null && form && on != REGISTRATION_FORM) note = "On " + RuleEngine.called(on);
            out.add(new Evidence(RuleEngine.label(f), here, there, match, note));
        }
        for (Hit h : hits) if (h.seen().field() == null) out.add(new Evidence(h.seen().label(), h.seen().value(), h.listed(), h.match().name(), h.remark()));
        if (hand != null) out.add(new Evidence(RuleEngine.label("signed"), "On the form", "On the list", hand >= SAME_HAND ? Match.SAME.name() : "DIFFERENT", hand >= SAME_HAND ? hand + "% alike" : null));
        return out;
    }

    /**
     * Every detail of a submission beside the ones of another vendor or case, compared in exactly the same way as with an
     * entry of the fraud list. It says nothing about fraud, only what is the same.
     */
    public static List<Evidence> beside(Packet p, Vendor other) {
        Entry e = Entry.of(new Listed(other, "FRAUD", null, null));
        List<Hit> hits = seen(p).stream().map(s -> hit(s, e, p)).filter(Objects::nonNull).toList();
        return table(p, e, hits, null).stream().map(x -> x.note() == null ? x : new Evidence(x.source(), x.value(), x.listed(), x.match(),
                x.note().replace("On the list it is", "There it is").replace("The list has only the PAN", "There it is only the PAN"))).toList();
    }

    /** For the details that are only shown. */
    private static boolean equal(String field, String a, String b) {
        return switch (field) {
            case "ifsc" -> TaxIds.clean(a).equals(TaxIds.clean(b));
            case "bankCode" -> Countries.bankCode(a).equals(Countries.bankCode(b));
            case "country" -> TaxIds.country(a).equals(TaxIds.country(b));
            case "state" -> India.stateOr(a).equalsIgnoreCase(India.stateOr(b));
            default -> Names.compare(a, b) == Names.Match.SAME;
        };
    }

    /** The number on the list of the vendor that a finding is about, or null for any other finding. */
    public static String entry(Finding f) {
        if (f.group() != Group.FRAUD || !isMatch(f)) return null;
        return f.evidence().stream().filter(x -> x.source().equals(WHO)).map(x -> x.value().replaceFirst(",.*", "")).findFirst().orElse(null);
    }

    /** What a finding says about one box, or null when that box has nothing to do with it. */
    static String about(Finding f, String label) {
        Evidence row = f.evidence().stream().filter(x -> x.source().equals(label) && x.match() != null).findFirst().orElse(null), who = f.evidence().stream().filter(x -> x.source().equals(WHO)).findFirst().orElse(null);
        if (row == null || who == null) return null;
        return (row.match().equals(Match.SAME.name()) ? "The same as on the fraud list" : "Almost the same as \"" + row.listed() + "\" on the fraud list") + ": " + who.value() + ".";
    }

    /** True for a finding that names a vendor on the list. */
    public static boolean isMatch(Finding f) {
        return List.of(LISTED, ON_PAPER, SIMILAR).contains(f.code());
    }

    /** Matches that nobody could see before, because the list or what is known about the submission has changed since. */
    public static List<Finding> added(List<Finding> now, List<Finding> before) {
        List<Finding> had = before.stream().filter(FraudCheck::isMatch).toList();
        if (had.size() >= MOST) return List.of();
        return now.stream().filter(FraudCheck::isMatch).filter(f -> had.stream().noneMatch(h -> Objects.equals(entry(h), entry(f)) && h.outcome().compareTo(f.outcome()) >= 0)).toList();
    }
}
