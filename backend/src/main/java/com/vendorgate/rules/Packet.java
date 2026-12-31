package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;

import com.vendorgate.docs.BothAnswers;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.ReadResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One best document of each type, with the reviewer's corrections applied on top. A value that the form leaves blank is
 * taken from the document that proves it, so a vendor is never asked for something they have already sent.
 */
public final class Packet {
    /**
     * The papers that prove a value, the best one first. Contact details are missing on purpose: on a bank letter they
     * belong to the bank. Nothing can stand in for a signature, a stamp or the declaration.
     */
    private static final Map<String, List<DocType>> PROVED_BY = new LinkedHashMap<>();

    static {
        PROVED_BY.put("legalName", List.of(GST_CERTIFICATE, PAN_CARD, TAX_DOCUMENT));
        PROVED_BY.put("entityType", List.of(GST_CERTIFICATE));
        PROVED_BY.put("address", List.of(GST_CERTIFICATE, TAX_DOCUMENT));
        PROVED_BY.put("state", List.of(GST_CERTIFICATE));
        PROVED_BY.put("pan", List.of(PAN_CARD));
        PROVED_BY.put("gstin", List.of(GST_CERTIFICATE));
        PROVED_BY.put("taxNumber", List.of(TAX_DOCUMENT));
        for (String f : List.of("bankName", "accountHolder", "accountNumber", "ifsc", "bankCode")) PROVED_BY.put(f, List.of(BANK_PROOF));
    }

    private static final List<String> NAMES = List.of("legalName", "accountHolder"),
            CODES = List.of("pan", "gstin", "taxNumber", "accountNumber", "ifsc", "bankCode"),
            ONLY_INDIA = List.of("entityType", "state", "pan", "gstin", "ifsc"), ONLY_ABROAD = List.of("taxNumber", "bankCode");

    private final Map<DocType, DocRead> byType = new EnumMap<>(DocType.class);
    private final List<DocRead> others = new ArrayList<>();
    /** What the form leaves blank, and the document that shows it. */
    private final Map<String, DocType> taken = new LinkedHashMap<>();
    public final ReadResult read;
    /** True once a person has typed in or confirmed values for pages the app could not read, and nothing newer has come in since. */
    public final boolean manuallyRead;

    /** These two are kept with the corrections: the round in which a document was corrected, and that a newer round has started since. */
    public static final String ROUND = "round ", OLDER = "older";

    private final Map<String, String> overrides;

    /** The same corrections on top of another reading. */
    public Packet with(ReadResult other) {
        return new Packet(other, overrides);
    }

    /** Documents must be oldest first: a newer upload of the same type replaces the older one. */
    public Packet(ReadResult read, Map<String, String> overrides) {
        this.read = new ReadResult(read.docs(), read.conflicts(), read.notes(), read.unreadPages(), read.method(), read.looks().stream().map(l -> Readings.owned(l, read.docs())).toList());
        this.overrides = overrides;
        for (DocRead d : read.docs()) {
            if (d.type() == DocType.OTHER) others.add(d);
            else byType.put(d.type(), d);
        }
        Map<DocType, Map<String, String>> changes = new EnumMap<>(DocType.class);
        overrides.forEach((key, value) -> {
            int dot = key.indexOf('.');
            if (dot > 0) {
                changes.computeIfAbsent(DocType.valueOf(key.substring(0, dot)), t -> new LinkedHashMap<>())
                        .put(key.substring(dot + 1), value);
            }
        });
        changes.forEach((type, fields) -> {
            DocRead base = byType.get(type);
            if (base == null) base = new DocRead(type, "Typed by reviewer", 0, Map.of(), "good", null, "Reviewer");
            byType.put(type, base.withFields(fields, base.readBy()));
        });
        this.manuallyRead = !overrides.isEmpty() && !overrides.containsKey(OLDER);
        if (formReadable()) {
            Map<String, DocType> found = new LinkedHashMap<>();
            PROVED_BY.forEach((field, papers) -> {
                if (written(REGISTRATION_FORM, field) != null || (foreign() ? ONLY_INDIA : ONLY_ABROAD).contains(field)) return;
                papers.stream().filter(t -> readable(t) && usable(field, t) && !contradicts(t)).findFirst().ifPresent(t -> found.put(field, t));
            });
            taken.putAll(found);
        }
    }

    /** True when there is a form and its values can be trusted. */
    public boolean formReadable() {
        return readable(REGISTRATION_FORM);
    }

    private boolean readable(DocType type) {
        return has(type) && (typed(type) || !"unreadable".equals(byType.get(type).legibility()));
    }

    /**
     * True when nobody can read this paper and nothing was copied from it. What AI still says about it, such as the country,
     * is a guess. That is good enough to ask for the right papers, but it is not a detail of this one.
     */
    public static boolean guessed(DocRead d) {
        return "unreadable".equals(d.legibility()) && BothAnswers.nothingRead(d);
    }

    /** True when a person has typed in what is on this document. With a newer copy from the vendor these values are dropped. */
    public boolean typed(DocType type) {
        return manuallyRead || overrides.keySet().stream().anyMatch(k -> k.startsWith(type.name() + "."));
    }

    /** A number with a mistake in it proves nothing, so the vendor still has to write it on the form. */
    private boolean usable(String field, DocType paper) {
        String v = CODES.contains(field) ? code(paper, field) : written(paper, field);
        if (v == null) return false;
        return switch (field) {
            case "pan" -> TaxIds.isPan(v);
            case "gstin" -> TaxIds.gstinChecksumOk(v);
            case "ifsc" -> TaxIds.isIfsc(v);
            case "accountNumber" -> !foreign() ? TaxIds.isAccount(v)
                    : TaxIds.isAccountAbroad(v) && (!Countries.isClabeShape(country(), v) || Countries.clabeOk(v));
            case "taxNumber" -> Countries.taxNumberOk(country(), written(paper, field));
            case "bankCode" -> Countries.rule(country()) == null || Countries.rule(country()).bank().test(v);
            default -> true;
        };
    }

    /**
     * True when the form names another business or another number than this paper. It may then be somebody else's paper.
     * A mistyped number on the form says nothing, because it is reported anyway.
     */
    private boolean contradicts(DocType paper) {
        for (String f : NAMES) {
            String form = written(REGISTRATION_FORM, f), other = written(paper, f);
            if (form != null && other != null && Names.compare(form, other) == Names.Match.DIFFERENT) return true;
        }
        for (String f : CODES) {
            String form = code(REGISTRATION_FORM, f), other = code(paper, f);
            if (form != null && other != null && !form.equals(other) && usable(f, REGISTRATION_FORM)) return true;
        }
        return false;
    }

    /** The document that a value was taken from because the form leaves it blank, or null when it is on the form. */
    public DocType takenFrom(String field) {
        return taken.get(field);
    }

    /** Everything the form leaves blank and another document shows, with that document. */
    public Map<String, DocType> taken() {
        return Collections.unmodifiableMap(taken);
    }

    /**
     * Where the business is, or null when no document says so. Another document only counts when the form is missing or
     * its state is not an Indian one.
     */
    public String country() {
        String c = written(REGISTRATION_FORM, "country");
        if (c == null) c = written(TAX_DOCUMENT, "country");
        String state = written(REGISTRATION_FORM, "state");
        if (c == null && (state == null || TaxIds.STATES.values().stream().noneMatch(state::equalsIgnoreCase))) c = any("country", true);
        return TaxIds.country(c);
    }

    /** True for a business outside India. PAN, GSTIN and IFSC do not exist there, so they are not asked for. */
    public boolean foreign() {
        if (has(GST_CERTIFICATE) || has(PAN_CARD) || TaxIds.isPan(TaxIds.clean(written(REGISTRATION_FORM, "pan")))
                || TaxIds.isGstinShape(TaxIds.clean(written(REGISTRATION_FORM, "gstin")))) return false;
        String c = country();
        return c != null && !c.equals("India");
    }

    /** What the submission says about the vendor: the form, or any other document while there is no form. */
    public String about(String field) {
        return has(REGISTRATION_FORM) ? get(REGISTRATION_FORM, field) : any(field, false);
    }

    /** @param guesses also what was only guessed about a paper that nobody can read */
    private String any(String field, boolean guesses) {
        for (DocType t : DocType.values()) if (written(t, field) != null && (guesses || typed(t) || !guessed(byType.get(t)))) return written(t, field);
        return others.stream().filter(d -> guesses || !guessed(d)).map(d -> d.get(field)).filter(v -> v != null && !placeholder(v)).findFirst().orElse(null);
    }

    private static final List<String> TICKS = List.of("signed", "stamped", "declaration", "msme", "requestType", "language", "legibility");
    private static final Pattern PLACEHOLDER = Pattern.compile("na|nil|none|null|notapplicable|notavailable|notprovided|notknown|unknown|tbd|tba|tbc|tobefilled|tobeprovided|tobeconfirmed|tobeupdated|pending"
            + "|sameasabove|asabove|ditto|xx+|x|test|testing|dummy|sample|abc|abcd|xyz|asdf|qwerty|blank|empty|0+|entfällt|keine|keiner|keines|néant|sansobjet|ninguno|ninguna|noaplica|无|不适用|暂无|लागूनहीं|कोईनहीं");

    /** Something that was only written to fill the box, such as "N/A", "xxx" or "0000000000". It counts as blank. */
    public static boolean placeholder(String value) {
        String s = value.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{Nd}]", "");
        return s.isEmpty() || PLACEHOLDER.matcher(s).matches();
    }

    public boolean has(DocType type) {
        return byType.containsKey(type);
    }

    /** True when a person typed this value in, so it does not matter any more how it was read. */
    public boolean corrected(DocType type, String field) {
        return overrides.containsKey(type.name() + "." + field);
    }

    /** A document ends where the next one starts. */
    public int lastPage(DocRead d) {
        return read.docs().stream().filter(x -> x.fileName().equals(d.fileName()) && x.page() > d.page()).mapToInt(DocRead::page).min().orElse(1000) - 1;
    }

    /** Every detail that AI saw on the pages of this document, without what is about the customer or another office. */
    public List<Detail> details(DocRead d) {
        int last = lastPage(d);
        return read.looks().stream().filter(l -> l.fileName().equals(d.fileName())).flatMap(l -> l.details().stream())
                .filter(x -> x.page() >= d.page() && x.page() <= last && FieldChecks.theirs(x)).toList();
    }

    public DocRead doc(DocType type) {
        return byType.get(type);
    }

    public List<DocRead> others() {
        return others;
    }

    /** The value of a field. For the form this includes what it leaves blank and another document shows. */
    public String get(DocType type, String field) {
        return written(type == REGISTRATION_FORM ? taken.getOrDefault(field, type) : type, field);
    }

    /** Only what is really on that document. */
    public String written(DocType type, String field) {
        String v = raw(type, field);
        return v == null || !TICKS.contains(field) && placeholder(v) ? null : v;
    }

    /** What is in the box, also when it says nothing, such as "N/A". */
    public String raw(DocType type, String field) {
        DocRead d = byType.get(type);
        return d == null ? null : d.get(field);
    }

    /** Same as get, for codes where spaces and small letters do not matter. */
    public String code(DocType type, String field) {
        if (field.equals("taxNumber")) return Countries.taxNumber(country(), get(type, field));
        String v = field.equals("bankCode") ? Countries.bankCode(get(type, field)) : TaxIds.clean(get(type, field));
        return v == null || v.isEmpty() ? null : v;
    }

    public boolean yes(DocType type, String field) {
        return "yes".equalsIgnoreCase(get(type, field));
    }
}
