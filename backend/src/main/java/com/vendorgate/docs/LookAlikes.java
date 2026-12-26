package com.vendorgate.docs;

import com.vendorgate.rules.Countries;
import com.vendorgate.rules.TaxIds;
import java.util.Map;

/**
 * On a picture the letter I looks like the digit 1, and O like 0. In most ID numbers every place is either a letter or
 * a digit, so the right one is known. A value is only changed when the whole number is valid afterwards.
 */
final class LookAlikes {
    private LookAlikes() {}

    private static final String LETTERS = "OISBZ", DIGITS = "01582";

    static void fix(Map<String, String> f) {
        f.computeIfPresent("pan", (k, v) -> pan(v));
        f.computeIfPresent("gstin", (k, v) -> gstin(v));
        f.computeIfPresent("ifsc", (k, v) -> {
            String c = shape(TaxIds.clean(v), "AAAA0******");
            return !TaxIds.isIfsc(TaxIds.clean(v)) && TaxIds.isIfsc(c) ? c : v;
        });
        f.computeIfPresent("accountNumber", (k, v) -> {
            String c = TaxIds.clean(v);
            if (!TaxIds.isIbanShape(c) || TaxIds.isAccountAbroad(c)) return v;
            String fixed = c.substring(0, 4) + swap(c.substring(4), LETTERS, DIGITS);
            return TaxIds.isAccountAbroad(fixed) ? fixed : v;
        });
        // The Chinese code never contains I, O, S or Z.
        if ("China".equals(TaxIds.country(f.get("country")))) f.computeIfPresent("taxNumber", (k, v) -> {
            String c = swap(Countries.plain(v), "OISZ", "0152");
            return !Countries.taxNumberOk("China", v) && Countries.taxNumberOk("China", c) ? c : v;
        });
    }

    private static String pan(String v) {
        String c = TaxIds.clean(v), fixed = shape(c, "AAAAA9999A");
        return !TaxIds.isPan(c) && TaxIds.isPan(fixed) ? fixed : v;
    }

    private static String gstin(String v) {
        String c = TaxIds.clean(v);
        if (TaxIds.gstinChecksumOk(c)) return v;
        String fixed = shape(c, "99AAAAA9999A*Z*");
        if (TaxIds.gstinChecksumOk(fixed)) return fixed;
        // The last place can be either one, and the check decides.
        if (fixed.length() != 15) return v;
        String last = fixed.substring(14), head = fixed.substring(0, 14);
        String other = LETTERS.contains(last) ? swap(last, LETTERS, DIGITS) : swap(last, DIGITS, LETTERS);
        return TaxIds.gstinChecksumOk(head + other) ? head + other : v;
    }

    /** A stands for a letter, 9 for a digit, 0 for a zero and Z for a Z. A star can be anything. */
    private static String shape(String s, String shape) {
        if (s.length() != shape.length()) return s;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            String c = s.substring(i, i + 1);
            char want = shape.charAt(i);
            out.append(want == '*' ? c : want == 'A' || want == 'Z' ? swap(c, DIGITS, LETTERS) : swap(c, LETTERS, DIGITS));
        }
        return out.toString();
    }

    private static String swap(String s, String from, String to) {
        for (int i = 0; i < from.length(); i++) s = s.replace(from.charAt(i), to.charAt(i));
        return s;
    }
}
