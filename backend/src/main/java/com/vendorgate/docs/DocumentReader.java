package com.vendorgate.docs;

import com.vendorgate.model.Model.Conflict;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.TaxIds;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Chooses how to read each file. Text inside the PDF is read directly. AI is used only when a page
 * is a picture, a document is not recognised, or the user asked for a deep read.
 */
@Component
public class DocumentReader {

    /**
     * @param source    gives the contents. They are only fetched when it is this file's turn
     * @param converted true when it was not a PDF, so AI always looks at it: its layout is not one we know
     * @param typed     true when a person has already typed in what is on it, so nobody has to be asked for that again
     */
    public record InputFile(String name, Supplier<byte[]> source, boolean converted, boolean typed) {
        public InputFile(String name, byte[] content, boolean converted) {
            this(name, () -> content, converted, false);
        }

        byte[] content() {
            return source.get();
        }

        InputFile loaded() {
            byte[] content = content();
            return new InputFile(name, () -> content, converted, typed);
        }
    }

    private static final List<String> CRITICAL = List.of("pan", "gstin", "accountNumber", "ifsc");
    private static final List<String> NUMBERS = List.of("pan", "gstin", "accountNumber", "ifsc", "taxNumber", "bankCode");
    private static final List<String> SEEN_NOT_READ = List.of("signed", "stamped", TextReader.TYPED);
    private static final String AI_READING = "AI reading";
    /** Starts the note about a file whose list of details is not there yet. */
    public static final String NOT_LISTED = "Not every detail was listed for ";

    private final AiReader ai;

    public DocumentReader(AiReader ai) {
        this.ai = ai;
    }

    /** Readings made while sorting files by vendor. Each one is used once, by the case that gets the file. */
    private final Map<String, ReadResult> early = Collections.synchronizedMap(new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, ReadResult> eldest) {
            return size() > EARLY;
        }
    });
    /** One of them takes about 50 KB. A reading that is not kept is simply made again, with the saved answers of the AI. */
    private static final long EARLY = Math.clamp(Runtime.getRuntime().maxMemory() >> 20, 100, 2000);

    private static String key(InputFile f, boolean deepRead) {
        return Hashes.sha256(f.content()) + f.converted() + deepRead + f.name();
    }

    /** Reads one file before it is known which case it belongs to. */
    public ReadResult readEarly(InputFile f, boolean deepRead) throws IOException {
        ReadResult r = readNow(List.of(f), deepRead);
        // Without AI the case tries once more.
        if (r.notes().stream().noneMatch(n -> n.contains(AI_READING))) early.put(key(f, deepRead), r);
        return r;
    }

    public ReadResult read(List<InputFile> files, boolean deepRead) throws IOException {
        ReadResult known = files.size() == 1 && !early.isEmpty() ? early.remove(key(files.getFirst(), deepRead)) : null;
        return known != null ? known : readNow(files, deepRead);
    }

    /** What is known so far about the files of one case. */
    private static final class Found {
        final List<DocRead> docs = new ArrayList<>();
        final List<Conflict> conflicts = new ArrayList<>();
        final List<String> notes = new ArrayList<>(), unread = new ArrayList<>();
        final Set<String> methods = new LinkedHashSet<>();
        final Map<String, List<String>> texts = new LinkedHashMap<>();
        final List<Look> looks = new ArrayList<>();

        void add(String fileName, String field, Map<Integer, List<String>> found) {
            if (found.isEmpty()) return;
            List<DocRead> more = Orders.add(docs, fileName, field, found, TextReader.READ_BY);
            docs.clear();
            docs.addAll(more);
        }
    }

    private ReadResult readNow(List<InputFile> files, boolean deepRead) throws IOException {
        Found all = new Found();
        for (InputFile f : files) {
            int until = all.unread.size();
            try {
                readOne(f.loaded(), deepRead, all);
            } catch (Limits.Unreadable e) {
                all.unread.add("all of " + f.name() + ", which " + e.is);
            }
            if (f.typed()) all.unread.subList(until, all.unread.size()).clear();
        }
        for (InputFile f : files) {
            if (!all.texts.containsKey(f.name()) || !SecondLook.nameNeeded(all.docs, f.name(), all.texts.get(f.name()))) continue;
            try {
                List<DocRead> second = onRealPages(ai.readAgain(f.name(), f.content(), firstReader(all.docs, f.name())), all.texts.get(f.name()).size());
                if (!second.isEmpty()) all.methods.add(second.getFirst().readBy());
                List<DocRead> better = SecondLook.combineNames(all.docs, second, all.texts.get(f.name()));
                all.docs.clear();
                all.docs.addAll(better);
            } catch (AiReader.Unavailable | Limits.Unreadable e) {
                all.notes.add("No second " + AI_READING + " of " + f.name() + ": " + e.getMessage() + ".");
            }
        }
        if (all.methods.stream().anyMatch(m -> m.contains(SavedReadings.SAVED))) all.notes.addFirst(SavedReadings.NOTE);
        return new ReadResult(BothAnswers.standIn(all.docs, all.looks), all.conflicts, all.notes, all.unread, all.methods.isEmpty() ? "nobody yet" : String.join(" + ", all.methods), all.looks);
    }

    private void readOne(InputFile f, boolean deepRead, Found all) throws IOException {
        TextReader.Result text = TextReader.read(f.name(), f.content());
        // Letters that nobody can see, and on our own form also letters that look like others.
        Set<Integer> byText = new TreeSet<>(), doubted = new TreeSet<>();
        if (text.complete()) text.docs().stream().filter(d -> d.type() != DocType.OTHER).forEach(d -> byText.add(d.page()));
        List<HiddenText.Page> hidden = f.converted() ? List.of() : HiddenText.find(f.content(), byText);
        for (int i = 0; i < hidden.size(); i++) if (hidden.get(i).matters()) doubted.add(i + 1);
        boolean invisible = !doubted.isEmpty();
        all.notes.addAll(text.notes());
        if (!text.docs().isEmpty()) all.methods.add(TextReader.READ_BY);
        boolean unknown = text.docs().stream().anyMatch(d -> d.type() == DocType.OTHER);
        boolean wantsAi = deepRead || invisible || f.converted() || maybeAbroad(text.docs()) || !text.picturePages().isEmpty() || unknown || !text.complete();
        List<DocRead> seen = null;
        // The full list of details is asked for at the same time, so nobody waits longer for it.
        int pageCount = text.pages();
        CompletableFuture<Void> notNeeded = new CompletableFuture<>();
        FutureTask<Look> inspecting = wantsAi && (ai.available() || ai.knows(f.content())) ? new FutureTask<>(() -> ai.inspect(f.name(), f.content(), pageCount, notNeeded)) : null;
        if (inspecting != null) Thread.startVirtualThread(inspecting);
        if (wantsAi) {
            try {
                // Before anybody else looks. Another model could make up what this one could not read.
                seen = onRealPages(ai.read(f.name(), f.content()), pageCount).stream().map(BothAnswers::judged).toList();
                // A backup model may have done the reading.
                all.methods.add(seen.isEmpty() ? ai.name() : seen.getFirst().readBy());
            } catch (AiReader.Unavailable e) {
                all.notes.add(AI_READING + " was not used for " + f.name() + ": " + e.getMessage() + ".");
            }
        }
        List<String> printed = invisible ? List.of() : text.pageTexts();
        if (seen != null && SecondLook.needed(seen, printed)) {
            try {
                List<DocRead> second = onRealPages(ai.readAgain(f.name(), f.content(), seen.getFirst().readBy()), pageCount);
                if (!second.isEmpty()) all.methods.add(second.getFirst().readBy());
                seen = SecondLook.combine(seen, second, printed);
            } catch (AiReader.Unavailable e) {
                all.notes.add("No second " + AI_READING + " of " + f.name() + ": " + e.getMessage() + ".");
            }
        }
        // Not on a page where something is hidden, because that could be the hyphen.
        if (seen != null && !invisible) seen = withPrintedEmail(seen, f.content(), p -> p > hidden.size() || hidden.get(p - 1).runs().isEmpty());
        boolean blurred = seen != null && BothAnswers.blurred(seen, pageCount);
        if (blurred) notNeeded.complete(null);
        if (inspecting != null && !blurred) {
            Look look = new Look(f.name(), List.of(), List.of(), ai.name());
            boolean answered = false;
            try {
                look = inspecting.get();
                answered = true;
            } catch (ExecutionException e) {
                // It is asked for again a minute later. Until then nobody has confirmed the numbers of a scan.
                if (seen != null) all.notes.add(NOT_LISTED + f.name() + ": " + e.getCause().getMessage() + ".");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (seen != null) look = BothAnswers.readable(look, seen);
            boolean listed = !look.details().isEmpty(), ready = answered;
            if (seen != null) {
                look = BothAnswers.ticked(Readings.owned(look, seen), printed);
                BothAnswers.Agreed both = BothAnswers.agreed(seen, BothAnswers.together(withoutCustomer(seen, look), look, printed), look, printed, pageCount, p -> ready ? alone(f, p, all.notes) : List.of());
                seen = both.docs();
                look = both.look();
            }
            // Our own form was read without AI, so what AI misread on it is not a second reading.
            if (listed && text.complete()) look = BothAnswers.agreed(text.docs().stream().filter(d -> !doubted.contains(d.page())).toList(), look, text.pageTexts(), pageCount, p -> List.of()).look();
            if (listed) all.looks.add(look);
        }
        if (all.looks.stream().noneMatch(l -> l.fileName().equals(f.name()))) {
            Look printedOnes = Places.look(f.name(), f.content(), text.docs().stream().filter(d -> !doubted.contains(d.page())).toList());
            if (printedOnes != null) all.looks.add(printedOnes);
        }
        if (seen == null) {
            // What is stored on a page in doubt is not what a person sees there.
            text.docs().stream().filter(d -> !doubted.contains(d.page())).forEach(all.docs::add);
            Set<Integer> pages = new TreeSet<>(text.picturePages());
            // A layout we do not understand is not the vendor's mistake.
            if (!text.complete()) text.docs().stream().filter(d -> d.type() != DocType.OTHER).forEach(d -> pages.add(d.page()));
            pages.stream().filter(p -> !doubted.contains(p)).forEach(p -> all.unread.add("page " + p + " of " + f.name()));
            doubted.forEach(p -> all.unread.add("page " + p + " of " + f.name() + hidden.get(p - 1).why()));
        } else if (text.complete()) {
            List<DocRead> both = merge(text.docs(), seen, doubted, all.conflicts);
            // AI did not find on the page what is stored there, so a person has to look.
            text.docs().stream().filter(t -> t.type() != DocType.OTHER && doubted.contains(t.page()) && missing(both, t.type()))
                    .forEach(t -> all.unread.add("page " + t.page() + " of " + f.name() + HiddenText.NOT_THERE));
            // On our own form it is known where the pen marks have to be. An empty space there is not a signature, and typed letters are none either.
            DocRead unsigned = f.converted() ? null : text.docs().stream().filter(d -> d.type() == DocType.REGISTRATION_FORM && !"yes".equals(d.get("signed"))).findFirst().orElse(null);
            all.docs.addAll(unsigned == null ? both : both.stream().map(d -> d.type() == DocType.REGISTRATION_FORM ? signedLike(d, unsigned) : d).toList());
        } else {
            // Not our own layout, so guessing which text belongs to which label would do harm. AI saw the page.
            all.docs.addAll(seen);
            text.docs().stream().filter(t -> t.type() != DocType.OTHER && !doubted.contains(t.page()) && missing(all.docs, t.type())).forEach(all.docs::add);
        }
        Map<Integer, List<String>> orders = new LinkedHashMap<>(), words = new LinkedHashMap<>();
        for (int i = 0; i < pageCount; i++) {
            String order = Orders.in(text.pageTexts().get(i));
            // White letters over other ones are mixed with them on the page, but not in the file.
            if (order == null) order = Orders.in(text.written().get(i));
            if (order != null) orders.put(i + 1, List.of(order));
            if (i < hidden.size() && !hidden.get(i).words().isEmpty()) words.put(i + 1, hidden.get(i).words());
        }
        all.add(f.name(), Orders.FIELD, orders);
        all.add(f.name(), HiddenText.FIELD, words);
        if (seen != null) all.texts.put(f.name(), text.pageTexts());
        if (seen != null && !f.converted()) all.conflicts.addAll(misread(seen, text.pageTexts(), hidden, all.conflicts));
    }

    /** Without it the number stays open, and then a person is asked. */
    private List<DocRead> alone(InputFile f, int page, List<String> notes) {
        try {
            return ai.readAlone(f.name(), f.content(), page);
        } catch (AiReader.Unavailable e) {
            notes.add("No third " + AI_READING + " of page " + page + " of " + f.name() + ": " + e.getMessage() + ".");
            return List.of();
        }
    }

    /** The signature as the other reading has it. */
    private static DocRead signedLike(DocRead d, DocRead other) {
        DocRead out = with(d, "signed", other.get("signed"));
        return other.get(TextReader.TYPED) == null ? out : with(out, TextReader.TYPED, other.get(TextReader.TYPED));
    }

    /** AI sometimes miscounts. A document is always on a page that exists. */
    private static List<DocRead> onRealPages(List<DocRead> seen, int pages) {
        return seen.stream().map(d -> d.page() >= 1 && d.page() <= pages ? d
                : new DocRead(d.type(), d.fileName(), Math.clamp(d.page(), 1, Math.max(1, pages)), d.fields(), d.legibility(), d.note(), d.readBy())).toList();
    }

    private static final List<String> ABOUT_SOMEBODY = List.of("legalName", "tradeName", "address", "contactName", "email", "phone", "taxNumber", "pan", "gstin");

    /**
     * On an invoice the buyer's name, address and phone number are easily taken for the vendor's. The detailed look says
     * who each of them belongs to.
     */
    static List<DocRead> withoutCustomer(List<DocRead> seen, Look look) {
        return seen.stream().map(d -> {
            if (d.type() != DocType.OTHER) return d;
            Map<String, String> fields = new LinkedHashMap<>(d.fields());
            for (String f : ABOUT_SOMEBODY) {
                String v = plain(d.get(f));
                if (v.length() >= 3 && shown(look, d.page(), v, true) && !shown(look, d.page(), v, false)) fields.remove(f);
            }
            if (d.get("state") != null && word(look, d.page(), d.get("state"), true) && !word(look, d.page(), d.get("state"), false)) fields.remove("state");
            return fields.size() == d.fields().size() ? d : new DocRead(d.type(), d.fileName(), d.page(), fields, d.legibility(), d.note(), d.readBy());
        }).toList();
    }

    private static boolean shown(Look look, int page, String value, boolean customer) {
        return look.details().stream().anyMatch(x -> x.page() == page && x.whose().equals("CUSTOMER") == customer && plain(x.value()).contains(value));
    }

    /** For short ones such as "ND", which are part of many words. */
    private static boolean word(Look look, int page, String value, boolean customer) {
        Pattern p = Pattern.compile("(?i)(?<![\\p{L}\\p{N}])" + Pattern.quote(value) + "(?![\\p{L}\\p{N}])");
        return look.details().stream().anyMatch(x -> x.page() == page && x.whose().equals("CUSTOMER") == customer && x.value() != null && p.matcher(x.value()).find());
    }

    private static String plain(String s) {
        return s == null ? "" : s.toLowerCase().replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String firstReader(List<DocRead> docs, String fileName) {
        return docs.stream().filter(d -> d.fileName().equals(fileName)).map(DocRead::readBy).filter(r -> r != null && !r.equals(TextReader.READ_BY)).findFirst().orElse("");
    }

    private static DocRead with(DocRead d, String field, String value) {
        Map<String, String> fields = new LinkedHashMap<>(d.fields());
        fields.put(field, value);
        return new DocRead(d.type(), d.fileName(), d.page(), fields, d.legibility(), d.note(), d.readBy());
    }

    /**
     * An address that runs over two lines often loses its hyphen: "contact@print-" and "shop.example". The hyphen
     * matters, because look-alike addresses are a common trick, so it is taken from the text inside the PDF.
     */
    static List<DocRead> withPrintedEmail(List<DocRead> seen, byte[] pdf, IntPredicate open) throws IOException {
        List<DocRead> out = new ArrayList<>();
        for (DocRead d : seen) {
            String email = d.get("email");
            if (email == null || !TaxIds.isEmail(email) || !open.test(d.page())) {
                out.add(d);
                continue;
            }
            String text = TextReader.inDrawingOrder(pdf, d.page()).replaceAll("\\s+", "");
            StringBuilder letters = new StringBuilder("(?i)");
            for (char c : email.replace("-", "").toCharArray()) letters.append(letters.length() == 4 ? "" : "-?").append(Pattern.quote(String.valueOf(c)));
            Matcher m = Pattern.compile(letters.toString()).matcher(text);
            out.add(!text.toLowerCase().contains(email.toLowerCase()) && m.find() ? with(d, "email", m.group()) : d);
        }
        return out;
    }

    private static boolean missing(List<DocRead> docs, DocType type) {
        return docs.stream().noneMatch(d -> d.type() == type);
    }

    /**
     * Numbers that differ from the text on the same pages in one or two characters: AI misread them, or someone changed
     * what is printed. A number that is nowhere in the text is on a picture, which is normal.
     */
    static List<Conflict> misread(List<DocRead> seen, List<String> pageTexts, List<HiddenText.Page> hidden, List<Conflict> known) {
        List<Conflict> out = new ArrayList<>();
        for (DocRead d : seen) {
            // A document ends where the next one starts.
            int from = Math.clamp(d.page(), 1, pageTexts.size());
            int to = seen.stream().mapToInt(DocRead::page).filter(p -> p > d.page() && p <= pageTexts.size()).min().orElse(pageTexts.size() + 1);
            String inside = Digits.plain(String.join("", pageTexts.subList(from - 1, Math.max(from, to - 1)))).toUpperCase().replaceAll("[^\\p{L}\\p{N}]", "");
            Map<String, String> numbers = new LinkedHashMap<>();
            for (String key : NUMBERS) {
                String v = d.get(key) == null ? "" : d.get(key).toUpperCase().replaceAll("[^\\p{L}\\p{N}]", "");
                if (v.length() >= 6 && known.stream().noneMatch(c -> c.type() == d.type() && c.field().equals(key))) numbers.put(key, v);
            }
            Map<String, String> found = new LinkedHashMap<>();
            numbers.forEach((key, v) -> {
                String near = v.length() < 8 || inside.contains(v) ? null : near(v, inside);
                if (near != null) found.put(key, near);
            });
            for (HiddenText.Page h : hidden.subList(Math.min(from - 1, hidden.size()), Math.min(Math.max(from, to - 1), hidden.size()))) {
                for (String run : h.numbers()) {
                    // The number it stood for is the one it looks most like.
                    String key = numbers.keySet().stream().min(Comparator.comparingInt((String k) -> difference(numbers.get(k), run))).orElse(null);
                    if (key == null || run.contains(numbers.get(key))) continue;
                    // Behind a scan there may be rough searchable text, so there only a small difference counts.
                    if (!h.mostly()) found.putIfAbsent(key, run);
                    else if (near(numbers.get(key), run) != null) found.putIfAbsent(key, near(numbers.get(key), run));
                }
            }
            found.forEach((key, other) -> out.add(new Conflict(d.type(), key, other, numbers.get(key))));
        }
        return out;
    }

    /** A piece of the text that differs in one or two characters, or null. */
    private static String near(String v, String text) {
        for (int at = 0; at + v.length() <= text.length(); at++) {
            int different = 0;
            for (int i = 0; i < v.length() && different < 3; i++) if (text.charAt(at + i) != v.charAt(i)) different++;
            if (different > 0 && different < 3) return text.substring(at, at + v.length());
        }
        return null;
    }

    private static int difference(String a, String b) {
        int n = Math.abs(a.length() - b.length());
        for (int i = 0; i < Math.min(a.length(), b.length()); i++) if (a.charAt(i) != b.charAt(i)) n++;
        return n;
    }

    /** A form without PAN, GSTIN and an Indian state. AI can tell which country it is from. */
    private static boolean maybeAbroad(List<DocRead> docs) {
        return docs.stream().anyMatch(d -> d.type() == DocType.REGISTRATION_FORM && d.get("pan") == null && d.get("gstin") == null
                && d.get("state") != null && TaxIds.STATES.values().stream().noneMatch(d.get("state")::equalsIgnoreCase));
    }

    /** Printed text wins over AI for exact values. AI wins for things you can only see, such as signatures. */
    static List<DocRead> merge(List<DocRead> text, List<DocRead> seen, Set<Integer> doubted, List<Conflict> conflicts) {
        List<DocRead> out = new ArrayList<>();
        for (DocRead s : seen) {
            DocRead t = text.stream().filter(d -> d.type() == s.type() && d.type() != DocType.OTHER && d.page() == s.page())
                    .findFirst().orElse(null);
            if (t == null) {
                out.add(s);
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>(s.fields());
            // What counts is what a person sees on the page.
            boolean trusted = !doubted.contains(t.page());
            if (trusted) t.fields().forEach((k, v) -> {
                String visible = s.get(k);
                // Two boxes on one line: the text also holds the next label, and AI saw where the value ends.
                boolean more = visible != null && v.length() > visible.length() + 2 && v.contains(visible);
                if (!v.isBlank() && !SEEN_NOT_READ.contains(k) && !more) fields.put(k, v);
            });
            // The text in the file is as good as a second look.
            if (trusted) fields.remove(Readings.SEEN_ONCE);
            // Either one seeing a stamp is enough: it is optional, and AI sometimes misses a pale one.
            if ("yes".equals(t.get("stamped"))) fields.put("stamped", "yes");
            for (String key : CRITICAL) {
                String hidden = TaxIds.clean(t.get(key)), visible = TaxIds.clean(s.get(key));
                boolean more = hidden != null && visible != null && hidden.length() > visible.length() + 2 && hidden.contains(visible);
                if (hidden != null && visible != null && !hidden.equals(visible) && !more) {
                    conflicts.add(new Conflict(t.type(), key, hidden, visible));
                }
            }
            out.add(new DocRead(t.type(), t.fileName(), t.page(), fields, s.legibility(), s.note(), trusted ? "PDF text + Gemini" : s.readBy()));
        }
        // Never lose a page that had readable text just because the AI skipped it.
        for (DocRead t : text) {
            if (t.type() != DocType.OTHER && !doubted.contains(t.page()) && out.stream().noneMatch(d -> d.type() == t.type())) out.add(t);
        }
        return out;
    }
}
