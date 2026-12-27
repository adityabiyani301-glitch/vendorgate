package com.vendorgate.rules;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** AI looks at every page twice. This says when the two looks do not agree on a number. */
public final class Readings {
    private Readings() {}

    /** The numbers that decide who the vendor is and who gets the money. */
    public static final List<String> DECIDING = List.of("accountNumber", "ifsc", "bankCode", "pan", "gstin", "taxNumber");
    /** Kept with a paper: those of its numbers that no second look has confirmed. */
    public static final String SEEN_ONCE = "seenOnce";
    /** The finding about them. It goes away by itself when the second look works later on. */
    public static final String UNCONFIRMED = "READ_ONLY_ONCE";

    private static final Set<DocType> PROOFS = Set.of(DocType.GST_CERTIFICATE, DocType.PAN_CARD, DocType.TAX_DOCUMENT, DocType.BANK_PROOF);
    private static final Set<String> IDENTITY = Set.of("legalName", "tradeName", "entityType", "pan", "gstin", "taxNumber", "accountHolder", "accountNumber", "ifsc", "bankCode");

    /**
     * "Customer" on a cheque is the customer of the bank, and that is the vendor. On one bank paper in fourteen AI took it
     * for somebody else, and the other account number that it saw there did not count. A tax office writes about nobody else either.
     */
    public static Look owned(Look look, List<DocRead> docs) {
        List<DocRead> papers = docs.stream().filter(d -> d.fileName().equals(look.fileName())).toList();
        if (papers.stream().noneMatch(d -> PROOFS.contains(d.type()))) return look;
        return new Look(look.fileName(), look.details().stream().map(x -> {
            boolean theirs = "CUSTOMER".equals(x.whose()) || "AUTHORITY".equals(x.whose()) && x.field() != null && IDENTITY.contains(x.field());
            return theirs && onlyProofs(papers, x.page()) ? new Detail(x.page(), x.label(), x.english(), x.value(), x.field(), "VENDOR", x.writing(), x.box()) : x;
        }).toList(), look.slips(), look.by());
    }

    /** A document goes on until the page on which the next one starts. */
    private static boolean onlyProofs(List<DocRead> papers, int page) {
        int start = papers.stream().mapToInt(DocRead::page).filter(p -> p <= page).max().orElse(0);
        return start > 0 && papers.stream().filter(d -> d.page() == start).allMatch(d -> PROOFS.contains(d.type()));
    }

    /** True when the second look has the same number on this paper. That it says nothing about the number is not enough. */
    public static boolean agrees(String field, String first, List<Detail> seen) {
        String a = plain(field, first).replace('O', '0');
        return seen.stream().filter(x -> x.value() != null && !List.of("crossed out", "unreadable").contains(x.writing())).anyMatch(x -> {
            String b = plain(field, x.value()).replace('O', '0');
            // A PAN is a part of the GSTIN, so inside another number it proves nothing.
            boolean inside = field.equals(x.field()) || x.field() == null || !DECIDING.contains(x.field());
            return a.equals(b) || inside && a.length() >= 6 && partOf(field, b, a);
        });
    }

    /** What is written, without everything that makes no difference in this field. */
    static String plain(String field, String v) {
        // With +91, with 0 and without either, it is the same number.
        if (field.equals("phone")) return v.replaceAll("\\D", "").replaceFirst("^.*(?=\\d{10}$)", "");
        String s = v.toUpperCase(Locale.ROOT).replaceAll(field.equals("email") ? "\\s" : "[^\\p{L}\\p{N}]", "");
        // The place in a PAN or GSTIN says whether it is a letter or a digit, so O and 0 are not a difference.
        return List.of("pan", "gstin").contains(field) ? s.replace('O', '0').replace('I', '1').replace('S', '5').replace('B', '8').replace('Z', '2') : s;
    }

    public static boolean same(String field, String a, String b) {
        return a != null && b != null && plain(field, a).equals(plain(field, b));
    }

    /**
     * @param second everything that the second look found for this field
     * @return the value that differs from the first one in a character or two, or null when nothing speaks against the first one
     */
    public static String other(String field, String first, List<String> second) {
        if (first == null) return null;
        String a = plain(field, first), found = null;
        int least = 3;
        for (String s : second) {
            String b = plain(field, s);
            if (a.equals(b) || partOf(field, a, b) || partOf(field, b, a)) return null;
            int far = b.length() < 6 ? least : Typos.distance(a, b);
            if (far >= least) continue;
            least = far;
            found = s;
        }
        return found;
    }

    /** A box may hold a label or a second number as well. A digit more or less in a number that decides is another number. */
    private static boolean partOf(String field, String whole, String part) {
        int at = part.isEmpty() ? -1 : whole.indexOf(part);
        if (at < 0) return false;
        String rest = whole.substring(0, at) + whole.substring(at + part.length());
        return !DECIDING.contains(field) || part.length() < 6 || rest.length() > 2 || rest.chars().noneMatch(Character::isDigit);
    }
}
