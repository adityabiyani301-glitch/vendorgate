package com.vendorgate.rules;

import java.lang.Character.UnicodeScript;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Decides whether two business names are the same, nearly the same, or different. Works for any alphabet. */
public final class Names {
    private Names() {}

    /** OTHER_SCRIPT: one name is, for example, Chinese and the other is in Latin letters, so only a person can compare them. */
    public enum Match { SAME, CLOSE, DIFFERENT, OTHER_SCRIPT }

    /** Close enough to be a spelling slip rather than another business. */
    static final double CLOSE = 0.92;

    /** The same legal form, written out and short. Longer ones first, because some contain a shorter one. */
    private static final String[][] LEGAL_FORMS = {
        {"GESELLSCHAFT MIT BESCHRANKTER HAFTUNG", "GMBH"}, {"GESELLSCHAFT MIT BESCHRAENKTER HAFTUNG", "GMBH"}, {"AKTIENGESELLSCHAFT", "AG"},
        {"SOCIETE A RESPONSABILITE LIMITEE", "SARL"}, {"SOCIETE PAR ACTIONS SIMPLIFIEE", "SAS"},
        {"SOCIEDAD ANONIMA DE CAPITAL VARIABLE", "SA DE CV"}, {"SOCIEDAD DE RESPONSABILIDAD LIMITADA", "SL"}, {"SOCIEDAD LIMITADA", "SL"},
        {"SOCIEDAD ANONIMA", "SA"}, {"प्राइवेट लिमिटेड", "प्रा लि"}, {"प्रा लिमिटेड", "प्रा लि"}};

    /** Either name may hold two spellings, such as "上海… / Shanghai …". The ones in the same alphabet are compared. */
    public static Match compare(String a, String b) {
        Match best = null;
        for (String x : spellings(a)) {
            for (String y : spellings(b)) {
                Match m = script(x) == script(y) ? one(x, y) : Match.OTHER_SCRIPT;
                if (best == null || rank(m) < rank(best)) best = m;
            }
        }
        return best == null ? Match.DIFFERENT : best;
    }

    /** A pair in the same alphabet says more than one that cannot be compared. */
    private static int rank(Match m) {
        return switch (m) {
            case SAME -> 0;
            case CLOSE -> 1;
            case DIFFERENT -> 2;
            case OTHER_SCRIPT -> 3;
        };
    }

    /** Splits only where the alphabet changes, so "Rao / Sons" stays one name. */
    public static List<String> spellings(String s) {
        if (s == null || s.isBlank()) return List.of();
        String[] parts = s.split("\\s*[/／\\n]\\s*");
        List<String> out = new ArrayList<>();
        for (String p : parts) if (!p.isBlank()) out.add(p.strip());
        boolean mixed = out.stream().map(Names::script).distinct().count() > 1;
        return mixed ? out : List.of(s);
    }

    /** The alphabet most of the letters belong to. */
    static UnicodeScript script(String s) {
        Map<UnicodeScript, Integer> count = new HashMap<>();
        s.codePoints().filter(Character::isLetter).forEach(cp -> count.merge(UnicodeScript.of(cp), 1, Integer::sum));
        return count.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(UnicodeScript.COMMON);
    }

    private static Match one(String a, String b) {
        Match best = Match.DIFFERENT;
        // German names are written with "ü", "ue" or, on English papers, "u".
        for (boolean first : new boolean[] {false, true}) {
            for (boolean second : new boolean[] {false, true}) {
                String x = normalise(a, first), y = normalise(b, second);
                if (x.isEmpty() || y.isEmpty()) continue;
                if (x.replace(" ", "").equals(y.replace(" ", ""))) return Match.SAME;
                if (similarity(x, y) >= CLOSE) best = Match.CLOSE;
            }
        }
        return best;
    }

    /** "M/s. Nimbus Tools Pvt. Ltd." and "NIMBUS TOOLS PRIVATE LIMITED" become the same text. */
    static String normalise(String s) {
        return normalise(s, false);
    }

    static String normalise(String s, boolean umlautAsTwo) {
        if (s == null) return "";
        String t = Normalizer.normalize(s, Normalizer.Form.NFKC).toUpperCase(Locale.ROOT);
        if (umlautAsTwo) t = t.replace("Ä", "AE").replace("Ö", "OE").replace("Ü", "UE");
        // Only the accents of Latin letters go. The vowel signs of Hindi are part of the word and stay.
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("[\\u0300-\\u036F\\u200B-\\u200D]", "").replace("Œ", "OE").replace("Æ", "AE");
        t = " " + t.replaceAll("\\bM/S\\b\\.?", " ")
                .replace("&", " AND ")
                .replaceAll("[^\\p{L}\\p{M}\\p{Nd} ]", " ")
                .replaceAll("\\s+", " ").trim() + " ";
        t = t.replace(" PVT ", " PRIVATE ").replace(" LTD ", " LIMITED ")
                .replace(" CO ", " COMPANY ").replace(" MESSRS ", " ").replace(" UND ", " AND ").replace(" ET ", " AND ");
        for (String[] f : LEGAL_FORMS) t = t.replace(" " + Normalizer.normalize(f[0], Normalizer.Form.NFD) + " ", " " + Normalizer.normalize(f[1], Normalizer.Form.NFD) + " ");
        return t.trim();
    }

    private static final Set<String> FORMS = Set.of("PRIVATE", "LIMITED", "LLP", "LLC", "INC", "INCORPORATED", "CORP", "CORPORATION", "COMPANY", "PLC", "GMBH", "AG", "KG", "UG",
            "SARL", "SAS", "SA", "SL", "DE", "CV", "BV", "NV", "SRL", "SPA", "THE", "AND");
    /** Cyrillic and Greek letters and digits that look like a Latin letter, and what they look like. */
    private static final String SHAPES = "АВЕЅІЈКМНОРСТУХΑΒΕΖΗΙΚΜΝΟΡΤΥΧ01L", LIKE = "ABESIJKMHOPCTYXABEZHIKMNOPTYXOII";

    /** What a name looks like at a quick glance, without its legal form. Empty when there is hardly anything to compare. */
    public static String looks(String name) {
        StringBuilder out = new StringBuilder();
        for (String word : normalise(name).split(" ")) {
            if (!FORMS.contains(word)) out.append(shape(word));
        }
        return out.length() < 4 ? "" : out.toString();
    }

    /** A word in capital letters as it looks at a quick glance, so "GR1BZ0LAN" is the same as "GRIBZOLAN". */
    static String shape(String word) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            int at = SHAPES.indexOf(word.charAt(i));
            out.append(at < 0 ? word.charAt(i) : LIKE.charAt(at));
        }
        return out.toString();
    }

    static double similarity(String a, String b) {
        int max = Math.max(a.length(), b.length());
        return max == 0 ? 1 : 1 - (double) distance(a, b) / max;
    }

    /** Number of single-letter edits needed to turn one text into the other. */
    private static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int swap = prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                cur[j] = Math.min(swap, Math.min(prev[j], cur[j - 1]) + 1);
            }
            prev = cur;
        }
        return prev[b.length()];
    }

    /** The same contact person, also when one letter was misread. Only for people, never for the owner of an account. */
    public static boolean samePerson(String a, String b) {
        if (a == null || b == null) return a == b;
        return compare(a, b) != Match.DIFFERENT || Math.min(a.length(), b.length()) >= 8 && distance(normalise(a, false), normalise(b, false)) <= 1;
    }

    /** Also the same when only one of them has the PIN code, or ends with the state or country, which is on file separately. */
    public static boolean sameAddress(String a, String b, String... regions) {
        if (a == null || b == null) return a == b;
        String x = without(a, regions), y = without(b, regions), pinA = India.pinIn(x), pinB = India.pinIn(y);
        return sameAddress(a, b) || sameAddress(x, y)
                || (pinA == null) != (pinB == null) && sameAddress(without(withoutPin(x, pinA), regions), without(withoutPin(y, pinB), regions));
    }

    /** "12 MG Road, Pune - 411 001" without " - 411 001". */
    private static String withoutPin(String address, String pin) {
        if (pin == null) return address;
        int at = address.lastIndexOf(pin), end = at + pin.length();
        if (at < 0 && pin.length() == 6) {
            at = address.lastIndexOf(pin.substring(0, 3) + " " + pin.substring(3));
            end = at + 7;
        }
        return at < 0 ? address : address.substring(0, endOf(address, at, " ,-–:")) + address.substring(end);
    }

    private static String without(String address, String... regions) {
        String s = address.strip();
        for (int i = 0; i < 2; i++) {
            for (String r : regions) if (r != null) s = withoutEnd(s, r);
        }
        return s;
    }

    /** "12 MG Road, Pune, Maharashtra." without ", Maharashtra.". Letter by letter, because a search pattern gives up on a very long address. */
    private static String withoutEnd(String s, String region) {
        String r = region.substring(0, endOf(region, region.length(), ". "));
        int end = endOf(s, s.length(), ". "), start = end - r.length();
        if (r.isBlank() || start < 1 || !s.regionMatches(true, start, r, 0, r.length())) return s;
        int before = endOf(s, start, ", ");
        return before == start ? s : s.substring(0, before);
    }

    /** Where the text ends when these signs and all spaces before that place are left out. */
    private static int endOf(String s, int from, String signs) {
        int end = from;
        while (end > 0 && (signs.indexOf(s.charAt(end - 1)) >= 0 || Character.isWhitespace(s.charAt(end - 1)))) end--;
        return end;
    }

    /**
     * The same address, ignoring accents, commas, line breaks and small reading slips. Every number has to be equal,
     * because "12 High Street" and "72 High Street" are different places.
     */
    public static boolean sameAddress(String a, String b) {
        if (a == null || b == null) return a == b;
        String x = normalise(a, false).replace(" ", ""), y = normalise(b, false).replace(" ", "");
        if (x.equals(y)) return true;
        String[] n = a.replaceAll("\\D+", " ").trim().split(" "), m = b.replaceAll("\\D+", " ").trim().split(" ");
        java.util.Arrays.sort(n);
        java.util.Arrays.sort(m);
        return java.util.Arrays.equals(n, m) && similarity(x, y) >= CLOSE;
    }
}
