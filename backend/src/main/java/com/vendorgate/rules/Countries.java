package com.vendorgate.rules;

import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * What tax numbers and bank codes look like in the countries we know. Most have a check digit, which catches typing
 * mistakes. For every other country the numbers are only compared between the documents.
 */
public final class Countries {
    private Countries() {}

    /** @param paper the official paper that shows the tax number, as the vendor knows it */
    public record Rule(String taxName, Predicate<String> tax, String taxHelp, String paper, String bankName, Predicate<String> bank, String bankHelp) {}

    private static final Predicate<String> BIC = s -> s.matches("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");
    private static final String BIC_HELP = "A BIC (SWIFT code) has 8 or 11 characters, with the country in the fifth and sixth place.";

    private static final Map<String, Rule> RULES = Map.of(
            "United States", new Rule("EIN", s -> s.matches("\\d{9}"), "An American EIN has 9 digits.", "the letter from the IRS that shows your EIN",
                    "Routing number", s -> BIC.test(s) || TaxIds.isRoutingNumber(s), "An American routing number has 9 digits, and the last one has to fit the others."),
            "United Kingdom", new Rule("VAT number", Countries::british, "A British VAT number has 9 digits, and the last two have to fit the others.",
                    "your VAT registration certificate", "Sort code", s -> BIC.test(s) || s.matches("\\d{6}"), "A British sort code has 6 digits."),
            "Germany", new Rule("VAT ID", Countries::german, "A German VAT ID is DE and 9 digits, and the last digit has to fit the others.",
                    "the letter that shows your VAT ID (USt-IdNr.)", "BIC", BIC, BIC_HELP),
            "France", new Rule("VAT number", Countries::french, "A French VAT number is FR, a key of 2 characters and the 9 digits of the SIREN. The key and the last digit have to fit.",
                    "your SIRENE extract (avis de situation) or VAT certificate", "BIC", BIC, BIC_HELP),
            "Spain", new Rule("NIF", Countries::spanish, "A Spanish company NIF is a letter, 7 digits and a check character that has to fit.",
                    "your NIF card (tarjeta acreditativa del NIF)", "BIC", BIC, BIC_HELP),
            "Mexico", new Rule("RFC", s -> s.matches("[A-ZÑ&]{3,4}\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])[A-Z0-9]{3}"),
                    "A Mexican RFC has 3 or 4 letters, a date as 6 digits and 3 more characters.", "your Constancia de Situación Fiscal", "BIC", BIC, BIC_HELP),
            "China", new Rule("Unified Social Credit Code", Countries::chinese, "A Chinese Unified Social Credit Code has 18 characters, and the last one has to fit the others.",
                    "your business licence (营业执照)", "Bank code", s -> BIC.test(s) || s.matches("\\d{12}"), "A Chinese bank code is a CNAPS number with 12 digits or a SWIFT code."));

    /** The two letters that stand for a country in an IBAN, a BIC and a European VAT number. */
    private static final Map<String, String> LETTERS = Map.ofEntries(Map.entry("India", "IN"), Map.entry("United States", "US"), Map.entry("United Kingdom", "GB"), Map.entry("Germany", "DE"),
            Map.entry("France", "FR"), Map.entry("Spain", "ES"), Map.entry("Mexico", "MX"), Map.entry("China", "CN"), Map.entry("Italy", "IT"), Map.entry("Netherlands", "NL"), Map.entry("Belgium", "BE"),
            Map.entry("Switzerland", "CH"), Map.entry("Austria", "AT"), Map.entry("Portugal", "PT"), Map.entry("Ireland", "IE"), Map.entry("Luxembourg", "LU"), Map.entry("Denmark", "DK"), Map.entry("Sweden", "SE"),
            Map.entry("Norway", "NO"), Map.entry("Finland", "FI"), Map.entry("Poland", "PL"), Map.entry("Singapore", "SG"), Map.entry("Japan", "JP"), Map.entry("Australia", "AU"), Map.entry("Canada", "CA"),
            Map.entry("United Arab Emirates", "AE"), Map.entry("Saudi Arabia", "SA"), Map.entry("Turkey", "TR"), Map.entry("Brazil", "BR"), Map.entry("Hong Kong", "HK"));

    /** Null for a country that is not in the list. */
    static String letters(String country) {
        return country == null ? null : LETTERS.get(country);
    }

    /** "DE" is "Germany". Letters that are not in the list stay as they are. */
    static String named(String letters) {
        return LETTERS.entrySet().stream().filter(e -> e.getValue().equals(letters)).map(Map.Entry::getKey).findFirst().orElse(letters);
    }

    /** The country whose tax numbers look like this, if it is certainly not the given one. Null when it is not clear. */
    static String taxNumberFrom(String country, String raw) {
        String s = plain(raw);
        if (s == null || country == null) return null;
        if ((TaxIds.isPan(s) || TaxIds.isGstinShape(s)) && !country.equals("India")) return "India";
        for (String c : java.util.List.of("Germany", "France", "Spain", "United Kingdom")) {
            if (!c.equals(country) && s.startsWith(letters(c)) && s.matches("[A-Z]{2}[A-Z0-9]*\\d{7,}[A-Z0-9]?") && RULES.get(c).tax().test(s)) return c;
        }
        for (String c : java.util.List.of("China", "Mexico")) if (!c.equals(country) && s.matches(".*[A-Z].*") && RULES.get(c).tax().test(s)) return c;
        return null;
    }

    /** Null for a country whose numbers we do not know. */
    public static Rule rule(String country) {
        return country == null ? null : RULES.get(country);
    }

    /** Capital letters and digits only, so "DE 000 000 012" and "DE000000012" match. */
    public static String plain(String s) {
        return s == null ? null : s.replaceAll("[\\s\\-./,·]", "").toUpperCase(Locale.ROOT);
    }

    /** The part that identifies the business, however much is printed around it: country letters, a key, a branch number. */
    public static String taxNumber(String country, String raw) {
        String s = plain(raw);
        if (s == null || s.isEmpty() || country == null) return s == null || s.isEmpty() ? null : s;
        return switch (country) {
            case "Germany" -> s.matches("DE\\d{9}") ? s.substring(2) : s;
            case "United Kingdom" -> s.matches("GB\\d{9}(\\d{3})?") ? s.substring(2, 11) : s;
            case "Spain" -> s.matches("ES[A-Z]\\d{7}[A-Z0-9]") ? s.substring(2) : s;
            case "France" -> s.matches("FR[A-Z0-9]{2}\\d{9}") ? s.substring(4) : s.matches("\\d{14}") ? s.substring(0, 9) : s;
            default -> s;
        };
    }

    /** A SWIFT code for the head office may end in XXX or leave it out. */
    public static String bankCode(String raw) {
        String s = TaxIds.clean(raw);
        return s != null && s.length() == 11 && s.endsWith("XXX") ? s.substring(0, 8) : s;
    }

    public static boolean taxNumberOk(String country, String raw) {
        Rule r = rule(country);
        String s = plain(raw);
        return s != null && !s.isEmpty() && (r == null || r.tax().test(s));
    }

    // Each of these was checked against a published implementation (python-stdnum) and its examples.

    /** ISO 7064 Mod 11,10. */
    private static boolean german(String s) {
        String d = s.startsWith("DE") ? s.substring(2) : s;
        if (!d.matches("\\d{9}")) return !s.startsWith("DE") && d.matches("\\d{10,13}"); // the older Steuernummer has no common check digit
        int check = 5;
        for (char c : d.toCharArray()) check = ((check == 0 ? 10 : check) * 2 % 11 + c - '0') % 10;
        return check == 1;
    }

    private static boolean british(String s) {
        String d = s.startsWith("GB") ? s.substring(2) : s;
        if (!d.matches("\\d{9}(\\d{3})?")) return false;
        int[] weights = {8, 7, 6, 5, 4, 3, 2, 10, 1};
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += weights[i] * (d.charAt(i) - '0');
        return sum % 97 == 0 || Integer.parseInt(d.substring(0, 3)) >= 100 && (sum % 97 == 42 || sum % 97 == 55);
    }

    private static boolean french(String s) {
        if (s.matches("\\d{9}")) return luhn(s);
        if (s.matches("\\d{14}")) return luhn(s.substring(0, 9));
        String d = s.startsWith("FR") ? s.substring(2) : s;
        if (!d.matches("[0-9A-HJ-NP-Z]{2}\\d{9}") || !luhn(d.substring(2))) return false;
        // Newer keys contain a letter and follow another rule, so only the usual ones are calculated.
        return !d.matches("\\d{11}") || Integer.parseInt(d.substring(0, 2)) == Long.parseLong(d.substring(2) + "12") % 97;
    }

    private static boolean spanish(String s) {
        String d = s.matches("ES[A-Z]\\d{7}[A-Z0-9]") ? s.substring(2) : s;
        if (d.matches("\\d{8}[A-Z]|[KLMXYZ]\\d{7}[A-Z]")) return true; // a person, not a company
        if (!d.matches("[ABCDEFGHJNPQRSUVW]\\d{7}[0-9A-J]")) return false;
        for (int i = 0; i < 10; i++) {
            if (luhn(d.substring(1, 8) + i)) return d.charAt(8) == '0' + i || d.charAt(8) == "JABCDEFGHI".charAt(i);
        }
        return false;
    }

    /** GB 32100-2015. */
    private static boolean chinese(String s) {
        String letters = "0123456789ABCDEFGHJKLMNPQRTUWXY";
        if (!s.matches("\\d{8}[" + letters + "]{10}")) return false;
        int sum = 0, weight = 1;
        for (int i = 0; i < 17; i++) {
            sum += letters.indexOf(s.charAt(i)) * weight;
            weight = weight * 3 % 31;
        }
        return s.charAt(17) == letters.charAt((31 - sum % 31) % 31);
    }

    private static boolean luhn(String digits) {
        int sum = 0;
        for (int i = 0; i < digits.length(); i++) {
            int d = digits.charAt(digits.length() - 1 - i) - '0';
            sum += i % 2 == 0 ? d : d * 2 > 9 ? d * 2 - 9 : d * 2;
        }
        return sum % 10 == 0;
    }

    /** Mexican account numbers. The bank is part of the number. */
    public static boolean isClabeShape(String country, String s) {
        return "Mexico".equals(country) && s != null && s.matches("\\d{18}");
    }

    public static boolean clabeOk(String s) {
        int sum = 0;
        for (int i = 0; i < 17; i++) sum += (s.charAt(i) - '0') * new int[] {3, 7, 1}[i % 3] % 10;
        return (10 - sum % 10) % 10 == s.charAt(17) - '0';
    }
}
