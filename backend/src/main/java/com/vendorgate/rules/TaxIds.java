package com.vendorgate.rules;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Format rules for Indian tax and bank identifiers. */
public final class TaxIds {
    private TaxIds() {}

    private static final String CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final Pattern PAN = Pattern.compile("[A-Z]{3}[ABCFGHJLPT][A-Z]\\d{4}[A-Z]");
    private static final Pattern GSTIN = Pattern.compile("\\d{2}[A-Z]{5}\\d{4}[A-Z][1-9A-Z]Z[0-9A-Z]");
    private static final Pattern IFSC = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    private static final Pattern ACCOUNT = Pattern.compile("\\d{9,18}");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s,;<>]+@[^@\\s,;<>]+\\.[A-Za-z]{2,}");

    public static final Map<String, String> STATES = Map.ofEntries(
            Map.entry("01", "Jammu and Kashmir"), Map.entry("02", "Himachal Pradesh"), Map.entry("03", "Punjab"),
            Map.entry("04", "Chandigarh"), Map.entry("05", "Uttarakhand"), Map.entry("06", "Haryana"),
            Map.entry("07", "Delhi"), Map.entry("08", "Rajasthan"), Map.entry("09", "Uttar Pradesh"),
            Map.entry("10", "Bihar"), Map.entry("11", "Sikkim"), Map.entry("12", "Arunachal Pradesh"),
            Map.entry("13", "Nagaland"), Map.entry("14", "Manipur"), Map.entry("15", "Mizoram"),
            Map.entry("16", "Tripura"), Map.entry("17", "Meghalaya"), Map.entry("18", "Assam"),
            Map.entry("19", "West Bengal"), Map.entry("20", "Jharkhand"), Map.entry("21", "Odisha"),
            Map.entry("22", "Chhattisgarh"), Map.entry("23", "Madhya Pradesh"), Map.entry("24", "Gujarat"),
            Map.entry("26", "Dadra and Nagar Haveli and Daman and Diu"), Map.entry("27", "Maharashtra"),
            Map.entry("29", "Karnataka"), Map.entry("30", "Goa"), Map.entry("31", "Lakshadweep"),
            Map.entry("32", "Kerala"), Map.entry("33", "Tamil Nadu"), Map.entry("34", "Puducherry"),
            Map.entry("35", "Andaman and Nicobar Islands"), Map.entry("36", "Telangana"),
            Map.entry("37", "Andhra Pradesh"), Map.entry("38", "Ladakh"));

    /** One name for each country, however it is written on the form. */
    public static String country(String s) {
        if (s == null || s.isBlank()) return null;
        String plain = s.replace(".", "").strip();
        return switch (plain.toLowerCase(Locale.ROOT)) {
            case "india", "in", "ind", "bharat", "republic of india" -> "India";
            case "us", "usa", "united states", "united states of america", "the united states" -> "United States";
            case "uk", "gb", "united kingdom", "great britain", "england", "scotland", "wales", "northern ireland" -> "United Kingdom";
            case "uae", "united arab emirates" -> "United Arab Emirates";
            case "germany", "deutschland", "de", "federal republic of germany" -> "Germany";
            case "france", "fr", "french republic" -> "France";
            case "spain", "españa", "es", "kingdom of spain" -> "Spain";
            case "mexico", "méxico", "mx", "united mexican states" -> "Mexico";
            case "china", "中国", "cn", "prc", "people's republic of china", "mainland china", "china (mainland)" -> "China";
            default -> plain;
        };
    }

    /** Account numbers outside India: an IBAN, or 4 to 34 letters and digits. */
    public static boolean isAccountAbroad(String s) {
        return s != null && s.matches("[A-Z0-9]{4,34}") && (!isIbanShape(s) || ibanOk(s));
    }

    public static boolean isIbanShape(String s) {
        return s != null && s.matches("[A-Z]{2}\\d{2}[A-Z0-9]{11,30}");
    }

    private static boolean ibanOk(String iban) {
        int rest = 0;
        for (char ch : (iban.substring(4) + iban.substring(0, 4)).toCharArray()) {
            int n = Character.digit(ch, 36);
            rest = (rest * (n > 9 ? 100 : 10) + n) % 97;
        }
        return rest == 1;
    }

    /** American bank codes have 9 digits, and the last one is calculated from the others. */
    public static boolean isRoutingNumber(String s) {
        if (s == null || !s.matches("\\d{9}")) return false;
        int sum = 0;
        for (int i = 0; i < 9; i++) sum += (s.charAt(i) - '0') * new int[] {3, 7, 1}[i % 3];
        return sum % 10 == 0;
    }

    /** Removes spaces and dashes of every kind, also invisible ones, and makes letters capital, so "27 aabc" and "27AABC" match. */
    public static String clean(String s) {
        return s == null ? null : s.replaceAll("[\\s\\p{Z}\\p{Pd}\\p{Cf}]", "").toUpperCase(Locale.ROOT);
    }

    public static boolean isPan(String s) {
        return s != null && PAN.matcher(s).matches();
    }

    /** The fourth letter says whose number it is. */
    public static boolean isPerson(String pan) {
        return isPan(pan) && pan.charAt(3) == 'P';
    }

    public static boolean isGstinShape(String s) {
        return s != null && GSTIN.matcher(s).matches();
    }

    /** The last GSTIN character is calculated from the first 14, so most typing mistakes are caught. */
    public static boolean gstinChecksumOk(String gstin) {
        return isGstinShape(gstin) && gstin.charAt(14) == checkChar(gstin.substring(0, 14));
    }

    public static char checkChar(String first14) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = CHARS.indexOf(first14.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return CHARS.charAt((36 - sum % 36) % 36);
    }

    public static String panInside(String gstin) {
        return gstin.substring(2, 12);
    }

    public static String stateOf(String gstin) {
        return STATES.get(gstin.substring(0, 2));
    }

    public static boolean isIfsc(String s) {
        return s != null && IFSC.matcher(s).matches();
    }

    public static boolean isAccount(String s) {
        return s != null && ACCOUNT.matcher(s).matches();
    }

    public static boolean isEmail(String s) {
        return s != null && EMAIL.matcher(s.trim()).matches() && !s.contains("..") && !s.trim().startsWith(".") && !s.contains(".@") && !s.contains("@.") && !s.contains("@-");
    }

    /** The fourth PAN letter says what kind of taxpayer it is. Null means "we do not have a rule". */
    public static Character panLetterFor(String entityType) {
        if (entityType == null) return null;
        String e = entityType.toLowerCase(Locale.ROOT);
        if (e.contains("propriet")) return 'P';
        if (e.contains("partner") || e.contains("llp")) return 'F';
        if (e.contains("private") || e.contains("public") || e.contains("limited")) return 'C';
        return null;
    }

    public static String describePanLetter(char c) {
        return switch (c) {
            case 'C' -> "a company";
            case 'P' -> "an individual person";
            case 'F' -> "a partnership or LLP";
            case 'H' -> "a Hindu undivided family";
            case 'T' -> "a trust";
            case 'G' -> "a government body";
            default -> "another kind of organisation";
        };
    }
}
