package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;

import com.vendorgate.docs.Clean;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.Slip;
import com.vendorgate.rules.Names.Match;
import java.lang.Character.UnicodeScript;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything that can be wrong in a form and can be seen without any record of the business: values that are impossible,
 * values that do not fit each other, and misspelt words. This is all there is to go by for a business nobody knows yet.
 */
final class FieldChecks {
    private FieldChecks() {}

    // ------------------------------------------------------- one value at a time

    /** @param checked gets the names of what was looked at, for the sentence that says all is well */
    static List<Finding> format(Packet p, LocalDate today, List<String> checked) {
        List<Finding> out = new ArrayList<>();
        boolean foreign = p.foreign();
        String phone = p.get(REGISTRATION_FORM, "phone"), email = p.get(REGISTRATION_FORM, "email"), contact = p.get(REGISTRATION_FORM, "contactName");
        String legal = p.get(REGISTRATION_FORM, "legalName"), address = p.get(REGISTRATION_FORM, "address"), state = p.get(REGISTRATION_FORM, "state");
        String account = p.code(REGISTRATION_FORM, "accountNumber"), date = p.get(REGISTRATION_FORM, "date"), entity = p.get(REGISTRATION_FORM, "entityType");

        if (phone != null) {
            checked.add("Phone");
            String why = Contacts.phoneProblem(phone, foreign ? p.country() : "India"), from = Contacts.phoneFrom(phone, foreign ? p.country() : "India");
            if (why != null) {
                out.add(wrong(p, "phone", "PHONE_FORMAT", "Phone number is not valid", why, "Please check the phone number on the form. " + why, phone));
            } else if (from != null) {
                out.add(note(p, "phone", "PHONE_OTHER_COUNTRY", "Phone number is from another country",
                        "It belongs to " + from + ", and the business is in " + (foreign ? p.country() : "India") + ". That is allowed, but worth a look.", phone));
            }
        }
        if (email != null && Contacts.emailProblem(email) == null) {
            String meant = Contacts.emailMeant(email);
            if (meant != null) {
                out.add(wrong(p, "email", "EMAIL_TYPO", "Email address looks mistyped", "It was probably meant to be " + meant + ".",
                        "Please check the email address on the form. Did you mean " + meant + "?", email));
            }
        }
        if (contact != null) contact(p, out, contact, legal, entity);
        if (legal != null && legal.codePoints().filter(Character::isLetter).count() < 2) {
            out.add(wrong(p, "legalName", "LEGAL_NAME_ODD", "Legal name is not a name", "There are no words in it.", "Please write the full legal name of your business on the form.", legal));
        }
        if (address != null) address(p, out, checked, address, foreign ? null : state);
        if (state != null && !foreign && latin(state)) {
            checked.add("State");
            String city = India.stateOfCity(state);
            if (India.state(state) == null && India.stateNear(state) == null) {
                out.add(wrong(p, "state", "STATE_UNKNOWN", "State is not an Indian state", city != null ? state + " is a city in " + city + "." : "No state or union territory has this name.",
                        city != null ? "Please write the state on the form. " + brief(state) + " is a city in " + city + "." : "Please check the state on the form. No Indian state or union territory is called \"" + brief(state) + "\".", state));
            }
        }
        if (account != null && (TaxIds.isAccount(account) || foreign)) {
            String digits = phone == null ? "" : phone.replaceAll("\\D", "");
            boolean same = digits.length() >= 9 && (digits.endsWith(account) || account.endsWith(digits));
            if (same) {
                out.add(wrong(p, "accountNumber", "ACCOUNT_IS_PHONE", "Account number is the phone number", "The same number is in both boxes, so one of them is wrong.",
                        "Your account number and your phone number are the same on the form. Please correct the one that is wrong.", account).about(REGISTRATION_FORM, "phone"));
            } else if (account.matches("(\\d)\\1+") || "012345678901234567890".contains(account) || "098765432109876543210".contains(account)) {
                out.add(wrong(p, "accountNumber", "ACCOUNT_DUMMY", "Account number looks made up", "It is only a row of digits, not a real account number.",
                        "Please check the account number on the form. It does not look like a real one.", account));
            }
        }
        if (!foreign && state != null && India.state(state) != null) {
            // The usual reading works out the state. The list of details shows what is really in the box.
            String box = onForm(p, "state").stream().filter(v -> latin(v) && India.state(v) == null && India.stateOfCity(v) != null).findFirst().orElse(null);
            if (box != null) {
                out.add(note(p, "state", "STATE_IS_CITY", "A city is written where the state belongs", box + " is a city in " + India.stateOfCity(box) + ". " + state + " was used as the state.", box));
            }
        }
        if (date != null) date(p, out, checked, date, today);
        // The usual reading gives one type. The list of details shows when two boxes are ticked. More than two are the choices, not the answer.
        String ticked = entity != null && kinds(entity) > 1 ? entity : foreign ? null : onForm(p, "entityType").stream().filter(v -> kinds(v) == 2).findFirst().orElse(null);
        if (ticked != null) {
            out.add(wrong(p, "entityType", "TWO_BOXES_TICKED", "More than one business type is ticked", "Only one of them can be right.", "Please tick only one business type on the form.", ticked));
        }
        String request = p.get(REGISTRATION_FORM, "requestType");
        if (request != null && request.toLowerCase(Locale.ROOT).contains("new") && request.toLowerCase(Locale.ROOT).contains("change")) {
            out.add(wrong(p, "requestType", "TWO_BOXES_TICKED", "Both \"New vendor\" and \"Change\" are ticked", "Only one of them can be right.", "Please tick either \"New vendor\" or \"Change to existing details\" on the form.", request));
        }
        ownValues(p, out);
        extras(p, out, today);
        twoReadings(p, out);
        seenOnce(p, out);
        writing(p, out);
        spelling(p, out);
        return out;
    }

    private static final Pattern JOB = Pattern.compile("(?i)(the )?(general |sales |accounts? |finance |purchase |managing |hr )?(manager|director|proprietor|owner|partner|accounts?( department| dept\\.?)?|admin(istrator)?|ceo|cfo|sales|purchase|authori[sz]ed signatory|accountant|office)");

    private static void contact(Packet p, List<Finding> out, String contact, String legal, String entity) {
        String ask = "Please write the first and last name of a contact person on the form.";
        if (contact.matches(".*[\\d@].*")) {
            String like = Typos.looksLike(contact);
            out.add(wrong(p, "contactName", "CONTACT_NAME_ODD", "Contact person is not a name", like == null ? "There are digits in it." : "This looks like " + like + ", so it may be in the wrong box.", ask, contact));
        } else if (contact.codePoints().filter(Character::isLetter).count() < 2) {
            out.add(wrong(p, "contactName", "CONTACT_NAME_ODD", "Contact person is not a name", "A single letter is not enough to know who to call.", ask, contact));
        } else if (JOB.matcher(contact.strip()).matches()) {
            out.add(wrong(p, "contactName", "CONTACT_NAME_ODD", "Contact person is a job, not a name", "We need to know who to ask for.", ask, contact));
        } else if (legalForm(contact) != null || legal != null && !"Sole Proprietor".equals(kind(entity)) && Names.compare(contact, legal) == Match.SAME) {
            out.add(note(p, "contactName", "CONTACT_IS_COMPANY", "Contact person is the company, not a person", "A name to ask for would help if there is a question.", contact));
        }
    }

    private static void address(Packet p, List<Finding> out, List<String> checked, String address, String state) {
        long letters = address.codePoints().filter(Character::isLetter).count();
        if (latin(address) && (letters < 5 || !address.strip().matches("(?s).*[\\s,].*") || !p.foreign() && India.onlyPlaces(address))) {
            out.add(wrong(p, "address", "ADDRESS_SHORT", "Address is not complete", "A house number, street and city are needed.", "Please write the full registered address on the form, with street, city and PIN code.", address));
        }
        if (p.foreign()) return;
        String pin = India.pinIn(address), here = India.state(state), box = null;
        // Many forms have a box of its own for it. It counts more than the address, because AI likes to add the number of the certificate there.
        List<Detail> boxes = p.doc(REGISTRATION_FORM) == null ? List.of() : p.details(p.doc(REGISTRATION_FORM)).stream().filter(d -> isPinBox(d) && digits(d).matches("\\d{1,8}")).toList();
        if (!boxes.isEmpty() && (pin == null || boxes.size() == 1 && !p.corrected(REGISTRATION_FORM, "address") && !digits(boxes.getFirst()).equals(pin))) {
            pin = digits(boxes.getFirst());
            box = box(p, boxes.getFirst());
        }
        if (pin == null) return;
        checked.add("PIN code");
        if (pin.length() != 6) {
            String why = "It has " + pin.length() + " digits, and an Indian PIN code has 6.";
            out.add(also(wrong(p, "address", "PIN_CODE_LENGTH", "PIN code in the address is not valid", why, "Please check the PIN code in the address on the form. " + why, pin), box));
        } else if (pin.startsWith("0")) {
            out.add(also(wrong(p, "address", "PIN_CODE_LENGTH", "PIN code in the address is not valid", "No Indian PIN code starts with a zero.", "Please check the PIN code in the address on the form. No PIN code starts with a zero.", pin), box));
        } else if (here == null) {
            here = India.stateNear(state);
        }
        Set<String> there = India.statesOfPin(pin);
        if (here != null && !there.isEmpty() && !there.contains(here)) {
            String where = String.join(" or ", there.stream().sorted().toList());
            out.add(also(wrong(p, "address", "PIN_OTHER_STATE", "PIN code is in another state", "PIN codes that start with " + pin.substring(0, 2) + " are in " + where + ", but the state is " + here + ".",
                    "The PIN code " + pin + " in your address is in " + where + ", but the state on your form is " + here + ". Please correct the one that is wrong.", pin).about(doc(p, "state"), "state"), box));
        }
    }

    private static final Pattern PIN_BOX = Pattern.compile("(?i)\\bpin( ?code)?\\b|postal code|post ?code|\\bzip\\b|पिन");

    private static String digits(Detail d) {
        return d.value() == null ? "" : d.value().replaceAll("\\s", "");
    }

    static boolean isPinBox(Detail d) {
        return d.whose().equals("VENDOR") && PIN_BOX.matcher(d.label() + " " + (d.english() == null ? "" : d.english())).find();
    }

    /** The name of one place that AI saw, for {@link Finding#fields()}. */
    private static String box(Packet p, Detail d) {
        for (Look l : p.read.looks()) for (int i = 0; i < l.details().size(); i++) if (l.details().get(i) == d) return "LOOK " + l.fileName() + "." + i;
        return null;
    }

    private static Finding also(Finding f, String box) {
        if (box == null) return f;
        List<String> all = new ArrayList<>(f.fields());
        all.add(box);
        return new Finding(f.code(), f.group(), f.outcome(), f.title(), f.explanation(), f.evidence(), f.vendorMessage(), List.copyOf(all));
    }

    /** What AI saw in this box of the form, word for word. Empty when the value came from another document. */
    private static List<String> onForm(Packet p, String field) {
        return p.has(REGISTRATION_FORM) && p.takenFrom(field) == null && !p.corrected(REGISTRATION_FORM, field) ? onPage(p, p.doc(REGISTRATION_FORM), field) : List.of();
    }

    private static List<String> onPage(Packet p, DocRead d, String field) {
        return p.details(d).stream().filter(x -> field.equals(x.field()) && x.value() != null && !List.of("crossed out", "unreadable").contains(x.writing())).map(x -> own(field, x.value().strip())).distinct().toList();
    }

    /** One box can hold a name with the phone number and the email address under it. */
    private static String own(String field, String value) {
        if (!value.contains("\n") || !List.of("contactName", "phone", "email").contains(field)) return value;
        List<String> lines = value.lines().map(String::strip).filter(l -> !l.isEmpty() && switch (field) {
            case "email" -> l.contains("@");
            case "phone" -> !l.contains("@") && l.replaceAll("\\D", "").length() >= 6;
            default -> !l.contains("@") && l.chars().noneMatch(Character::isDigit);
        }).toList();
        return lines.size() == 1 ? lines.getFirst() : value;
    }

    private static final List<String> READ_TWICE = List.of("pan", "gstin", "ifsc", "accountNumber", "taxNumber", "bankCode", "email", "phone", "contactName");

    /**
     * AI read every page twice, and the two readings of one number differ in a character or two. Usually one of them is a
     * misreading, but it can also be a mistake on the page that one reading put right without a word. That the first
     * reading fits another paper proves nothing: AI expects the same number everywhere and may have taken it from there.
     */
    private static void twoReadings(Packet p, List<Finding> out) {
        for (DocType t : List.of(REGISTRATION_FORM, GST_CERTIFICATE, DocType.PAN_CARD, TAX_DOCUMENT, BANK_PROOF)) {
            if (!p.has(t) || p.doc(t).page() < 1) continue;
            for (String f : READ_TWICE) {
                String first = p.written(t, f), second = p.corrected(t, f) ? null : Readings.other(f, first, onPage(p, p.doc(t), f));
                // Check digits fit in one reading only, so the other one is a misreading.
                if (second == null || checkDigits(p, f, first) && !checkDigits(p, f, second)) continue;
                String a = Readings.plain(f, first), b = Readings.plain(f, second);
                boolean decides = Readings.DECIDING.contains(f) && !a.replace('O', '0').equals(b.replace('O', '0'));
                out.add(new Finding("READ_TWO_WAYS", Group.FORMAT, decides ? Outcome.REVIEW : Outcome.NOTE, RuleEngine.label(f) + " can be read in two ways",
                        "AI read the page twice. " + Typos.difference(a, b, "in one reading", "in the other") + " Please compare it with the page.",
                        List.of(new Evidence("First reading", first), new Evidence("Second reading", second)), null).about(t, f));
            }
        }
    }

    /**
     * Nobody is paid on the word of a single look. The second one failed, for example because the calls of the day were used
     * up, or it did not find the number, and the third one did not help. A list that came later can still confirm it.
     */
    private static void seenOnce(Packet p, List<Finding> out) {
        List<Evidence> shown = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        for (DocType t : List.of(REGISTRATION_FORM, GST_CERTIFICATE, DocType.PAN_CARD, TAX_DOCUMENT, BANK_PROOF)) {
            DocRead d = p.doc(t);
            if (d == null || p.typed(t) || "unreadable".equals(d.legibility()) || d.get(Readings.SEEN_ONCE) == null) continue;
            for (String f : d.get(Readings.SEEN_ONCE).split(",")) {
                String place = t.name() + "." + f;
                if (p.written(t, f) == null || Readings.agrees(f, p.written(t, f), p.details(d)) || out.stream().anyMatch(x -> x.code().equals("READ_TWO_WAYS") && x.fields().contains(place))) continue;
                shown.add(new Evidence(RuleEngine.label(f) + " on page " + d.page() + " of " + d.fileName(), p.written(t, f)));
                fields.add(place);
            }
        }
        if (shown.isEmpty()) return;
        out.add(new Finding(Readings.UNCONFIRMED, Group.FORMAT, Outcome.REVIEW, shown.size() == 1 ? "An important number was only read once" : shown.size() + " important numbers were only read once",
                "AI looks twice at every number that matters, because it sometimes sees the number it expects. This time no second look confirmed it. Press \"Run again\" in a few minutes, or compare it with the page.",
                shown, null, fields));
    }

    private static boolean checkDigits(Packet p, String field, String v) {
        return switch (field) {
            case "gstin" -> TaxIds.gstinChecksumOk(TaxIds.clean(v));
            case "taxNumber" -> Countries.rule(p.country()) != null && Countries.taxNumberOk(p.country(), v);
            case "accountNumber" -> TaxIds.isIbanShape(TaxIds.clean(v)) && TaxIds.isAccountAbroad(TaxIds.clean(v)) || Countries.isClabeShape(p.country(), TaxIds.clean(v)) && Countries.clabeOk(TaxIds.clean(v));
            default -> false;
        };
    }

    private static void date(Packet p, List<Finding> out, List<String> checked, String date, LocalDate today) {
        List<LocalDate> days = Dates.read(date);
        if (days == null) return;
        checked.add("Date");
        if (days.isEmpty()) {
            out.add(wrong(p, "date", "DATE_IMPOSSIBLE", "The date on the form does not exist", "There is no such day in the calendar.", "Please check the date on the form. There is no such day.", date));
        } else if (days.stream().allMatch(d -> d.isAfter(today.plusDays(1)))) {
            out.add(wrong(p, "date", "DATE_IN_FUTURE", "The form is dated in the future", "It was received on " + today + ".", "Please check the date on the form. It is in the future.", date));
        } else if (days.stream().allMatch(d -> d.isBefore(today.minusYears(1)))) {
            out.add(note(p, "date", "DATE_OLD", "The form is more than a year old", "The details may have changed since then.", date));
        }
    }

    /** Numbers on the other papers that are impossible by themselves. The form has its own checks for these. */
    private static void ownValues(Packet p, List<Finding> out) {
        List<DocRead> papers = new ArrayList<>();
        for (DocType t : DocType.values()) if (t != REGISTRATION_FORM && t != DocType.OTHER && p.has(t)) papers.add(p.doc(t));
        papers.addAll(p.others());
        for (DocRead d : papers) {
            if ("unreadable".equals(d.legibility())) continue;
            boolean other = d.type() == DocType.OTHER;
            Map<String, String> odd = new LinkedHashMap<>();
            String pan = code(d, "pan"), gstin = code(d, "gstin"), ifsc = code(d, "ifsc"), email = d.get("email"), phone = d.get("phone");
            if (pan != null && !TaxIds.isPan(pan)) odd.put("pan", Typos.whyNotPan(pan));
            if (gstin != null && !TaxIds.isGstinShape(gstin)) odd.put("gstin", Typos.whyNotGstin(gstin));
            else if (gstin != null && !TaxIds.gstinChecksumOk(gstin)) odd.put("gstin", "The last character does not fit the other 14, so at least one is wrong.");
            if (ifsc != null && !TaxIds.isIfsc(ifsc)) odd.put("ifsc", Typos.whyNotIfsc(ifsc));
            if (other && email != null && Contacts.emailProblem(email) != null) odd.put("email", Contacts.emailProblem(email));
            if (other && phone != null && !p.has(REGISTRATION_FORM) && Contacts.phoneProblem(phone, p.country()) != null) odd.put("phone", Contacts.phoneProblem(phone, p.country()));
            odd.forEach((field, why) -> out.add(new Finding("VALUE_ON_DOCUMENT_ODD", Group.FORMAT, Outcome.NOTE, RuleEngine.label(field) + " on " + the(d) + " is not valid", why,
                    List.of(new Evidence(place(d), d.get(field))), null, List.of(key(d) + "." + field))));
        }
    }

    // -------------------------------------------- what AI saw beside the usual details

    private record Extra(String name, Pattern label, Pattern value, String help) {}

    private static Extra extra(String name, String label, String value, String help) {
        return new Extra(name, Pattern.compile("(?i)" + label), Pattern.compile(value), help);
    }

    private static final List<Extra> EXTRAS = List.of(
            extra("CIN", "\\bcin\\b|corporate identi", "[LUF]\\d{5}[A-Z]{2}\\d{4}[A-Z]{3}\\d{6}", "A CIN has 21 characters: L or U, 5 digits, 2 letters for the state, the year, 3 letters and 6 digits."),
            extra("LLPIN", "\\bllpin\\b|llp identi", "[A-Z]{3}\\d{4}", "An LLPIN has 3 letters and 4 digits."),
            extra("TAN", "\\btan\\b|tax deduction", "[A-Z]{4}\\d{5}[A-Z]", "A TAN has 4 letters, 5 digits and 1 letter."),
            extra("Udyam number", "udyam", "UDYAM[A-Z]{2}\\d{9}", "It looks like UDYAM-MH-01-1234567."),
            extra("MICR code", "\\bmicr\\b", "\\d{9}", "A MICR code has 9 digits."),
            extra("LEI", "\\blei\\b|legal entity identifier", "[A-Z0-9]{18}\\d{2}", "An LEI has 20 characters and ends with 2 digits."),
            extra("Import export code", "\\biec\\b|import.?export", "[A-Z0-9]{10}", "An import export code has 10 characters."),
            extra("FSSAI licence", "fssai", "\\d{14}", "An FSSAI number has 14 digits."));
    private static final Pattern EXPIRY = Pattern.compile("(?i)expir|valid (until|till|up ?to|thru|through)|validity|g[üu]ltig bis|valable jusqu|v[áa]lid[oa] hasta|vencimiento|vigencia hasta|有效期至|वैध");

    private static void extras(Packet p, List<Finding> out, LocalDate today) {
        for (Look look : p.read.looks()) {
            for (int i = 0; i < look.details().size(); i++) {
                Detail d = look.details().get(i);
                if (d.value() == null || !theirs(d) || Packet.placeholder(d.value())) continue;
                String label = d.label() + " " + (d.english() == null ? "" : d.english()), box = "LOOK " + look.fileName() + "." + i;
                List<Evidence> shown = List.of(new Evidence("Page " + d.page() + " of " + look.fileName(), d.label() + ": " + d.value()));
                String s = TaxIds.clean(d.value()).replaceAll("[/.:]", "");
                for (Extra e : EXTRAS) {
                    // The words around a number do not make it wrong, only a number of the wrong shape does.
                    // AI likes to call a CIN or a TAN a tax number, which it is not in India.
                    if (d.field() != null && !List.of("taxNumber", "msme", "bankCode").contains(d.field()) || !e.label().matcher(label).find() || !s.matches(".*\\d.*") || e.value().matcher(s).find()) continue;
                    out.add(new Finding("EXTRA_NUMBER_ODD", Group.FORMAT, Outcome.NOTE, e.name() + " is not in the usual format", e.help(), shown, null, List.of(box)));
                }
                if (EXPIRY.matcher(label).find()) {
                    List<LocalDate> days = Dates.read(d.value());
                    if (days != null && !days.isEmpty() && days.stream().allMatch(x -> x.isBefore(today))) {
                        // A form only mentions the certificate that has run out, such as an ISO certificate.
                        boolean needed = p.read.docs().stream().anyMatch(x -> x.type() != DocType.OTHER && x.type() != REGISTRATION_FORM && x.fileName().equals(look.fileName()) && x.page() == d.page());
                        out.add(new Finding("DOCUMENT_EXPIRED", Group.FORMAT, needed ? Outcome.REVIEW : Outcome.NOTE, "A document has expired", "Its last day was " + d.value() + ".", shown,
                                needed ? "One of your documents expired on " + brief(d.value()) + " (page " + d.page() + " of " + brief(look.fileName()) + "). Please send a valid one." : null, List.of(box)));
                    }
                }
            }
        }
    }

    static boolean theirs(Detail d) {
        return !List.of("CUSTOMER", "OFFICE_USE", "AUTHORITY").contains(d.whose());
    }

    private static final Set<String> MONEY = Set.of("legalName", "pan", "gstin", "accountHolder", "accountNumber", "ifsc", "taxNumber", "bankCode");

    /** Something crossed out or written over. In a bank account it can be a correction, or somebody else's hand. */
    private static void writing(Packet p, List<Finding> out) {
        DocRead form = p.doc(REGISTRATION_FORM);
        if (form == null) return;
        List<Detail> changed = p.read.looks().stream().filter(l -> l.fileName().equals(form.fileName())).flatMap(l -> l.details().stream())
                .filter(d -> d.field() != null && theirs(d) && List.of("crossed out", "overwritten", "covered").contains(d.writing())).toList();
        for (boolean important : new boolean[] {true, false}) {
            List<Detail> some = changed.stream().filter(d -> MONEY.contains(d.field()) == important).toList();
            if (some.isEmpty()) continue;
            Finding f = new Finding("WRITTEN_OVER", Group.FORMAT, important ? Outcome.REVIEW : Outcome.NOTE, "Something on the form was changed by hand",
                    important ? "It is a detail that decides who is paid, so please look at the page." : "Please look at the page if it matters.",
                    some.stream().map(d -> new Evidence(RuleEngine.label(d.field()), d.writing() + (d.value() == null ? "" : ": " + d.value()))).toList(),
                    important ? "These details on your form were crossed out or written over: " + String.join(", ", some.stream().map(d -> RuleEngine.label(d.field())).distinct().toList()) + ". Please send a clean form." : null);
            out.add(f.about(REGISTRATION_FORM, some.stream().map(Detail::field).distinct().toArray(String[]::new)));
        }
    }

    /** Misspelt words. They never hold up a vendor, but a wrong word in an address can send a payment letter astray. */
    private static void spelling(Packet p, List<Finding> out) {
        List<Evidence> shown = new ArrayList<>();
        Set<String> fields = new java.util.LinkedHashSet<>(), said = new java.util.HashSet<>();
        List<DocRead> docs = new ArrayList<>();
        for (DocType t : DocType.values()) if (t != DocType.OTHER && p.has(t)) docs.add(p.doc(t));
        for (DocRead d : docs) {
            boolean form = d.type() == REGISTRATION_FORM;
            if (!p.foreign()) {
                for (String f : List.of("legalName", "address", "state", "bankName", "entityType", "accountHolder")) {
                    Map<String, String> wrong = new LinkedHashMap<>();
                    for (String v : values(p, d, f)) {
                        if (!latin(v)) continue;
                        if (f.equals("state")) {
                            if (India.stateNear(v) != null) wrong.put(v, India.stateNear(v));
                        } else wrong.putAll(India.misspelt(v, f.equals("legalName") || f.equals("accountHolder")));
                    }
                    wrong.forEach((a, b) -> {
                        fields.add(key(d) + "." + f);
                        if (said.add(a.toLowerCase(Locale.ROOT))) shown.add(new Evidence(RuleEngine.label(f) + (form ? "" : " on " + the(d)), a + "  ->  " + b));
                    });
                }
            }
            // AI knows more words, but it also misreads. So the word has to be in what the first reading found, and close to the right one.
            for (Look l : p.read.looks()) {
                if (!l.fileName().equals(d.fileName())) continue;
                for (Slip s : l.slips()) {
                    for (String f : List.of("address", "state", "entityType", "bankName")) {
                        if (p.written(d.type(), f) == null || !hasWord(p.written(d.type(), f), s.word()) || Typos.distance(s.word().toLowerCase(Locale.ROOT), s.correct().toLowerCase(Locale.ROOT)) > 2 || !said.add(s.word().toLowerCase(Locale.ROOT))) continue;
                        fields.add(key(d) + "." + f);
                        shown.add(new Evidence(RuleEngine.label(f) + (form ? "" : " on " + the(d)), s.word() + "  ->  " + s.correct()));
                    }
                }
            }
        }
        if (shown.isEmpty()) return;
        out.add(new Finding(SPELLING, Group.FORMAT, Outcome.NOTE, shown.size() == 1 ? "A word is probably misspelt" : shown.size() + " words are probably misspelt",
                "This does not hold up the approval. The right spelling is a suggestion.", shown, null, List.copyOf(fields)));
    }

    /** The value that is used, and what AI saw in the same box. The first reading sometimes corrects a word without saying so. */
    private static List<String> values(Packet p, DocRead d, String field) {
        List<String> out = new ArrayList<>();
        if (p.written(d.type(), field) != null) out.add(p.written(d.type(), field));
        if (!p.corrected(d.type(), field)) out.addAll(onPage(p, d, field));
        return out.stream().distinct().toList();
    }

    static final String SPELLING = "SPELLING";

    private static boolean hasWord(String text, String word) {
        return !word.isBlank() && !word.contains(" ") && Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])" + Pattern.quote(word) + "(?![\\p{L}\\p{M}])").matcher(text).find();
    }

    // ------------------------------------------------- values that have to fit each other

    /** For a mail to the vendor. The papers may come from a stranger who wants to write a message of their own there. */
    private static String brief(String value) {
        return value.length() <= 60 ? value : Clean.text(value, 59).strip() + "…";
    }

    static List<Finding> cross(Packet p) {
        List<Finding> out = new ArrayList<>();
        if (p.has(REGISTRATION_FORM)) {
            boolean foreign = p.foreign();
            String legal = p.get(REGISTRATION_FORM, "legalName"), entity = p.get(REGISTRATION_FORM, "entityType"), pan = p.code(REGISTRATION_FORM, "pan");
            String written = TaxIds.country(p.written(REGISTRATION_FORM, "country"));
            if (!foreign && written != null && !written.equals("India") && (pan != null || p.code(REGISTRATION_FORM, "gstin") != null)) {
                out.add(new Finding("COUNTRY_TAX_ID", Group.CROSS_CHECK, Outcome.VENDOR_ACTION, "Tax numbers are not from the country on the form",
                        "The country is " + written + ", but PAN and GSTIN only exist in India.", List.of(new Evidence("Country", written), new Evidence("PAN or GSTIN", pan != null ? pan : p.get(REGISTRATION_FORM, "gstin"))),
                        "Your form says " + brief(written) + ", but the tax numbers are Indian. Please correct the country, or send the tax number of " + brief(written) + ".").about(REGISTRATION_FORM, "country", "pan", "gstin"));
            }
            String form = legalForm(legal), ticked = kind(entity);
            Character letter = TaxIds.panLetterFor(entity);
            boolean saidAlready = TaxIds.isPan(pan) && letter != null && pan.charAt(3) != letter;
            if (!foreign && form != null && ticked != null && !form.equals(ticked) && !saidAlready) {
                out.add(new Finding("NAME_ENTITY_MISMATCH", Group.CROSS_CHECK, Outcome.VENDOR_ACTION, "Business type does not fit the name",
                        "The name is that of a " + form + " business, but the form says \"" + entity + "\".", List.of(new Evidence("Legal name", legal), new Evidence("Business type", entity)),
                        "Your legal name ends like the name of a " + form + " business, but the business type on the form is \"" + brief(entity) + "\". Please correct the one that is wrong.").about(REGISTRATION_FORM, "legalName", "entityType"));
            }
            if (!foreign && TaxIds.isPan(pan) && legal != null && latin(legal) && !hasInitial(legal, pan.charAt(4)) && !hasInitial(p.get(REGISTRATION_FORM, "tradeName"), pan.charAt(4))) {
                out.add(new Finding("PAN_INITIAL", Group.CROSS_CHECK, Outcome.NOTE, "PAN does not fit the name",
                        "The fifth letter of a PAN is the first letter of the name, or of the family name for a person. Here it is " + pan.charAt(4) + ". The business may have changed its name.",
                        List.of(new Evidence("PAN", pan), new Evidence("Legal name", legal)), null).about(doc(p, "pan"), "pan"));
            }
            place(p, out);
            if (foreign) bankAbroad(p, out);
            else bank(p, out);
            documents(p, out);
        }
        copies(p, out);
        others(p, out);
        totals(p, out);
        return out;
    }

    private static void place(Packet p, List<Finding> out) {
        String address = p.get(REGISTRATION_FORM, "address"), state = p.get(REGISTRATION_FORM, "state");
        if (p.foreign() || address == null || state == null) return;
        String city = India.cityIn(address), there = India.stateOfCity(city), here = India.state(India.stateOr(state));
        if (there == null || here == null || there.equals(here) || there.equals("Chandigarh")) return;
        out.add(new Finding("CITY_OTHER_STATE", Group.CROSS_CHECK, Outcome.NOTE, "City and state do not fit", city + " is in " + there + ", but the state is " + here + ".",
                List.of(new Evidence("Address", address), new Evidence("State", state)), null).about(doc(p, "address"), "address").about(doc(p, "state"), "state"));
    }

    private static void bank(Packet p, List<Finding> out) {
        String ifsc = p.code(REGISTRATION_FORM, "ifsc"), name = p.get(REGISTRATION_FORM, "bankName");
        if (!TaxIds.isIfsc(ifsc) || name == null || !latin(name) || !Boolean.FALSE.equals(India.isBank(ifsc, name))) return;
        boolean sure = India.bankLetters(name) != null;
        out.add(new Finding("IFSC_OTHER_BANK", Group.CROSS_CHECK, sure ? Outcome.VENDOR_ACTION : Outcome.NOTE, "IFSC code belongs to another bank",
                "Codes that start with " + ifsc.substring(0, 4) + " are not from " + name + (sure ? ", whose codes start with " + India.bankLetters(name) + "." : "."), List.of(new Evidence("Bank name", name), new Evidence("IFSC", ifsc)),
                sure ? "The IFSC code " + ifsc + " on your form does not belong to " + brief(name) + ". Please correct the bank name or the IFSC code." : null).about(doc(p, "ifsc"), "ifsc").about(doc(p, "bankName"), "bankName"));
    }

    private static void bankAbroad(Packet p, List<Finding> out) {
        String account = p.code(REGISTRATION_FORM, "accountNumber"), code = p.code(REGISTRATION_FORM, "bankCode"), here = Countries.letters(p.country());
        String iban = TaxIds.isIbanShape(account) ? account.substring(0, 2) : null, bic = code != null && code.matches("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?") ? code.substring(4, 6) : null;
        if (iban != null && bic != null && !iban.equals(bic)) {
            out.add(new Finding("BANK_CODE_OTHER_COUNTRY", Group.CROSS_CHECK, Outcome.VENDOR_ACTION, "Account and bank code are from different countries",
                    "The IBAN is from " + Countries.named(iban) + " and the BIC from " + Countries.named(bic) + ".", List.of(new Evidence("Account", account), new Evidence("Bank code", code)),
                    "The IBAN on your form is from " + Countries.named(iban) + ", but the BIC is from " + Countries.named(bic) + ". Please check both.").about(doc(p, "accountNumber"), "accountNumber").about(doc(p, "bankCode"), "bankCode"));
        } else if (here != null && (iban != null && !iban.equals(here) || bic != null && !bic.equals(here))) {
            String there = iban != null ? iban : bic;
            out.add(new Finding("ACCOUNT_OTHER_COUNTRY", Group.CROSS_CHECK, Outcome.NOTE, "The bank account is in another country",
                    "The account is in " + Countries.named(there) + ", and the business is in " + p.country() + ". That is allowed, but it is a known sign of fraud, so ask before the first payment.",
                    List.of(new Evidence("Country", p.country()), new Evidence("Account", account)), null).about(doc(p, "accountNumber"), "accountNumber"));
        }
    }

    /** Details that are written in many ways, so a difference is only pointed out. */
    private static void documents(Packet p, List<Finding> out) {
        for (DocType t : List.of(GST_CERTIFICATE, TAX_DOCUMENT)) {
            String a = p.written(REGISTRATION_FORM, "address"), b = p.written(t, "address"), pinA = India.pinIn(a), pinB = India.pinIn(b);
            boolean sameLetters = a != null && b != null && Names.script(a) == Names.script(b);
            if (sameLetters && !Names.sameAddress(a, b, p.get(REGISTRATION_FORM, "state"), p.country())
                    && (pinA != null && pinB != null && !pinA.equals(pinB) || Names.similarity(Names.normalise(a), Names.normalise(b)) < 0.8)) differs(out, "address", t, a, b);
        }
        String trade = p.written(REGISTRATION_FORM, "tradeName"), registered = p.written(GST_CERTIFICATE, "tradeName");
        if (trade != null && registered != null && Names.compare(trade, registered) == Match.DIFFERENT) differs(out, "tradeName", GST_CERTIFICATE, trade, registered);
        String ticked = p.written(REGISTRATION_FORM, "entityType"), constitution = p.written(GST_CERTIFICATE, "entityType");
        if (kind(ticked) != null && kind(constitution) != null && !kind(ticked).equals(kind(constitution))) differs(out, "entityType", GST_CERTIFICATE, ticked, constitution);
        String bank = p.written(REGISTRATION_FORM, "bankName"), letter = p.written(BANK_PROOF, "bankName");
        if (bank != null && letter != null && latin(bank) && latin(letter) && !sameBank(bank, letter)) differs(out, "bankName", BANK_PROOF, bank, letter);
    }

    private static boolean sameBank(String a, String b) {
        if (Names.compare(a, b) != Match.DIFFERENT) return true;
        String x = India.bankLetters(a), y = India.bankLetters(b);
        if (x != null || y != null) return x != null && x.equals(y);
        // "Sampleville National Bank" and "Sampleville National Bank, N.A., Main Street Branch"
        String m = Names.normalise(a), n = Names.normalise(b);
        return m.contains(n) || n.contains(m);
    }

    private static void differs(List<Finding> out, String field, DocType t, String a, String b) {
        out.add(new Finding("DETAIL_DIFFERS", Group.CROSS_CHECK, Outcome.NOTE, RuleEngine.label(field) + " is not the same on the " + t.label, "It can be written in several ways, so this does not hold up the approval.",
                List.of(new Evidence("Form", a), new Evidence(t.label, b)), null).about(REGISTRATION_FORM, field).about(t, field));
    }

    /** An invoice or a letter of the same business that shows another account or tax number than the form. */
    private static void others(Packet p, List<Finding> out) {
        String legal = p.get(REGISTRATION_FORM, "legalName");
        if (legal == null) return;
        for (DocRead d : p.others()) {
            if ("unreadable".equals(d.legibility()) || d.get("legalName") == null || Names.compare(legal, d.get("legalName")) == Match.DIFFERENT) continue;
            for (String f : List.of("accountNumber", "ifsc", "pan", "gstin")) {
                String mine = p.code(REGISTRATION_FORM, f), other = code(d, f);
                if (mine == null || other == null || mine.equals(other)) continue;
                out.add(new Finding("OTHER_PAPER_DIFFERS", Group.CROSS_CHECK, Outcome.NOTE, RuleEngine.label(f) + " is not the same on " + the(d), "The form counts, but ask if you are not sure which one is right.",
                        List.of(new Evidence("Form", p.get(REGISTRATION_FORM, f)), new Evidence(place(d), d.get(f))), null, List.of(key(d) + "." + f)).about(doc(p, f), f));
            }
        }
    }

    /** Two cheques or two certificates that do not say the same. Only the last one was compared with the form. */
    private static void copies(Packet p, List<Finding> out) {
        Map<DocType, String> number = Map.of(GST_CERTIFICATE, "gstin", DocType.PAN_CARD, "pan", BANK_PROOF, "accountNumber", TAX_DOCUMENT, "taxNumber");
        number.forEach((t, field) -> {
            List<DocRead> all = p.read.docs().stream().filter(d -> d.type() == t && code(d, field) != null).toList();
            if (all.size() < 2) return;
            boolean numbers = all.stream().map(d -> code(d, field)).distinct().count() > 1;
            String name = t == BANK_PROOF ? "accountHolder" : "legalName", last = all.getLast().get(name);
            boolean names = last != null && all.stream().anyMatch(d -> d.get(name) != null && Names.compare(d.get(name), last) == Match.DIFFERENT);
            if (!numbers && !names) return;
            out.add(new Finding("SEVERAL_COPIES", Group.CROSS_CHECK, Outcome.NOTE, "There is more than one " + t.label, "They show different " + (numbers ? "numbers" : "names") + ". The last one was used.",
                    all.stream().map(d -> new Evidence("Page " + d.page() + " of " + d.fileName(), d.get(field) + (names && d.get(name) != null ? ", " + d.get(name) : ""))).toList(), null).about(t, numbers ? field : name));
        });
    }

    /** An invoice whose own sum is wrong. Only when everything between the subtotal and the total is known. */
    private static void totals(Packet p, List<Finding> out) {
        for (Look l : p.read.looks()) {
            for (int page : l.details().stream().mapToInt(Detail::page).distinct().toArray()) {
                List<Detail> here = l.details().stream().filter(d -> d.page() == page && d.value() != null && d.field() != null).toList();
                List<Detail> subtotal = here.stream().filter(d -> d.field().equals("subtotal")).toList(), total = here.stream().filter(d -> d.field().equals("total")).toList();
                if (subtotal.size() != 1 || total.size() != 1) continue;
                BigDecimal from = money(subtotal.getFirst().value()), to = money(total.getFirst().value()), sum = from;
                boolean known = from != null && to != null;
                List<Evidence> shown = new ArrayList<>(List.of(new Evidence(subtotal.getFirst().label(), subtotal.getFirst().value())));
                for (Detail d : here) {
                    if (!known || !d.field().equals("tax") && !d.field().equals("discount")) continue;
                    BigDecimal m = money(d.value());
                    known = m != null;
                    if (known) sum = d.field().equals("tax") ? sum.add(m) : sum.subtract(m.abs());
                    shown.add(new Evidence(d.label(), d.value()));
                }
                if (!known || shown.size() < 2 || sum.subtract(to).abs().compareTo(new BigDecimal("0.05")) <= 0) continue;
                // Tax can already be inside the prices.
                if (from.subtract(to).abs().compareTo(new BigDecimal("0.05")) <= 0) continue;
                shown.add(new Evidence(total.getFirst().label(), total.getFirst().value()));
                out.add(new Finding("TOTAL_WRONG", Group.CROSS_CHECK, Outcome.NOTE, "The amounts do not add up", "On page " + page + " of " + l.fileName() + " the total should be " + sum.toPlainString() + ".", shown, null,
                        List.of("LOOK " + l.fileName() + "." + l.details().indexOf(total.getFirst()))));
            }
        }
    }

    private static final Pattern AMOUNT = Pattern.compile("\\d[\\d.,' ]*");

    /** "1,234.50 EUR", "1.234,50 €" and "1'234.50" are the same amount. Null when it is not clear. */
    static BigDecimal money(String s) {
        List<String> all = new ArrayList<>();
        Matcher m = AMOUNT.matcher(s.replace('\u00a0', ' '));
        while (m.find()) all.add(m.group().strip());
        if (all.size() != 1) return null;
        String n = all.getFirst().replaceAll("[' ]", "").replaceAll("[.,]+$", "");
        int last = Math.max(n.lastIndexOf('.'), n.lastIndexOf(','));
        boolean cents = last >= 0 && n.length() - last - 1 != 3;
        if (last >= 0 && !cents && n.chars().filter(c -> c == '.' || c == ',').count() == 1) return null; // 1.234 can mean two things
        String whole = (cents ? n.substring(0, last) : n).replaceAll("[.,]", "");
        return new BigDecimal((whole.isEmpty() ? "0" : whole) + (cents ? "." + n.substring(last + 1) : ""));
    }

    /** The account is not in the name of the business. Used when no bank register can say whose it is. */
    static void holder(Packet p, List<Finding> out, String legal, String holder) {
        if (legal == null || holder == null) return;
        String trade = p.get(REGISTRATION_FORM, "tradeName"), registered = p.written(GST_CERTIFICATE, "tradeName");
        if (Names.compare(legal, holder) != Match.DIFFERENT) return;
        for (String t : new String[] {registered, trade}) {
            if (t == null || Names.compare(t, holder) == Match.DIFFERENT) continue;
            out.add(new Finding("HOLDER_IS_TRADE_NAME", Group.DATABASE, Outcome.NOTE, "Account is in the trading name", t.equals(registered) ? "The GST certificate shows this trading name, so it is the same business."
                    : "Only the form gives this trading name. No other document proves it.", List.of(new Evidence("Legal name", legal), new Evidence("Account holder", holder)), null).about(doc(p, "accountHolder"), "accountHolder"));
            return;
        }
        out.add(new Finding("HOLDER_OTHER_NAME", Group.DATABASE, Outcome.REVIEW, "The bank account is in another name", "The account holder is neither the legal name nor the trading name. Paying it could send the money to someone else.",
                List.of(new Evidence("Legal name", legal), new Evidence("Account holder", holder)),
                "The account holder on your form is not your business name. Please send the details and a cancelled cheque or bank letter of an account in your legal name.").about(doc(p, "accountHolder"), "accountHolder"));
    }

    // ------------------------------------------------------------------- helpers

    /** The kind of business that a name shows, or null for a name without a legal form. */
    static String legalForm(String name) {
        if (name == null) return null;
        // "Privte Limited" is a private company with a spelling mistake, not a public one.
        for (Map.Entry<String, String> slip : India.misspelt(name, true).entrySet()) name = name.replace(slip.getKey(), slip.getValue());
        String n = " " + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").strip() + " ";
        if (n.matches(".* (private|pvt) (limited|ltd) .*")) return "Private Limited";
        if (n.matches(".* (llp|limited liability partnership) .*")) return "LLP / Partnership";
        return n.matches(".* (limited|ltd) $") && !n.matches(".* (co ?op|cooperative|operative|society|bank) .*") ? "Public Limited" : null;
    }

    static String kind(String entity) {
        if (entity == null || kinds(entity) != 1) return null;
        String e = entity.toLowerCase(Locale.ROOT);
        return e.contains("propriet") ? "Sole Proprietor" : e.contains("llp") || e.contains("partner") ? "LLP / Partnership" : e.contains("private") ? "Private Limited" : "Public Limited";
    }

    private static int kinds(String entity) {
        String e = entity.toLowerCase(Locale.ROOT);
        return (e.contains("propriet") ? 1 : 0) + (e.contains("llp") || e.contains("partner") ? 1 : 0) + (e.contains("private") ? 1 : 0) + (e.contains("public") ? 1 : 0);
    }

    private static boolean hasInitial(String name, char letter) {
        if (name == null) return false;
        for (String w : name.toUpperCase(Locale.ROOT).replaceFirst("^\\s*(M/S|MESSRS)\\.?", " ").split("[^\\p{L}]+")) if (!w.isEmpty() && w.charAt(0) == letter) return true;
        return false;
    }

    static boolean latin(String s) {
        UnicodeScript script = Names.script(s);
        return script == UnicodeScript.LATIN || script == UnicodeScript.COMMON;
    }

    private static String code(DocRead d, String field) {
        String v = d.get(field);
        if (v == null || Packet.placeholder(v)) return null;
        String s = field.equals("taxNumber") ? Countries.plain(v) : TaxIds.clean(v);
        return s.isEmpty() ? null : s;
    }

    /** The document that a value of the vendor was found on. */
    static DocType doc(Packet p, String field) {
        return p.takenFrom(field) == null ? REGISTRATION_FORM : p.takenFrom(field);
    }

    /** Names a document inside {@link Finding#fields()}. There can be many others, so each has its page and file. */
    static String key(DocRead d) {
        return d.type() == DocType.OTHER ? "OTHER " + d.page() + " " + d.fileName() : d.type().name();
    }

    static String the(DocRead d) {
        return d.type() == DocType.OTHER ? RuleEngine.describe(d).replaceFirst("^(an?|one|some) ", "the ") : "the " + d.type().label;
    }

    static String place(DocRead d) {
        return "Page " + d.page() + " of " + d.fileName();
    }

    private static Finding wrong(Packet p, String field, String code, String title, String why, String ask, String value) {
        DocType d = doc(p, field);
        return new Finding(code, Group.FORMAT, Outcome.VENDOR_ACTION, title, why, List.of(new Evidence(d == REGISTRATION_FORM ? "Form" : d.label, value)), ask).about(d, field);
    }

    private static Finding note(Packet p, String field, String code, String title, String why, String value) {
        DocType d = doc(p, field);
        return new Finding(code, Group.FORMAT, Outcome.NOTE, title, why, List.of(new Evidence(d == REGISTRATION_FORM ? "Form" : d.label, value)), null).about(d, field);
    }
}
