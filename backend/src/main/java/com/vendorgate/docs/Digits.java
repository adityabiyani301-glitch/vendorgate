package com.vendorgate.docs;

/** Hindi, Arabic and wide Chinese digits become 0 to 9, so numbers can be compared and checked. */
public final class Digits {
    private Digits() {}

    public static String plain(String s) {
        StringBuilder out = new StringBuilder(s.length());
        s.codePoints().forEach(cp -> {
            if (Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER) out.append((char) ('0' + Character.digit(cp, 10)));
            else out.appendCodePoint(cp >= 0xFF21 && cp <= 0xFF5A ? cp - 0xFEE0 : cp); // wide Latin letters
        });
        return out.toString();
    }
}
