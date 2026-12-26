package com.vendorgate.rules;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Whether an email address and a phone number can be right, and if not, why. */
public final class Contacts {
    private Contacts() {}

    /** What is wrong with an email address, or null. */
    public static String emailProblem(String raw) {
        String s = raw.strip();
        long at = s.chars().filter(c -> c == '@').count();
        if (at == 0) return s.toLowerCase(Locale.ROOT).startsWith("www.") ? "This is a website, not an email address." : "It has no @ sign.";
        if (at > 1) return s.matches("(?s).*[\\s,;/].*") ? "There is more than one address. Please write only one." : "It has more than one @ sign.";
        if (s.matches("(?s).*\\s.*")) return "There is a space in it.";
        if (s.contains(",")) return "It has a comma, probably instead of a dot.";
        if (s.contains("..")) return "It has two dots in a row.";
        String name = s.substring(0, s.indexOf('@')), domain = s.substring(s.indexOf('@') + 1);
        if (name.isEmpty()) return "Nothing is written before the @ sign.";
        if (domain.isEmpty()) return "Nothing is written after the @ sign.";
        if (!domain.contains(".")) return "The part after the @ sign has no ending such as .com or .in.";
        if (name.startsWith(".") || name.endsWith(".") || domain.startsWith(".") || domain.endsWith(".") || domain.startsWith("-")) return "A dot or dash is in the wrong place.";
        if (!TaxIds.isEmail(s)) return "It is not written like an email address.";
        if (s.toLowerCase(Locale.ROOT).matches("(test|abc|xyz|a|x|email|name|someone)@(test|abc|xyz|email|domain|example)\\.(com|in|net)")) return "It looks like a placeholder, not a real address.";
        return null;
    }

    private static final List<String> PROVIDERS = List.of("gmail.com", "yahoo.com", "yahoo.co.in", "yahoo.in", "hotmail.com", "outlook.com", "rediffmail.com", "icloud.com", "protonmail.com", "zohomail.in"),
            REAL_TOO = List.of("mail.com", "email.com", "ymail.com", "gmx.com", "hotmail.co", "outlook.co", "yahoo.co");
    private static final Map<String, String> ENDINGS = Map.of(".con", ".com", ".cmo", ".com", ".ocm", ".com", ".comm", ".com", ".vom", ".com", ".xom", ".com", ".coom", ".com", ".cim", ".com", ".ner", ".net", ".ogr", ".org");

    /** The address that was probably meant, for example with gmail.com for gmial.com, or null. */
    public static String emailMeant(String raw) {
        String s = raw.strip().toLowerCase(Locale.ROOT);
        String name = s.substring(0, s.indexOf('@') + 1), domain = s.substring(s.indexOf('@') + 1);
        if (PROVIDERS.contains(domain) || REAL_TOO.contains(domain)) return null;
        for (String p : PROVIDERS) if (Typos.distance(domain, p) == 1) return name + p;
        for (Map.Entry<String, String> e : ENDINGS.entrySet()) {
            if (!domain.endsWith(e.getKey())) continue;
            String fixed = domain.substring(0, domain.length() - e.getKey().length()) + e.getValue();
            for (String p : PROVIDERS) if (Typos.distance(fixed, p) <= 1) return name + p;
            return name + fixed;
        }
        return null;
    }

    private static final Map<String, String> CALLING = Map.ofEntries(Map.entry("India", "91"), Map.entry("United States", "1"), Map.entry("Canada", "1"), Map.entry("United Kingdom", "44"),
            Map.entry("Germany", "49"), Map.entry("France", "33"), Map.entry("Spain", "34"), Map.entry("Mexico", "52"), Map.entry("China", "86"), Map.entry("Italy", "39"), Map.entry("Netherlands", "31"),
            Map.entry("Belgium", "32"), Map.entry("Switzerland", "41"), Map.entry("Austria", "43"), Map.entry("Denmark", "45"), Map.entry("Sweden", "46"), Map.entry("Norway", "47"), Map.entry("Poland", "48"),
            Map.entry("Portugal", "351"), Map.entry("Ireland", "353"), Map.entry("Finland", "358"), Map.entry("Brazil", "55"), Map.entry("Argentina", "54"), Map.entry("Australia", "61"), Map.entry("Japan", "81"),
            Map.entry("South Korea", "82"), Map.entry("Singapore", "65"), Map.entry("Malaysia", "60"), Map.entry("Indonesia", "62"), Map.entry("Thailand", "66"), Map.entry("Vietnam", "84"), Map.entry("Turkey", "90"),
            Map.entry("United Arab Emirates", "971"), Map.entry("Saudi Arabia", "966"), Map.entry("Qatar", "974"), Map.entry("Nepal", "977"), Map.entry("Bangladesh", "880"), Map.entry("Sri Lanka", "94"),
            Map.entry("Pakistan", "92"), Map.entry("South Africa", "27"));

    /** What is wrong with a phone number, or null. With several numbers in the box, one good one is enough. */
    public static String phoneProblem(String raw, String country) {
        String first = null;
        for (String one : raw.split("(?i)[/,;\\n]|\\bor\\b|\\band\\b")) {
            if (one.isBlank()) continue;
            String why = phone(one.strip(), country);
            if (why == null) return null;
            if (first == null) first = why;
        }
        return first == null ? "There is no number in it." : first;
    }

    private static String phone(String raw, String country) {
        if (raw.contains("@")) return "This looks like an email address, so it may be in the wrong box.";
        String s = raw.replaceAll("(?i)\\b(ext(n|ension)?|x)\\b\\.?\\s*:?\\s*\\d+\\s*$", "").replaceAll("(?i)^(tel|telephone|phone|ph|mob|mobile|cell|m|t|p)\\b\\s*[.:\\-]*\\s*", "").strip();
        String digits = s.replaceAll("\\D", "");
        if (digits.isEmpty()) return "There is no number in it.";
        if (s.matches(".*\\p{L}.*")) return "There are letters in it.";
        boolean abroad = s.startsWith("+") ? !digits.startsWith("91") : s.startsWith("00") && digits.length() > 11 ? !digits.startsWith("0091") : country != null && !country.equals("India");
        if (abroad) {
            if (s.startsWith("+1") && digits.length() != 11) return "After +1 it has " + (digits.length() - 1) + " digits, and an American number has 10.";
            if (digits.length() < 7) return "It has only " + count(digits.length()) + ".";
            if (digits.length() > 15) return "It has " + count(digits.length()) + ", and no phone number has more than 15.";
            return dummy(digits.substring(Math.min(3, digits.length() - 6)));
        }
        String n = digits.startsWith("0091") ? digits.substring(4) : s.startsWith("+91") || digits.length() == 12 && digits.startsWith("91") ? digits.substring(2) : digits;
        if (n.length() == 11 && n.startsWith("0")) n = n.substring(1);
        if (n.matches("1[89][06]0\\d{6,7}")) return null; // toll-free
        if (n.length() != 10) return "It has " + count(n.length()) + (s.startsWith("+91") ? " after +91" : "") + ", and an Indian phone number has 10.";
        if (n.startsWith("00000")) return null; // the phones of all made-up vendors
        if (n.startsWith("0")) return "No Indian phone number starts with two zeros.";
        return dummy(n);
    }

    private static String dummy(String digits) {
        return digits.chars().distinct().count() == 1 || "01234567890123456789".contains(digits) || "98765432109876543210".contains(digits) ? "It looks like a placeholder, not a real number." : null;
    }

    private static String count(int digits) {
        return digits + (digits == 1 ? " digit" : " digits");
    }

    /** The country a phone number belongs to if that is not the country of the business, or null. */
    public static String phoneFrom(String raw, String country) {
        // Ten digits that start with two zeros are a number without a country code.
        String s = (raw.replaceAll("\\D", "").length() > 11 ? raw.strip().replaceAll("^00", "+") : raw.strip()).replaceAll("[^\\d+]", ""), own = CALLING.get(country == null ? "India" : country);
        if (!s.startsWith("+") || own == null || s.startsWith("+" + own)) return null;
        return CALLING.entrySet().stream().filter(e -> s.startsWith("+" + e.getValue())).max(java.util.Comparator.comparingInt(e -> e.getValue().length()))
                .map(e -> e.getValue().equals("1") ? "the United States or Canada" : e.getKey()).orElse("another country");
    }
}
