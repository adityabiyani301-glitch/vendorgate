package com.vendorgate.docs;

import com.vendorgate.model.Model.Conflict;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.ReadResult;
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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Chooses how to read each file. Text inside the PDF is read directly. AI is used only when a page
 * is a picture, a document is not recognised, or the user asked for a deep read.
 */
@Component
public class DocumentReader {

    /** @param converted true when it was not a PDF, so AI always looks at it: its layout is not one we know */
    public record InputFile(String name, byte[] content, boolean converted) {}

    private static final List<String> CRITICAL = List.of("pan", "gstin", "accountNumber", "ifsc");
    private static final List<String> NUMBERS = List.of("pan", "gstin", "accountNumber", "ifsc", "taxNumber", "bankCode");
    private static final List<String> SEEN_NOT_READ = List.of("signed", "stamped");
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
            return size() > 2000;
        }
    });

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
        ReadResult known = files.size() == 1 ? early.remove(key(files.getFirst(), deepRead)) : null;
        return known != null ? known : readNow(files, deepRead);
    }

    private ReadResult readNow(List<InputFile> files, boolean deepRead) throws IOException {
        List<DocRead> docs = new ArrayList<>();
        List<Conflict> conflicts = new ArrayList<>();
        List<String> notes = new ArrayList<>(), unread = new ArrayList<>();
        Set<String> methods = new LinkedHashSet<>();
        Map<String, List<String>> texts = new LinkedHashMap<>();
        List<Look> looks = new ArrayList<>();
        for (InputFile f : files) {
            TextReader.Result text = TextReader.read(f.name(), f.content());
            notes.addAll(text.notes());
            if (!text.docs().isEmpty()) methods.add(TextReader.READ_BY);
            boolean unknown = text.docs().stream().anyMatch(d -> d.type() == DocType.OTHER);
            // Letters that nobody can see. AI reads text inside a PDF as well, so it gets such a file as pictures.
            List<HiddenText.Page> hidden = f.converted() ? List.of() : HiddenText.find(f.content());
            boolean invisible = hidden.stream().anyMatch(h -> !h.numbers().isEmpty());
            boolean wantsAi = deepRead || invisible || f.converted() || maybeAbroad(text.docs()) || !text.picturePages().isEmpty() || unknown || !text.complete();
            List<DocRead> seen = null;
            // The full list of details is asked for at the same time, so nobody waits longer for it.
            FutureTask<Look> inspecting = wantsAi && ai.available() ? new FutureTask<>(() -> ai.inspect(f.name(), f.content(), text.pages())) : null;
            if (inspecting != null) Thread.startVirtualThread(inspecting);
            if (wantsAi) {
                try {
                    seen = ai.read(f.name(), invisible ? ToPdf.asPictures(f.content()) : f.content());
                    // A backup model may have done the reading.
                    methods.add(seen.isEmpty() ? ai.name() : seen.getFirst().readBy());
                } catch (AiReader.Unavailable e) {
                    notes.add(AI_READING + " was not used for " + f.name() + ": " + e.getMessage() + ".");
                }
            }
            List<String> printed = invisible ? List.of() : text.pageTexts();
            if (seen != null && SecondLook.needed(seen, printed)) {
                try {
                    List<DocRead> second = ai.readAgain(f.name(), invisible ? ToPdf.asPictures(f.content()) : f.content(), seen.getFirst().readBy());
                    if (!second.isEmpty()) methods.add(second.getFirst().readBy());
                    seen = SecondLook.combine(seen, second, printed);
                } catch (AiReader.Unavailable e) {
                    notes.add("No second " + AI_READING + " of " + f.name() + ": " + e.getMessage() + ".");
                }
            }
            if (seen != null && !invisible) seen = withPrintedEmail(seen, f.content());
            if (inspecting != null) {
                try {
                    Look look = inspecting.get();
                    if (!look.details().isEmpty()) {
                        looks.add(look);
                        if (seen != null) seen = BothAnswers.together(withoutCustomer(seen, look), look, printed);
                    }
                } catch (ExecutionException e) {
                    // The checks do not depend on it. It can be asked for again on the page of the case.
                    if (seen != null) notes.add(NOT_LISTED + f.name() + ": " + e.getCause().getMessage() + ".");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (looks.stream().noneMatch(l -> l.fileName().equals(f.name()))) {
                Look printedOnes = Places.look(f.name(), f.content(), text.docs());
                if (printedOnes != null) looks.add(printedOnes);
            }
            if (seen == null) {
                docs.addAll(text.docs());
                Set<Integer> pages = new TreeSet<>(text.picturePages());
                // A layout we do not understand is not the vendor's mistake.
                if (!text.complete()) text.docs().stream().filter(d -> d.type() != DocType.OTHER).forEach(d -> pages.add(d.page()));
                pages.forEach(p -> unread.add("page " + p + " of " + f.name()));
            } else if (text.complete()) {
                List<DocRead> both = merge(text.docs(), seen, conflicts);
                // On our own form it is known where the pen marks have to be. An empty space there is not a signature.
                boolean unsigned = !f.converted() && text.docs().stream().anyMatch(d -> d.type() == DocType.REGISTRATION_FORM && "no".equals(d.get("signed")));
                docs.addAll(unsigned ? both.stream().map(d -> d.type() == DocType.REGISTRATION_FORM ? with(d, "signed", "no") : d).toList() : both);
            } else {
                // Not our own layout, so guessing which text belongs to which label would do harm. AI saw the page.
                docs.addAll(seen);
                text.docs().stream().filter(t -> t.type() != DocType.OTHER && missing(docs, t.type())).forEach(docs::add);
            }
            if (seen != null) texts.put(f.name(), text.pageTexts());
            if (seen != null && !f.converted()) conflicts.addAll(misread(seen, text.pageTexts(), hidden, conflicts));
        }
        for (InputFile f : files) {
            if (!texts.containsKey(f.name()) || !SecondLook.nameNeeded(docs, f.name(), texts.get(f.name()))) continue;
            try {
                List<DocRead> second = ai.readAgain(f.name(), f.content(), firstReader(docs, f.name()));
                if (!second.isEmpty()) methods.add(second.getFirst().readBy());
                List<DocRead> better = SecondLook.combineNames(docs, second, texts.get(f.name()));
                docs.clear();
                docs.addAll(better);
            } catch (AiReader.Unavailable e) {
                notes.add("No second " + AI_READING + " of " + f.name() + ": " + e.getMessage() + ".");
            }
        }
        return new ReadResult(BothAnswers.standIn(docs, looks), conflicts, notes, unread, methods.isEmpty() ? "nobody yet" : String.join(" + ", methods), looks);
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
    static List<DocRead> withPrintedEmail(List<DocRead> seen, byte[] pdf) throws IOException {
        List<DocRead> out = new ArrayList<>();
        for (DocRead d : seen) {
            String email = d.get("email");
            if (email == null || !TaxIds.isEmail(email)) {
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
    static List<DocRead> merge(List<DocRead> text, List<DocRead> seen, List<Conflict> conflicts) {
        List<DocRead> out = new ArrayList<>();
        for (DocRead s : seen) {
            DocRead t = text.stream().filter(d -> d.type() == s.type() && d.type() != DocType.OTHER && d.page() == s.page())
                    .findFirst().orElse(null);
            if (t == null) {
                out.add(s);
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>(s.fields());
            t.fields().forEach((k, v) -> {
                String visible = s.get(k);
                // Two boxes on one line: the text also holds the next label, and AI saw where the value ends.
                boolean more = visible != null && v.length() > visible.length() + 2 && v.contains(visible);
                if (!v.isBlank() && !SEEN_NOT_READ.contains(k) && !more) fields.put(k, v);
            });
            // Either one seeing a stamp is enough: it is optional, and AI sometimes misses a pale one.
            if ("yes".equals(t.get("stamped"))) fields.put("stamped", "yes");
            for (String key : CRITICAL) {
                String hidden = TaxIds.clean(t.get(key)), visible = TaxIds.clean(s.get(key));
                boolean more = hidden != null && visible != null && hidden.length() > visible.length() + 2 && hidden.contains(visible);
                if (hidden != null && visible != null && !hidden.equals(visible) && !more) {
                    conflicts.add(new Conflict(t.type(), key, hidden, visible));
                }
            }
            out.add(new DocRead(t.type(), t.fileName(), t.page(), fields, s.legibility(), s.note(), "PDF text + Gemini"));
        }
        // Never lose a page that had readable text just because the AI skipped it.
        for (DocRead t : text) {
            if (t.type() != DocType.OTHER && out.stream().noneMatch(d -> d.type() == t.type())) out.add(t);
        }
        return out;
    }
}
