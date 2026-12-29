package com.vendorgate.synth;

import static com.vendorgate.synth.World.with;

import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Blocked;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hundreds of files for testing by hand: right ones, wrong ones, incomplete ones and edge cases, with the answer to
 * expect. Every file has its own made-up business, whose original details are in the database.
 */
public final class TestPack {
    private TestPack() {}

    private static final List<String> ALL_PAGES = List.of("FORM", "GST", "PAN", "BANK");
    private static final String OK = "1-should-be-approved", FIX = "2-vendor-must-fix", PERSON = "3-person-must-check",
            REJECT = "4-should-be-rejected", SCAN = "5-scans-need-ai", MARKS = "8-signature-and-stamp", NEW = "10-not-in-our-database", STRANGE = "11-strange-layouts",
            LISTED = "13-fraud-list"; // the folder 12-attacks is not a part of this
    private static final String WELCOME = "Onboarding successful", ASK = "We need something from you, then reminders",
            WAIT = "We are reviewing your registration", NO = "Your vendor registration";
    private static final String FROM_PAPERS = "Note: Blank on the form, but shown on another document";
    private static final int FIRST_FREE = World.EXISTING + Scenario.values().length * World.VARIANTS, LAST_FREE = 629, FIRST_NEW = 630, LAST_NEW = 689, FIRST_LISTED = 690, LAST_LISTED = 749;
    /** How many files are in strange-layouts.zip. They were there first, so the ones after them go on with their numbers. */
    private static final int STRANGE_FILES = 11;

    /** Who sent them, in their order. */
    private static final List<String> STRANGE_VENDORS = List.of("zyntara-glassworks", "quillora-garments", "tamrind-kitchens", "wrenfield-pumps", "ombrix-paints", "nimbora-castings",
            "velmont-textiles", "aurelix-events", "suvarnix-foods", "brinovo-lighting", "kestoria-security");

    private static final String[][] REFUSED = {{"marlune-stationers.pdf", "A text file renamed to .pdf", "is not a PDF file"},
        {"corvanta-tiles.pdf", "A file with nothing in it", "is not a PDF file"}, {"peltrina-labels.pdf", "A PDF cut off after the first line", "is damaged and cannot be opened"},
        {"ostrevia-cables.pdf", "Opens only with a password", "is protected by a password"},
        {"dunmarrow-crates.pdf", "One page more than allowed", "has 16 pages. The limit is 15"}};

    /** What each page of one submission shows. */
    static final class Draft {
        final Vendor original;
        Vendor form, oldForm, certificate, panCard, bankProof;
        boolean change, signed = true, stamped = true, declared = true;
        List<String> pages = ALL_PAGES;
        String scan = "", signer, stampOwner;
        float shake;
        /** Null for the usual one. */
        String date;
        boolean alsoSole;
        /** Rows with a label and a value that our own form does not have. */
        List<String[]> moreOnForm = List.of(), moreOnCertificate = List.of();

        Draft(Vendor original) {
            signer = stampOwner = original.pan();
            this.original = form = oldForm = certificate = panCard = bankProof = original;
        }

        void form(String field, String value) {
            form = with(form, field, value);
        }

        void blank(String... fields) {
            for (String f : fields) form(f, null);
        }
    }

    /** One situation, repeated for several businesses. */
    private static final class Kind {
        final String folder, name, situation, expect;
        String mail, status;
        int copies = 4;
        Consumer<Draft> draw = d -> {};
        Predicate<Vendor> suits = v -> true;
        UnaryOperator<Vendor> original = v -> v;
        boolean known, inRecords = true, inTaxRegistry = true, inBankRegistry = true, blockPan, blockAccount;
        String taxStatus = "ACTIVE", taxName, bankHolder;

        Kind(String folder, String name, String situation, String expect) {
            this.folder = folder;
            this.name = name;
            this.situation = situation;
            this.expect = expect;
            mail = switch (folder) {
                case OK -> WELCOME;
                case REJECT -> NO;
                default -> ASK;
            };
        }

        Kind draw(Consumer<Draft> how) {
            draw = how;
            return this;
        }

        Kind only(Predicate<Vendor> which) {
            suits = which;
            return this;
        }

        Kind set(Consumer<Kind> more) {
            more.accept(this);
            return this;
        }
    }

    private record Case(int number, Kind kind, Draft draft) {
        /** The number leads to the line in the checklist. The name says nothing about what to expect. */
        String file() {
            return numbered(number, World.fileName(draft.original));
        }

        String status() {
            if (kind.status != null) return kind.status;
            return switch (kind.folder) {
                case OK -> "Approved";
                case REJECT -> "Rejected";
                case PERSON -> "Pending: needs a person";
                default -> kind.name.equals("scan-all-correct") ? "Approved" : "Pending: waiting for vendor";
            };
        }

        /** The same business with everything right, to send back through the link in the email. */
        boolean hasCorrectedFile() {
            return kind.folder.equals(FIX);
        }
    }

    private static String numbered(int number, String file) {
        return String.format("%03d", number) + "-" + file;
    }

    private static List<Kind> kinds() {
        Predicate<Vendor> privateLimited = v -> v.entityType().equals("Private Limited");
        Predicate<Vendor> company = v -> !v.entityType().equals("Sole Proprietor");
        Predicate<Vendor> proprietor = company.negate();
        List<Kind> k = new ArrayList<>();

        // ---- everything right, or a difference that does not matter
        k.add(new Kind(OK, "all-correct", "Complete and matches the original details", "All checks pass").set(x -> x.copies = 10));
        k.add(new Kind(OK, "no-company-stamp", "The optional stamp is missing", "Note: No company stamp").draw(d -> d.stamped = false));
        k.add(new Kind(OK, "short-name-on-certificate", "Certificate says Pvt. Ltd., form says Private Limited", "Treated as the same name")
                .only(privateLimited).draw(d -> d.certificate = with(d.certificate, "legalName", d.original.legalName().replace("Private Limited", "Pvt. Ltd."))));
        k.add(new Kind(OK, "name-in-capitals", "PAN record prints the name in capitals", "Treated as the same name")
                .draw(d -> d.panCard = with(d.panCard, "legalName", d.original.legalName().toUpperCase())));
        k.add(new Kind(OK, "one-letter-slip", "One letter is missing in the name on the certificate", "Note: spelled slightly differently").only(company)
                .draw(d -> d.certificate = with(d.certificate, "legalName", new StringBuilder(d.original.legalName()).deleteCharAt(3).toString())));
        k.add(new Kind(OK, "account-in-trading-name", "The bank account is in the registered trading name", "Note: Account is in the registered trading name")
                .only(proprietor).set(x -> x.original = v -> with(v, "accountHolder", v.tradeName())));
        k.add(new Kind(OK, "numbers-with-spaces", "PAN, GSTIN and account number are written with spaces", "Spaces are ignored").draw(d -> {
            d.form("pan", spaced(d.original.pan(), 5));
            d.form("gstin", spaced(d.original.gstin(), 2));
            d.form("accountNumber", spaced(d.original.accountNumber(), 4));
        }));
        k.add(new Kind(OK, "trading-name-left-out", "The optional trading name is blank", "Nothing is held up")
                .only(v -> v.tradeName() != null).draw(d -> d.blank("tradeName")));
        k.add(new Kind(OK, "pages-in-another-order", "The four documents are in reverse order", "Order does not matter")
                .draw(d -> d.pages = List.of("BANK", "PAN", "GST", "FORM")));
        k.add(new Kind(OK, "blank-page-inside", "There is an empty page in the middle", "The blank page is skipped")
                .draw(d -> d.pages = List.of("FORM", "BLANK", "GST", "PAN", "BANK")));
        k.add(new Kind(OK, "email-in-capitals", "The email address is typed in capitals", "Treated as the same address")
                .draw(d -> d.form("email", d.original.email().toUpperCase())));
        k.add(new Kind(OK, "phone-without-91", "The phone number has no +91 and no spaces", "Treated as the same number")
                .draw(d -> d.form("phone", d.original.phone().replace("+91", "").replace(" ", ""))));
        k.add(new Kind(OK, "old-form-then-new-form", "An older form with a wrong account comes first, the right form after it", "The later form counts").draw(d -> {
            d.oldForm = with(d.original, "accountNumber", lastDigitChanged(d.original.accountNumber()));
            d.pages = List.of("OLD_FORM", "FORM", "GST", "PAN", "BANK");
        }));

        // ---- something is missing
        // Most of them are on another paper as well, so nobody has to ask for them. Who to call is only on the form.
        List<String> onlyOnTheForm = List.of("contactName", "email", "phone");
        String[][] fields = {{"legalName", "legal-name", "Legal name of business"}, {"entityType", "business-type", "Business type"},
            {"address", "address", "Registered address"}, {"state", "state", "State"}, {"pan", "pan", "PAN"}, {"gstin", "gstin", "GSTIN"},
            {"contactName", "contact-person", "Contact person"}, {"email", "email", "Email"}, {"phone", "phone", "Phone"},
            {"accountHolder", "account-holder", "Account holder name"}, {"accountNumber", "account-number", "Account number"}, {"ifsc", "ifsc", "IFSC code"}};
        for (String[] f : fields) {
            boolean ask = onlyOnTheForm.contains(f[0]);
            k.add((ask ? new Kind(FIX, "missing-" + f[1], f[2] + " is blank on the form", "The form has empty fields: " + f[2])
                    : new Kind(OK, f[1] + "-only-in-documents", f[2] + " is blank on the form, but another document shows it", FROM_PAPERS + ": " + f[2]))
                    .draw(d -> d.blank(f[0])));
        }
        k.add(new Kind(FIX, "missing-all-contact-details", "Contact person, email and phone are blank", "The form has empty fields: 3 listed")
                .draw(d -> d.blank("contactName", "email", "phone")));
        k.add(new Kind(OK, "bank-details-only-in-documents", "Holder, account number and IFSC are blank, but the bank proof shows them", FROM_PAPERS + ": 3 listed")
                .draw(d -> d.blank("accountHolder", "accountNumber", "ifsc", "bankName")));
        k.add(new Kind(FIX, "form-almost-empty", "Only the legal name is filled in", "The form has empty fields: only contact person, email and phone. The rest is in the documents").draw(d ->
                d.blank("tradeName", "entityType", "address", "state", "pan", "gstin", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc")));
        k.add(pages("no-registration-form", "The registration form is not in the file", "Vendor registration form is missing", "GST", "PAN", "BANK"));
        k.add(pages("no-gst-certificate", "The GST certificate is not in the file", "GST registration certificate is missing", "FORM", "PAN", "BANK"));
        k.add(pages("no-pan-record", "The PAN record is not in the file", "PAN record is missing", "FORM", "GST", "BANK"));
        k.add(pages("no-bank-proof", "There is no cheque or bank letter", "Cancelled cheque or bank letter is missing", "FORM", "GST", "PAN"));
        k.add(pages("only-the-form", "Only the form was sent", "Three documents are missing", "FORM"));
        k.add(pages("only-the-pan-record", "Only the PAN record was sent", "Three documents are missing", "PAN"));
        k.add(new Kind(FIX, "not-signed", "The signature box is empty", "The form is not signed").draw(d -> d.signed = false));
        k.add(new Kind(FIX, "stamp-but-no-signature", "There is a stamp, but nobody signed", "The form is not signed").draw(d -> {
            d.signed = false;
            d.stamped = true;
        }));
        k.add(new Kind(FIX, "declaration-not-ticked", "The declaration box is not ticked", "The declaration is not ticked").draw(d -> d.declared = false));
        k.add(new Kind(FIX, "unsigned-undeclared-no-bank-proof", "Three things are missing at once", "All three are listed in one email").draw(d -> {
            d.signed = d.stamped = d.declared = false;
            d.pages = List.of("FORM", "GST", "PAN");
        }));

        // ---- mistakes the vendor can correct
        k.add(new Kind(FIX, "gstin-one-digit-wrong", "One GSTIN digit is mistyped", "GSTIN has a typing mistake").draw(d -> {
            String g = d.original.gstin();
            d.form("gstin", g.substring(0, 8) + (g.charAt(8) == '9' ? '0' : (char) (g.charAt(8) + 1)) + g.substring(9));
        }));
        k.add(new Kind(FIX, "gstin-too-short", "The last GSTIN character is missing", "GSTIN is not in a valid format")
                .draw(d -> d.form("gstin", d.original.gstin().substring(0, 14))));
        k.add(new Kind(FIX, "pan-letter-for-digit", "The PAN has a letter where a digit belongs", "PAN is not in a valid format")
                .draw(d -> d.form("pan", d.original.pan().substring(0, 6) + "O" + d.original.pan().substring(7))));
        k.add(new Kind(FIX, "gstin-of-another-pan", "PAN and GSTIN are both valid but do not belong together", "GSTIN belongs to a different PAN").draw(d -> {
            String g = World.gstin(d.original.gstin().substring(0, 2), World.existing(1).pan());
            d.form("gstin", g);
            d.certificate = with(d.certificate, "gstin", g);
        }));
        k.add(new Kind(FIX, "wrong-business-type", "A company ticked LLP / Partnership", "PAN is for a different kind of business")
                .only(privateLimited).draw(d -> d.form("entityType", "LLP / Partnership")));
        k.add(new Kind(FIX, "wrong-state", "The state on the form is not the state in the GSTIN", "GSTIN is for a different state")
                .draw(d -> d.form("state", d.original.state().equals("Goa") ? "Punjab" : "Goa")));
        k.add(new Kind(FIX, "ifsc-letter-o-for-zero", "The IFSC has the letter O instead of a zero", "IFSC is not in a valid format")
                .draw(d -> d.form("ifsc", d.original.ifsc().substring(0, 4) + "O" + d.original.ifsc().substring(5))));
        k.add(new Kind(FIX, "account-number-too-short", "Only 8 digits of the account number are written", "Account number is not in a valid format")
                .draw(d -> d.form("accountNumber", d.original.accountNumber().substring(0, 8))));
        k.add(new Kind(FIX, "email-without-at-sign", "The email address has no @", "Email address is not valid")
                .draw(d -> d.form("email", d.original.email().replace("@", "."))));
        k.add(new Kind(FIX, "pan-record-of-another-business", "The PAN record belongs to someone else", "PAN and name differ from the PAN record")
                .draw(d -> d.panCard = World.existing(2)));
        k.add(new Kind(FIX, "certificate-of-another-business", "The GST certificate belongs to someone else", "GSTIN and name differ from the certificate")
                .draw(d -> d.certificate = World.existing(5)));
        k.add(new Kind(FIX, "cheque-of-another-business", "The form is right, but the bank proof is someone else's", "Bank details differ from the bank proof")
                .draw(d -> d.bankProof = World.existing(7)));

        // ---- looks fine on paper, but not in our database
        String differs = "Details differ from the original record. Fetch the original details to see the box highlighted";
        k.add(new Kind(PERSON, "address-differs", "The address is not the one in our database", differs)
                .draw(d -> d.form("address", "99, Another Sample Road, Nagpur")));
        k.add(new Kind(PERSON, "phone-differs", "The phone number is not the one in our database", differs)
                .draw(d -> d.form("phone", "+91 00000 77" + d.original.phone().substring(d.original.phone().length() - 3))));
        k.add(new Kind(PERSON, "look-alike-email", "The email address is almost the same as the real one", differs + ". The email goes to the original address")
                .draw(d -> d.form("email", d.original.email().replace(".example", "-pay.example"))));
        k.add(new Kind(PERSON, "contact-person-differs", "Another contact person is named", differs).draw(d -> d.form("contactName", "Unknown Personwala")));
        k.add(new Kind(PERSON, "trading-name-differs", "Another trading name is given", differs).draw(d -> d.form("tradeName", "Kestrel Demo Traders")));
        k.add(new Kind(PERSON, "legal-name-differs", "The form has another business name than every document", "Name differs, GSTIN is registered to another business")
                .draw(d -> d.form("legalName", "Kestrel Demo Holdings")));
        k.add(new Kind(PERSON, "address-differs-and-unsigned", "Two problems: one for a person, one for the vendor", differs + ". Also: The form is not signed").draw(d -> {
            d.form("address", "99, Another Sample Road, Nagpur");
            d.signed = false;
        }));
        k.add(new Kind(PERSON, "invented-bank-account", "Form and bank proof agree, but the bank does not know the account", "The bank could not confirm the account").draw(d -> {
            String a = "7700" + d.original.accountNumber().substring(4);
            d.form("accountNumber", a);
            d.bankProof = with(d.bankProof, "accountNumber", a);
        }));
        k.add(new Kind(PERSON, "account-number-typo", "The last digit differs between the form and the bank proof", "Account number differs, and the bank could not confirm it")
                .draw(d -> d.form("accountNumber", lastDigitChanged(d.original.accountNumber()))));
        k.add(new Kind(PERSON, "account-of-another-business", "The bank says the account belongs to another company", "Bank account belongs to a different business")
                .set(x -> x.bankHolder = "Kestrel Demo Holdings LLP"));
        k.add(new Kind(PERSON, "account-of-an-existing-vendor", "The bank account already belongs to one of our vendors", "Bank account already belongs to another vendor").draw(d -> {
            Vendor other = World.existing(45 + Math.floorMod(d.original.pan().hashCode(), 15));
            for (String[] f : new String[][] {{"accountNumber", other.accountNumber()}, {"ifsc", other.ifsc()}, {"bankName", other.bankName()}}) {
                d.form(f[0], f[1]);
                d.bankProof = with(d.bankProof, f[0], f[1]);
            }
        }));
        k.add(new Kind(PERSON, "gstin-not-registered", "The GSTIN is well formed, but the tax registry does not know it", "GSTIN is not in the tax registry")
                .set(x -> x.inTaxRegistry = false));
        k.add(new Kind(PERSON, "gstin-of-another-name", "The tax registry has another name for this GSTIN", "GSTIN is registered to another business")
                .set(x -> x.taxName = "Kestrel Demo Holdings LLP"));
        k.add(new Kind(PERSON, "business-nobody-knows", "The business is not in any of our records", "New business: a person has to confirm it. Fetching the original details finds nothing")
                .set(x -> { x.inRecords = x.inTaxRegistry = x.inBankRegistry = false; x.mail = WAIT; }));
        k.add(new Kind(PERSON, "change-for-unknown-vendor", "Asks to change details, but was never onboarded", "Asks to change a vendor we do not have").draw(d -> d.change = true));

        // ---- vendors we already work with
        k.add(known(PERSON, "known-vendor-new-phone", "An existing vendor sends a new phone number", "Details differ from our records")
                .draw(d -> { d.change = true; d.form("phone", "+91 00000 88" + d.original.phone().substring(d.original.phone().length() - 3)); }).set(x -> x.mail = WAIT));
        k.add(known(PERSON, "known-vendor-new-address", "An existing vendor sends a new address", "Details differ from our records")
                .draw(d -> { d.change = true; d.form("address", "5, New Sample Estate, Mysuru"); }).set(x -> x.mail = WAIT));
        k.add(known(PERSON, "known-vendor-new-bank-account", "An existing vendor asks to be paid into a new account", "Approve only after ticking that you called the number on file").draw(d -> {
            d.change = true;
            d.form("accountNumber", World.changedAccount(d.original));
            d.bankProof = with(d.bankProof, "accountNumber", World.changedAccount(d.original));
        }).set(x -> x.mail = "Please confirm: request to change your bank account"));
        k.add(known(PERSON, "known-vendor-new-bank-and-phone", "New bank account and new phone in one request: a typical fraud", "The risk is described as higher").draw(d -> {
            d.change = true;
            d.form("phone", "+91 00000 66" + d.original.phone().substring(d.original.phone().length() - 3));
            d.form("accountNumber", World.changedAccount(d.original));
            d.bankProof = with(d.bankProof, "accountNumber", World.changedAccount(d.original));
        }).set(x -> x.mail = "Please confirm: request to change your bank account"));

        // ---- confirmed reasons to say no
        k.add(known(REJECT, "already-onboarded", "An existing vendor sends the same details again", "This vendor is already onboarded"));
        k.add(new Kind(REJECT, "gst-cancelled", "The documents look fine, but the registration was cancelled", "GST registration is cancelled").set(x -> x.taxStatus = "CANCELLED"));
        k.add(new Kind(REJECT, "gst-cancelled-and-unsigned", "Cancelled registration and no signature", "Rejected, not sent back for a signature")
                .set(x -> x.taxStatus = "CANCELLED").draw(d -> d.signed = false));
        k.add(new Kind(REJECT, "blocked-bank-account", "A new name uses the account of a vendor removed for fraud", "This bank account is on the blocklist").set(x -> x.blockAccount = true));
        k.add(new Kind(REJECT, "blocked-pan", "The PAN belongs to a vendor removed for fraud", "This PAN is on the blocklist").set(x -> x.blockPan = true));

        // ---- pictures of paper: Gemini has to read these
        k.add(scan("scan-all-correct", "A slightly tilted, grainy scan with everything right", "Read by Gemini, all checks pass", d -> {}).set(x -> x.mail = WELCOME));
        k.add(scan("scan-not-signed", "A scan without a signature", "The form is not signed", d -> d.signed = d.stamped = false));
        k.add(scan("scan-no-bank-proof", "A scan without a cheque or bank letter", "Cancelled cheque or bank letter is missing", d -> d.pages = List.of("FORM", "GST", "PAN")));
        k.add(scan("scan-unreadable", "A scan too blurred to read", "Asks for a better copy. May say wrong document. No address can be read, so the email is only saved",
                d -> d.scan = "UNREADABLE").set(x -> x.mail = "Saved in the case, not delivered"));
        return k;
    }

    /** Signatures and stamps that are not the ones in the database, and harmless differences. Added later, so kept apart. */
    private static List<Kind> markKinds() {
        String person = "Pending: needs a person", look = "Fetch the original details to see both side by side";
        Consumer<Draft> otherSigner = d -> d.signer = World.existing(Math.floorMod(d.original.pan().hashCode(), 60)).pan();
        Consumer<Draft> otherStamp = d -> d.stampOwner = World.existing(Math.floorMod(d.original.pan().hashCode(), 60)).pan();
        List<Kind> k = new ArrayList<>();
        k.add(marks("signed-by-someone-else", "Every detail is right, but the signature is another person's", "Signature is not the one on file. " + look, person, 3, otherSigner));
        k.add(marks("stamp-of-another-business", "Every detail is right, but the stamp is another company's", "Company stamp is not the one on file. " + look, person, 3, otherStamp));
        k.add(marks("signature-varies-a-little", "The right person signed, slightly differently, as people do", "Signature matches the one on file", "Approved", 3, d -> d.shake = 2));
        k.add(marks("noisy-scan-all-correct", "A scan full of white noise with everything right", "Read by Gemini. Signature and stamp still match", "Approved", 3, d -> d.scan = "NOISY"));
        k.add(marks("noisy-scan-signed-by-someone-else", "A scan full of white noise with another person's signature", "Signature is not the one on file. " + look, person, 2,
                otherSigner.andThen(d -> d.scan = "NOISY")));
        k.add(marks("noisy-scan-stamp-of-another-business", "A scan full of white noise with another company's stamp", "Company stamp is not the one on file. " + look, person, 2,
                otherStamp.andThen(d -> d.scan = "NOISY")));
        return k;
    }

    /** What still has to be asked or checked when the form is blank. Added last, so kept apart. */
    private static List<Kind> blankKinds() {
        List<Kind> k = new ArrayList<>();
        k.add(new Kind(OK, "all-numbers-only-in-documents", "PAN, GSTIN, account number, holder and IFSC are blank on the form. The documents show all of them", FROM_PAPERS + ": 5 listed")
                .draw(d -> d.blank("pan", "gstin", "accountHolder", "accountNumber", "ifsc", "bankName")));
        k.add(new Kind(FIX, "blank-pan-and-no-pan-record", "PAN is blank and the PAN record is not in the file", "PAN record is missing, and the form has empty fields: PAN").draw(d -> {
            d.blank("pan");
            d.pages = List.of("FORM", "GST", "BANK");
        }));
        k.add(new Kind(FIX, "blank-account-and-no-bank-proof", "The account number is blank and there is no cheque or bank letter", "Cancelled cheque or bank letter is missing, and the form has empty fields: Account number").draw(d -> {
            d.blank("accountNumber");
            d.pages = List.of("FORM", "GST", "PAN");
        }));
        k.add(new Kind(FIX, "blank-gstin-certificate-of-another-business", "GSTIN is blank, and the certificate belongs to someone else", "Legal name differs, and the GSTIN is still asked for. It is never taken from another business's paper").draw(d -> {
            d.blank("gstin");
            d.certificate = World.existing(5);
        }));
        k.forEach(x -> x.copies = 1);
        k.add(known(PERSON, "known-vendor-blank-account-new-bank-letter", "An existing vendor leaves the account blank and sends a bank letter with a new one", "Existing vendor wants to be paid into a new account").draw(d -> {
            d.change = true;
            d.blank("accountNumber");
            d.bankProof = with(d.bankProof, "accountNumber", World.changedAccount(d.original));
        }).set(x -> {
            x.mail = "Please confirm: request to change your bank account";
            x.copies = 1;
        }));
        return k;
    }

    private static final String VENDOR_TURN = "Pending: waiting for vendor", PERSON_TURN = "Pending: needs a person", CONFIRM = "New business: a person has to confirm it";

    /**
     * Businesses that are in none of our records, the way most new vendors come in. There is nothing to compare them with,
     * so everything has to be found on the papers alone. Every file has one mistake, and its box is marked in "All details".
     */
    private static List<Kind> newKinds() {
        Predicate<Vendor> privateLimited = v -> v.entityType().equals("Private Limited"), proprietor = v -> v.entityType().equals("Sole Proprietor"),
                pune = v -> v.state().equals("Maharashtra");
        List<Kind> k = new ArrayList<>();
        // ---- fine by itself, or something to look at. A person confirms every new business.
        k.add(fresh("all-correct", "Everything is right, but nobody knows this business yet", CONFIRM, PERSON_TURN, d -> {}).set(x -> x.copies = 3));
        k.add(fresh("private-is-misspelt", "\"Privte Limited\" in the legal name on the form", "A word is probably misspelt", PERSON_TURN,
                d -> d.form("legalName", d.original.legalName().replace("Private", "Privte"))).only(privateLimited));
        k.add(fresh("address-is-misspelt", "\"Industrail Estate\" in the address", "A word is probably misspelt", PERSON_TURN,
                d -> d.form("address", d.original.address().replace("Industrial", "Industrail"))));
        k.add(fresh("state-is-misspelt", "\"Maharastra\" instead of Maharashtra", "A word is probably misspelt", PERSON_TURN, d -> d.form("state", "Maharastra")).only(pune));
        k.add(fresh("city-in-another-state", "The city on form and certificate is not in the state", "City and state do not fit", PERSON_TURN, d -> {})
                .only(pune.negate()).set(x -> x.original = v -> with(v, "address", "17, Sample Industrial Estate, Nagpur")));
        k.add(fresh("address-differs-on-certificate", "Form and certificate show two addresses", "Registered address is not the same on the GST registration certificate", PERSON_TURN,
                d -> d.certificate = with(d.certificate, "address", "88, Another Sample Road, " + d.original.address().replaceAll(".*, ", ""))));
        k.add(fresh("account-in-somebody-elses-name", "Form and cheque name a person who has nothing to do with the company", "The bank account is in another name", PERSON_TURN, d -> {})
                .only(privateLimited).set(x -> { x.original = v -> with(v, "accountHolder", "Rohan Fictori"); x.mail = ASK; }));
        k.add(fresh("account-in-trading-name", "The account is in the trading name", "Account is in the trading name", PERSON_TURN, d -> {})
                .only(proprietor).set(x -> x.original = v -> with(v, "accountHolder", v.tradeName())));
        k.add(fresh("pan-does-not-fit-the-name", "The fifth letter of the PAN is not the first letter of the name", "PAN does not fit the name", PERSON_TURN, d -> {}).only(privateLimited)
                .set(x -> x.original = v -> withPan(v, v.pan().substring(0, 4) + (v.legalName().startsWith("X") ? "Q" : "X") + v.pan().substring(5))));
        k.add(fresh("form-is-years-old", "The form is dated 4 March 2023", "The form is more than a year old", PERSON_TURN, d -> d.date = "04 March 2023"));
        k.add(fresh("contact-is-the-company", "The company itself is written as contact person", "Contact person is the company, not a person", PERSON_TURN,
                d -> d.form("contactName", d.original.legalName())).only(privateLimited));
        k.add(fresh("phone-from-another-country", "An Indian business with a British phone number", "Phone number is from another country", PERSON_TURN, d -> d.form("phone", "+44 1632 960123")));
        k.add(fresh("company-number-too-short", "The form has a line that ours does not have: a CIN with letters missing", "CIN is not in the usual format", PERSON_TURN,
                d -> d.moreOnForm = List.<String[]>of(new String[] {"CIN", "U72200MH2019"})).only(privateLimited));
        k.add(fresh("certificate-has-expired", "The certificate was only valid until 31 March 2024", "A document has expired", PERSON_TURN,
                d -> d.moreOnCertificate = List.<String[]>of(new String[] {"Valid until", "31 March 2024"})).set(x -> x.mail = ASK));
        // ---- the vendor has to correct it
        String differs = " differs between the form and the ";
        k.add(fresh("one-account-digit-differs", "One digit in the middle of the account number is not the one on the cheque", "Account number" + differs + "Cancelled cheque or bank letter", VENDOR_TURN,
                d -> d.form("accountNumber", digitChanged(d.original.accountNumber(), 6))));
        k.add(fresh("two-account-digits-swapped", "Two neighbouring digits of the account number are swapped", "Account number" + differs + "Cancelled cheque or bank letter", VENDOR_TURN,
                d -> d.form("accountNumber", swapped(d.original.accountNumber()))));
        k.add(fresh("ifsc-one-digit-differs", "The last digit of the IFSC is not the one on the cheque", "IFSC code" + differs + "Cancelled cheque or bank letter", VENDOR_TURN,
                d -> d.form("ifsc", lastDigitChanged(d.original.ifsc()))));
        k.add(fresh("pan-one-digit-differs", "One digit of the PAN is not the one on the PAN record", "PAN" + differs + "PAN record", VENDOR_TURN,
                d -> d.form("pan", digitChanged(d.original.pan(), 7))));
        k.add(fresh("name-of-another-business", "The form has another name than every document", "Legal name of business" + differs + "GST registration certificate. The bank account is in another name as well, so a person has to look", PERSON_TURN,
                d -> d.form("legalName", "Kestrel Demo Holdings")).only(proprietor).set(x -> x.mail = ASK));
        k.add(fresh("ifsc-of-another-bank", "The IFSC belongs to a different bank than the one named", "IFSC code belongs to another bank", VENDOR_TURN, d -> {})
                .set(x -> x.original = v -> with(v, "bankName", v.bankName().startsWith("Udaan") ? "Sahyog Test Bank" : "Udaan Sample Bank")));
        k.add(fresh("type-does-not-fit-the-name", "The name ends in Private Limited, but LLP / Partnership is ticked", "Business type does not fit the name", VENDOR_TURN, d -> {}).only(privateLimited)
                .set(x -> x.original = v -> with(withPan(v, v.pan().substring(0, 3) + "F" + v.pan().substring(4)), "entityType", "LLP / Partnership")));
        k.add(fresh("two-types-ticked", "Two business types are ticked", "More than one business type is ticked", VENDOR_TURN, d -> d.alsoSole = true).only(proprietor.negate()));
        k.add(fresh("phone-one-digit-missing", "The phone number has nine digits", "Phone number is not valid", VENDOR_TURN,
                d -> d.form("phone", d.original.phone().substring(0, d.original.phone().length() - 1))));
        k.add(fresh("phone-and-email-swapped", "The phone number is in the email box and the other way round", "Phone number is not valid", VENDOR_TURN, d -> {
            d.form("phone", d.original.email());
            d.form("email", d.original.phone());
        }));
        k.add(fresh("email-ending-mistyped", "gmail.con instead of gmail.com", "Email address looks mistyped", VENDOR_TURN, d -> d.form("email", "sample.accounts@gmail.con")));
        k.add(fresh("state-does-not-exist", "There is no state called Westeria", "State is not an Indian state", VENDOR_TURN, d -> d.form("state", "Westeria")));
        k.add(fresh("city-in-the-state-box", "Pune is written where the state belongs", "State is not an Indian state", VENDOR_TURN, d -> d.form("state", "Pune")).only(pune));
        k.add(fresh("pin-code-too-short", "The PIN code has five digits", "PIN code in the address is not valid", VENDOR_TURN, d -> d.form("address", d.original.address() + " - 41100")).only(pune));
        k.add(fresh("pin-code-of-another-state", "The state is Maharashtra, but 560001 is in Karnataka", "PIN code is in another state", VENDOR_TURN,
                d -> d.form("address", d.original.address() + " - 560001")).only(pune));
        k.add(fresh("address-is-only-a-city", "The address has no street", "Address is not complete", VENDOR_TURN, d -> d.form("address", d.original.address().replaceAll(".*, ", "").replace(" ", ""))));
        k.add(fresh("date-does-not-exist", "The form is dated 31 November", "The date on the form does not exist", VENDOR_TURN, d -> d.date = "31 November 2026"));
        k.add(fresh("date-in-the-future", "The form is dated 2062 instead of 2026", "The form is dated in the future", VENDOR_TURN, d -> d.date = "12 December 2062"));
        k.add(fresh("not-applicable-everywhere", "\"N/A\", \"xxx\" and a dash are written where details belong", "The form has empty fields", VENDOR_TURN, d -> {
            d.form("contactName", "N/A");
            d.form("phone", "xxxxxxxxxx");
            d.form("email", "-");
        }));
        k.add(fresh("contact-is-a-job", "\"Accounts Department\" is written as contact person", "Contact person is a job, not a name", VENDOR_TURN, d -> d.form("contactName", "Accounts Department")));
        k.add(fresh("account-is-the-phone-number", "The phone number is written in the account box as well", "Account number is the phone number", VENDOR_TURN,
                d -> d.form("accountNumber", d.original.phone().replace("+91", "").replace(" ", ""))));
        k.add(fresh("account-is-1234567890", "An account number that nobody has", "Account number looks made up", VENDOR_TURN, d -> {}).set(x -> x.original = v -> with(v, "accountNumber", "1234567890")));
        k.add(fresh("pan-and-gstin-swapped", "PAN and GSTIN are in each other's boxes", "PAN is not in a valid format", VENDOR_TURN, d -> {
            d.form("pan", d.original.gstin());
            d.form("gstin", d.original.pan());
        }));
        k.add(fresh("ten-mistakes-at-once", "Ten things are wrong or missing in one form", "Phone number is not valid. Nine more are listed, and each has its own box", VENDOR_TURN, d -> {
            d.form("address", d.original.address() + " - 41100");
            d.form("state", "Westeria");
            d.form("pan", d.original.pan().substring(0, 6) + "O" + d.original.pan().substring(7));
            d.form("gstin", d.original.gstin().substring(0, 14));
            d.form("contactName", "Manager");
            d.form("email", d.original.email().replace("@", " at "));
            d.form("phone", "+91 00000 1");
            d.form("accountNumber", digitChanged(d.original.accountNumber(), 8));
            d.form("ifsc", d.original.ifsc().substring(0, 4) + "O" + d.original.ifsc().substring(5));
            d.date = "31 November 2026";
            d.signed = d.stamped = d.declared = false;
        }));
        k.add(fresh("scan-with-three-mistakes", "A scan: phone too short, one account digit wrong, not signed", "The form is not signed. The other two are listed as well", VENDOR_TURN, d -> {
            d.scan = "GOOD";
            d.form("phone", "+91 00000 1");
            d.form("accountNumber", digitChanged(d.original.accountNumber(), 6));
            d.signed = d.stamped = false;
        }).set(x -> x.copies = 2));
        return k;
    }

    /** One of the made-up vendors on the fraud list, F-0001 is number 1. */
    private static Vendor listed(int no) {
        return Holder.LIST.get(no - 1);
    }

    /** The same business with some of the details of another one. */
    private static Vendor mixed(Vendor v, Vendor from, String... fields) {
        for (String f : fields) {
            v = with(v, f, switch (f) {
                case "pan" -> from.pan();
                case "gstin" -> from.gstin();
                case "state" -> from.state();
                case "entityType" -> from.entityType();
                case "address" -> from.address();
                case "phone" -> from.phone();
                case "contactName" -> from.contactName();
                case "bankName" -> from.bankName();
                case "ifsc" -> from.ifsc();
                case "accountNumber" -> from.accountNumber();
                default -> throw new IllegalArgumentException(f);
            });
        }
        return v;
    }

    /** The same company with another name, and a PAN and an account that go with it. */
    private static Vendor named(Vendor v, String name) {
        return with(with(with(withPan(v, v.pan().substring(0, 4) + name.charAt(0) + v.pan().substring(5)), "legalName", name), "tradeName", null), "accountHolder", name);
    }

    /**
     * Vendors who are on the fraud list, or who only look a little like one of them. Our records know all of them, and
     * everything else is right. Without the list, every one of them would be approved.
     */
    private static List<Kind> listedKinds() {
        Predicate<Vendor> privateLimited = v -> v.entityType().equals("Private Limited"), inKarnataka = v -> v.state().equals("Karnataka"), inPune = v -> v.state().equals("Maharashtra");
        String is = "This vendor is on the fraud list", like = "Similar to a vendor on the fraud list", clear = "Nothing is like a vendor on the fraud list", no = "Rejected", yes = "Approved";
        String[] account = {"accountNumber", "bankName", "ifsc"};
        List<Kind> k = new ArrayList<>();
        // ---- it is one of them
        k.add(flagged("own-papers", "F-0001 sends its own papers, and nothing is wrong with them", is, no, v -> listed(1)).set(x -> x.inRecords = x.inTaxRegistry = x.inBankRegistry = false));
        k.add(flagged("new-name-same-pan", "A new name on every paper, but the PAN and GSTIN of F-0013", is, no,
                v -> mixed(with(named(v, "Brindex Hardware LLP"), "address", "88, Sample Industrial Estate, Mumbai"), listed(13), "pan", "gstin", "state", "entityType")));
        k.add(flagged("same-pan-in-another-state", "The PAN of F-0001 in the GSTIN of another state, with a new name", is, no,
                v -> withPan(v, listed(1).pan())).only(privateLimited.and(v -> v.legalName().startsWith("G"))));
        k.add(flagged("new-name-same-bank-account", "Everything is new but the bank account, which is the one of F-0005", "The bank account belongs to a vendor on the fraud list", no,
                v -> mixed(v, listed(5), account)).only(privateLimited));
        // ---- one detail is the same or nearly the same
        k.add(flagged("one-letter-changed-in-the-name", "Rungholev instead of Rungholav, the name of F-0009", like, PERSON_TURN, v -> named(v, "Rungholev Steel Tubes Private Limited")).only(privateLimited));
        k.add(flagged("trading-name", "The trading name is nearly the one of F-0015", like, PERSON_TURN, v -> with(v, "tradeName", "Blenthika Cloud Services")).only(privateLimited));
        k.add(flagged("same-phone-number", "Only the phone number is the one of F-0006, and it is written another way", like, PERSON_TURN, v -> with(v, "phone", listed(6).phone()))
                .draw(d -> d.form("phone", d.original.phone().replace("+91 ", "0").replace(" ", "-"))));
        k.add(flagged("same-address-in-other-words", "The address of F-0003, shortened and with the old name of the city", like, PERSON_TURN, v -> with(v, "address", "No. 218 Hollow Chambers, Pretend Cross Rd, Bangalore")).only(inKarnataka));
        k.add(flagged("same-contact-person", "The contact person is the one of F-0004, with an initial", like, PERSON_TURN, v -> with(v, "contactName", "Nandita S. Chhadmani")));
        k.add(flagged("email-at-the-same-website", "Another mailbox at the web address of F-0012", like, PERSON_TURN, v -> with(v, "email", "sales@tzumarelo.example")));
        k.add(flagged("one-account-digit-changed", "The bank account of F-0011 with one other digit", like, PERSON_TURN,
                v -> with(mixed(v, listed(11), account), "accountNumber", digitChanged(listed(11).accountNumber(), 9))));
        k.add(flagged("pan-with-one-other-digit", "The PAN of F-0001 with one other digit", like, PERSON_TURN, v -> withPan(v, digitChanged(listed(1).pan(), 8)))
                .only(privateLimited.and(v -> v.legalName().startsWith("G"))));
        // ---- in a place where nobody would look
        k.add(flagged("website-in-an-extra-line", "An extra line on the form has a website, the one of F-0003 with another ending", like, PERSON_TURN, v -> v)
                .draw(d -> d.moreOnForm = List.<String[]>of(new String[] {"Website", "www.skarvenik.com"})));
        k.add(flagged("director-in-an-extra-line", "An extra line on the form names a director, the contact person of F-0002", like, PERSON_TURN, v -> v)
                .draw(d -> d.moreOnForm = List.<String[]>of(new String[] {"Director", listed(2).contactName()})));
        k.add(flagged("signature", "Every detail is their own, but the signature is the one of F-0007", like + ". The signature is not the one on file either", PERSON_TURN, v -> v)
                .draw(d -> d.signer = listed(7).pan()).set(x -> x.mail = ASK));
        k.add(flagged("older-form-with-another-account", "The file has two forms. The older one asks for payment into the account of F-0008, the newer one is clean", "One of the papers belongs to a vendor on the fraud list", PERSON_TURN, v -> v).draw(d -> {
            d.oldForm = mixed(d.original, listed(8), account);
            d.pages = List.of("OLD_FORM", "FORM", "GST", "PAN", "BANK");
        }));
        // ---- honest vendors who must not be stopped
        k.add(flagged("honest-only-the-surname", "The contact person has the surname of F-0001 and F-0010, and another first name", clear, yes, v -> with(v, "contactName", "Kirti Farziwala")));
        k.add(flagged("honest-other-house-number", "The street of F-0003, but another house number", clear, yes, v -> with(v, "address", "220, Hollow Chambers, Pretend Cross Road, Bengaluru - 560068")).only(inKarnataka));
        k.add(flagged("honest-same-city-and-bank-branch", "The city, the bank and the branch of F-0001", clear, yes, v -> mixed(v, listed(1), "bankName", "ifsc")).only(privateLimited.and(inPune)));
        k.add(flagged("honest-everyday-words-in-the-name", "Its name ends in Trading Company, like the one of F-0001", clear, yes,
                v -> named(v, v.legalName().split(" ")[0] + " Trading Company Private Limited")).only(privateLimited));
        // ---- pictures of paper
        k.add(flagged("scan-with-a-second-phone", "A scan. An extra line has a second phone number, the one of F-0013", like, PERSON_TURN, v -> v).draw(d -> {
            d.scan = "GOOD";
            d.moreOnForm = List.<String[]>of(new String[] {"Alternate mobile", listed(13).phone()});
        }));
        k.add(flagged("noisy-scan-of-a-disguise", "A scan full of white noise. The name, the contact person and the address are nearly the ones of F-0001", like, PERSON_TURN,
                v -> with(with(with(named(v, "Gribzollan Traders Private Limited"), "contactName", "M. Farziwala"), "address", "407 Mirage Trade Twr, Phantom Ln, Pune"), "email", "accounts@gribzollantraders.example"))
                .only(privateLimited.and(inPune)).draw(d -> d.scan = "NOISY"));
        return k;
    }

    /** @param original how the business looks in our records and on its papers */
    private static Kind flagged(String name, String situation, String expect, String status, UnaryOperator<Vendor> original) {
        return new Kind(LISTED, name, situation, expect).set(x -> {
            x.status = status;
            x.copies = 1;
            x.original = original;
            x.mail = status.equals("Approved") ? WELCOME : status.equals("Rejected") ? NO : WAIT;
        });
    }

    private static Kind fresh(String name, String situation, String expect, String status, Consumer<Draft> draw) {
        return new Kind(NEW, "new-" + name, situation, expect).draw(draw).set(x -> {
            x.status = status;
            x.copies = 1;
            x.inRecords = x.inTaxRegistry = x.inBankRegistry = false;
            x.mail = status.equals(PERSON_TURN) ? WAIT : ASK;
        });
    }

    /** The GSTIN contains the PAN, so both change. */
    private static Vendor withPan(Vendor v, String pan) {
        return with(with(v, "pan", pan), "gstin", World.gstin(v.gstin().substring(0, 2), pan));
    }

    private static String digitChanged(String number, int at) {
        char c = number.charAt(at);
        return number.substring(0, at) + (c == '9' ? '0' : (char) (c + 1)) + number.substring(at + 1);
    }

    /** The last two neighbours that are not the same. */
    private static String swapped(String number) {
        int i = number.length() - 2;
        while (number.charAt(i) == number.charAt(i + 1)) i--;
        return number.substring(0, i) + number.charAt(i + 1) + number.charAt(i) + number.substring(i + 2);
    }

    private static Kind marks(String name, String situation, String expect, String status, int copies, Consumer<Draft> draw) {
        return new Kind(MARKS, name, situation, expect).draw(draw).set(x -> {
            x.status = status;
            x.copies = copies;
            x.mail = status.equals("Approved") ? WELCOME : ASK;
        });
    }

    private static Kind pages(String name, String situation, String expect, String... pages) {
        return new Kind(FIX, name, situation, expect).draw(d -> d.pages = List.of(pages));
    }

    private static Kind known(String folder, String name, String situation, String expect) {
        return new Kind(folder, name, situation, expect).set(x -> {
            x.known = true;
            x.copies = 3;
        });
    }

    private static Kind scan(String name, String situation, String expect, Consumer<Draft> more) {
        return new Kind(SCAN, name, situation, expect).set(x -> x.copies = 3).draw(d -> {
            d.scan = "GOOD";
            more.accept(d);
        });
    }

    private static String spaced(String s, int after) {
        return s.substring(0, after) + " " + s.substring(after);
    }

    private static String lastDigitChanged(String number) {
        char last = number.charAt(number.length() - 1);
        return number.substring(0, number.length() - 1) + (last == '9' ? '0' : (char) (last + 1));
    }

    // ---------------------------------------------------------------- businesses

    private static final class Holder {
        private static final Set<Integer> TAKEN = new HashSet<>(); // must stay first: the two lists below use it
        static final List<Case> CASES = make(kinds(), 1, 30); // The ready-made samples use the existing vendors before this one.
        static final List<Vendor> SEPARATE = separate();
        /** Last, so the files and businesses above keep their numbers. */
        static final List<Case> MARK_CASES = make(markKinds(), CASES.size() + SEPARATE.size() + REFUSED.length + 1, 0);
        static final List<Case> BLANK_CASES = make(blankKinds(), CASES.size() + SEPARATE.size() + REFUSED.length + MARK_CASES.size() + 1, 45);

        static final List<Case> NEW_CASES = make(newKinds(), CASES.size() + SEPARATE.size() + REFUSED.length + MARK_CASES.size() + BLANK_CASES.size() + 1, 0);
        static final List<Vendor> LIST = FraudList.listed().stream().map(Listed::vendor).toList(); // the next line needs it
        static final List<Case> LISTED_CASES = make(listedKinds(), NEW_CASES.getLast().number + STRANGE_FILES + 1, 0);

        private static Vendor next(Predicate<Vendor> suits) {
            return next(suits, FIRST_FREE, LAST_FREE);
        }

        private static Vendor next(Predicate<Vendor> suits, int first, int last) {
            for (int n = first; n <= last; n++) {
                Vendor v = World.business(n, null);
                if (!TAKEN.contains(n) && suits.test(v)) {
                    TAKEN.add(n);
                    return v;
                }
            }
            throw new IllegalStateException("There are no unused made-up businesses left");
        }

        private static List<Case> make(List<Kind> kinds, int firstNumber, int known) {
            List<Case> all = new ArrayList<>();
            for (Kind k : kinds) {
                for (int i = 0; i < k.copies; i++) {
                    Draft d = new Draft(k.known ? World.existing(known++) : k.original.apply(switch (k.folder) {
                        case NEW -> next(k.suits, FIRST_NEW, LAST_NEW);
                        // The names of owners come round again after 300, and a paper without a form would go to the wrong one of the two.
                        case LISTED -> next(k.suits.and(v -> !v.entityType().equals("Sole Proprietor")), FIRST_LISTED, LAST_LISTED);
                        default -> next(k.suits);
                    }));
                    k.draw.accept(d);
                    all.add(new Case(firstNumber + all.size(), k, d));
                }
            }
            return all;
        }

        private static List<Vendor> separate() {
            return List.of(next(v -> true), next(v -> true), next(v -> true));
        }
    }

    private static List<Case> fresh() {
        return Stream.of(Holder.CASES, Holder.MARK_CASES, Holder.BLANK_CASES, Holder.LISTED_CASES).flatMap(List::stream).filter(c -> !c.kind.known).toList();
    }

    /** The PAN and account of every business that has something of a vendor on the fraud list, because that is what its file shows. */
    public static Set<String> likeTheFraudList() {
        return Holder.LISTED_CASES.stream().filter(c -> !c.status().equals("Approved")).flatMap(c -> Stream.of(c.draft.original.pan(), c.draft.original.accountNumber())).collect(Collectors.toSet());
    }

    static List<Vendor> originals() {
        // This order decides the record numbers, so anything new goes last.
        List<Vendor> all = new ArrayList<>(Holder.CASES.stream().filter(c -> !c.kind.known && c.kind.inRecords).map(c -> c.draft.original).toList());
        all.addAll(Holder.SEPARATE);
        Holder.MARK_CASES.forEach(c -> all.add(c.draft.original));
        Holder.BLANK_CASES.stream().filter(c -> !c.kind.known).forEach(c -> all.add(c.draft.original));
        Holder.LISTED_CASES.stream().filter(c -> c.kind.inRecords).forEach(c -> all.add(c.draft.original));
        return all;
    }

    static List<TaxRecord> taxRecords() {
        List<TaxRecord> all = new ArrayList<>();
        for (Case c : fresh()) {
            Vendor v = c.draft.original;
            if (c.kind.inTaxRegistry) all.add(World.tax(c.kind.taxName == null ? v : with(v, "legalName", c.kind.taxName), c.kind.taxStatus));
        }
        Holder.SEPARATE.forEach(v -> all.add(World.tax(v, "ACTIVE")));
        return all;
    }

    static List<BankRecord> bankRecords() {
        List<BankRecord> all = new ArrayList<>();
        for (Case c : fresh()) {
            Vendor v = c.draft.original;
            if (c.kind.inBankRegistry) {
                all.add(new BankRecord(v.ifsc(), v.accountNumber(), c.kind.bankHolder == null ? v.accountHolder() : c.kind.bankHolder, v.bankName()));
            }
        }
        Holder.SEPARATE.forEach(v -> all.add(new BankRecord(v.ifsc(), v.accountNumber(), v.accountHolder(), v.bankName())));
        return all;
    }

    static List<Blocked> blocked() {
        List<Blocked> all = new ArrayList<>();
        for (Case c : fresh()) {
            String why = "Used by a vendor removed for false invoices (test file " + c.number + ").";
            if (c.kind.blockPan) all.add(new Blocked("PAN", c.draft.original.pan(), why));
            if (c.kind.blockAccount) all.add(new Blocked("ACCOUNT", c.draft.original.accountNumber(), why));
        }
        return all;
    }

    // --------------------------------------------------------------------- files


    public static void write(OutputStream out) throws IOException {
        StringBuilder csv = new StringBuilder("No,Folder,File,Situation,Expected status,What to look for,Email in Mailboxes,Needs AI,Corrected file to send back,My result\n");
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            write(zip, csv, Holder.CASES);
            int n = Holder.CASES.size();
            for (Vendor v : Holder.SEPARATE) {
                String folder = "6-one-vendor-four-files/vendor-" + (++n);
                Draft d = new Draft(v);
                for (String page : ALL_PAGES) put(zip, folder + "/" + page.toLowerCase() + ".pdf", PacketFactory.build(d, List.of(page), n));
                line(csv, String.valueOf(n), folder, "All 4 files", "One vendor sends four separate files. Choose One vendor and add all four", "Approved",
                        "All checks pass", WELCOME, "No", "", "");
            }
            String refused = "7-files-that-are-refused";
            byte[][] content = {"This is only text.".getBytes(StandardCharsets.UTF_8), new byte[0], "%PDF-1.7 nothing here".getBytes(StandardCharsets.UTF_8),
                locked(PacketFactory.build(new Draft(Holder.SEPARATE.getFirst()), ALL_PAGES, 1)), manyPages(16)};
            for (int i = 0; i < REFUSED.length; i++) {
                String[] bad = REFUSED[i];
                String file = numbered(++n, bad[0]);
                put(zip, refused + "/" + file, content[i]);
                line(csv, String.valueOf(n), refused, file, bad[1], "Refused, no case is made", "Message: " + bad[2], "None", "No", "", "");
            }
            for (Case c : Holder.MARK_CASES) {
                put(zip, MARKS + "/" + c.file(), PacketFactory.build(c.draft, c.draft.pages, c.number));
                line(csv, String.valueOf(c.number), MARKS, c.file(), c.kind.situation, c.status(), c.kind.expect, c.kind.mail, c.draft.scan.isEmpty() ? "No" : "Yes", "", "");
            }
            write(zip, csv, Holder.BLANK_CASES);
            write(zip, csv, Holder.NEW_CASES);
            strange(zip, csv, Holder.NEW_CASES.getLast().number);
            write(zip, csv, Holder.LISTED_CASES);
            put(zip, "test-cases.csv", csv.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Letters, chats, posters and other papers in layouts that nobody planned for. They were drawn once with sample-maker/strange.mjs. */
    private static void strange(ZipOutputStream out, StringBuilder csv, int last) throws IOException {
        Map<String, byte[]> files = new TreeMap<>();
        try (ZipInputStream in = new ZipInputStream(new ClassPathResource("samples/strange-layouts.zip").getInputStream())) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) files.put(e.getName(), in.readAllBytes());
        }
        JsonNode answers = JsonMapper.shared().readTree(files.remove("answers.json"));
        if (files.size() != STRANGE_FILES) throw new IllegalStateException("The next files would get the wrong numbers: " + files.size());
        int first = last + 1;
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            JsonNode a = answers.path(f.getKey());
            String file = numbered(++last, STRANGE_VENDORS.get(last - first) + f.getKey().substring(f.getKey().lastIndexOf('.')));
            put(out, STRANGE + "/" + file, f.getValue());
            line(csv, String.valueOf(last), STRANGE, file, a.path(0).asString(), a.path(1).asString(), a.path(2).asString(), a.path(3).asString(), "Yes", "", "");
        }
    }

    /** Drawing takes the time, so the files are drawn side by side, a few at a time, and written in their order. */
    private static void write(ZipOutputStream zip, StringBuilder csv, List<Case> cases) throws IOException {
        for (int from = 0; from < cases.size(); from += 24) {
            List<Case> some = cases.subList(from, Math.min(cases.size(), from + 24));
            List<byte[][]> drawn = some.parallelStream().map(c -> new byte[][] {PacketFactory.build(c.draft, c.draft.pages, c.number),
                    c.hasCorrectedFile() ? PacketFactory.build(new Draft(c.draft.original), ALL_PAGES, 1000 + c.number) : null}).toList();
            for (int i = 0; i < some.size(); i++) {
                Case c = some.get(i);
                Kind k = c.kind;
                put(zip, k.folder + "/" + c.file(), drawn.get(i)[0]);
                String corrected = c.hasCorrectedFile() ? "corrected-files/" + c.file().replace(".pdf", "-corrected.pdf") : "";
                if (c.hasCorrectedFile()) put(zip, corrected, drawn.get(i)[1]);
                line(csv, String.valueOf(c.number), k.folder, c.file(), k.situation, c.status(), k.expect, k.mail, c.draft.scan.isEmpty() ? "No" : "Yes", corrected, "");
            }
        }
    }

    private static void put(ZipOutputStream zip, String name, byte[] content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content);
        zip.closeEntry();
    }

    private static void line(StringBuilder csv, String... values) {
        List<String> quoted = new ArrayList<>();
        for (String v : values) quoted.add("\"" + v.replace("\"", "\"\"") + "\"");
        csv.append(String.join(",", quoted)).append('\n');
    }

    private static byte[] locked(byte[] pdf) throws IOException {
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-demo", "open-demo", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            doc.protect(policy);
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] manyPages(int n) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < n; i++) doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        }
    }
}
