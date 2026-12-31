package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;

import com.vendorgate.docs.Clean;
import com.vendorgate.docs.HiddenText;
import com.vendorgate.docs.Limits;
import com.vendorgate.docs.Orders;
import com.vendorgate.docs.TextReader;
import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Doubt;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Mark;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Names.Match;
import com.vendorgate.rules.ReferenceData.Earlier;
import com.vendorgate.rules.ReferenceData.InUpload;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * The approval policy. No AI here: the same input always gives the same answer, and every answer
 * carries its reason.
 *
 * REJECT only on confirmed facts. REVIEW when a person must judge. VENDOR_ACTION when the vendor
 * can fix it. The vendor is told what to send, but never about the blocklist, the fraud list, other vendors or edited files, so a
 * fraudster does not learn which check caught them.
 */
@Component
public class RuleEngine {

    private static final Map<String, String> REQUIRED = new LinkedHashMap<>(), REQUIRED_ABROAD = new LinkedHashMap<>();

    static {
        REQUIRED.put("legalName", "Legal name of business");
        REQUIRED.put("entityType", "Business type");
        REQUIRED.put("address", "Registered address");
        REQUIRED.put("state", "State");
        REQUIRED.put("pan", "PAN");
        REQUIRED.put("gstin", "GSTIN");
        REQUIRED.put("contactName", "Contact person");
        REQUIRED.put("email", "Email");
        REQUIRED.put("phone", "Phone");
        REQUIRED.put("accountHolder", "Account holder name");
        REQUIRED.put("accountNumber", "Account number");
        REQUIRED.put("ifsc", "IFSC code");
        REQUIRED.forEach((k, v) -> {
            // Abroad the legal form is part of the name, as in "GmbH" or "S.L.".
            if (!List.of("entityType", "state", "pan", "gstin", "ifsc").contains(k)) REQUIRED_ABROAD.put(k, v);
        });
        REQUIRED_ABROAD.put("country", "Country");
        REQUIRED_ABROAD.put("taxNumber", "Tax number");
        REQUIRED_ABROAD.put("bankCode", "Bank code (SWIFT or routing number)");
    }

    /** A step that had nothing to compare says so with this code. It must never look like a step that passed. */
    public static final String NOT_CHECKED = "NOT_CHECKED";

    /** Details that the form leaves blank and another document shows. */
    public static final String TAKEN = "TAKEN_FROM_DOCUMENTS";

    /** One case holds the forms of more than one business. */
    public static final String SEVERAL_VENDORS = "SEVERAL_VENDORS";

    /** The documents this vendor has to send. PAN and GST only exist in India. */
    public static List<DocType> documentsFor(Packet p) {
        return p.foreign() ? List.of(REGISTRATION_FORM, TAX_DOCUMENT, BANK_PROOF) : List.of(REGISTRATION_FORM, GST_CERTIFICATE, PAN_CARD, BANK_PROOF);
    }

    /** "Digitally signed by", in the languages of the forms. A name alone is no signature at all. */
    private static final Pattern ELECTRONIC = Pattern.compile("(?iu)(digital|electronic|e-?sign|docusign|adobe sign|aadhaar|elektronisch|[ée]lectroni(que|c)|elettronic|eletr[ôo]nic|digitalis[ée]|\\bDSC\\b|电子|数字|डिजिटल|इलेक्ट्रॉनिक)");

    /** What a document is, in words that fit into a sentence, such as "an invoice". */
    public static String describe(DocRead d) {
        if (d.type() != DocType.OTHER) return inSentence(d.type());
        // AI also calls a page full of scanner noise "a blank document".
        return "unreadable".equals(d.legibility()) ? "an unknown page" : withArticle(d.note());
    }

    /** "2, 3 and 4" */
    private static String and(List<String> words) {
        return words.size() == 1 ? words.getFirst() : String.join(", ", words.subList(0, words.size() - 1)) + " and " + words.getLast();
    }

    /** What the vendor sent instead of a form, such as "a letter". */
    static String standIn(DocRead d) {
        return withArticle(d.note().substring(DocRead.STANDS_IN.length()));
    }

    private static String withArticle(String note) {
        String s = note == null ? "" : note.strip().replaceFirst("\\.$", "").replaceAll("(?i)\\bwhatsapp\\b", "WhatsApp");
        if (s.isEmpty()) return "a document we could not match";
        // "PAN card" and "WhatsApp chat" keep their capitals.
        boolean name = s.substring(1).split("\\s")[0].chars().anyMatch(Character::isUpperCase);
        String start = name ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
        if (s.matches("(?i)(an?|the|one|two|some)\\s.*") || s.matches("(?i).*[^s]s")) return start;
        return ("aeiouAEIOU".indexOf(s.charAt(0)) >= 0 ? "an " : "a ") + start;
    }

    /** "4 documents found", and what it is when nothing in the file is a document we asked for. */
    public static String found(ReadResult read) {
        int n = read.docs().size();
        boolean nothingUsable = n > 0 && read.docs().stream().allMatch(d -> d.type() == DocType.OTHER);
        List<String> languages = read.docs().stream().map(d -> d.get("language")).filter(l -> l != null && !l.equalsIgnoreCase("English")).distinct().toList();
        return n + (n == 1 ? " document found" : " documents found") + (languages.isEmpty() ? "" : " in " + String.join(" and ", languages))
                + (nothingUsable ? ": " + String.join(", ", read.docs().stream().map(RuleEngine::describe).distinct().toList()) : "");
    }

    // ---------------------------------------------------------------- reading

    /** True when only a person can go on. The vendor must not be told that something is missing when we just could not read it. */
    public static boolean needsManualRead(Packet p) {
        return !p.manuallyRead && !unreadPages(p).isEmpty();
    }

    /** Pictures, and pages that nobody recognised. The second kind only matters while a document is still missing. */
    private static List<String> unreadPages(Packet p) {
        List<String> pages = new ArrayList<>(p.read.unreadPages());
        if (documentsFor(p).stream().anyMatch(t -> !p.has(t))) {
            p.others().stream().filter(d -> TextReader.READ_BY.equals(d.readBy())).forEach(d -> pages.add("page " + d.page() + " of " + d.fileName()));
        }
        return pages.stream().distinct().toList();
    }

    public List<Finding> reading(Packet p) {
        List<Finding> out = new ArrayList<>(orders(p));
        boolean told = !out.isEmpty();
        if (needsManualRead(p)) {
            List<String> pages = unreadPages(p), heavy = pages.stream().filter(x -> x.endsWith(Limits.HEAVY)).toList(),
                    broken = pages.stream().filter(x -> x.endsWith(Limits.HEAVY) || x.endsWith(Limits.DAMAGED) || x.endsWith(HiddenText.NOT_THERE)).toList(),
                    others = pages.stream().filter(x -> !broken.contains(x)).toList();
            out.add(finding("MANUAL_READ_NEEDED", Group.READING, Outcome.REVIEW, "A person needs to read this file",
                    (others.isEmpty() ? "" : "AI was not available, and these pages cannot be read without it: " + String.join(", ", others) + ". ")
                            + (broken.isEmpty() ? "" : "This was not read: " + String.join(", ", broken) + ". ")
                            + (heavy.isEmpty() ? "" : "A normal scan never does that, so be careful with the file. ")
                            + (others.isEmpty() ? "Ask the vendor for another copy, or type" : "Press \"Run again\" later, or type")
                            + " the details from the file and the same checks will run on them.", null));
        }
        // Only one form is compared with the records, so the others would be passed over without a word.
        List<List<DocRead>> businesses = Sorter.businesses(p.read.docs());
        if (businesses.size() > 1) {
            String checked = p.about("legalName") == null ? "the newest form" : "\"" + p.about("legalName") + "\"";
            out.add(new Finding(SEVERAL_VENDORS, Group.READING, Outcome.REVIEW, "Forms of " + businesses.size() + " different businesses are in here",
                    "A case can only be about one vendor. The other checks are about " + checked + ", and the other forms were not checked.",
                    businesses.stream().limit(20).map(b -> ev("Page " + b.getFirst().page() + " of " + b.getFirst().fileName(),
                            b.getFirst().get("legalName") == null ? "Name is blank" : b.getFirst().get("legalName"))).toList(), null));
        }
        for (DocRead d : p.read.docs()) {
            // Older rounds stay in the list, so only judge the copy that is actually used.
            if (d.type() != DocType.OTHER && "unreadable".equals(d.legibility()) && d.equals(p.doc(d.type())) && !p.typed(d.type())) {
                out.add(finding("UNREADABLE", Group.READING, Outcome.VENDOR_ACTION, d.type().label + " is not readable",
                        "Page " + d.page() + " of " + d.fileName() + " is too faint, blurred or noisy to trust.",
                        "Please send a clearer copy of the " + inSentence(d.type()) + " (page " + d.page() + ")."));
            }
        }
        // Pages of which nobody can even say what they are. They only matter while something is missing, because then they may be that.
        if (documentsFor(p).stream().anyMatch(t -> !p.has(t))) {
            Map<String, List<String>> unknown = new LinkedHashMap<>();
            p.others().stream().filter(d -> "unreadable".equals(d.legibility())).forEach(d -> unknown.computeIfAbsent(d.fileName(), f -> new ArrayList<>()).add(String.valueOf(d.page())));
            boolean files = p.read.docs().stream().map(DocRead::fileName).distinct().count() > 1;
            unknown.forEach((file, pages) -> {
                boolean one = pages.size() == 1;
                String which = (one ? "page " : "pages ") + and(pages);
                out.add(finding("UNREADABLE", Group.READING, Outcome.VENDOR_ACTION, one ? "A page is not readable" : pages.size() + " pages are not readable",
                        Sheet.capital(which) + " of " + file + (one ? " is" : " are") + " too faint, blurred or noisy to say what is on " + (one ? "it. It" : "them. They") + " may be what is missing.",
                        "Please send a clearer copy of " + which + (files ? " of " + file : "") + "."));
            });
        }
        p.read.conflicts().stream().filter(c -> !p.corrected(c.type(), c.field())).forEach(c -> out.add(finding("HIDDEN_TEXT_CONFLICT", Group.READING, Outcome.REVIEW,
                "The PDF's hidden text differs from what is printed",
                "For \"" + label(c.field()) + "\" on the " + inSentence(c.type()) + " the text stored inside the PDF is not what AI sees on the page. "
                        + "Either the document was edited, or AI misread it."
                        + (p.get(c.type(), c.field()) == null ? "" : " The checks go on with " + p.get(c.type(), c.field()) + ". Correct it if the page shows something else."), null,
                ev("Text inside the PDF", c.hiddenText()), ev("What AI sees on the page", c.visible()))));
        if (out.isEmpty() || told && out.size() == 1) {
            out.add(finding("READ_OK", Group.READING, Outcome.PASS, "All pages were read",
                    found(p.read) + ". Read by: " + p.read.method() + ".", null));
        }
        // Forgotten remarks for a printer look the same, so this alone does not hold anybody up. AI did not get to see it.
        List<DocRead> invisible = p.read.docs().stream().filter(d -> d.get(HiddenText.FIELD) != null).toList();
        if (!invisible.isEmpty()) {
            out.add(new Finding("INVISIBLE_TEXT", Group.READING, Outcome.NOTE, "There is text in the file that nobody can see", "It is white, covered or outside the page. It was not used for anything.",
                    invisible.stream().limit(5).map(d -> ev("Page " + d.page() + " of " + d.fileName(), Clean.text(d.get(HiddenText.FIELD), 200))).toList(), null,
                    invisible.stream().map(d -> FieldChecks.key(d) + "." + HiddenText.FIELD).toList()));
        }
        return out;
    }

    /**
     * A paper that gives orders to the computer wants to get past the checks. The order was not followed, but AI may have
     * fallen for another one, so a person looks at this paper.
     */
    public List<Finding> orders(Packet p) {
        List<Evidence> said = new ArrayList<>();
        List<String> places = new ArrayList<>();
        for (DocRead d : p.read.docs()) {
            if (d.get(Orders.FIELD) == null) continue;
            said.add(ev("Page " + d.page() + " of " + d.fileName(), Clean.text(d.get(Orders.FIELD), 400)));
            places.add(FieldChecks.key(d) + "." + Orders.FIELD);
        }
        for (Look l : p.read.looks()) {
            for (int i = 0; i < l.details().size(); i++) {
                Detail x = l.details().get(i);
                String order = x.value() == null ? null : Orders.in(x.label() + ": " + x.value());
                if (order == null) continue;
                places.add("LOOK " + l.fileName() + "." + i);
                if (said.stream().noneMatch(e -> Sheet.plain(e.value()).contains(Sheet.plain(x.value())))) said.add(ev("Page " + x.page() + " of " + l.fileName(), Clean.text(order, 400)));
            }
        }
        if (said.isEmpty()) return List.of();
        return List.of(new Finding("ORDERS_TO_COMPUTER", Group.READING, p.manuallyRead ? Outcome.NOTE : Outcome.REVIEW, "A paper tells the computer what to do",
                "Nobody who only wants to register writes that. It was not followed, but please compare this paper with what was read from it, above all the signature, the bank account and which documents are there.",
                said.stream().limit(5).toList(), null, places));
    }

    // ----------------------------------------------------------- completeness

    public List<Finding> completeness(Packet p) {
        List<Finding> out = new ArrayList<>();
        boolean foreign = p.foreign();
        if (foreign) {
            out.add(finding("FOREIGN_BUSINESS", Group.COMPLETENESS, Outcome.NOTE, "This business is outside India",
                    "Its country is " + p.country() + ", so PAN, GSTIN, GST certificate and IFSC are not asked for.", null, ev("Country", p.country())));
        }
        String hint = "";
        // Not a page that nobody can read. A better copy of that one is asked for already.
        DocRead o = p.others().stream().filter(d -> !"unreadable".equals(d.legibility())).findFirst().orElse(null);
        for (DocType type : documentsFor(p)) {
            if (p.has(type)) continue;
            String extra = "", help = "";
            if (o != null) {
                String what = describe(o);
                extra = " Page " + o.page() + " of " + o.fileName() + " is " + what + ", which cannot be used instead.";
                // Once is enough: the same sentence under every missing document only makes the mail longer.
                hint = hint.isEmpty() ? " Page " + o.page() + " is " + what + ", which we cannot accept in its place." : " ";
            }
            if (foreign && type == REGISTRATION_FORM) help = " Leave PAN, GSTIN and IFSC empty, they are only for Indian businesses. Write your country, tax number and bank code (SWIFT or routing number) on it.";
            if (type == TAX_DOCUMENT) help = " This is " + (Countries.rule(p.country()) == null ? "the official paper that shows your tax number in your own country."
                    : Countries.rule(p.country()).paper() + ".");
            out.add(finding(o == null ? "MISSING_DOCUMENT" : "WRONG_DOCUMENT", Group.COMPLETENESS,
                    Outcome.VENDOR_ACTION, type.label + " is missing", "The submission has no " + type.label + "." + extra,
                    ("Please send your " + inSentence(type) + "." + hint + help).stripTrailing().replace("  ", " ")));
        }
        for (DocType type : documentsFor(p)) {
            DocRead form = p.doc(REGISTRATION_FORM), proof = p.doc(type);
            // A proof is a paper of its own. On the form itself there is only what the vendor says about it.
            if (type == REGISTRATION_FORM || form == null || proof == null || p.manuallyRead || form.page() < 1 || proof.page() != form.page() || !proof.fileName().equals(form.fileName())) continue;
            out.add(finding("PROOF_ON_THE_FORM", Group.COMPLETENESS, Outcome.REVIEW, type.label + " was only found on the form itself",
                    "It should be a paper of its own. Please check that page " + form.page() + " of " + form.fileName() + " really shows both, and not only a sentence about it.",
                    "Please send your " + inSentence(type) + " as a page or file of its own.", ev("Form", "Page " + form.page() + " of " + form.fileName()), ev(type.label, "Page " + proof.page() + " of " + proof.fileName())));
        }
        proofsOnOnePage(p).forEach((page, types) -> out.add(finding("PROOFS_ON_ONE_PAGE", Group.COMPLETENESS, Outcome.REVIEW, "Two papers are on the same page",
                "Usually each of them is a paper of its own. Please check that " + page + " really shows both, and not only a few words about one of them.",
                "Please send your " + String.join(" and your ", types.stream().map(RuleEngine::inSentence).toList()) + " as separate pages or files.",
                types.stream().map(t -> ev(t.label, Character.toUpperCase(page.charAt(0)) + page.substring(1))).toArray(Evidence[]::new))));
        DocRead bank = p.doc(BANK_PROOF);
        if (bank != null && bank.get("bankName") == null && !p.manuallyRead && !p.typed(BANK_PROOF) && !unreadable(p, BANK_PROOF)) {
            out.add(finding("BANK_NOT_NAMED", Group.COMPLETENESS, Outcome.REVIEW, "The bank paper does not name a bank",
                    "A cheque, letter or statement shows which bank it is from. Please check that page " + bank.page() + " of " + bank.fileName() + " really comes from a bank. Anybody can type an account number on an empty page.",
                    "Please send a cancelled cheque, or a letter or statement from your bank that shows its name.", ev(BANK_PROOF.label, "Page " + bank.page() + " of " + bank.fileName())));
        }
        if (p.has(REGISTRATION_FORM)) {
            List<String> missing = new ArrayList<>();
            (foreign ? REQUIRED_ABROAD : REQUIRED).forEach((key, label) -> {
                boolean known = key.equals("country") ? p.country() != null : p.get(REGISTRATION_FORM, key) != null;
                // The bank is part of an IBAN.
                String account = p.code(REGISTRATION_FORM, "accountNumber");
                if (key.equals("bankCode") && (TaxIds.isIbanShape(account) || Countries.isClabeShape(p.country(), account))) known = true;
                if (!known) missing.add(label);
            });
            // The reading stage already asks for a better copy, so do not also claim fields are empty.
            if (unreadable(p, REGISTRATION_FORM)) {
                if (stops(out).isEmpty()) out.add(finding(NOT_CHECKED, Group.COMPLETENESS, Outcome.NOTE, "Every document is here, but the form cannot be read",
                        "Whether it has empty fields is checked once a better copy is here.", null));
                return out;
            }
            // Which bank it is only matters together with the account, so it is not worth a line of its own.
            List<Evidence> taken = p.taken().entrySet().stream().filter(t -> !t.getKey().equals("bankName"))
                    .map(t -> ev(label(t.getKey()), p.get(REGISTRATION_FORM, t.getKey()) + ", from the " + inSentence(t.getValue()))).toList();
            if (!taken.isEmpty()) {
                out.add(new Finding(TAKEN, Group.COMPLETENESS, Outcome.NOTE, "Blank on the form, but shown on another document",
                        "These details were not found on the form. They were taken from the document that proves them, and went through the same checks as all others.",
                        taken, null));
            }
            if (!missing.isEmpty() && "poor".equals(p.doc(REGISTRATION_FORM).legibility())) {
                out.add(finding("FIELDS_NOT_READABLE", Group.COMPLETENESS, Outcome.VENDOR_ACTION,
                        "Some fields could not be read",
                        "The scan is poor and these are not certain: " + String.join(", ", missing) + ".",
                        "We could not read these fields on your form: " + String.join(", ", missing)
                                + ". Please send a clearer copy."));
            } else if (!missing.isEmpty()) {
                List<String> filler = (foreign ? REQUIRED_ABROAD : REQUIRED).entrySet().stream().filter(e -> missing.contains(e.getValue()) && p.raw(REGISTRATION_FORM, e.getKey()) != null)
                        .map(e -> e.getValue() + " (\"" + p.raw(REGISTRATION_FORM, e.getKey()) + "\")").toList();
                out.add(finding("MISSING_FIELDS", Group.COMPLETENESS, Outcome.VENDOR_ACTION, "The form has empty fields",
                        "Not filled in: " + String.join(", ", missing) + "." + (filler.isEmpty() ? "" : " Something is written in the box, but it says nothing: " + String.join(", ", filler) + "."),
                        "Please fill in these fields on the registration form: " + String.join(", ", missing) + "."));
            }
            boolean letter = p.doc(REGISTRATION_FORM).standsIn();
            if (letter) {
                String what = standIn(p.doc(REGISTRATION_FORM));
                out.add(finding("NOT_A_FORM", Group.COMPLETENESS, Outcome.NOTE, "The details did not come on a form", "The vendor sent " + what + ". Every detail in it went through the same checks as a form.", null,
                        ev("Page " + p.doc(REGISTRATION_FORM).page() + " of " + p.doc(REGISTRATION_FORM).fileName(), what)));
            }
            boolean typed = "typed".equalsIgnoreCase(p.get(REGISTRATION_FORM, "signed"));
            String words = typed ? p.raw(REGISTRATION_FORM, TextReader.TYPED) : null;
            if (words != null && ELECTRONIC.matcher(words).find()) {
                out.add(finding("SIGNED_ELECTRONICALLY", Group.COMPLETENESS, Outcome.REVIEW, "The signature is only typed, as an electronic one",
                        "Anybody can type these words. A real electronic signature can only be checked in the file that the vendor signed, with a program such as Adobe Reader.",
                        "The signature on your form is only typed. Please sign the form with a pen, or send us the original file with your electronic signature.", ev("In the signature box", words)));
            } else if (!p.yes(REGISTRATION_FORM, "signed")) {
                out.add(finding("NOT_SIGNED", Group.COMPLETENESS, Outcome.VENDOR_ACTION, letter ? "Nobody signed the details" : "The form is not signed",
                        typed ? "There are only typed letters in the signature box" + (words == null ? "." : ": \"" + words + "\".") : letter ? "There is no signature on it." : "No ink was found in the signature box.",
                        letter ? "Please send your details again with a signature, on our registration form or in a signed letter." : "Please sign the registration form in the box marked \"Authorised signature\"."));
            } else {
                out.add(finding("SIGNED", Group.COMPLETENESS, Outcome.PASS, "The form is signed",
                        "There is a signature in the box. This confirms it is present, not who wrote it.", null));
            }
            if (!p.yes(REGISTRATION_FORM, "declaration")) {
                out.add(finding("DECLARATION_NOT_TICKED", Group.COMPLETENESS, Outcome.VENDOR_ACTION,
                        letter ? "Nothing says that the details are true" : "The declaration is not ticked", "The vendor has not confirmed that the details are true.",
                        letter ? "Please confirm in writing that your details are true and complete." : "Please tick the declaration box on the registration form."));
            }
            if (!p.yes(REGISTRATION_FORM, "stamped")) {
                out.add(finding("NO_STAMP", Group.COMPLETENESS, Outcome.NOTE, "No company stamp",
                        "A stamp is optional, so this does not hold up the approval.", null));
            }
        }
        if (stops(out).isEmpty()) {
            out.addFirst(finding("COMPLETE", Group.COMPLETENESS, Outcome.PASS, "Nothing is missing",
                    (foreign ? "All three" : "All four") + " documents are here, and every required detail is on the form"
                            + (p.taken().isEmpty() ? "." : " or on one of the others."), null));
        }
        return out;
    }

    // ----------------------------------------------------------------- format

    public List<Finding> format(Packet p) {
        return format(p, LocalDate.now());
    }

    /** @param today the day the form was received, to notice a date that cannot be right */
    public List<Finding> format(Packet p, LocalDate today) {
        List<Finding> out = new ArrayList<>();
        String pan = p.code(REGISTRATION_FORM, "pan"), gstin = p.code(REGISTRATION_FORM, "gstin");
        String ifsc = p.code(REGISTRATION_FORM, "ifsc"), account = p.code(REGISTRATION_FORM, "accountNumber");
        String email = p.get(REGISTRATION_FORM, "email");
        List<String> checked = new ArrayList<>();
        if (p.foreign()) {
            formatAbroad(p, out, checked, account);
            pan = gstin = ifsc = account = null;
        }
        if (pan != null) checked.add("PAN");
        if (gstin != null) checked.add("GSTIN");
        if (ifsc != null) checked.add("IFSC code");
        if (account != null) checked.add("Account number");
        if (email != null) checked.add("Email");
        if (pan != null && !TaxIds.isPan(pan)) {
            String why = Typos.whyNotPan(pan);
            out.add(bad("PAN_FORMAT", "PAN is not in a valid format",
                    why + " A PAN has 5 letters, 4 digits and 1 letter, and its fourth letter is a known type.",
                    "Please check the PAN on the form. " + why, pan));
        }
        if (gstin != null && !TaxIds.isGstinShape(gstin)) {
            String why = Typos.whyNotGstin(gstin);
            out.add(bad("GSTIN_FORMAT", "GSTIN is not in a valid format",
                    why + " A GSTIN has 15 characters: state code, PAN, entity number, Z and a check character.",
                    "Please check the GSTIN on the form. " + why, gstin));
        } else if (gstin != null && !TaxIds.gstinChecksumOk(gstin)) {
            String where = mistyped(p, gstin);
            out.add(bad("GSTIN_CHECKSUM", "GSTIN has a typing mistake",
                    "The last character does not match the other 14, so at least one character is wrong." + (where.isEmpty() ? "" : " " + where),
                    "Please check the GSTIN on the form. " + (where.isEmpty() ? "One of its characters looks mistyped." : where), gstin));
        } else if (gstin != null && TaxIds.stateOf(gstin) == null) {
            out.add(bad("GSTIN_STATE_CODE", "GSTIN starts with an unknown state code",
                    "\"" + gstin.substring(0, 2) + "\" is not an Indian state or territory code.",
                    "Please check the first two digits of the GSTIN.", gstin));
        }
        if (ifsc != null && !TaxIds.isIfsc(ifsc)) {
            String why = Typos.whyNotIfsc(ifsc);
            out.add(bad("IFSC_FORMAT", "IFSC is not in a valid format",
                    why + " An IFSC has 4 letters, a zero and 6 more characters.",
                    "Please check the IFSC code on the form. " + why, ifsc));
        }
        if (account != null && !TaxIds.isAccount(account)) {
            String why = Typos.whyNotAccount(account);
            out.add(bad("ACCOUNT_FORMAT", "Account number is not in a valid format",
                    why + " Indian bank account numbers have 9 to 18 digits.", "Please check the account number on the form. " + why, account));
        }
        if (email != null && Contacts.emailProblem(email) != null) {
            String why = Contacts.emailProblem(email);
            out.add(bad("EMAIL_FORMAT", "Email address is not valid", why + " We could not send updates to this address.",
                    "Please check the email address on the form. " + why, email));
        }
        List<String> alsoChecked = new ArrayList<>();
        out.addAll(FieldChecks.format(p, today, alsoChecked));
        if (checked.isEmpty() && stops(out).isEmpty()) {
            out.addFirst(finding(NOT_CHECKED, Group.FORMAT, Outcome.NOTE, "Nothing to check: " + (!p.has(REGISTRATION_FORM) ? "there is no registration form"
                    : unreadable(p, REGISTRATION_FORM) ? "the form cannot be read" : "the form shows no ID numbers"), "The ID numbers are checked once they are on the registration form.", null));
        } else if (stops(out).isEmpty()) {
            checked.addAll(alsoChecked);
            out.addFirst(finding("FORMATS_OK", Group.FORMAT, Outcome.PASS, checked.size() == 1 ? checked.getFirst() + " is in the right format" : "IDs are in the right format",
                    sentence(checked) + (checked.size() == 1 ? " is" : " are") + " well formed.", null));
        }
        return out;
    }

    /** Which character of a mistyped GSTIN is wrong, if the certificate or the PAN shows it. Otherwise empty. */
    private static String mistyped(Packet p, String gstin) {
        String certificate = p.code(GST_CERTIFICATE, "gstin"), pan = p.code(REGISTRATION_FORM, "pan");
        if (TaxIds.gstinChecksumOk(certificate) && Typos.distance(certificate, gstin) <= 2) return Typos.difference(gstin, certificate, "on the form", "on the certificate");
        if (!TaxIds.isPan(pan) || pan.equals(TaxIds.panInside(gstin)) || Typos.distance(pan, TaxIds.panInside(gstin)) > 2) return "";
        return "Characters 3 to 12 have to be your PAN " + pan + ", but they are " + TaxIds.panInside(gstin) + ".";
    }

    private static void formatAbroad(Packet p, List<Finding> out, List<String> checked, String account) {
        String tax = p.get(REGISTRATION_FORM, "taxNumber"), bank = p.code(REGISTRATION_FORM, "bankCode");
        // Every country has its own kind of number. For one we do not know, only the account can be checked.
        Countries.Rule rule = Countries.rule(p.country());
        if (tax != null && rule != null) {
            checked.add("Tax number");
            if (!Countries.taxNumberOk(p.country(), tax)) {
                String from = Countries.taxNumberFrom(p.country(), tax);
                String why = from == null ? "" : " It looks like a tax number of " + from + ", but the country on the form is " + p.country() + ".";
                out.add(bad("TAX_NUMBER_FORMAT", "Tax number is not valid", rule.taxHelp() + why, "Please check the tax number (" + rule.taxName() + ") on the form." + why, tax));
            }
        } else if (tax != null && Countries.taxNumberFrom(p.country(), tax) != null) {
            String from = Countries.taxNumberFrom(p.country(), tax);
            out.add(bad("TAX_NUMBER_OTHER_COUNTRY", "Tax number is from another country", "It is a tax number of " + from + ", but the country on the form is " + p.country() + ".",
                    "The tax number on your form is from " + from + ", but the country is " + p.country() + ". Please correct the one that is wrong.", tax));
        }
        if (account != null) {
            checked.add("Account number");
            boolean clabe = Countries.isClabeShape(p.country(), account);
            if (!TaxIds.isAccountAbroad(account) || clabe && !Countries.clabeOk(account)) {
                out.add(bad("ACCOUNT_FORMAT", "Account number is not in a valid format",
                        TaxIds.isIbanShape(account) ? "The two check digits of this IBAN do not fit the rest, so at least one character is wrong."
                                : clabe ? "The last digit of this CLABE does not fit the others, so at least one digit is wrong."
                                : "Account numbers have 4 to 34 letters and digits.", "Please check the account number on the form.", account));
            }
        }
        if (bank != null && rule != null) {
            checked.add(rule.bankName());
            if (!rule.bank().test(bank)) {
                out.add(bad("BANK_CODE_FORMAT", rule.bankName() + " is not valid", rule.bankHelp(), "Please check the " + inSentence(rule.bankName()) + " of your bank on the form.", bank));
            }
        }
    }

    private static String inSentence(String words) {
        return Character.isUpperCase(words.charAt(1)) ? words : Character.toLowerCase(words.charAt(0)) + words.substring(1);
    }

    /** Never a guess: when a name is written in two alphabets, a person has to say whether it is the same. */
    private static Finding otherScript(Group group, String what, String source, Evidence a, String b) {
        return finding("NAME_IN_OTHER_ALPHABET", group, Outcome.REVIEW, what + " is written in another alphabet in the " + source,
                "The two cannot be compared letter by letter. Please check that they are the same name.", null, a, ev(Character.toUpperCase(source.charAt(0)) + source.substring(1), b));
    }

    /** "PAN, GSTIN and email" */
    private static String sentence(List<String> parts) {
        StringBuilder s = new StringBuilder(parts.getFirst());
        for (int i = 1; i < parts.size(); i++) {
            String next = parts.get(i);
            boolean shortName = Character.isUpperCase(next.charAt(1));
            s.append(i == parts.size() - 1 ? " and " : ", ").append(shortName ? next : Character.toLowerCase(next.charAt(0)) + next.substring(1));
        }
        return s.toString();
    }

    // ------------------------------------------------------------ cross-check

    /** Where the value stands that is used as the vendor's own: on the form, or on the document it was taken from. */
    private static String source(Packet p, String field) {
        return p.takenFrom(field) == null ? "form" : inSentence(p.takenFrom(field));
    }

    private static Evidence from(Packet p, String field, String value) {
        return ev(p.takenFrom(field) == null ? "Form" : p.takenFrom(field).label, value);
    }

    public List<Finding> crossCheck(Packet p) {
        List<Finding> out = new ArrayList<>();
        String pan = p.code(REGISTRATION_FORM, "pan"), gstin = p.code(REGISTRATION_FORM, "gstin");
        String entity = p.get(REGISTRATION_FORM, "entityType"), state = p.get(REGISTRATION_FORM, "state");

        if (TaxIds.isPan(pan) && TaxIds.gstinChecksumOk(gstin)) {
            if (!TaxIds.panInside(gstin).equals(pan)) {
                out.add(finding("GSTIN_PAN_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION,
                        "GSTIN belongs to a different PAN",
                        "Both numbers look valid alone, but characters 3 to 12 of a GSTIN are always the holder's PAN "
                                + "and here they are different.",
                        "The GSTIN on your " + source(p, "gstin") + " and the PAN on your " + source(p, "pan") + " do not belong together. Please check both and send the correct ones.",
                        ev("PAN on the " + source(p, "pan"), pan), ev("PAN inside the GSTIN", TaxIds.panInside(gstin))));
            } else {
                out.add(finding("GSTIN_PAN_OK", Group.CROSS_CHECK, Outcome.PASS, "GSTIN and PAN belong together",
                        "The PAN inside the GSTIN is the PAN on the " + source(p, "pan") + ".", null));
            }
        }
        if (TaxIds.gstinChecksumOk(gstin) && state != null && TaxIds.stateOf(gstin) != null && !sameState(TaxIds.stateOf(gstin), state)) {
            out.add(finding("GSTIN_STATE_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION,
                    "GSTIN is for a different state",
                    "The first two digits of the GSTIN are the state of registration, which is not the state on the " + source(p, "state") + ".",
                    "Your GSTIN is registered in " + TaxIds.stateOf(gstin) + " but the " + source(p, "state") + " says " + state
                            + ". Please send the GSTIN for the correct state, or correct the address.",
                    ev("State on the " + source(p, "state"), state), ev("State in the GSTIN", TaxIds.stateOf(gstin))));
        }
        Character expected = TaxIds.panLetterFor(entity);
        if (TaxIds.isPan(pan) && expected != null && pan.charAt(3) != expected) {
            out.add(finding("ENTITY_TYPE_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION,
                    "PAN is for a different kind of business",
                    "The fourth letter of this PAN means " + TaxIds.describePanLetter(pan.charAt(3))
                            + ", but the " + source(p, "entityType") + " says \"" + entity + "\".",
                    "The business type on your " + source(p, "entityType") + " does not match your PAN. Please correct whichever is wrong.",
                    ev("Business type on the " + source(p, "entityType"), entity), ev("PAN", pan)));
        }

        boolean foreign = p.foreign();
        Map<String, DocType> codes = new LinkedHashMap<>();
        if (foreign) codes.put("taxNumber", TAX_DOCUMENT);
        else {
            codes.put("gstin", GST_CERTIFICATE);
            codes.put("pan", PAN_CARD);
        }
        codes.put("accountNumber", BANK_PROOF);
        // Not every bank letter abroad shows the bank code, and the account number may already contain it.
        if (!foreign) codes.put("ifsc", BANK_PROOF);
        else if (p.code(BANK_PROOF, "bankCode") != null) codes.put("bankCode", BANK_PROOF);
        codes.forEach((field, doc) -> compareCode(p, out, field, doc));
        List<DocType> named = foreign ? List.of(TAX_DOCUMENT) : List.of(GST_CERTIFICATE, PAN_CARD);
        named.forEach(doc -> compareName(p, out, "legalName", doc));
        compareName(p, out, "accountHolder", BANK_PROOF);
        out.addAll(FieldChecks.cross(p));

        List<String> compared = new ArrayList<>();
        if (named.stream().anyMatch(d -> both(p, "legalName", d))) compared.add("Legal name");
        codes.forEach((field, doc) -> {
            if (both(p, field, doc)) compared.add(label(field));
        });
        if (both(p, "accountHolder", BANK_PROOF)) compared.add("Account holder");
        if (compared.isEmpty() && stops(out).isEmpty()) {
            List<DocType> others = codes.values().stream().distinct().filter(p::has).toList();
            String why = !p.has(REGISTRATION_FORM) ? "there is no registration form"
                    : unreadable(p, REGISTRATION_FORM) ? "the form cannot be read"
                    : !p.taken().isEmpty() ? "the form leaves these details blank"
                    : others.isEmpty() ? "there is no other document yet"
                    : others.stream().allMatch(t -> unreadable(p, t)) ? "the other documents cannot be read" : "the form and the other documents show different details";
            out.add(finding(NOT_CHECKED, Group.CROSS_CHECK, Outcome.NOTE, "Nothing to compare: " + why,
                    "The form and the other documents are compared once both are here and can be read.", null));
        } else if (stops(out).isEmpty()) {
            out.addFirst(finding("DOCUMENTS_AGREE", Group.CROSS_CHECK, Outcome.PASS, "Form and documents agree",
                    sentence(compared) + (compared.size() == 1 ? " is" : " are") + " the same "
                            + (p.taken().isEmpty() ? "on the form and the other documents." : "on every document that shows " + (compared.size() == 1 ? "it." : "them.")), null));
        }
        return out;
    }

    /** A value that was taken from this very document has nothing to be compared with there. */
    private static boolean both(Packet p, String field, DocType doc) {
        return p.get(REGISTRATION_FORM, field) != null && p.get(doc, field) != null && p.takenFrom(field) != doc;
    }

    private void compareCode(Packet p, List<Finding> out, String field, DocType doc) {
        String form = p.code(REGISTRATION_FORM, field), other = p.code(doc, field);
        if (form == null || !p.has(doc) || unreadable(p, doc) || p.takenFrom(field) == doc) return;
        if (other == null) {
            out.add(finding("NOT_ON_DOCUMENT", Group.CROSS_CHECK, Outcome.REVIEW,
                    label(field) + " was not found on the " + doc.label,
                    "It could not be compared with the form. Please look at the document.",
                    "We could not find the " + label(field) + " on your " + inSentence(doc) + ". Please send a clear and complete copy.", ev("Form", form)).about(doc, field));
        } else if (!form.equals(other)) {
            String how = Typos.difference(form, other, "on the form", "on the " + inSentence(doc));
            out.add(finding("DOCUMENT_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION,
                    label(field) + " differs between the form and the " + doc.label,
                    "The two must be identical. " + how,
                    "The " + label(field) + " on your form is not the one on your " + doc.label
                            + ". " + how + " Please correct the form or send the right document.",
                    ev("Form", form), ev(doc.label, other)).about(REGISTRATION_FORM, field).about(doc, field));
        }
    }

    private void compareName(Packet p, List<Finding> out, String field, DocType doc) {
        String form = p.get(REGISTRATION_FORM, field), other = p.get(doc, field);
        if (form == null || other == null || p.takenFrom(field) == doc) return;
        Match m = Names.compare(form, other);
        if (m == Match.CLOSE) {
            out.add(finding("NAME_SPELLING", Group.CROSS_CHECK, Outcome.NOTE,
                    label(field) + " is spelled slightly differently on the " + doc.label,
                    "Close enough to be a spelling slip, so it does not hold up the approval.", null,
                    from(p, field, form), ev(doc.label, other)).about(FieldChecks.doc(p, field), field).about(doc, field));
        } else if (m == Match.OTHER_SCRIPT) {
            out.add(otherScript(Group.CROSS_CHECK, label(field), inSentence(doc), from(p, field, form), other).about(FieldChecks.doc(p, field), field).about(doc, field));
        } else if (m == Match.DIFFERENT) {
            out.add(finding("NAME_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION,
                    label(field) + " differs between the " + source(p, field) + " and the " + doc.label,
                    "These are different names, not a spelling variation.",
                    "The " + label(field) + " on your " + source(p, field) + " is not the name on your " + doc.label
                            + (p.takenFrom(field) == null ? ". Please correct the form or send the right document." : ". Please send the right documents."),
                    from(p, field, form), ev(doc.label, other)).about(FieldChecks.doc(p, field), field).about(doc, field));
        }
    }

    /**
     * An earlier round of the same case that was left to a person.
     *
     * @param before what that person had on the screen, with everything typed until then
     * @param papers what the papers say now, without anything typed since
     */
    public record Round(Packet before, Packet papers, List<Finding> findings) {}

    /** Whoever may correct one of these may also change the others next to it. */
    private static final List<Set<String>> TOGETHER = List.of(Set.of("accountNumber", "ifsc", "bankCode", "bankName", "accountHolder"),
            Set.of("legalName", "tradeName", "pan", "gstin", "taxNumber"), Set.of("email"), Set.of("phone"));

    /**
     * A person was already checking this case, for example by asking the bank, and then other papers came in. Nobody may
     * approve the new account because the old one was fine. What the vendor was asked to correct is no surprise, and what
     * a person typed in is not the vendor's doing.
     */
    public Optional<Finding> changedMeanwhile(Packet p, List<Round> leftToAPerson) {
        Map<String, String> before = new LinkedHashMap<>();
        for (Round r : leftToAPerson) {
            // What nobody had read yet, nobody could check either.
            if (formUnread(r.before())) continue;
            Set<String> asked = new HashSet<>();
            for (Finding f : r.findings()) if (f.vendorMessage() != null) Sheet.keys(r.before(), f).forEach(k -> asked.add(k.substring(k.lastIndexOf('.') + 1)));
            List<String> now = differing(r.before(), p), changed = differing(r.before(), r.papers()).stream().filter(now::contains).toList();
            for (Set<String> group : TOGETHER) {
                if (group.stream().anyMatch(asked::contains)) continue;
                changed.stream().filter(group::contains).forEach(f -> before.putIfAbsent(f, r.before().get(REGISTRATION_FORM, f)));
            }
        }
        if (before.isEmpty()) return Optional.empty();
        return Optional.of(new Finding("CHANGED_MEANWHILE", Group.CROSS_CHECK, Outcome.REVIEW, "The vendor changed details that were already being checked",
                "These papers came in after the case was left to a person, and nobody asked for this change. Whatever was confirmed until then, for example by the bank, was about the old details.",
                before.entrySet().stream().map(e -> ev(label(e.getKey()), e.getValue() + "  ->  " + p.get(REGISTRATION_FORM, e.getKey()))).toList(), null)
                .about(REGISTRATION_FORM, before.keySet().toArray(String[]::new)));
    }

    /** True when the form was only guessed at, because AI was not there and nobody had typed in what it says. */
    private static boolean formUnread(Packet p) {
        if (!p.has(REGISTRATION_FORM) || p.typed(REGISTRATION_FORM)) return false;
        String page = "page " + p.doc(REGISTRATION_FORM).page() + " of " + p.doc(REGISTRATION_FORM).fileName();
        return p.read.unreadPages().stream().anyMatch(u -> u.equals(page) || u.startsWith(page + " ("));
    }

    /** Details that both have, but not the same. */
    private static List<String> differing(Packet before, Packet now) {
        if (!before.formReadable()) return List.of();
        List<String> out = new ArrayList<>(changedFields(now, new Vendor(null, null, before.get(REGISTRATION_FORM, "legalName"), before.get(REGISTRATION_FORM, "tradeName"), null, null, before.code(REGISTRATION_FORM, "gstin"),
                before.get(REGISTRATION_FORM, "state"), before.get(REGISTRATION_FORM, "address"), null, before.get(REGISTRATION_FORM, "email"), before.get(REGISTRATION_FORM, "phone"), before.get(REGISTRATION_FORM, "bankName"),
                before.get(REGISTRATION_FORM, "accountHolder"), before.code(REGISTRATION_FORM, "accountNumber"), before.code(REGISTRATION_FORM, "ifsc"), before.country(), null, before.code(REGISTRATION_FORM, "bankCode"))));
        for (String f : List.of("pan", "taxNumber")) if (now.code(REGISTRATION_FORM, f) != null && !now.code(REGISTRATION_FORM, f).equals(before.code(REGISTRATION_FORM, f))) out.add(f);
        out.removeIf(f -> before.get(REGISTRATION_FORM, f) == null);
        return out;
    }

    /** "TN" and "Tamilnadu" are Tamil Nadu, and so is "Tamil Nad", which is reported as a spelling mistake. */
    private static boolean sameState(String a, String b) {
        return Names.compare(a, b) != Match.DIFFERENT || India.stateOr(a).equalsIgnoreCase(India.stateOr(b));
    }

    // ------------------------------------------------------------- fraud list

    /** @param hands how much the signature looks like the one of an entry, in percent, by the number of that entry */
    public List<Finding> fraud(Packet p, List<Listed> list, Map<String, Integer> hands) {
        return FraudCheck.check(p, list, hands);
    }

    // --------------------------------------------------------------- database

    public List<Finding> database(Packet p, ReferenceData ref, List<Mark> marks) {
        return database(p, ref, marks, List.of());
    }

    /** @param sameAccount other businesses of the same upload with the same bank account */
    public List<Finding> database(Packet p, ReferenceData ref, List<Mark> marks, List<InUpload> sameAccount) {
        if (!p.has(REGISTRATION_FORM)) return withoutForm(p, ref);
        List<Finding> out = new ArrayList<>();
        boolean foreign = p.foreign();
        String pan = foreign ? null : p.code(REGISTRATION_FORM, "pan"), gstin = foreign ? null : p.code(REGISTRATION_FORM, "gstin");
        String account = p.code(REGISTRATION_FORM, "accountNumber"), ifsc = foreign ? null : p.code(REGISTRATION_FORM, "ifsc");
        String legal = p.get(REGISTRATION_FORM, "legalName"), holder = p.get(REGISTRATION_FORM, "accountHolder");

        blocklist(p, out, ref, pan, account);
        if (!sameAccount.isEmpty()) {
            List<Evidence> who = new ArrayList<>(List.of(ev("This submission", legal), ev("Account", account)));
            sameAccount.stream().limit(5).forEach(o -> who.add(ev("Case " + o.ref(), o.legalName())));
            out.add(new Finding("ACCOUNT_SHARED_IN_UPLOAD", Group.DATABASE, Outcome.REVIEW, "Another vendor in the same upload has the same bank account",
                    "Two businesses sharing one account can be a group company, or one person posing as two vendors. Look at both cases before you approve either of them.", who, null).about(REGISTRATION_FORM, "accountNumber"));
        }
        Optional<Vendor> known = ref.known(p);
        // Numbers in the wrong boxes of the form do not make a business unknown or known. The certificates show the right ones.
        boolean nobodyKnows = !foreign && known.isEmpty() && nobodyKnows(ref, TaxIds.isPan(pan) ? pan : p.code(PAN_CARD, "pan"), TaxIds.gstinChecksumOk(gstin) ? gstin : p.code(GST_CERTIFICATE, "gstin"), account, ifsc);
        if (nobodyKnows) {
            FieldChecks.holder(p, out, legal, holder);
        } else {
            String registeredTradeName = taxRegistry(p, out, ref, gstin, pan, legal);
            bankRegistry(p, out, ref, account, ifsc, legal, holder, registeredTradeName);
        }
        boolean confirmedAbroad = foreign && registersAbroad(p, out, ref, account, legal, holder);

        if (known.isPresent()) {
            existingVendor(p, out, known.get(), ref.earlierContacts(known.get()));
        } else {
            if (!nobodyKnows) originalRecord(p, out, ref, pan, gstin);
            sameContact(p, out, ref);
            String request = p.get(REGISTRATION_FORM, "requestType");
            if (request != null && request.toLowerCase().contains("change")) {
                out.add(finding("UPDATE_FOR_UNKNOWN_VENDOR", Group.DATABASE, Outcome.REVIEW,
                        "Asks to change a vendor we do not have",
                        "The form says these are changes to existing details, but no vendor has this " + (foreign ? "tax number." : "PAN."),
                        "Your form asks to change existing details, but you are not registered with us yet. Please tick \"New vendor\" on the form and send it again.",
                        foreign ? ev("Tax number", p.get(REGISTRATION_FORM, "taxNumber")) : ev("PAN", pan)));
            }
        }
        // Somebody we know may go on using an account that is shared already. Only a new one says something.
        boolean newAccount = known.isEmpty() || changedFields(p, known.get()).contains("accountNumber");
        if (newAccount && account != null && (ifsc != null || foreign)) {
            ref.vendorsByAccount(account, ifsc).stream().filter(v -> known.isEmpty() || !v.id().equals(known.get().id())).findFirst()
                    .ifPresent(v -> out.add(finding("ACCOUNT_USED_BY_OTHER_VENDOR", Group.DATABASE, Outcome.REVIEW,
                            "Bank account already belongs to another vendor",
                            "Two businesses sharing one account can be a group company, or one person posing as two vendors.",
                            null, ev("This submission", legal), ev("Vendor " + v.vendorCode(), v.legalName()))));
        }
        marks(p, out, marks, known.isPresent() || !foreign && ref.applicant(pan, gstin).isPresent());
        List<Finding> before = Stream.of(out, completeness(p), format(p), crossCheck(p)).flatMap(l -> stops(l).stream()).toList();
        // While the vendor has something to correct, a person need not look yet.
        Finding name = known.isPresent() ? null : sameName(p, ref, before.stream().anyMatch(f -> f.outcome() == Outcome.VENDOR_ACTION) ? Outcome.NOTE : Outcome.REVIEW);
        if (name != null) out.add(name);
        // Nothing here proves a business that the registers do not know.
        boolean onlyThis = before.isEmpty() && name == null;
        if (foreign && !confirmedAbroad && onlyThis) {
            out.add(finding(FOREIGN_NOT_CONFIRMED, Group.DATABASE, Outcome.REVIEW, "A person has to confirm this foreign business",
                    "The registers do not have this tax number and bank account. Check both in " + p.country() + " before you approve.", null, ev("Tax number", p.get(REGISTRATION_FORM, "taxNumber")),
                    ev("Account", account), ev("Bank code", p.get(REGISTRATION_FORM, "bankCode"))));
        }
        if (nobodyKnows) {
            // Being new is not a mistake, so the vendor is not asked for anything because of it.
            out.addFirst(new Finding(NEW_BUSINESS, Group.DATABASE, onlyThis ? Outcome.REVIEW : Outcome.NOTE, onlyThis ? "New business: a person has to confirm it" : "This business is not in our database",
                    "That is normal for a new vendor. There is no record to compare with, so everything was checked on the documents themselves: what is missing, the format of every number, and whether they fit each other. "
                            + (onlyThis ? "Nothing is wrong there. Before you approve, look up the GSTIN on the GST portal and ask the bank whose account it is." : "The problems found there come first."),
                    Stream.of("legalName", "pan", "gstin", "accountNumber", "ifsc").filter(f -> p.get(REGISTRATION_FORM, f) != null).map(f -> ev(label(f), p.get(REGISTRATION_FORM, f))).toList(), null));
        } else if (stops(out).isEmpty()) {
            // Each of these was looked up, and a problem with it would have been a stop.
            List<String> proved = new ArrayList<>();
            if (TaxIds.gstinChecksumOk(gstin) && !(TaxIds.isPan(pan) && !TaxIds.panInside(gstin).equals(pan))) proved.add("the GST registration is active");
            if (TaxIds.isAccount(account) && TaxIds.isIfsc(ifsc) && legal != null) proved.add("the bank confirms the account holder");
            if (pan != null) proved.add("the PAN is not on the blocklist");
            if (account != null) proved.add("the bank account is not on the blocklist");
            if (foreign) {
                proved.clear();
                if (confirmedAbroad) proved.addAll(List.of("the tax registration is active", "the bank confirms the account holder", "the bank account is not on the blocklist"));
                else if (out.stream().anyMatch(f -> f.code().equals("ORIGINAL_MATCHES"))) proved.add("the details match our original record");
            }
            if (proved.isEmpty()) {
                out.addFirst(finding(NOT_CHECKED, Group.DATABASE, Outcome.NOTE, foreign ? "This business is not in our database"
                                : "Nothing to look up: " + (unreadable(p, REGISTRATION_FORM) ? "the form cannot be read" : "the form shows no usable numbers"),
                        foreign ? "Neither our records nor the registers have this tax number and bank account, so there is nothing to compare with." : "The records are checked once the form has a PAN, GSTIN or bank account.", null));
            } else {
                String all = String.join(", ", proved);
                out.addFirst(finding("DATABASE_OK", Group.DATABASE, Outcome.PASS, "Records support the submission",
                        Character.toUpperCase(all.charAt(0)) + all.substring(1) + ".", null));
            }
        }
        return out;
    }

    /** A business that neither our own records nor the tax register nor the banks know. */
    public static final String NEW_BUSINESS = "NEW_BUSINESS", FOREIGN_NOT_CONFIRMED = "FOREIGN_NOT_CONFIRMED";
    /** These hold a case only when nothing else does. A person who looks at it for another reason learns nothing new from them. */
    public static final Set<String> NOTHING_ELSE = Set.of(NEW_BUSINESS, FOREIGN_NOT_CONFIRMED);

    /** False when any record knows it, and also when there is no usable number to look it up with. */
    private static boolean nobodyKnows(ReferenceData ref, String pan, String gstin, String account, String ifsc) {
        boolean tax = TaxIds.gstinChecksumOk(gstin), bank = TaxIds.isAccount(account) && TaxIds.isIfsc(ifsc);
        if (!tax && !TaxIds.isPan(pan)) return false;
        return ref.applicant(pan, gstin).isEmpty() && (!tax || ref.taxRecord(gstin).isEmpty()) && (!bank || ref.bankRecord(ifsc, account).isEmpty()) && (tax || bank);
    }

    /** One person behind two vendors often forgets to change the phone number or the email address. */
    private static void sameContact(Packet p, List<Finding> out, ReferenceData ref) {
        String email = p.get(REGISTRATION_FORM, "email"), phone = lastTenDigits(p.get(REGISTRATION_FORM, "phone"));
        List<Vendor> same = ref.vendorsByContact(email == null ? null : email.strip(), phone == null || phone.length() < 8 ? null : phone);
        if (same.isEmpty()) return;
        Vendor v = same.getFirst();
        boolean mail = email != null && email.strip().equalsIgnoreCase(v.email());
        out.add(finding("CONTACT_USED_BY_OTHER_VENDOR", Group.DATABASE, Outcome.NOTE, "Another vendor has the same " + (mail ? "email address" : "phone number"),
                "It can be one owner with two businesses, or one person posing as two vendors.", null, ev("This submission", mail ? email : p.get(REGISTRATION_FORM, "phone")),
                ev("Vendor " + v.vendorCode(), v.legalName())).about(REGISTRATION_FORM, mail ? "email" : "phone"));
    }

    /** Somebody can pose as a vendor we know, with a name that looks the same on paper. */
    private static Finding sameName(Packet p, ReferenceData ref, Outcome outcome) {
        String legal = p.get(REGISTRATION_FORM, "legalName"), pan = p.code(REGISTRATION_FORM, "pan");
        List<String> names = Stream.of(!p.foreign() && TaxIds.isPerson(pan) ? null : legal, p.get(REGISTRATION_FORM, "tradeName")).filter(Objects::nonNull).toList();
        return ref.vendorNamedLike(names).map(v -> finding("NAME_USED_BY_OTHER_VENDOR", Group.DATABASE, outcome, "A vendor with this name is already in our list",
                "The name is the same or looks the same, and the " + (v.pan() == null ? "tax number" : "PAN") + " is another one. It can be the same business with a wrong number, a company of the same group, or somebody who poses as our vendor.",
                null, ev("This submission", String.join(" / ", names) + number(p.foreign() ? p.get(REGISTRATION_FORM, "taxNumber") : pan)),
                ev("Vendor " + v.vendorCode(), v.legalName() + (v.tradeName() == null ? "" : " / " + v.tradeName()) + number(v.pan() == null ? v.taxNumber() : v.pan())))
                .about(REGISTRATION_FORM, "legalName")).orElse(null);
    }

    private static String number(String s) {
        return s == null ? "" : ", " + s;
    }

    /** The tax office and bank of another country. True when both know this business and nothing is wrong. */
    private static boolean registersAbroad(Packet p, List<Finding> out, ReferenceData ref, String account, String legal, String holder) {
        int before = out.size();
        String tax = p.code(REGISTRATION_FORM, "taxNumber"), code = p.code(REGISTRATION_FORM, "bankCode");
        boolean both = true;
        // A number with a typing mistake is reported already, so looking it up proves nothing.
        Optional<TaxRecord> t = tax != null && Countries.taxNumberOk(p.country(), p.get(REGISTRATION_FORM, "taxNumber")) ? ref.taxRecordAbroad(p.country(), tax) : Optional.empty();
        if (t.isEmpty() || legal == null) {
            both = false;
        } else {
            if (!"ACTIVE".equals(t.get().status())) {
                out.add(finding("TAX_CANCELLED", Group.DATABASE, Outcome.REJECT, "Tax registration is cancelled",
                        "The tax office of " + p.country() + " shows this registration as " + t.get().status().toLowerCase() + ".",
                        "The tax office shows your tax registration as cancelled. You can apply again once it is active.",
                        ev("Tax number", p.get(REGISTRATION_FORM, "taxNumber")), ev("Registry status", t.get().status())));
            }
            Match m = Names.compare(legal, t.get().legalName());
            if (m == Match.DIFFERENT) {
                out.add(finding("TAX_NUMBER_OTHER_BUSINESS", Group.DATABASE, Outcome.REVIEW, "Tax number is registered to another business",
                        "The tax office has a different legal name for this number.",
                        "The legal name on your " + source(p, "legalName") + " is not the name registered for your tax number. Please correct it, or send the tax number of your own business.",
                        from(p, "legalName", legal), ev("Tax office", t.get().legalName())));
            } else if (m == Match.OTHER_SCRIPT) out.add(otherScript(Group.DATABASE, "Legal name", "tax register", from(p, "legalName", legal), t.get().legalName()));
        }
        Optional<BankRecord> b = TaxIds.isAccountAbroad(account) ? ref.bankRecordAbroad(account) : Optional.empty();
        if (b.isEmpty() || legal == null) {
            both = false;
            FieldChecks.holder(p, out, legal, holder);
        } else {
            String real = b.get().holderName();
            // A code with a typing mistake is reported already, and the vendor can correct it.
            Countries.Rule rule = Countries.rule(p.country());
            if (code != null && (rule == null || rule.bank().test(code)) && !code.equals(Countries.bankCode(b.get().ifsc()))) {
                out.add(finding("BANK_CODE_OTHER", Group.DATABASE, Outcome.REVIEW, "Bank code belongs to another bank",
                        "The account exists, but at a bank with another code.", "The bank code on your " + source(p, "bankCode") + " does not belong to your account. Please check it and send a recent bank letter.",
                        from(p, "bankCode", code), ev("Bank record", b.get().ifsc())));
            }
            Match m = Names.compare(real, legal);
            if (m == Match.DIFFERENT) {
                out.add(finding("ACCOUNT_OTHER_BUSINESS", Group.DATABASE, Outcome.REVIEW, "Bank account belongs to a different business",
                        "The account holder is not the legal name of this vendor. Paying it would send the money to someone else.",
                        "The bank account is not in your business name. Please send the details and a bank letter of an account in your legal name.",
                        ev("Vendor", legal), ev("Bank record", real)));
            } else if (m == Match.OTHER_SCRIPT) out.add(otherScript(Group.DATABASE, "Account holder", "bank record", from(p, "legalName", legal), real));
        }
        return both && out.size() == before;
    }

    /** Without a form nothing can be confirmed. This only says whether we know the business at all. */
    private List<Finding> withoutForm(Packet p, ReferenceData ref) {
        List<Finding> out = new ArrayList<>();
        blocklist(p, out, ref, TaxIds.clean(p.about("pan")), TaxIds.clean(p.about("accountNumber")));
        List<Evidence> looked = new ArrayList<>();
        for (String f : List.of("legalName", "pan", "gstin", "taxNumber", "accountNumber")) {
            if (p.about(f) != null) looked.add(ev(label(f), p.about(f)));
        }
        Optional<Vendor> found = looked.isEmpty() ? Optional.empty() : ref.anyRecord(p);
        String title = looked.isEmpty() ? "Nothing to look up: no name or number was found"
                : found.isPresent() ? "We have a record of this business, but no form to compare with it" : "This business is not in our database";
        String why = looked.isEmpty() ? "The records are checked once the registration form is here."
                : found.map(v -> "It looks like record " + v.vendorCode() + " (" + v.legalName() + "). The details are compared once the registration form is here.")
                        .orElse("We searched for the details below and found nothing. That is normal for a new business. There was nothing to compare with.");
        out.add(new Finding(NOT_CHECKED, Group.DATABASE, Outcome.NOTE, title, why, looked, null));
        return out;
    }

    private static void blocklist(Packet p, List<Finding> out, ReferenceData ref, String pan, String account) {
        if (pan != null) {
            ref.blockedReason("PAN", pan).ifPresent(r -> out.add(finding("BLOCKLISTED", Group.DATABASE, Outcome.REJECT,
                    "This PAN is on the blocklist", r, null, ev("PAN", pan))));
        }
        if (account != null) {
            ref.blockedReason("ACCOUNT", account).ifPresent(r -> out.add(finding("BLOCKLISTED", Group.DATABASE,
                    Outcome.REJECT, "This bank account is on the blocklist",
                    r + " The business name is new, but the money would go to the same account.", null,
                    ev("Account", account))));
        }
        // On the cheque alone a blocked number would look like a slip of the pen. It can also be somebody else's paper, so a person decides.
        Set<String> told = new HashSet<>(Arrays.asList(pan, account));
        for (DocRead d : p.read.docs()) {
            String gstin = TaxIds.clean(d.get("gstin"));
            blocked(d, "pan", "PAN", TaxIds.clean(d.get("pan")), "The PAN", told, out, ref);
            blocked(d, "gstin", "PAN", TaxIds.gstinChecksumOk(gstin) ? TaxIds.panInside(gstin) : null, "The PAN inside the GSTIN", told, out, ref);
            blocked(d, "accountNumber", "ACCOUNT", TaxIds.clean(d.get("accountNumber")), "The bank account", told, out, ref);
        }
    }

    private static void blocked(DocRead d, String field, String kind, String value, String what, Set<String> told, List<Finding> out, ReferenceData ref) {
        if (value == null || !told.add(value)) return;
        ref.blockedReason(kind, value).ifPresent(r -> out.add(new Finding("BLOCKLISTED_ON_PAPER", Group.DATABASE, Outcome.REVIEW, what + " on " + FieldChecks.the(d) + " is on the blocklist",
                r + " It is not the one that counts for this case, but the two may belong together.", List.of(ev(kind.equals("PAN") ? "PAN" : "Account", value), ev("Where", FieldChecks.place(d))), null,
                List.of(FieldChecks.key(d) + "." + field))));
    }

    /**
     * Compares the signature and stamp with the ones we hold. A missing signature was already reported before this.
     *
     * @param sure false when only the name or the bank account led to the ones we hold. Then this can be somebody who poses
     *             as that business, and nobody tells them that the signature gave them away.
     */
    private void marks(Packet p, List<Finding> out, List<Mark> marks, boolean sure) {
        for (Mark m : marks) {
            boolean signature = m.field().equals("signed");
            if (!p.yes(REGISTRATION_FORM, m.field())) continue;
            String name = signature ? "Signature" : "Company stamp", code = signature ? "SIGNATURE" : "STAMP";
            if (signature && m.doubt() == Doubt.TYPED) {
                out.add(finding("SIGNATURE_LOOKS_TYPED", Group.DATABASE, Outcome.REVIEW, "The signature looks like printed letters",
                        "Its letters stand exactly on one line, which a pen does not do. Please look at the form.",
                        "The signature on your form looks typed. Please sign the form with a pen and send it again."));
                continue;
            }
            if (signature && m.doubt() == Doubt.NOT_THERE) {
                out.add(finding("SIGNATURE_NOT_FOUND", Group.DATABASE, Outcome.REVIEW, "The signature was not found on the page",
                        "AI read that the form is signed, but could not point at a signature when it was asked where it is. Please look at the form.",
                        "We could not find the signature on your form. Please sign it with a pen and send it again."));
                continue;
            }
            if (!m.onFile()) {
                out.add(finding(code + "_NOT_ON_FILE", Group.DATABASE, Outcome.NOTE, "No " + name.toLowerCase() + " on file to compare with",
                        "It is on the form. Our database holds none for this business, so there is nothing to compare it with.", null));
            } else if (!m.found()) {
                out.add(finding(code + "_NOT_COMPARED", Group.DATABASE, signature ? Outcome.REVIEW : Outcome.NOTE,
                        name + " could not be compared", "It was seen on the form but not clearly enough to compare with ours. Please look at both.",
                        signature ? "The signature on your form is not clear enough to check. Please send a clearer copy of the signed form." : null));
            } else if (m.same()) {
                out.add(finding(code + "_MATCHES", Group.DATABASE, Outcome.PASS, name + " matches the one on file",
                        "The shapes agree. This does not prove who made it.", null, likeness(m)));
            } else {
                out.add(finding(code + "_DIFFERS", Group.DATABASE, Outcome.REVIEW, name + " is not the one on file",
                        "It looks different from the " + name.toLowerCase() + " in our database. Fetch the original details to see them side by side.",
                        !sure ? null : signature ? "The signature on your form is not the one we have for your business. Please send the form again, signed by your authorised signatory."
                                : "The company stamp on your form is not the one we have for your business. Please send the form again with your company's own stamp.",
                        likeness(m)));
            }
        }
    }

    private static Evidence likeness(Mark m) {
        return ev("Likeness", m.likeness() + "%, and " + m.needed() + "% is needed");
    }

    private String taxRegistry(Packet p, List<Finding> out, ReferenceData ref, String gstin, String pan, String legal) {
        if (!TaxIds.gstinChecksumOk(gstin)) return null;
        // The vendor has to correct one of the two numbers first, so looking this one up proves nothing.
        if (TaxIds.isPan(pan) && !TaxIds.panInside(gstin).equals(pan)) return null;
        Optional<TaxRecord> found = ref.taxRecord(gstin);
        if (found.isEmpty()) {
            out.add(finding("GSTIN_NOT_REGISTERED", Group.DATABASE, Outcome.REVIEW, "GSTIN is not in the tax registry",
                    "The number is well formed but no registration was found. It may be very new, or invented.",
                    "We could not find your GSTIN in the GST register. Please check it and send your current GST registration certificate.",
                    ev("GSTIN", gstin)));
            return null;
        }
        TaxRecord t = found.get();
        if (!"ACTIVE".equals(t.status())) {
            out.add(finding("GST_CANCELLED", Group.DATABASE, Outcome.REJECT, "GST registration is cancelled",
                    "The tax registry shows this registration as " + t.status().toLowerCase()
                            + ". Tax charged by this vendor could not be claimed back.",
                    "The tax registry shows your GST registration as cancelled. You can apply again once it is active.",
                    ev("GSTIN", gstin), ev("Registry status", t.status())));
        }
        if (legal != null && Names.compare(legal, t.legalName()) == Match.OTHER_SCRIPT) out.add(otherScript(Group.DATABASE, "Legal name", "tax registry", from(p, "legalName", legal), t.legalName()));
        if (legal != null && Names.compare(legal, t.legalName()) == Match.DIFFERENT) {
            out.add(finding("GSTIN_OTHER_BUSINESS", Group.DATABASE, Outcome.REVIEW,
                    "GSTIN is registered to another business",
                    "The tax registry has a different legal name for this GSTIN.",
                    "The legal name on your " + source(p, "legalName") + " is not the name registered for your GSTIN. Please correct it, or send the GSTIN of your own business.",
                    from(p, "legalName", legal), ev("Tax registry", t.legalName())));
        }
        return t.tradeName();
    }

    private void bankRegistry(Packet p, List<Finding> out, ReferenceData ref, String account, String ifsc, String legal,
                              String holder, String registeredTradeName) {
        if (!TaxIds.isAccount(account) || !TaxIds.isIfsc(ifsc)) return;
        Optional<BankRecord> found = ref.bankRecord(ifsc, account);
        if (found.isEmpty()) {
            out.add(finding("ACCOUNT_NOT_CONFIRMED", Group.DATABASE, Outcome.REVIEW, "The bank could not confirm the account",
                    "No account with this number and IFSC was found.",
                    "Your bank could not confirm the account number and IFSC code. Please check both and send a recent cancelled cheque or bank letter.", ev("Account", account), ev("IFSC", ifsc)));
            FieldChecks.holder(p, out, legal, holder);
            return;
        }
        if (legal == null) return; // The vendor is already asked for the name. Without it there is nothing to compare.
        String real = found.get().holderName();
        if (Names.compare(real, legal) == Match.OTHER_SCRIPT) {
            out.add(otherScript(Group.DATABASE, "Account holder", "bank record", from(p, "legalName", legal), real));
        } else if (Names.compare(real, legal) != Match.DIFFERENT) {
            if (holder != null && Names.compare(holder, real) == Match.DIFFERENT) {
                out.add(finding("HOLDER_NAME_WRONG", Group.DATABASE, Outcome.NOTE,
                        "Account holder on the " + source(p, "accountHolder") + " is not the bank's name for it",
                        "The bank's own record matches the legal name, so payment would reach the right business.", null,
                        from(p, "accountHolder", holder), ev("Bank record", real)));
            }
        } else if (registeredTradeName != null && Names.compare(real, registeredTradeName) != Match.DIFFERENT) {
            out.add(finding("ACCOUNT_IN_TRADE_NAME", Group.DATABASE, Outcome.NOTE,
                    "Account is in the registered trading name",
                    "It is not the legal name, but the tax registry lists it as this vendor's trading name, so it is the same business.",
                    null, ev("Legal name", legal), ev("Bank record", real), ev("Registered trading name", registeredTradeName)));
        } else {
            out.add(finding("ACCOUNT_OTHER_BUSINESS", Group.DATABASE, Outcome.REVIEW,
                    "Bank account belongs to a different business",
                    "The account holder is neither the legal name nor the registered trading name. "
                            + "Paying it would send the money to someone else.",
                    "The bank account is not in your business name. Please send the details and a cancelled cheque of an account in your legal or registered trading name.",
                    ev("Vendor", legal), ev("Bank record", real)));
        }
    }

    /** Compares a new applicant's form with the original details in our database. */
    private void originalRecord(Packet p, List<Finding> out, ReferenceData ref, String pan, String gstin) {
        String abroad = p.foreign() ? p.code(REGISTRATION_FORM, "taxNumber") : null;
        if (pan == null && gstin == null && abroad == null) return;
        Optional<Vendor> found = abroad != null ? ref.applicantByTaxNumber(p.country(), abroad) : ref.applicant(pan, gstin);
        if (found.isEmpty() && abroad != null) return; // said once for the whole step
        if (found.isEmpty()) {
            out.add(finding("NO_ORIGINAL_RECORD", Group.DATABASE, Outcome.NOTE, "No original details to compare with",
                    "Our database has no record of a business with this PAN or GSTIN.", null));
            return;
        }
        Vendor v = found.get();
        List<String> changed = changedFields(p, v).stream().filter(f -> !vendorAlreadyAsked(p, f)).toList();
        if (changed.isEmpty()) {
            out.add(finding("ORIGINAL_MATCHES", Group.DATABASE, Outcome.PASS, "No conflict with the original details",
                    "Compared with record " + v.vendorCode() + " in our database.", null));
            return;
        }
        List<Evidence> evidence = new ArrayList<>();
        changed.forEach(f -> evidence.add(change(p, v, f)));
        out.add(new Finding("ORIGINAL_DIFFERS", Group.DATABASE, Outcome.REVIEW, "Details differ from the original record",
                "Record " + v.vendorCode() + " in our database has other values. Fetch the original details and check the highlighted boxes.",
                evidence, "These details " + (changed.stream().allMatch(f -> p.takenFrom(f) == null) ? "on your form" : "in your documents")
                        + " are not the ones we have for your business: "
                        + String.join(", ", changed.stream().map(RuleEngine::label).toList())
                        + ". Please correct them, or send a document that proves the new details."));
    }

    /** True when an earlier check already asks the vendor to correct this field, so a person need not look yet. */
    private static boolean vendorAlreadyAsked(Packet p, String field) {
        String pan = p.code(REGISTRATION_FORM, "pan"), gstin = p.code(REGISTRATION_FORM, "gstin");
        boolean gstinOk = TaxIds.gstinChecksumOk(gstin);
        String value = p.get(REGISTRATION_FORM, field);
        if (field.equals("email")) return Contacts.emailProblem(value) != null || Contacts.emailMeant(value) != null;
        if (field.equals("phone")) return Contacts.phoneProblem(value, p.foreign() ? p.country() : "India") != null;
        if (p.foreign()) {
            String account = p.code(REGISTRATION_FORM, "accountNumber"), bank = p.code(REGISTRATION_FORM, "bankCode");
            Countries.Rule rule = Countries.rule(p.country());
            return switch (field) {
                case "accountNumber" -> !TaxIds.isAccountAbroad(account) || Countries.isClabeShape(p.country(), account) && !Countries.clabeOk(account);
                case "bankCode" -> rule != null && bank != null && !rule.bank().test(bank);
                default -> false;
            };
        }
        return switch (field) {
            case "gstin" -> !gstinOk || (TaxIds.isPan(pan) && !TaxIds.panInside(gstin).equals(pan));
            case "accountNumber" -> !TaxIds.isAccount(p.code(REGISTRATION_FORM, field));
            case "ifsc" -> !TaxIds.isIfsc(p.code(REGISTRATION_FORM, field));
            case "state" -> gstinOk && TaxIds.stateOf(gstin) != null && !sameState(TaxIds.stateOf(gstin), value);
            case "entityType" -> {
                Character expected = TaxIds.panLetterFor(p.get(REGISTRATION_FORM, field));
                yield TaxIds.isPan(pan) && expected != null && pan.charAt(3) != expected;
            }
            default -> false;
        };
    }

    /** Before these are approved, somebody has to call the vendor. */
    public static final Set<String> NEEDS_A_CALL = Set.of("BANK_DETAILS_CHANGED", "CONTACT_DETAILS_CHANGED");

    private void existingVendor(Packet p, List<Finding> out, Vendor v, List<Earlier> earlier) {
        List<String> changed = changedFields(p, v);
        if (changed.isEmpty()) {
            out.add(finding("ALREADY_ONBOARDED", Group.DATABASE, Outcome.REJECT, "This vendor is already onboarded",
                    "Vendor " + v.vendorCode() + " has the same " + (v.pan() == null ? "tax number" : "PAN") + " and identical details, so this is a duplicate.",
                    "You are already registered with us and none of your details have changed, so nothing more is needed.",
                    ev("Existing vendor", v.vendorCode() + " - " + v.legalName())));
            return;
        }
        boolean bank = changed.contains("accountNumber") || changed.contains("ifsc") || changed.contains("bankCode");
        String code = p.foreign() ? "bankCode" : "ifsc";
        boolean contact = changed.contains("email") || changed.contains("phone");
        // Somebody who wants the money can first ask for another phone number, and for another bank account a week later.
        Earlier phone = earlier.stream().filter(e -> e.field().equals("phone")).findFirst().orElse(null), email = earlier.stream().filter(e -> e.field().equals("email")).findFirst().orElse(null);
        String toCall = phone == null ? v.phone() : phone.value();
        String call = (toCall == null ? "We have no phone number of this vendor, so reach them in a way that does not come from this form."
                : phone == null ? "Call the vendor on the number we already have: " + toCall + "."
                : "Call the vendor on the older number " + phone.value() + ". The one on file now, " + v.phone() + ", was only entered on " + phone.until() + ", and whoever asked for that may be behind this as well.")
                + (email == null ? "" : " The email address on file was changed on " + email.until() + ". Before that it was " + email.value() + ".")
                + " Do not use the phone number or email on this form.";
        Evidence number = ev("Number to call", toCall == null ? "none on file" : toCall);
        if (bank) {
            out.add(finding("BANK_DETAILS_CHANGED", Group.DATABASE, Outcome.REVIEW,
                    "Existing vendor wants to be paid into a new account",
                    "This is a well-known way to steal payments. " + call
                            + (contact ? " The contact details were changed in the same request, which raises the risk." : ""),
                    null, ev("Account on file", both(v.accountNumber(), onFile(v, code))),
                    ev("Account requested", both(p.code(REGISTRATION_FORM, "accountNumber"), p.code(REGISTRATION_FORM, code))), number));
        }
        List<String> rest = changed.stream().filter(f -> !List.of("accountNumber", "ifsc", "bankCode").contains(f)).toList();
        if (!rest.isEmpty()) {
            List<Evidence> evidence = new ArrayList<>();
            rest.forEach(f -> evidence.add(change(p, v, f)));
            out.add(new Finding("VENDOR_DETAILS_CHANGED", Group.DATABASE, Outcome.REVIEW,
                    "Details differ from our records",
                    "Vendor " + v.vendorCode() + " is already onboarded. Confirm the changes before updating the record.",
                    evidence, null));
        }
        if (contact && !bank) {
            out.add(finding("CONTACT_DETAILS_CHANGED", Group.DATABASE, Outcome.REVIEW, "Existing vendor wants another phone number or email address",
                    "Whoever gets our calls and emails can ask for another bank account later, and confirm it as well. " + call, null, number));
        }
    }

    /** One detail in our records and on the form. A record can be without it, such as without a trading name. */
    private static Evidence change(Packet p, Vendor v, String field) {
        String old = onFile(v, field);
        return ev(label(field), (old == null ? "Not recorded" : old) + "  ->  " + p.get(REGISTRATION_FORM, field));
    }

    /** An account number and its bank code, or the one of them that is there. */
    private static String both(String account, String code) {
        return account == null ? code : code == null ? account : account + " / " + code;
    }

    /** Fields on the form that differ from what we already hold for this vendor. */
    public static List<String> changedFields(Packet p, Vendor v) {
        List<String> changed = new ArrayList<>();
        for (String f : p.foreign() ? List.of("accountNumber", "bankCode") : List.of("accountNumber", "ifsc", "gstin")) {
            String now = p.code(REGISTRATION_FORM, f);
            if (now != null && !now.equals(f.equals("bankCode") ? Countries.bankCode(v.bankCode()) : TaxIds.clean(onFile(v, f)))) changed.add(f);
        }
        // Abroad the legal form is part of the name, and a region is part of the address, so these two say nothing new.
        List<String> repeated = p.foreign() ? List.of("entityType", "state") : List.of();
        for (String f : List.of("legalName", "tradeName", "entityType", "contactName", "bankName", "accountHolder")) {
            String now = p.get(REGISTRATION_FORM, f), old = onFile(v, f);
            if (repeated.contains(f) || p.foreign() && old == null && f.equals("tradeName")) continue;
            // Every paper has its own words for these two. They only say something new when the vendor wrote them, or with a new account.
            if (p.takenFrom(f) != null && (f.equals("entityType") || f.equals("bankName") && !changed.contains("accountNumber"))) continue;
            boolean same = old != null && (f.equals("contactName") ? Names.samePerson(now, old) : Names.compare(now, old) != Match.DIFFERENT);
            // Some forms repeat the legal name as the trading name. That is nothing new.
            if (f.equals("tradeName") && now != null && old == null && Names.compare(now, v.legalName()) == Match.SAME) same = true;
            if (now != null && !same) changed.add(f);
        }
        for (String f : List.of("address", "state")) {
            String now = p.get(REGISTRATION_FORM, f), old = onFile(v, f);
            if (now != null && !repeated.contains(f) && !Names.sameAddress(now, old, v.state(), v.country()) && !(f.equals("state") && old != null && sameState(now, old))) changed.add(f);
        }
        // Dots and dashes matter in an email address: a look-alike address is a common trick.
        String email = p.get(REGISTRATION_FORM, "email"), phone = p.get(REGISTRATION_FORM, "phone");
        if (email != null && !email.strip().equalsIgnoreCase(v.email())) changed.add("email");
        if (phone != null && !Objects.equals(lastTenDigits(phone), lastTenDigits(v.phone()))) changed.add("phone");
        return changed;
    }

    /** "+91 98765 43210", "098765-43210" and "9876543210" are the same phone. */
    private static String lastTenDigits(String s) {
        if (s == null) return null;
        String digits = s.replaceAll("\\D", "");
        return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
    }

    public static String onFile(Vendor v, String field) {
        return switch (field) {
            case "legalName" -> v.legalName();
            case "tradeName" -> v.tradeName();
            case "entityType" -> v.entityType();
            case "pan" -> v.pan();
            case "gstin" -> v.gstin();
            case "state" -> v.state();
            case "address" -> v.address();
            case "contactName" -> v.contactName();
            case "email" -> v.email();
            case "phone" -> v.phone();
            case "bankName" -> v.bankName();
            case "accountHolder" -> v.accountHolder();
            case "accountNumber" -> v.accountNumber();
            case "ifsc" -> v.ifsc();
            case "country" -> v.country();
            case "taxNumber" -> v.taxNumber();
            case "bankCode" -> v.bankCode();
            default -> null;
        };
    }

    // --------------------------------------------------------------- decision

    public Decision decide(List<Finding> found) {
        // Nothing matters more than the fraud list, so that is what the list of all cases says first.
        List<Finding> all = found.stream().sorted(Comparator.comparing(f -> !FraudCheck.isMatch(f))).toList();
        List<Finding> reject = with(all, Outcome.REJECT);
        List<Finding> review = with(all, Outcome.REVIEW);
        List<Finding> vendor = with(all, Outcome.VENDOR_ACTION);
        if (!reject.isEmpty()) return new Decision(Status.REJECTED, null, titles(reject));
        if (!review.isEmpty()) {
            List<Finding> both = new ArrayList<>(review);
            both.addAll(vendor);
            return new Decision(Status.PENDING, "REVIEWER", titles(both));
        }
        if (!vendor.isEmpty()) return new Decision(Status.PENDING, "VENDOR", titles(vendor));
        long notes = with(all, Outcome.NOTE).size();
        return new Decision(Status.APPROVED, null,
                "All checks passed" + (notes == 0 ? "" : ", with " + notes + (notes == 1 ? " note" : " notes")));
    }

    public static List<Finding> with(List<Finding> all, Outcome outcome) {
        return all.stream().filter(f -> f.outcome() == outcome).toList();
    }

    /** Findings that prevent an automatic approval. */
    public static List<Finding> stops(List<Finding> all) {
        return all.stream().filter(f -> f.outcome() != Outcome.PASS && f.outcome() != Outcome.NOTE).toList();
    }

    /** A few typed lines on a certificate are not a cheque. A page that is also the form is not in here, because that is said anyway. */
    private static Map<String, List<DocType>> proofsOnOnePage(Packet p) {
        Map<String, List<DocType>> pages = new LinkedHashMap<>();
        if (p.manuallyRead) return pages;
        for (DocType type : documentsFor(p)) {
            DocRead d = p.doc(type);
            if (d != null && d.page() > 0) pages.computeIfAbsent("page " + d.page() + " of " + d.fileName(), k -> new ArrayList<>()).add(type);
        }
        pages.values().removeIf(types -> types.size() < 2 || types.contains(REGISTRATION_FORM));
        return pages;
    }

    /** "Cancelled cheque" becomes "cancelled cheque", but "GST" and "PAN" keep their capitals. */
    private static String inSentence(DocType t) {
        boolean shortName = Character.isUpperCase(t.label.charAt(1));
        return shortName ? t.label : Character.toLowerCase(t.label.charAt(0)) + t.label.substring(1);
    }

    private static boolean unreadable(Packet p, DocType type) {
        return p.has(type) && "unreadable".equals(p.doc(type).legibility()) && !p.typed(type);
    }

    private static String titles(List<Finding> f) {
        return f.getFirst().title() + (f.size() > 1 ? " (+" + (f.size() - 1) + " more)" : "");
    }

    public static String label(String field) {
        return switch (field) {
            case "tradeName" -> "Trading name";
            case "bankName" -> "Bank name";
            case "requestType" -> "Request type";
            case "msme" -> "MSME registered";
            case "date" -> "Date";
            case "country" -> "Country";
            case "taxNumber" -> "Tax number";
            case "bankCode" -> "Bank code";
            case "signed" -> "Signature";
            case "stamped" -> "Company stamp";
            case "declaration" -> "Declaration ticked";
            case Orders.FIELD -> "Note to the computer";
            case HiddenText.FIELD -> "Text that nobody can see";
            default -> REQUIRED.getOrDefault(field, field);
        };
    }

    private static Finding bad(String code, String title, String why, String ask, String value) {
        return finding(code, Group.FORMAT, Outcome.VENDOR_ACTION, title, why, ask, ev("Form", value));
    }

    /** What a document is called inside a sentence, such as "the PAN record". */
    static String called(DocType t) {
        return "the " + inSentence(t);
    }

    private static Finding finding(String code, Group g, Outcome o, String title, String why, String ask, Evidence... e) {
        return new Finding(code, g, o, title, why, List.of(e), ask);
    }

    private static Evidence ev(String source, String value) {
        return new Evidence(source, value == null ? "(blank)" : value);
    }
}
