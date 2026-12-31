package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;

import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.Conflict;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.Vendor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every detail on every document, each with what is known about it: right, wrong, missing, or read with nothing to check
 * it against. It adds no rules of its own. What it says comes from the findings and from the same checks.
 */
public final class Sheet {
    private Sheet() {}

    /**
     * FRAUD: a vendor on the fraud list has the same or nearly the same. WRONG: the vendor has to correct it. MISSING: it has to be there and is not. CHECK: a person should look at it.
     * RIGHT: a check confirmed it. READ: nothing to check it with. TAKEN: blank here, but another document shows it.
     * BLANK: empty, and that is allowed.
     */
    public enum State { FRAUD, WRONG, MISSING, CHECK, RIGHT, READ, TAKEN, BLANK }

    /**
     * @param field   null for a detail that nobody asked for
     * @param printed the label as it is on the page, if AI saw it
     * @param english that label in English, if it is in another language
     * @param detail  what AI saw in this place, or null
     */
    public record Box(String key, String field, String label, String printed, String english, String value, State state, List<String> notes, Detail detail) {}

    /**
     * @param read    null for a document that is missing
     * @param blurred nobody can read it, so nobody can say what is missing on it
     */
    public record Doc(String key, DocType type, String title, DocRead read, boolean used, boolean blurred, int lastPage, List<Box> boxes) {}

    private static final List<String> FORM = List.of("requestType", "legalName", "tradeName", "entityType", "address", "state", "country", "pan", "gstin", "taxNumber", "msme", "contactName", "email", "phone",
            "bankName", "accountHolder", "accountNumber", "ifsc", "bankCode", "declaration", "date", "signed", "stamped");
    private static final Map<DocType, List<String>> EXPECTED = Map.of(GST_CERTIFICATE, List.of("gstin", "legalName", "tradeName", "entityType", "address", "state"), PAN_CARD, List.of("pan", "legalName"),
            TAX_DOCUMENT, List.of("legalName", "taxNumber", "address", "country"), BANK_PROOF, List.of("bankName", "accountHolder", "accountNumber", "ifsc", "bankCode"));
    private static final Map<DocType, Set<String>> CORE = Map.of(GST_CERTIFICATE, Set.of("gstin", "legalName"), PAN_CARD, Set.of("pan", "legalName"), TAX_DOCUMENT, Set.of("legalName", "taxNumber"),
            BANK_PROOF, Set.of("accountHolder", "accountNumber", "ifsc"));
    private static final Set<String> ONLY_INDIA = Set.of("pan", "gstin", "ifsc", "msme", "state", "entityType"), ONLY_ABROAD = Set.of("taxNumber", "bankCode"),
            OPTIONAL = Set.of("requestType", "tradeName", "msme", "bankName", "date", "stamped"), TICKS = Set.of("signed", "stamped", "declaration");
    private static final List<String> NOT_SHOWN = List.of("language", TextReader.TYPED, Readings.SEEN_ONCE);

    /** Findings that are always about the same details of the vendor. All others say it themselves. */
    private static final Map<String, List<String>> ABOUT = Map.ofEntries(Map.entry("PAN_FORMAT", List.of("pan")), Map.entry("GSTIN_FORMAT", List.of("gstin")), Map.entry("GSTIN_CHECKSUM", List.of("gstin")),
            Map.entry("GSTIN_STATE_CODE", List.of("gstin")), Map.entry("IFSC_FORMAT", List.of("ifsc")), Map.entry("ACCOUNT_FORMAT", List.of("accountNumber")), Map.entry("EMAIL_FORMAT", List.of("email")),
            Map.entry("TAX_NUMBER_FORMAT", List.of("taxNumber")), Map.entry("TAX_NUMBER_OTHER_COUNTRY", List.of("taxNumber", "country")), Map.entry("BANK_CODE_FORMAT", List.of("bankCode")),
            Map.entry("GSTIN_PAN_MISMATCH", List.of("pan", "gstin")), Map.entry("GSTIN_STATE_MISMATCH", List.of("gstin", "state")), Map.entry("ENTITY_TYPE_MISMATCH", List.of("entityType", "pan")),
            Map.entry("NOT_SIGNED", List.of("signed")), Map.entry("SIGNED_ELECTRONICALLY", List.of("signed")), Map.entry("SIGNATURE_LOOKS_TYPED", List.of("signed")), Map.entry("SIGNATURE_NOT_FOUND", List.of("signed")), Map.entry("DECLARATION_NOT_TICKED", List.of("declaration")), Map.entry("GSTIN_NOT_REGISTERED", List.of("gstin")), Map.entry("GST_CANCELLED", List.of("gstin")),
            Map.entry("GSTIN_OTHER_BUSINESS", List.of("gstin", "legalName")), Map.entry("ACCOUNT_NOT_CONFIRMED", List.of("accountNumber", "ifsc")), Map.entry("ACCOUNT_OTHER_BUSINESS", List.of("accountNumber", "accountHolder")),
            Map.entry("HOLDER_NAME_WRONG", List.of("accountHolder")), Map.entry("ACCOUNT_IN_TRADE_NAME", List.of("accountHolder")), Map.entry("ACCOUNT_USED_BY_OTHER_VENDOR", List.of("accountNumber")),
            Map.entry("TAX_CANCELLED", List.of("taxNumber")), Map.entry("TAX_NUMBER_OTHER_BUSINESS", List.of("taxNumber", "legalName")), Map.entry("BANK_CODE_OTHER", List.of("bankCode")),
            Map.entry("BANK_DETAILS_CHANGED", List.of("accountNumber")), Map.entry("UPDATE_FOR_UNKNOWN_VENDOR", List.of("requestType")), Map.entry("SIGNATURE_DIFFERS", List.of("signed")),
            Map.entry("SIGNATURE_NOT_COMPARED", List.of("signed")), Map.entry("STAMP_DIFFERS", List.of("stamped")), Map.entry("STAMP_NOT_COMPARED", List.of("stamped")));

    /**
     * @param findings what the checks found
     * @param original the details we hold for this business, or null when it is in none of our records
     */
    public static List<Doc> of(Packet p, List<Finding> findings, Vendor original) {
        Map<String, List<Finding>> about = new LinkedHashMap<>();
        for (Finding f : findings) for (String key : keys(p, f)) about.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        List<Doc> out = new ArrayList<>();
        for (DocType t : List.of(REGISTRATION_FORM, GST_CERTIFICATE, PAN_CARD, TAX_DOCUMENT, BANK_PROOF)) if (p.has(t)) out.add(document(p, p.doc(t), about, findings, original));
        for (DocRead d : p.others()) out.add(document(p, d, about, findings, original));
        if (!p.has(REGISTRATION_FORM)) out.add(missingForm(p));
        for (DocType t : RuleEngine.documentsFor(p)) {
            if (t != REGISTRATION_FORM && !p.has(t)) out.add(new Doc(t.name(), t, t.label, null, true, false, 0, List.of()));
        }
        // An older copy was replaced by a newer one. It is shown, so nothing that was sent disappears.
        for (DocRead d : p.read.docs()) {
            if (d.type() == OTHER || out.stream().anyMatch(o -> o.read() != null && samePlace(o.read(), d))) continue;
            out.add(old(p, d, about));
        }
        return out;
    }

    private static boolean samePlace(DocRead a, DocRead b) {
        return a.type() == b.type() && a.page() == b.page() && a.fileName().equals(b.fileName());
    }

    /** The boxes a finding is about, such as "REGISTRATION_FORM.pan". */
    public static Set<String> keys(Packet p, Finding f) {
        Set<String> out = new LinkedHashSet<>(f.fields());
        for (String field : ABOUT.getOrDefault(f.code(), List.of())) out.add(FieldChecks.doc(p, field) + "." + field);
        if (f.code().equals("BLOCKLISTED")) {
            String field = f.title().contains("PAN") ? "pan" : "accountNumber";
            out.add(FieldChecks.doc(p, field) + "." + field);
        }
        // These name the details in their evidence.
        if (List.of("ORIGINAL_DIFFERS", "VENDOR_DETAILS_CHANGED").contains(f.code())) {
            for (String field : FORM) if (f.evidence().stream().map(Evidence::source).anyMatch(RuleEngine.label(field)::equals)) out.add(FieldChecks.doc(p, field) + "." + field);
        }
        if (f.code().equals("NAME_IN_OTHER_ALPHABET") && f.fields().isEmpty()) out.add(REGISTRATION_FORM + (f.title().startsWith("Legal") ? ".legalName" : ".accountHolder"));
        return out;
    }

    private static Doc document(Packet p, DocRead d, Map<String, List<Finding>> about, List<Finding> findings, Vendor original) {
        int last = p.lastPage(d);
        String key = FieldChecks.key(d);
        boolean form = d.type() == REGISTRATION_FORM, blurred = "unreadable".equals(d.legibility()) && !p.typed(d.type());
        Look look = look(p, d);
        Set<String> fields = new LinkedHashSet<>(form ? FORM : EXPECTED.getOrDefault(d.type(), List.of()));
        d.fields().keySet().stream().filter(f -> d.get(f) != null && !NOT_SHOWN.contains(f)).forEach(fields::add);
        if (!form) fields.removeAll(TICKS);
        Set<Detail> placed = new LinkedHashSet<>();
        List<Box> boxes = new ArrayList<>();
        for (String f : fields) {
            String raw = d.get(f), value = raw == null || !TICKS.contains(f) && Packet.placeholder(raw) ? null : raw;
            if (value == null && (p.foreign() ? ONLY_INDIA : ONLY_ABROAD).contains(f)) continue;
            // An address already says the country, so an empty box for it only matters when it is needed.
            if (value == null && f.equals("country") && !(form && p.foreign())) continue;
            if (!form && d.type() != OTHER && value == null && !CORE.getOrDefault(d.type(), Set.of()).contains(f)) continue;
            if (blurred && (value == null || !seenAnyway(d, f)) && !about.containsKey(key + "." + f)) continue;
            Detail seen = seen(look, d.page(), last, f, raw);
            if (seen != null) placed.add(seen);
            List<Finding> said = new ArrayList<>(about.getOrDefault(key + "." + f, List.of()));
            // The same place on the page can have been checked as a detail of its own, such as a MICR code.
            if (seen != null) about.getOrDefault("LOOK " + d.fileName() + "." + look.details().indexOf(seen), List.of()).stream().filter(x -> !said.contains(x)).forEach(said::add);
            boxes.add(box(p, d, key, f, raw, value, seen, said, findings, original));
        }
        if (look != null) {
            for (int i = 0; i < look.details().size(); i++) {
                Detail x = look.details().get(i);
                if (x.page() < d.page() || x.page() > last || placed.contains(x) || repeats(d, x)) continue;
                boxes.add(extra(look, i, x, about));
            }
        }
        String title = d.type() == OTHER ? capital(RuleEngine.describe(d)) : d.standsIn() ? d.type().label + ": " + RuleEngine.standIn(d) : d.type().label;
        return new Doc(key, d.type(), title, d, true, blurred, last, boxes);
    }

    /** On a page that nobody can read, a signature can still be seen, but nobody can say that there is none. */
    private static boolean seenAnyway(DocRead d, String field) {
        return TICKS.contains(field) ? "yes".equalsIgnoreCase(d.get(field)) : !Packet.guessed(d);
    }

    /** Names a copy that was replaced, inside {@link Finding#fields()}. */
    static String oldKey(DocRead d) {
        return "OLD " + d.page() + " " + d.fileName();
    }

    private static Doc old(Packet p, DocRead d, Map<String, List<Finding>> about) {
        List<Box> boxes = new ArrayList<>();
        d.fields().forEach((f, v) -> {
            if (d.get(f) == null || NOT_SHOWN.contains(f) || "unreadable".equals(d.legibility()) && !seenAnyway(d, f)) return;
            // Nothing is checked on an old copy, but a vendor on the fraud list does not disappear with a newer one.
            List<String> notes = about.getOrDefault(oldKey(d) + "." + f, List.of()).stream().map(x -> said(x, RuleEngine.label(f), v, null)).toList();
            boxes.add(new Box(oldKey(d) + "." + f, f, RuleEngine.label(f), null, null, shown(f, v), notes.isEmpty() ? State.READ : State.FRAUD, notes, null));
        });
        return new Doc(oldKey(d), d.type(), d.type().label + ", replaced by a newer copy", d, false, false, p.lastPage(d), boxes);
    }

    /** What a registration needs, when nobody sent a form, and what the other documents already show of it. */
    private static Doc missingForm(Packet p) {
        List<Box> boxes = new ArrayList<>();
        for (String f : FORM) {
            if (OPTIONAL.contains(f) || (p.foreign() ? ONLY_INDIA : ONLY_ABROAD).contains(f) || f.equals("country") && !p.foreign()) continue;
            String found = TICKS.contains(f) ? null : p.about(f);
            boxes.add(new Box(REGISTRATION_FORM + "." + f, f, RuleEngine.label(f), null, null, null, State.MISSING, found == null ? List.of("No document shows it.") : List.of("Another document shows: " + found), null));
        }
        return new Doc(REGISTRATION_FORM.name(), REGISTRATION_FORM, REGISTRATION_FORM.label, null, true, false, 0, boxes);
    }

    private static Box box(Packet p, DocRead d, String key, String f, String raw, String value, Detail seen, List<Finding> said, List<Finding> all, Vendor original) {
        boolean form = d.type() == REGISTRATION_FORM;
        List<String> notes = new ArrayList<>();
        State state = null;
        // Two papers differ, but only the form's value is impossible. Then the other paper has the right one.
        boolean formIsWrong = !form && value != null && fits(p, f, value) && p.written(REGISTRATION_FORM, f) != null && !fits(p, f, p.written(REGISTRATION_FORM, f));
        for (Finding x : said) {
            if (formIsWrong && x.code().equals("DOCUMENT_MISMATCH")) {
                notes.add("The form shows it differently, and what the form shows cannot be right.");
                state = state == null ? State.RIGHT : state;
                continue;
            }
            State s = FraudCheck.isMatch(x) ? State.FRAUD : switch (x.outcome()) {
                case REJECT, VENDOR_ACTION -> State.WRONG;
                case REVIEW, NOTE -> State.CHECK;
                case PASS -> State.RIGHT;
            };
            state = worse(state, s);
            notes.add(said(x, RuleEngine.label(f), value, seen == null ? null : seen.value()));
        }
        for (Conflict c : p.read.conflicts()) {
            if (c.type() != d.type() || !c.field().equals(f) || p.corrected(c.type(), f)) continue;
            state = worse(state, State.CHECK);
            notes.add("The text inside the PDF says " + c.hiddenText() + ", but AI sees " + c.visible() + " on the page.");
        }
        boolean no = TICKS.contains(f) && !"yes".equalsIgnoreCase(raw);
        if (value == null || no) {
            DocType from = form ? p.takenFrom(f) : null;
            if (from != null) return new Box(key + "." + f, f, RuleEngine.label(f), printed(seen), english(seen), null, State.TAKEN, List.of("Blank here. " + capital(RuleEngine.called(from)) + " shows: " + p.get(REGISTRATION_FORM, f)), seen);
            boolean optional = form ? OPTIONAL.contains(f) || p.foreign() && f.equals("bankCode") && bankInAccount(p) || p.foreign() && f.equals("country") && p.country() != null || !form : !CORE.getOrDefault(d.type(), Set.of()).contains(f);
            if (raw != null && !no) notes.addFirst("\"" + raw + "\" is written here, but that says nothing.");
            if (notes.isEmpty()) notes.add(optional ? "Empty. It is optional." : form ? f.equals("signed") ? "Nobody signed here." : f.equals("declaration") ? "The box is not ticked." : "This has to be filled in." : "Not found on this document.");
            return new Box(key + "." + f, f, RuleEngine.label(f), printed(seen), english(seen), raw != null && !no ? raw : null, optional && state != State.CHECK ? State.BLANK : State.MISSING, notes, seen);
        }
        if (state == null) {
            notes.addAll(good(p, d, f, all, original));
            state = notes.isEmpty() ? State.READ : State.RIGHT;
            if (f.equals("country") && seen == null && look(p, d) != null) notes.add("It is not printed as a detail of its own. It follows from the rest of the page.");

            if (form && f.equals("address") && !p.foreign() && India.pinIn(value) == null && FieldChecks.latin(value) && p.details(d).stream().noneMatch(x -> FieldChecks.isPinBox(x) && x.value() != null)) notes.add("There is no PIN code in it.");
        }
        // The usual word is used in the checks. What is really on the page is shown as well.
        if (List.of("state", "entityType").contains(f) && seen != null && f.equals(seen.field()) && seen.value() != null && !plain(seen.value()).equals(plain(value))) notes.add("On the page: \"" + seen.value() + "\".");
        String held = form && original != null && List.of("legalName", "tradeName", "contactName", "accountHolder").contains(f) ? RuleEngine.onFile(original, f) : null;
        if (held != null && Names.compare(value, held) == Names.Match.CLOSE) {
            state = worse(state, State.CHECK);
            notes.remove("The same is in our database.");
            notes.add("Our database spells it \"" + held + "\".");
        }
        if (seen != null && List.of("cut off", "unreadable").contains(seen.writing())) {
            state = worse(state, State.CHECK);
            notes.add("It is " + seen.writing() + " on the page, so please compare.");
        }
        return new Box(key + "." + f, f, RuleEngine.label(f), printed(seen), english(seen), shown(f, value), state, notes, seen);
    }

    private static State worse(State now, State s) {
        return now == null || s.ordinal() < now.ordinal() ? s : now;
    }

    /** Whether a number can exist at all. Always true for a detail that is not a number. */
    private static boolean fits(Packet p, String field, String value) {
        String code = TaxIds.clean(value);
        return switch (field) {
            case "pan" -> TaxIds.isPan(code);
            case "gstin" -> TaxIds.gstinChecksumOk(code);
            case "ifsc" -> TaxIds.isIfsc(code);
            case "accountNumber" -> p.foreign() ? TaxIds.isAccountAbroad(code) : TaxIds.isAccount(code);
            case "taxNumber" -> Countries.rule(p.country()) == null || Countries.taxNumberOk(p.country(), value);
            case "bankCode" -> Countries.rule(p.country()) == null || Countries.rule(p.country()).bank().test(Countries.bankCode(value));
            default -> true;
        };
    }

    private static boolean bankInAccount(Packet p) {
        String account = p.code(REGISTRATION_FORM, "accountNumber");
        return TaxIds.isIbanShape(account) || Countries.isClabeShape(p.country(), account);
    }

    private static String shown(String field, String value) {
        return switch (field) {
            case "signed" -> "Signed";
            case "stamped" -> "Stamped";
            case "declaration" -> "Ticked";
            default -> value;
        };
    }

    /** Which checks a value passed, in words. Empty when there was nothing to check it with. */
    private static List<String> good(Packet p, DocRead d, String f, List<Finding> all, Vendor original) {
        List<String> out = new ArrayList<>();
        boolean form = d.type() == REGISTRATION_FORM, foreign = p.foreign();
        String v = d.get(f), code = f.equals("taxNumber") ? Countries.taxNumber(p.country(), v) : f.equals("bankCode") ? Countries.bankCode(v) : TaxIds.clean(v);
        switch (f) {
            case "pan" -> { if (TaxIds.isPan(code)) out.add("The format is right."); }
            case "gstin" -> { if (TaxIds.gstinChecksumOk(code)) out.add("The format is right and the check character fits."); }
            case "ifsc" -> { if (TaxIds.isIfsc(code)) out.add("The format is right."); }
            case "accountNumber" -> { if (foreign ? TaxIds.isAccountAbroad(code) : TaxIds.isAccount(code)) out.add(TaxIds.isIbanShape(code) ? "The check digits of the IBAN fit." : "The format is right."); }
            case "taxNumber" -> { if (Countries.rule(p.country()) != null && Countries.taxNumberOk(p.country(), v)) out.add("This is how a tax number of " + p.country() + " looks."); }
            case "bankCode" -> { if (Countries.rule(p.country()) != null && Countries.rule(p.country()).bank().test(code)) out.add("The format is right."); }
            case "email" -> { if (Contacts.emailProblem(v) == null) out.add("The address is well formed."); }
            case "phone" -> { if (Contacts.phoneProblem(v, foreign ? p.country() : "India") == null) out.add("The number has the right length."); }
            case "state" -> { if (!foreign && India.state(v) != null) out.add(India.state(v) + " is an Indian state or territory."); }
            case "date" -> { if (Dates.read(v) != null && !Dates.read(v).isEmpty()) out.add("The date exists."); }
            case "signed" -> out.add("There is a signature.");
            case "stamped" -> out.add("There is a stamp.");
            case "declaration" -> out.add("The box is ticked.");
            default -> { }
        }
        if (d.type() == OTHER) return out;
        List<String> same = new ArrayList<>();
        for (DocType t : List.of(REGISTRATION_FORM, GST_CERTIFICATE, PAN_CARD, TAX_DOCUMENT, BANK_PROOF)) {
            if (t == d.type() || p.written(t, f) == null || List.of("contactName", "email", "phone", "date").contains(f)) continue;
            String other = p.written(t, f);
            boolean equal = switch (f) {
                case "pan", "gstin", "ifsc", "accountNumber", "bankCode", "taxNumber" -> (f.equals("taxNumber") ? Countries.taxNumber(p.country(), other) : f.equals("bankCode") ? Countries.bankCode(other) : TaxIds.clean(other)).equals(code);
                case "address" -> Names.sameAddress(v, other, p.get(REGISTRATION_FORM, "state"), p.country());
                default -> Names.compare(v, other) == Names.Match.SAME;
            };
            if (equal) same.add(t == REGISTRATION_FORM ? "the form" : RuleEngine.called(t));
        }
        if (!same.isEmpty()) out.add("The same is on " + String.join(" and ", same) + ".");
        if (!form) return out;
        if (f.equals("gstin") && TaxIds.gstinChecksumOk(code) && TaxIds.panInside(code).equals(p.code(REGISTRATION_FORM, "pan"))) out.add("It contains the PAN on the form.");
        if (original != null && RuleEngine.onFile(original, f) != null && !RuleEngine.changedFields(p, original).contains(f)
                && (!f.equals("pan") || code.equals(original.pan())) && (!f.equals("taxNumber") || code.equals(Countries.taxNumber(p.country(), original.taxNumber())))) out.add("The same is in our database.");
        String proved = all.stream().filter(x -> x.code().equals("DATABASE_OK")).map(Finding::explanation).findFirst().orElse("").toLowerCase();
        if (f.equals("gstin") && proved.contains("gst registration is active") || f.equals("taxNumber") && proved.contains("tax registration is active")) out.add("The tax register shows it as active.");
        if ((f.equals("accountNumber") || f.equals("accountHolder")) && proved.contains("bank confirms")) out.add("The bank confirms the account holder.");
        if (all.stream().anyMatch(x -> x.code().equals(f.equals("signed") ? "SIGNATURE_MATCHES" : f.equals("stamped") ? "STAMP_MATCHES" : ""))) out.add("It looks like the one in our database.");
        return out;
    }

    private static Box extra(Look look, int i, Detail x, Map<String, List<Finding>> about) {
        String key = "LOOK " + look.fileName() + "." + i;
        List<String> notes = new ArrayList<>();
        State state = x.value() == null ? State.BLANK : State.READ;
        for (Finding f : about.getOrDefault(key, List.of())) {
            state = worse(state, FraudCheck.isMatch(f) ? State.FRAUD : f.outcome() == Outcome.VENDOR_ACTION ? State.WRONG : State.CHECK);
            notes.add(said(f, x.english() != null ? x.english() : x.label(), x.value(), null));
        }
        if (List.of("crossed out", "overwritten", "covered", "cut off", "unreadable").contains(x.writing())) {
            state = worse(state, State.CHECK);
            notes.add("It is " + x.writing() + " on the page.");
        }
        switch (x.whose()) {
            case "CUSTOMER" -> notes.add("About the customer, not the vendor.");
            case "OFFICE_USE" -> notes.add("A space for your own office.");
            default -> { }
        }
        if (notes.isEmpty() && x.value() == null) notes.add("Nothing is written here.");
        return new Box(key, null, x.english() != null ? x.english() : x.label(), x.label(), x.english(), x.value(), state, notes, x);
    }

    // ------------------------------------------------------------------- places

    private static Look look(Packet p, DocRead d) {
        return p.read.looks().stream().filter(l -> l.fileName().equals(d.fileName())).findFirst().orElse(null);
    }


    /** What AI saw for one of the usual details. If it saw several, the one with the same value counts. */
    private static Detail seen(Look look, int from, int to, String field, String value) {
        if (look == null) return null;
        List<Detail> pages = look.details().stream().filter(x -> x.page() >= from && x.page() <= Math.max(from, to)).toList();
        List<Detail> all = pages.stream().filter(x -> field.equals(x.field()) && FieldChecks.theirs(x)).toList();
        // AI does not always say what kind of detail it is, but the same value is the same detail.
        if (all.isEmpty() && value != null && !TICKS.contains(field) && plain(value).length() >= 3) {
            List<Detail> others = pages.stream().filter(x -> !x.whose().equals("CUSTOMER") && x.value() != null).toList();
            // "Asha Testwala, +91 00000 31108" is one detail for AI and two for us. The state is often at the end of the address.
            String inside = field.equals("state") ? "address" : field.equals("entityType") ? "legalName" : null;
            List<Detail> same = others.stream().filter(x -> plain(x.value()).equals(plain(value))).toList();
            if (!same.isEmpty()) return field.equals("accountHolder") ? besideAccount(same, pages) : same.getFirst();
            return plain(value).length() < 6 ? null : others.stream().filter(x -> plain(x.value()).contains(plain(value)) && (inside == null || inside.equals(x.field()))).findFirst().orElse(null);
        }
        if (all.isEmpty() || value == null || TICKS.contains(field)) return all.isEmpty() ? null : all.getFirst();
        // Only one place on the page is about it: "Deutschland" was read as Germany, or a digit was read differently.
        if (all.size() == 1) return all.getFirst();
        return all.stream().filter(x -> plain(x.value()).equals(plain(value))).findFirst()
                .orElseGet(() -> all.stream().filter(x -> x.value() != null && (plain(x.value()).contains(plain(value)) || Typos.distance(plain(x.value()), plain(value)) <= 3)).findFirst().orElse(null));
    }

    /** What a check says about this one box. Of several misspelt words, only its own are named. */
    private static String said(Finding x, String label, String value, String onPage) {
        String listed = FraudCheck.isMatch(x) ? FraudCheck.about(x, label) : null;
        if (listed != null) return listed;
        if (x.code().equals(FieldChecks.SPELLING)) {
            List<String> words = x.evidence().stream().map(e -> e.value().split(" {2}-> {2}")).filter(w -> w.length == 2 && (contains(value, w[0]) || contains(onPage, w[0])))
                    .map(w -> "\"" + w[0] + "\" should probably be \"" + w[1] + "\".").distinct().toList();
            if (!words.isEmpty()) return String.join(" ", words) + " This does not hold up the approval.";
        }
        return x.title() + ". " + x.explanation();
    }

    private static boolean contains(String text, String word) {
        return text != null && text.toLowerCase().contains(word.toLowerCase());
    }

    /** The name of the account is often the same as the name of the business. Then the one beside the account number is meant. */
    private static Detail besideAccount(List<Detail> same, List<Detail> pages) {
        Detail account = pages.stream().filter(x -> "accountNumber".equals(x.field()) && x.box() != null).findFirst().orElse(null);
        if (account == null) return same.getFirst();
        return same.stream().min(java.util.Comparator.comparingDouble(x -> x.box() == null ? 100 : Math.abs(x.page() - account.page()) + Math.abs(x.box()[0] - account.box()[0]))).orElseThrow();
    }

    /** The same detail a second time, such as the name of the vendor under a signature. */
    private static boolean repeats(DocRead d, Detail x) {
        return x.field() != null && x.value() != null && FieldChecks.theirs(x) && d.get(x.field()) != null && plain(d.get(x.field())).equals(plain(x.value()));
    }

    static String plain(String s) {
        return s == null ? "" : s.toLowerCase().replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }

    private static String printed(Detail seen) {
        return seen == null ? null : seen.label();
    }

    private static String english(Detail seen) {
        return seen == null ? null : seen.english();
    }

    static String capital(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
