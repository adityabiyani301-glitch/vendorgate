package com.vendorgate.docs;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.India;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.TaxIds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * AI answers two questions about a file: what are the usual values, and what is every detail on the pages. In a layout
 * that nobody has seen before, one answer often has what the other one missed. Both are put together here.
 */
public final class BothAnswers {
    private BothAnswers() {}

    private static final List<String> BANK = List.of("bankName", "accountHolder", "accountNumber", "ifsc", "bankCode"), MARKS = List.of("signed", "stamped", "declaration");
    /** What can be copied from the second answer as it is. The others are words from a fixed list. */
    private static final List<String> COPIED = List.of("legalName", "tradeName", "address", "pan", "gstin", "taxNumber", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc", "bankCode", "date");
    /** What a registration asks for. A paper that says most of it about the vendor is a registration. */
    private static final List<String> ASKED = List.of("legalName", "address", "pan", "gstin", "taxNumber", "contactName", "email", "phone", "accountHolder", "accountNumber", "ifsc", "bankCode");
    /** Papers that also show a name, a tax number and an account, but are about a sale or come from an office. */
    private static final Pattern NOT_A_FORM = Pattern.compile("(?i)invoice|quot(e|ation)|estimate|\\bbills?\\b|receipt|\\border|delivery|challan|statement|certificate|licen[cs]e|brochure|catalog|contract|agreement"
            + "|extract|passbook|cheque|check|policy|notice|tax return|price list|offer|proposal|tender|credit note|debit note|business card|visiting card|id card");
    private static final Pattern NUMBERED = Pattern.compile("^\\(?(\\d{1,2})[.):]?\\s.*", Pattern.DOTALL);

    // ------------------------------------------------ pages that nobody can read

    /** What AI says about a page on which it recognises nothing. Of an electricity bill nobody needs a better copy, however bad it is. */
    private static final Pattern NOTHING_SEEN = Pattern.compile("(?i)\\b(blank|empty|unreadable|illegible|unclear|nois[ey]|noisy|static|blur\\w*|unknown|unidentif\\w*|unrecogni\\w*|nothing)\\b"
            + "|\\bnot (readable|legible|recogni\\w*)|cannot be (read|identified|recogni\\w*)|\\bno (visible |legible |readable )?(content|text|information)\\b");

    /**
     * On a page that is too blurred for anybody, the first answer leaves out every value. The second one can still make up
     * a whole paper, with a name, an email address and a bank account. So the vendor is asked for a better copy.
     */
    static DocRead judged(DocRead d) {
        return nothingRead(d) && "poor".equals(d.legibility()) && (d.type() != DocType.OTHER || d.note() == null || d.note().isBlank() || NOTHING_SEEN.matcher(d.note()).find())
                ? new DocRead(d.type(), d.fileName(), d.page(), d.fields(), "unreadable", d.note(), d.readBy()) : d;
    }

    /** True when nothing was copied from this paper. AI can still say something about it, such as the country or a date. */
    public static boolean nothingRead(DocRead d) {
        return COPIED.stream().allMatch(f -> f.equals("date") || d.get(f) == null);
    }

    /** @param docs what the first answer found in this file */
    private static IntPredicate clear(List<DocRead> docs) {
        return page -> {
            List<DocRead> there = docs.stream().filter(d -> page >= d.page() && page <= lastPage(d, docs)).toList();
            return there.isEmpty() || there.stream().anyMatch(d -> !unreadable(d));
        };
    }

    /** The second answer without the pages that cannot be read. */
    public static Look readable(Look look, List<DocRead> docs) {
        IntPredicate clear = clear(docs);
        return new Look(look.fileName(), look.details().stream().filter(d -> clear.test(d.page())).toList(), look.slips().stream().filter(s -> clear.test(s.page())).toList(), look.by());
    }

    /** True when nobody can read a single page of this file. Then there is nothing to ask the second question about. */
    public static boolean blurred(List<DocRead> docs, int pages) {
        return pages > 0 && IntStream.rangeClosed(1, pages).noneMatch(clear(docs));
    }

    private static boolean unreadable(DocRead d) {
        return "unreadable".equals(d.legibility());
    }

    static List<DocRead> together(List<DocRead> seen, Look look, List<String> pageTexts) {
        List<DocRead> out = new ArrayList<>();
        for (DocRead d : joined(seen, look)) {
            Map<String, String> fields = new LinkedHashMap<>(d.fields());
            if (d.type() == DocType.REGISTRATION_FORM && !unreadable(d)) fill(fields, on(look, d, seen));
            settle(fields, on(look, d, seen), text(pageTexts, d.page()));
            out.add(with(d, d.type(), fields, d.note()));
        }
        return out;
    }

    // ------------------------------------------------- a form that goes on overleaf

    /**
     * The second page of a form often holds only the bank details and the signature, and is then taken for a paper from
     * the bank. It belongs to the form when its questions go on counting, or when the vendor confirms the details there.
     */
    static List<DocRead> joined(List<DocRead> seen, Look look) {
        List<DocRead> out = new ArrayList<>(seen);
        for (int i = 0; i + 1 < out.size(); i++) {
            DocRead form = out.get(i), next = out.get(i + 1);
            if (form.type() != DocType.REGISTRATION_FORM || next.type() != DocType.BANK_PROOF && next.type() != DocType.OTHER || next.page() <= form.page()) continue;
            if (next.type() == DocType.BANK_PROOF && Stream.of("accountNumber", "ifsc", "bankCode").anyMatch(f -> form.get(f) != null)) continue;
            List<Detail> before = on(look, form, out), after = on(look, next, out);
            boolean confirms = has(after, "declaration") && !has(before, "declaration"), counts = goesOn(before, after);
            if (!confirms && !counts) continue;
            Map<String, String> fields = new LinkedHashMap<>(form.fields());
            next.fields().forEach((k, v) -> {
                if (BANK.contains(k) || k.equals("date")) fields.putIfAbsent(k, v);
            });
            for (String mark : MARKS) if (has(after, mark)) mark(fields, mark, after);
            out.set(i, with(form, form.type(), fields, form.note()));
            out.remove(i + 1);
            List<DocRead> noted = List.copyOf(Orders.add(out, List.of(next)));
            out.clear();
            out.addAll(noted);
            i--;
        }
        return out;
    }

    /** "8. Email" at the end of one page and "9. Bank" at the top of the next one. */
    private static boolean goesOn(List<Detail> before, List<Detail> after) {
        int last = before.stream().mapToInt(BothAnswers::number).max().orElse(0), first = after.stream().mapToInt(BothAnswers::number).filter(n -> n > 0).min().orElse(0);
        return last >= 3 && first == last + 1;
    }

    private static int number(Detail d) {
        Matcher m = NUMBERED.matcher(d.label());
        return m.matches() ? Integer.parseInt(m.group(1)) : 0;
    }

    // ------------------------------------------------------------ gaps and doubts

    /** A value that the first answer left out, although the second one found it in exactly one place. */
    private static void fill(Map<String, String> fields, List<Detail> details) {
        for (String f : COPIED) {
            if (fields.get(f) != null) continue;
            List<String> values = details.stream().filter(d -> f.equals(d.field()) && d.value() != null && d.writing().equals("clear")).map(d -> d.value().strip()).distinct().toList();
            if (values.size() == 1) fields.put(f, tidy(f, values.getFirst(), fields.get("country")));
        }
        if (fields.get("state") == null) details.stream().filter(d -> "state".equals(d.field())).map(d -> India.state(d.value())).filter(java.util.Objects::nonNull).findFirst().ifPresent(s -> fields.put("state", s));
    }

    /**
     * Where both answers differ in a number, the text in the PDF decides. On a picture the check digits only decide between
     * letters and digits that look alike. For a number that decides, any other difference is settled by a third look.
     */
    private static void settle(Map<String, String> fields, List<Detail> details, String text) {
        for (String f : List.of("gstin", "accountNumber", "taxNumber", "pan", "ifsc", "email")) {
            String mine = fields.get(f);
            List<String> values = details.stream().filter(d -> f.equals(d.field()) && d.value() != null).map(d -> tidy(f, d.value(), fields.get("country"))).distinct().toList();
            if (mine == null || values.size() != 1 || same(mine, values.getFirst())) continue;
            String other = values.getFirst();
            if (plain(other).length() < 6 || plain(other).contains(plain(mine)) || plain(mine).contains(plain(other))) continue;
            boolean printed = text.contains(plain(other)) && !text.contains(plain(mine)), alike = !Readings.DECIDING.contains(f) || Readings.same(f, mine, other);
            if (printed || alike && !text.contains(plain(mine)) && !proven(f, mine, fields.get("country")) && proven(f, other, fields.get("country"))) fields.put(f, other);
        }
    }

    private static final Pattern TICKED = Pattern.compile("(?:[☑☒✅]|\\[ ?[xX✓✔] ?])\\s*([^☐☑☒✅\\[]{3,40})"), KIND = Pattern.compile("(?i)private limited|public limited|llp|partnership|propriet");

    /** "☑ Private Limited ☑ Proprietor ☐ LLP" in one line. Where two boxes are ticked, AI often names only the first one. */
    static Look ticked(Look look, List<String> pageTexts) {
        return new Look(look.fileName(), look.details().stream().map(d -> {
            if (!"entityType".equals(d.field()) || d.value() == null || d.page() < 1 || d.page() > pageTexts.size()) return d;
            String both = pageTexts.get(d.page() - 1).lines().map(line -> TICKED.matcher(line).results().map(m -> m.group(1).strip()).filter(k -> KIND.matcher(k).find()).distinct().toList())
                    .filter(kinds -> kinds.size() == 2).map(kinds -> String.join(" + ", kinds)).findFirst().orElse(null);
            return both == null ? d : new Detail(d.page(), d.label(), d.english(), both, d.field(), d.whose(), d.writing(), d.box());
        }).toList(), look.slips(), look.by());
    }

    /** The values, and the list of details without what turned out to be a misreading. */
    record Agreed(List<DocRead> docs, Look look) {}

    /** One question for each of them. More pages with a number in doubt are a case for a person. */
    private static final int PAGES_READ_ALONE = 4;

    /**
     * Beside other papers, AI sometimes sees the number that it expects. A cheque with another account number then seems
     * to fit the form. So a number that decides only counts when two looks agree on it, or when it is printed in the file.
     * Otherwise the page is read once more without the others, and two of the three readings have to be the same. What is
     * still open then is shown to a person.
     *
     * @param look  without any details when the second look failed. Then nothing on a picture is confirmed
     * @param pages how many the file has
     * @param alone reads one page, or gives an empty list when that is not possible
     */
    static Agreed agreed(List<DocRead> docs, Look look, List<String> pageTexts, int pages, IntFunction<List<DocRead>> alone) {
        return agreed(docs, docs, look, pageTexts, pages, alone);
    }

    /**
     * @param before what the first look had by itself. A value that was added from the second one is not confirmed by it,
     *               because it only agrees with itself
     */
    static Agreed agreed(List<DocRead> before, List<DocRead> docs, Look look, List<String> pageTexts, int pages, IntFunction<List<DocRead>> alone) {
        List<DocRead> out = new ArrayList<>();
        List<Detail> details = new ArrayList<>(look.details());
        Map<Integer, List<DocRead>> again = new HashMap<>();
        for (DocRead d : docs) {
            if (unreadable(d)) {
                out.add(d);
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>(d.fields());
            List<String> once = new ArrayList<>();
            // Also what AI calls somebody else's. Another business has a completely different number.
            List<Detail> there = pagesOf(look, d, docs);
            for (String f : Readings.DECIDING) {
                String mine = d.get(f), country = d.get("country");
                if (mine == null) continue;
                List<Detail> said = there.stream().filter(x -> f.equals(x.field()) && x.value() != null && !List.of("crossed out", "unreadable").contains(x.writing())).toList();
                String other = Readings.other(f, mine, said.stream().map(x -> tidy(f, x.value(), country)).toList()), second = null;
                Detail differs = other == null ? null : said.stream().filter(x -> tidy(f, x.value(), country).equals(other)).findFirst().orElseThrow();
                boolean first = printed(pageTexts, d, docs, mine), added = !hadBefore(before, d, docs, f, mine);
                // When both looks had the form beside this paper, it proves nothing that they agree.
                if (!first && differs == null) first = !added && Readings.agrees(f, mine, there) && !(f.equals("accountNumber") && besideTheForm(d, docs, pages));
                if (!first) {
                    int page = differs != null ? differs.page() : added ? pageOf(said, f, mine, d) : d.page();
                    if (again.size() < PAGES_READ_ALONE) again.computeIfAbsent(page, alone::apply);
                    List<String> third = again.getOrDefault(page, List.of()).stream().map(x -> x.get(f)).filter(Objects::nonNull).toList();
                    first = third.stream().anyMatch(v -> Readings.same(f, v, mine));
                    second = said.stream().map(x -> tidy(f, x.value(), country)).filter(v -> !Readings.same(f, v, mine) && third.stream().anyMatch(t -> Readings.same(f, t, v))).findFirst().orElse(null);
                    if (first == (second != null)) {
                        once.add(f);
                        if (differs != null) continue;
                        // Instead of the look that proves nothing, the list says what the third one saw.
                        details.removeAll(there.stream().filter(x -> Readings.agrees(f, mine, List.of(x))).toList());
                        third.stream().filter(v -> !Readings.same(f, v, mine)).findFirst().ifPresent(v -> details.add(new Detail(d.page(), said.isEmpty() ? "Third look" : said.getFirst().label(),
                                said.isEmpty() ? null : said.getFirst().english(), v, f, "VENDOR", "clear", said.isEmpty() ? null : said.getFirst().box())));
                        continue;
                    }
                }
                if (second != null) fields.put(f, second);
                else if (differs != null) details.replaceAll(x -> x == differs ? new Detail(x.page(), x.label(), x.english(), mine, x.field(), x.whose(), x.writing(), x.box()) : x);
            }
            if (!once.isEmpty()) fields.put(Readings.SEEN_ONCE, String.join(",", once));
            // The letters with the private link of the vendor go there. When the third look sees another address or none, nobody gets them.
            String email = d.get("email");
            if (email != null && !hadBefore(before, d, docs, "email", email) && !printed(pageTexts, d, docs, email)) {
                int page = pageOf(there.stream().filter(x -> "email".equals(x.field()) && x.value() != null).toList(), "email", email, d);
                if (again.size() < PAGES_READ_ALONE) again.computeIfAbsent(page, alone::apply);
                List<DocRead> third = again.getOrDefault(page, List.of());
                if (!third.isEmpty() && third.stream().noneMatch(x -> Readings.same("email", x.get("email"), email))) fields.remove("email");
            }
            out.add(with(d, d.type(), fields, d.note()));
        }
        return new Agreed(out, new Look(look.fileName(), details, look.slips(), look.by()));
    }

    /** True when the first look had this value by itself, on one of the pages of this document. */
    private static boolean hadBefore(List<DocRead> before, DocRead d, List<DocRead> docs, String field, String value) {
        return before.stream().anyMatch(x -> x.fileName().equals(d.fileName()) && x.page() >= d.page() && x.page() <= lastPage(d, docs) && Readings.same(field, x.get(field), value));
    }

    /** Where the second look saw this value. */
    private static int pageOf(List<Detail> said, String field, String value, DocRead d) {
        return said.stream().filter(x -> Readings.agrees(field, value, List.of(x))).mapToInt(Detail::page).findFirst().orElse(d.page());
    }

    /** True when the number is in the text of the file, on one of the pages of this document. */
    private static boolean printed(List<String> pageTexts, DocRead d, List<DocRead> all, String value) {
        for (int page = d.page(); page <= Math.min(lastPage(d, all), pageTexts.size()); page++) if (text(pageTexts, page).contains(plain(value))) return true;
        return false;
    }

    /** True for a paper from the bank with the account number of the form, when the second look saw both in one question. */
    private static boolean besideTheForm(DocRead d, List<DocRead> docs, int pages) {
        return d.type() == DocType.BANK_PROOF && docs.stream().anyMatch(x -> x.type() == DocType.REGISTRATION_FORM && Readings.same("accountNumber", x.get("accountNumber"), d.get("accountNumber"))
                && GeminiReader.parts(pages).stream().anyMatch(p -> p[0] <= Math.min(x.page(), d.page()) && Math.max(x.page(), d.page()) <= p[1]));
    }

    /** True when the number has check digits and they fit. */
    private static boolean proven(String field, String value, String country) {
        String c = TaxIds.clean(value);
        return switch (field) {
            case "gstin" -> TaxIds.gstinChecksumOk(c);
            case "accountNumber" -> TaxIds.isIbanShape(c) && TaxIds.isAccountAbroad(c) || Countries.isClabeShape(TaxIds.country(country), c) && Countries.clabeOk(c);
            case "taxNumber" -> Countries.rule(TaxIds.country(country)) != null && Countries.taxNumberOk(TaxIds.country(country), value);
            default -> false;
        };
    }

    // ------------------------------------------------- a letter instead of a form

    /**
     * Some vendors write a letter, an email or a chat message instead of filling in a form. When there is no form among
     * the files, the paper on which the vendor says most about itself is checked like one.
     */
    static List<DocRead> standIn(List<DocRead> docs, List<Look> looks) {
        if (docs.stream().anyMatch(d -> d.type() == DocType.REGISTRATION_FORM)) return docs;
        DocRead best = null;
        long most = 5;
        for (DocRead d : docs) {
            if (d.type() != DocType.OTHER || "unreadable".equals(d.legibility()) || d.get("legalName") == null || d.note() != null && NOT_A_FORM.matcher(d.note()).find()) continue;
            List<Detail> details = details(looks, d, docs);
            boolean sale = details.stream().anyMatch(x -> x.value() != null && List.of("total", "subtotal").contains(String.valueOf(x.field())));
            boolean wantsIn = d.get("accountNumber") != null || d.get("requestType") != null || has(details, "requestType");
            long says = ASKED.stream().filter(f -> d.get(f) != null).count();
            if (sale || !wantsIn || says <= most) continue;
            most = says;
            best = d;
        }
        if (best == null) return docs;
        DocRead found = best;
        List<Detail> details = details(looks, found, docs);
        Map<String, String> fields = new LinkedHashMap<>(found.fields());
        fill(fields, details);
        for (String mark : MARKS) if (fields.get(mark) == null) mark(fields, mark, details);
        DocRead form = with(found, DocType.REGISTRATION_FORM, fields, DocRead.STANDS_IN + (found.note() == null ? "another paper" : found.note()));
        return docs.stream().map(d -> d == found ? form : d).toList();
    }

    // -------------------------------------------------------------------- helpers

    private static List<Detail> details(List<Look> looks, DocRead d, List<DocRead> all) {
        return looks.stream().filter(l -> l.fileName().equals(d.fileName())).findFirst().map(l -> on(l, d, all)).orElse(List.of());
    }

    /** What the second answer says about the vendor on the pages of this document. */
    private static List<Detail> on(Look look, DocRead d, List<DocRead> all) {
        return pagesOf(look, d, all).stream().filter(x -> !List.of("CUSTOMER", "OFFICE_USE", "AUTHORITY").contains(x.whose())).toList();
    }

    private static List<Detail> pagesOf(Look look, DocRead d, List<DocRead> all) {
        return look.details().stream().filter(x -> x.page() >= d.page() && x.page() <= lastPage(d, all)).toList();
    }

    /** A document ends where the next one starts. */
    private static int lastPage(DocRead d, List<DocRead> all) {
        return all.stream().filter(x -> x.fileName().equals(d.fileName()) && x.page() > d.page()).mapToInt(DocRead::page).min().orElse(Integer.MAX_VALUE) - 1;
    }

    private static final Pattern TYPED = Pattern.compile("(?is)typed( (words|letters|text|name))?\\s*:?\\s*(.*)");

    /** Says "typed" for a signature of letters, as the first answer does. */
    private static void mark(Map<String, String> fields, String mark, List<Detail> details) {
        String seen = details.stream().filter(d -> mark.equals(d.field()) && d.value() != null).map(Detail::value).findFirst().orElse(null);
        Matcher typed = TYPED.matcher(seen == null ? "" : seen.strip());
        boolean letters = mark.equals("signed") && typed.matches();
        fields.put(mark, seen == null ? "no" : letters ? "typed" : "yes");
        if (letters) fields.put(TextReader.TYPED, typed.group(3));
    }

    /** Put right in the same way as the first answer: only a letter can stand at the fifth place of a PAN, never a zero. */
    private static String tidy(String field, String value, String country) {
        Map<String, String> one = new HashMap<>();
        one.put("country", country);
        one.put(field, Digits.plain(value.strip()));
        LookAlikes.fix(one);
        return one.get(field);
    }

    private static boolean has(List<Detail> details, String field) {
        return details.stream().anyMatch(d -> field.equals(d.field()) && d.value() != null);
    }

    private static DocRead with(DocRead d, DocType type, Map<String, String> fields, String note) {
        return new DocRead(type, d.fileName(), d.page(), fields, d.legibility(), note, d.readBy());
    }

    private static String text(List<String> pageTexts, int page) {
        return page < 1 || page > pageTexts.size() ? "" : plain(Digits.plain(pageTexts.get(page - 1)));
    }

    private static boolean same(String a, String b) {
        return plain(a).equals(plain(b));
    }

    private static String plain(String s) {
        return s == null ? "" : s.toUpperCase().replaceAll("[^\\p{L}\\p{N}]", "");
    }
}
