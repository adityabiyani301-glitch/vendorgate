package com.vendorgate.rules;

import java.util.ArrayList;
import java.util.List;

/** Finds out how two values differ, and why a number cannot be right, in words that help to correct it. */
public final class Typos {
    private Typos() {}

    /** Letters that have to be added, removed, changed or swapped with their neighbour. */
    public static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int same = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(d[i - 1][j - 1] + same, Math.min(d[i - 1][j], d[i][j - 1]) + 1);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
            }
        }
        return d[a.length()][b.length()];
    }

    /**
     * "Digit 5 is 8 on the form and 3 on the cheque."
     *
     * @param inA where the first value stands, in words such as "on the form"
     */
    public static String difference(String a, String b, String inA, String inB) {
        if (a == null || b == null || a.equals(b)) return "";
        String one = (a + b).matches("\\d+") ? "digit" : "character", many = one + "s";
        String One = Character.toUpperCase(one.charAt(0)) + one.substring(1);
        if (a.length() == b.length()) {
            List<Integer> at = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) at.add(i);
            int i = at.getFirst();
            if (at.size() == 1) return One + " " + (i + 1) + " is " + a.charAt(i) + " " + inA + " and " + b.charAt(i) + " " + inB + ".";
            if (at.size() == 2 && at.get(1) == i + 1 && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i)) {
                return One + "s " + (i + 1) + " and " + (i + 2) + " are swapped: " + a.substring(i, i + 2) + " " + inA + " and " + b.substring(i, i + 2) + " " + inB + ".";
            }
            if (at.size() <= 3) return One + "s " + String.join(", ", at.subList(0, at.size() - 1).stream().map(n -> String.valueOf(n + 1)).toList()) + " and " + (at.getLast() + 1) + " are different.";
            return at.size() * 2 > a.length() ? "They are two completely different numbers." : at.size() + " of the " + a.length() + " " + many + " are different.";
        }
        if (Math.abs(a.length() - b.length()) == 1) {
            boolean aShort = a.length() < b.length();
            String s = aShort ? a : b, l = aShort ? b : a;
            for (int i = 0; i < l.length(); i++) {
                if ((l.substring(0, i) + l.substring(i + 1)).equals(s)) {
                    return "One " + one + " is missing " + (aShort ? inA : inB) + ": the " + l.charAt(i) + " at place " + (i + 1) + ".";
                }
            }
        }
        return "There are " + a.length() + " " + many + " " + inA + " and " + b.length() + " " + inB + ".";
    }

    /** What a value is that stands in the wrong box, such as "a GSTIN", or null when it could be anything. */
    public static String looksLike(String raw) {
        if (raw == null) return null;
        String s = TaxIds.clean(raw);
        if (raw.contains("@")) return "an email address";
        if (TaxIds.isGstinShape(s)) return "a GSTIN";
        if (TaxIds.isPan(s)) return "a PAN";
        if (TaxIds.isIfsc(s)) return "an IFSC code";
        if (TaxIds.isIbanShape(s)) return "an IBAN";
        if (raw.strip().matches("\\+\\d[\\d\\s()\\-]{8,}")) return "a phone number";
        if (India.state(raw) != null && raw.strip().length() > 3) return "the name of a state";
        return null;
    }

    private static final String[][] CONFUSED = {{"O", "0", "a zero"}, {"I", "1", "a one"}, {"L", "1", "a one"}, {"S", "5", "a five"}, {"B", "8", "an eight"}, {"Z", "2", "a two"}, {"G", "6", "a six"}};

    /**
     * Compares a code with its pattern: L for a letter, D for a digit, A for either, and anything else for itself.
     *
     * @return what is wrong, or null when it fits
     */
    static String misfit(String s, String pattern, String name) {
        String odd = s.replaceAll("[A-Z0-9]", "");
        if (!odd.isEmpty()) return "It contains \"" + odd.charAt(0) + "\". " + name + " has only letters and digits.";
        if (s.length() != pattern.length()) {
            int d = s.length() - pattern.length();
            return "It has " + s.length() + " characters, and " + name + " has " + pattern.length() + ". " + (d < 0 ? count(-d) + " missing." : count(d) + " too many.");
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i), want = pattern.charAt(i);
            boolean ok = want == 'A' || want == 'D' && Character.isDigit(c) || want == 'L' && Character.isLetter(c) || want == c;
            if (ok) continue;
            String is = "Character " + (i + 1) + " is " + (Character.isDigit(c) ? "the digit " : "the letter ") + c + ", but " + switch (want) {
                case 'D' -> "a digit belongs there.";
                case 'L' -> "a letter belongs there.";
                case '0' -> "it always is a zero.";
                default -> "it always is " + want + ".";
            };
            for (String[] m : CONFUSED) {
                if (want != 'L' && c == m[0].charAt(0) && (want == 'D' || want == m[1].charAt(0))) return is + " It was probably meant to be " + m[2] + ".";
                if (want == 'L' && c == m[1].charAt(0)) return is + " It was probably meant to be the letter " + m[0] + ".";
            }
            return is;
        }
        return null;
    }

    private static String count(int n) {
        return n == 1 ? "One is" : n + " are";
    }

    private static String wrongBox(String s, String name) {
        String like = looksLike(s);
        return like == null || like.equals(name) ? null : "This looks like " + like + ", so it may be in the wrong box.";
    }

    static String whyNotPan(String s) {
        if (TaxIds.isGstinShape(s)) return "This is a GSTIN. The PAN inside it is " + TaxIds.panInside(s) + ".";
        String why = wrongBox(s, "a PAN");
        if (why == null) why = misfit(s, "LLLLLDDDDL", "a PAN");
        return why != null ? why : "Its fourth letter " + s.charAt(3) + " does not stand for any kind of taxpayer.";
    }

    static String whyNotGstin(String s) {
        if (TaxIds.isPan(s)) return "This is a PAN. A GSTIN has two digits before it and three characters after it.";
        String why = wrongBox(s, "a GSTIN");
        if (why == null) why = misfit(s, "DDLLLLLDDDDLAZA", "a GSTIN");
        return why != null ? why : "Character 13 cannot be " + s.charAt(12) + ".";
    }

    static String whyNotIfsc(String s) {
        if (s.matches("\\d{9}")) return "This looks like the MICR code of a cheque, not an IFSC code.";
        if (s.matches("\\d{11,18}")) return "This looks like an account number, so it may be in the wrong box.";
        String why = wrongBox(s, "an IFSC code");
        return why != null ? why : misfit(s, "LLLL0AAAAAA", "an IFSC code");
    }

    static String whyNotAccount(String s) {
        String why = wrongBox(s, "");
        if (why != null) return why;
        String odd = s.replaceAll("\\d", "");
        if (!odd.isEmpty()) return "It contains \"" + odd.charAt(0) + "\", and Indian account numbers have only digits.";
        return "It has " + s.length() + " digits.";
    }
}
