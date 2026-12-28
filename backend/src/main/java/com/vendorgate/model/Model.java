package com.vendorgate.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The small set of data shapes every part of the app shares. */
public final class Model {
    private Model() {}

    public enum DocType {
        REGISTRATION_FORM("Vendor registration form"),
        GST_CERTIFICATE("GST registration certificate"),
        PAN_CARD("PAN record"),
        BANK_PROOF("Cancelled cheque or bank letter"),
        /** Only for businesses outside India, which have no PAN or GSTIN. */
        TAX_DOCUMENT("Tax registration document"),
        OTHER("Unrecognised document");

        public final String label;

        DocType(String label) {
            this.label = label;
        }
    }

    /** One document found inside the uploaded PDFs, with the values read from it. */
    public record DocRead(DocType type, String fileName, int page, Map<String, String> fields,
                          String legibility, String note, String readBy) {
        /** Starts the note of a letter or a chat that is checked like a form, because nobody sent one. */
        public static final String STANDS_IN = "Instead of a form: ";

        public boolean standsIn() {
            return type == DocType.REGISTRATION_FORM && note != null && note.startsWith(STANDS_IN);
        }

        public String get(String key) {
            String v = fields.get(key);
            return v == null || v.isBlank() ? null : v.trim();
        }

        public DocRead withFields(Map<String, String> changes, String by) {
            Map<String, String> merged = new LinkedHashMap<>(fields);
            merged.putAll(changes);
            return new DocRead(type, fileName, page, merged, legibility, note, by);
        }
    }

    /** A value that the PDF's hidden text and its visible picture disagree about. */
    public record Conflict(DocType type, String field, String hiddenText, String visible) {}

    /**
     * One detail that AI saw on a page, also one that nobody asked for.
     *
     * @param english the label in English, or null when it is English already
     * @param value   null when nothing is written there
     * @param field   the name of the same detail in {@link DocRead}, or null for anything else
     * @param whose   VENDOR, CUSTOMER, BANK, AUTHORITY, OFFICE_USE or DOCUMENT
     * @param writing "clear", or what is wrong with it, such as "crossed out"
     * @param box     top, left, bottom and right as parts of the page, from 0 to 1, or null
     */
    public record Detail(int page, String label, String english, String value, String field, String whose, String writing, double[] box) {}

    /** A word that AI thinks is misspelt. It only counts when the word really is in the document. */
    public record Slip(int page, String word, String correct) {}

    /** Every detail of one file, in reading order. */
    public record Look(String fileName, List<Detail> details, List<Slip> slips, String by) {}

    /** @param looks one for each file that AI went through detail by detail; empty for files read before that existed */
    public record ReadResult(List<DocRead> docs, List<Conflict> conflicts, List<String> notes,
                             List<String> unreadPages, String method, List<Look> looks) {
        public ReadResult {
            looks = looks == null ? List.of() : looks;
        }

        public ReadResult(List<DocRead> docs, List<Conflict> conflicts, List<String> notes, List<String> unreadPages, String method) {
            this(docs, conflicts, notes, unreadPages, method, List.of());
        }

        /** The same with one more thing that nobody could read. */
        public ReadResult withUnread(String what) {
            List<String> all = new java.util.ArrayList<>(unreadPages);
            all.add(what);
            return new ReadResult(docs, conflicts, notes, all, method, looks);
        }
    }

    /** PASS and NOTE never stop an approval. The other three do, each in a different way. */
    public enum Outcome { PASS, NOTE, VENDOR_ACTION, REVIEW, REJECT }

    public enum Group { READING, COMPLETENESS, FORMAT, CROSS_CHECK, FRAUD, DATABASE }

    /**
     * One line of a finding. The last three are only there when it compares a detail with a vendor on the fraud list.
     *
     * @param listed what that vendor has in this place, or null
     * @param match  SAME, ALMOST, COMMON (the same, but that alone says nothing) or DIFFERENT, or null when one of the two is missing
     * @param note   where the value was found, if not in this box of the form
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Evidence(String source, String value, String listed, String match, String note) {
        public Evidence(String source, String value) {
            this(source, value, null, null, null);
        }
    }

    /**
     * @param explanation   for the internal reviewer
     * @param vendorMessage what we may tell the vendor; null when there is nothing for them to do
     * @param fields        the details it is about, such as "REGISTRATION_FORM.pan", so they can be marked on the page
     */
    public record Finding(String code, Group group, Outcome outcome, String title, String explanation,
                          List<Evidence> evidence, String vendorMessage, List<String> fields) {
        public Finding {
            fields = fields == null ? List.of() : fields;
        }

        public Finding(String code, Group group, Outcome outcome, String title, String explanation, List<Evidence> evidence, String vendorMessage) {
            this(code, group, outcome, title, explanation, evidence, vendorMessage, List.of());
        }

        public Finding about(DocType doc, String... names) {
            List<String> all = new java.util.ArrayList<>(fields);
            for (String n : names) all.add(doc.name() + "." + n);
            return new Finding(code, group, outcome, title, explanation, evidence, vendorMessage, List.copyOf(all));
        }
    }

    public enum Status { APPROVED, PENDING, REJECTED }

    /** owner says who acts next on a pending case: VENDOR or REVIEWER. */
    public record Decision(Status status, String owner, String summary) {}

    public record Vendor(Long id, String vendorCode, String legalName, String tradeName, String entityType,
                         String pan, String gstin, String state, String address, String contactName,
                         String email, String phone, String bankName, String accountHolder,
                         String accountNumber, String ifsc, String country, String taxNumber, String bankCode) {
        public static Vendor indian(Long id, String vendorCode, String legalName, String tradeName, String entityType,
                                    String pan, String gstin, String state, String address, String contactName,
                                    String email, String phone, String bankName, String accountHolder,
                                    String accountNumber, String ifsc) {
            return new Vendor(id, vendorCode, legalName, tradeName, entityType, pan, gstin, state, address, contactName, email, phone,
                    bankName, accountHolder, accountNumber, ifsc, null, null, null);
        }
    }

    /** The details we hold for a business. heldIn is the database table, matchedBy is how it was found. */
    public record Original(Vendor vendor, String heldIn, String matchedBy) {}

    /**
     * A signature or stamp on a form, compared with the one we hold. Likeness and needed are percentages.
     *
     * @param field "signed" or "stamped"; onFile: we hold one; found: there is one on the form
     * @param doubt why it may be no signature at all, or null
     */
    public record Mark(String field, boolean onFile, boolean found, int likeness, int needed, boolean same, Doubt doubt) {
        public Mark(String field, boolean onFile, boolean found, int likeness, int needed, boolean same) {
            this(field, onFile, found, likeness, needed, same, null);
        }
    }

    /** NOT_THERE: AI read that there is a signature, but could not point at it. */
    public enum Doubt { TYPED, NOT_THERE }

    public record TaxRecord(String gstin, String pan, String legalName, String tradeName, String state,
                            String status) {}

    public record BankRecord(String ifsc, String accountNumber, String holderName, String bankName) {}

    public record Blocked(String kind, String value, String reason) {}

    /**
     * A business that cheated somebody or did not pay what it owed. Everything but the name can be missing.
     *
     * @param vendor its details, with its number on the list as vendor code
     * @param kind   FRAUD or DEFAULTER
     */
    public record Listed(Vendor vendor, String kind, String reason, LocalDate since) {}
}
