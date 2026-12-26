package com.vendorgate.rules;

import com.vendorgate.docs.Digits;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Understands dates the way people write them, in the seven languages of the forms. */
public final class Dates {
    private Dates() {}

    /** How the names of the months start, without accents. The longer ones come first where one starts like another. */
    private static final List<Map.Entry<String, Integer>> MONTHS = List.of(
            Map.entry("juil", 7), Map.entry("juin", 6), Map.entry("jan", 1), Map.entry("ene", 1), Map.entry("fev", 2), Map.entry("feb", 2), Map.entry("mar", 3), Map.entry("mär", 3), Map.entry("apr", 4),
            Map.entry("avr", 4), Map.entry("abr", 4), Map.entry("may", 5), Map.entry("mai", 5), Map.entry("jun", 6), Map.entry("jul", 7), Map.entry("aug", 8), Map.entry("aou", 8), Map.entry("ago", 8),
            Map.entry("sep", 9), Map.entry("set", 9), Map.entry("oct", 10), Map.entry("okt", 10), Map.entry("nov", 11), Map.entry("dec", 12), Map.entry("dez", 12), Map.entry("dic", 12),
            Map.entry("जन", 1), Map.entry("फर", 2), Map.entry("मार्च", 3), Map.entry("अप्रैल", 4), Map.entry("मई", 5), Map.entry("जून", 6), Map.entry("जुल", 7), Map.entry("अग", 8), Map.entry("सित", 9),
            Map.entry("अक्", 10), Map.entry("नव", 11), Map.entry("दिस", 12));

    private static final Pattern YEAR_FIRST = Pattern.compile("^(\\d{4})\\D{1,3}(\\d{1,2})\\D{1,3}(\\d{1,2})\\D*$"),
            NUMBERS = Pattern.compile("^(\\d{1,2})\\s*[./\\-\\s]\\s*(\\d{1,2})\\s*[./\\-\\s]\\s*(\\d{4}|\\d{2})\\.?$"),
            DAY_MONTH = Pattern.compile("^(?:\\p{L}+,?\\s+)?(\\d{1,2})(?:st|nd|rd|th|er|\\.)?[\\s\\-./]*(?:de\\s+|of\\s+)?([\\p{L}\\p{M}]+)\\.?[\\s,\\-./]*(?:de\\s+|del\\s+)?(\\d{4}|\\d{2})$"),
            MONTH_DAY = Pattern.compile("^([\\p{L}\\p{M}]+)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})$");

    /**
     * @return the days it can mean, because 03/04/2026 is read differently in different countries. An empty list means that
     *         there is no such day. Null means that it is not understood, so nothing can be said about it.
     */
    public static List<LocalDate> read(String text) {
        if (text == null) return null;
        String s = Digits.plain(text).strip().toLowerCase(Locale.ROOT);
        Matcher m = YEAR_FIRST.matcher(s);
        if (m.matches()) return days(new int[] {number(m, 1), number(m, 2), number(m, 3)});
        m = NUMBERS.matcher(s);
        if (m.matches()) return days(new int[] {year(m.group(3)), number(m, 2), number(m, 1)}, new int[] {year(m.group(3)), number(m, 1), number(m, 2)});
        m = DAY_MONTH.matcher(s);
        if (m.matches()) return month(m.group(2)) == 0 ? null : days(new int[] {year(m.group(3)), month(m.group(2)), number(m, 1)});
        m = MONTH_DAY.matcher(s);
        if (m.matches()) return month(m.group(1)) == 0 ? null : days(new int[] {number(m, 3), month(m.group(1)), number(m, 2)});
        return null;
    }

    private static int number(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }

    private static int year(String s) {
        return s.length() == 2 ? 2000 + Integer.parseInt(s) : Integer.parseInt(s);
    }

    private static int month(String word) {
        String plain = word.replace("é", "e").replace("û", "u");
        return MONTHS.stream().filter(m -> plain.startsWith(m.getKey())).map(Map.Entry::getValue).findFirst().orElse(0);
    }

    private static List<LocalDate> days(int[]... yearMonthDay) {
        List<LocalDate> out = new ArrayList<>();
        for (int[] d : yearMonthDay) {
            try {
                LocalDate day = LocalDate.of(d[0], d[1], d[2]);
                if (!out.contains(day)) out.add(day);
            } catch (DateTimeException e) {
                // the other way round may still be a date
            }
        }
        return out;
    }
}
