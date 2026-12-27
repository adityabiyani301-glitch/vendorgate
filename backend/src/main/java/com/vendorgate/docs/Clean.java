package com.vendorgate.docs;

/** Text from outside, made safe to save, to compare and to print. */
public final class Clean {
    private Clean() {}

    /** No name, address or number is longer than this. */
    public static final int VALUE = 500;

    /** Without characters that a database cannot save, and never longer than this. Null stays null. */
    public static String text(String s, int most) {
        if (s == null) return null;
        StringBuilder out = new StringBuilder(Math.min(s.length(), most));
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i), size = Character.charCount(cp);
            i += size;
            // Zero, control characters and halves of a character
            if (Character.isISOControl(cp) && cp != '\n' && cp != '\r' && cp != '\t' || cp >= 0xD800 && cp <= 0xDFFF || (cp & 0xFFFE) == 0xFFFE) continue;
            if (out.length() + size > most) break;
            out.appendCodePoint(cp);
        }
        return out.toString();
    }

    public static String value(String s) {
        return text(s, VALUE);
    }
}
