package com.vendorgate.cases;

import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.BothAnswers;
import com.vendorgate.docs.DocumentReader;
import com.vendorgate.docs.Kept;
import com.vendorgate.docs.Limits;
import com.vendorgate.docs.Places;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sheet;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Every detail of a case with its place on the page, for the tab "All details" and the report. */
@Component
public class Sheets {
    private static final Logger log = LoggerFactory.getLogger(Sheets.class);

    private record StoredFile(UUID id, String fileName, int pages) {}

    /** The contents of the files, one at a time, because all files of a case together can be larger than the memory. */
    private final class Contents {
        private UUID last;
        private byte[] content;

        byte[] of(StoredFile f) {
            if (!f.id().equals(last)) {
                content = null;
                content = db.sql("select content from case_files where id = :f").param("f", f.id()).query(byte[].class).optional()
                        .orElseThrow(() -> new Problem(404, "This file does not exist any more"));
                last = f.id();
            }
            return content;
        }
    }

    /** @param at the last reading, because "in the future" depends on the day */
    private record Reading(UUID run, LocalDate at) {}

    private final JdbcClient db;
    private final JsonMapper json;
    private final CaseService cases;
    private final DbReference reference;
    private final RuleEngine rules;
    private final AiReader ai;
    private final Pipeline pipeline;

    public Sheets(JdbcClient db, JsonMapper json, CaseService cases, DbReference reference, RuleEngine rules, AiReader ai, Pipeline pipeline) {
        this.db = db;
        this.json = json;
        this.cases = cases;
        this.reference = reference;
        this.rules = rules;
        this.ai = ai;
        this.pipeline = pipeline;
    }

    private Reading reading(UUID id) {
        return db.sql("select id as run, cast(queued_at at time zone 'Asia/Kolkata' as date) as at from runs where case_id = :c and read_result is not null order by queued_at desc limit 1")
                .param("c", id).query(Reading.class).optional().orElse(null);
    }

    private List<StoredFile> files(UUID id) {
        return db.sql("select id, file_name, pages from case_files where case_id = :c order by round, uploaded_at, file_name").param("c", id).query(StoredFile.class).list();
    }

    /** The details that nobody asked for are taken from the text of the page where AI did not list them. */
    private static Packet complete(Packet p, List<StoredFile> files, Contents contents) {
        List<Look> looks = new ArrayList<>(p.read.looks());
        for (StoredFile f : files) {
            if (looks.stream().anyMatch(l -> l.fileName().equals(f.fileName())) || p.read.docs().stream().noneMatch(d -> d.fileName().equals(f.fileName()))) continue;
            try {
                Look more = Places.look(f.fileName(), page -> text(f, page, contents), p.read.docs());
                if (more != null) looks.add(more);
            } catch (IOException | Limits.Unreadable | Limits.Busy e) {
                // The usual details are still listed.
            }
        }
        ReadResult r = p.read;
        return p.with(new ReadResult(r.docs(), r.conflicts(), r.notes(), r.unreadPages(), r.method(), looks));
    }

    public Map<String, Object> of(UUID id) {
        var c = db.sql("select ref, status from cases where id = :c").param("c", id).query().listOfRows();
        if (c.isEmpty()) throw new Problem(404, "This case does not exist");
        List<StoredFile> files = files(id);
        Reading last = reading(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("files", files.stream().map(f -> Map.of("id", f.id(), "fileName", f.fileName(), "pages", f.pages())).toList());
        out.put("aiReady", ai.available());
        if (last == null) {
            out.put("ready", false);
            return out;
        }
        Contents contents = new Contents();
        Packet read = cases.packet(id), p = complete(read, files, contents);
        List<Finding> stored = cases.findings(id), all = new ArrayList<>();
        for (Finding f : now(p, last.at())) {
            // The decision was made before this check existed. The person sees it, and can run the case again.
            boolean known = stored.stream().anyMatch(s -> s.code().equals(f.code()));
            all.add(known || f.outcome() == com.vendorgate.model.Model.Outcome.PASS ? f : newer(f, "This check is newer than the decision on this case."));
        }
        stored.stream().filter(f -> f.group() == Group.DATABASE || f.group() == Group.FRAUD).forEach(all::add);
        FraudCheck.added(rules.fraud(p, reference.fraudList(), Map.of()), stored).forEach(f -> all.add(newer(f, "This was found after the decision on this case.")));
        Vendor original = reference.original(p, id).map(o -> o.vendor()).orElse(null);

        Map<Sheet.State, Integer> counts = new EnumMap<>(Sheet.State.class);
        Map<String, Places> texts = new HashMap<>();
        List<Map<String, Object>> docs = new ArrayList<>();
        for (Sheet.Doc d : Sheet.of(p, all, original)) {
            StoredFile file = d.read() == null ? null : files.stream().filter(f -> f.fileName().equals(d.read().fileName())).findFirst().orElse(null);
            int first = d.read() == null ? 0 : Math.max(1, d.read().page()), end = file == null ? 0 : Math.min(file.pages(), Math.max(first, d.lastPage()));
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("key", d.key());
            doc.put("type", d.type().name());
            doc.put("title", d.title());
            doc.put("used", d.used());
            doc.put("missing", d.read() == null);
            doc.put("blurred", d.blurred());
            doc.put("fileId", file == null ? null : file.id());
            doc.put("fileName", d.read() == null ? null : d.read().fileName());
            doc.put("firstPage", first);
            doc.put("lastPage", end);
            doc.put("readBy", d.read() == null ? null : d.read().readBy());
            List<Map<String, Object>> boxes = new ArrayList<>();
            if (d.read() == null && d.boxes().isEmpty() || d.blurred() && d.type() != DocType.OTHER) counts.merge(Sheet.State.MISSING, 1, Integer::sum);
            for (Sheet.Box b : d.boxes()) {
                // On a copy that was replaced, only the fraud list still matters.
                if (d.used() || b.state() == Sheet.State.FRAUD) counts.merge(b.state(), 1, Integer::sum);
                Map<String, Object> box = new LinkedHashMap<>();
                box.put("key", b.key());
                box.put("field", b.field());
                box.put("label", b.label());
                box.put("printed", b.printed());
                box.put("english", b.english());
                box.put("value", b.value());
                box.put("state", b.state().name());
                box.put("notes", b.notes());
                box.put("whose", b.detail() == null ? null : b.detail().whose());
                place(b, d.read(), file, first, end, contents, texts, box);
                boxes.add(box);
            }
            boxes.forEach(b -> b.put("numberBefore", numberBefore(b, boxes)));
            doc.put("boxes", boxes);
            docs.add(doc);
        }
        out.put("ready", true);
        out.put("docs", docs);
        // Which boxes each check is about, so a problem can be shown with its place on the page.
        out.put("findings", all.stream().filter(f -> f.outcome() != com.vendorgate.model.Model.Outcome.PASS)
                .map(f -> Map.of("code", f.code(), "title", f.title(), "keys", Sheet.keys(p, f))).toList());
        out.put("counts", counts);
        out.put("unread", p.read.unreadPages());
        // Files whose list has only what we asked for, because AI did not go through them detail by detail.
        List<String> blurred = files.stream().filter(f -> blurred(p, f)).map(StoredFile::fileName).toList();
        out.put("short", read.read.docs().stream().map(DocRead::fileName).distinct().filter(n -> !blurred.contains(n) && shortList(p, n)).toList());
        return out;
    }

    private static List<DocRead> papersIn(StoredFile f, Packet p) {
        return p.read.docs().stream().filter(d -> d.fileName().equals(f.fileName())).toList();
    }

    /** True when nobody can read this file. AI would list a whole paper all the same, with details that it has made up. */
    private static boolean blurred(Packet p, StoredFile f) {
        return BothAnswers.blurred(papersIn(f, p), f.pages());
    }

    private static Finding newer(Finding f, String remark) {
        return new Finding(f.code(), f.group(), f.outcome(), f.title(), f.explanation() + " (" + remark + ")", f.evidence(), f.vendorMessage(), f.fields());
    }

    /** How much of the width of a page a number beside a box takes. */
    private static final double NUMBER = 0.045;

    /** After a detail there is mostly nothing. When another detail follows at once, its number stands before it. */
    private static boolean numberBefore(Map<String, Object> b, List<Map<String, Object>> all) {
        if (!(b.get("box") instanceof double[] at)) return false;
        boolean after = at[3] + NUMBER <= 1 && free(b, at[3], at[3] + NUMBER, all), before = at[1] - NUMBER >= 0 && free(b, at[1] - NUMBER, at[1], all);
        return !after && (before || at[3] + NUMBER > 1);
    }

    private static boolean free(Map<String, Object> b, double from, double to, List<Map<String, Object>> all) {
        double[] at = (double[]) b.get("box");
        return all.stream().noneMatch(o -> o != b && o.get("box") instanceof double[] x && b.get("page").equals(o.get("page")) && x[0] < at[2] && x[2] > at[0] && x[1] < to && x[3] > from
                // A larger box around this one is not in the way.
                && !(x[1] <= at[1] && x[3] >= at[3]));
    }

    private static boolean shortList(Packet p, String fileName) {
        boolean byAi = p.read.docs().stream().anyMatch(d -> d.fileName().equals(fileName) && !Places.BY_TEXT.equals(d.readBy()));
        return byAi && p.read.looks().stream().noneMatch(l -> l.fileName().equals(fileName) && !Places.BY_TEXT.equals(l.by()));
    }

    private List<Finding> now(Packet p, LocalDate day) {
        List<Finding> out = new ArrayList<>(rules.orders(p));
        out.addAll(rules.completeness(p));
        out.addAll(rules.format(p, day));
        out.addAll(rules.crossCheck(p));
        return out;
    }

    /** Text on the page gives the exact place. Without it, the place that AI saw is used. */
    private static void place(Sheet.Box b, DocRead d, StoredFile file, int first, int last, Contents contents, Map<String, Places> texts, Map<String, Object> out) {
        out.put("page", null);
        out.put("box", null);
        if (d == null || file == null) return;
        Detail seen = b.detail();
        String value = b.field() == null || d.get(b.field()) == null ? b.field() == null ? b.value() : null : d.get(b.field());
        for (int page = first; page <= last; page++) {
            if (seen != null && seen.page() != page) continue;
            String key = file.id() + " " + page;
            // A page that cannot be opened is not tried again for each of its details.
            if (!texts.containsKey(key)) texts.put(key, open(file, page, contents));
            Places text = texts.get(key);
            if (text == null) continue;
            double[] near = seen == null ? null : seen.box(), at;
            if (b.field() == null) at = near == null ? null : text.find(value, near);
            else if (b.field().equals("signed") || b.field().equals("stamped")) at = d.type() == DocType.REGISTRATION_FORM ? text.mark(b.field()) : null;
            else if (b.field().equals("declaration")) at = text.declaration();
            else {
                at = text.find(d.type(), b.field(), value, near);
                // Corrected by a person, or written differently than it was read: the place beside the label.
                if (at == null && near == null) at = text.find(d.type(), b.field(), null, null);
            }
            if (at != null) {
                out.put("page", page);
                out.put("box", at);
                return;
            }
        }
        if (seen != null) {
            out.put("page", seen.page());
            out.put("box", seen.box());
        }
    }

    /** The letters on a page with their places. The next person who opens the case gets them at once. */
    private static Places text(StoredFile file, int page, Contents contents) throws IOException {
        return Kept.of(file.id(), page, "text", Places::size, () -> Places.of(contents.of(file), page));
    }

    private static Places open(StoredFile file, int page, Contents contents) {
        try {
            return text(file, page, contents);
        } catch (IOException | Limits.Unreadable | Limits.Busy e) {
            return null;
        }
    }

    private final Map<UUID, Integer> triedAgain = new ConcurrentHashMap<>();
    /** For so long after a run, the missing details are asked for again. */
    private static final Duration LATE = Duration.ofHours(2);
    /** The last run when it turned out that there is nothing to find until the next one. */
    private volatile Instant nothingLeft;

    /**
     * Google is sometimes too busy for the list of details. Then it is asked for again, up to three times. When that
     * list shows something the decision did not know about, a case that is still open is checked once more. A closed one
     * stays closed, but nobody on the fraud list goes unnoticed.
     */
    @Scheduled(initialDelay = 60, fixedDelay = 60, timeUnit = TimeUnit.SECONDS)
    public void catchUp() {
        catchUp(Instant.now());
    }

    void catchUp(Instant now) {
        // Later there is nothing left to find. A free online database only goes to sleep when nobody asks it anything.
        Instant last = pipeline.lastFinished();
        if (!ai.available() || now.isAfter(last.plus(LATE)) || last.equals(nothingLeft)) return;
        // After a start it does not know when the last run was. That can be days ago.
        if (!db.sql("select exists (select 1 from runs where finished_at > now() - make_interval(secs => :late))").param("late", LATE.toSeconds()).query(Boolean.class).single()) {
            nothingLeft = last;
            return;
        }
        record Late(UUID run, UUID caseId) {}
        db.sql("""
                select r.id as run, r.case_id from runs r join cases c on c.id = r.case_id
                where r.status = 'DONE' and r.finished_at between now() - make_interval(secs => :late) and now() - interval '1 minute' and c.status in ('PENDING', 'APPROVED', 'REJECTED')
                  and r.id = (select id from runs where case_id = c.id order by queued_at desc limit 1)
                  and exists (select 1 from jsonb_array_elements_text(r.read_result -> 'notes') n where n like :note)
                order by r.finished_at""").param("late", LATE.toSeconds()).param("note", DocumentReader.NOT_LISTED + "%").query(Late.class).list().stream()
                .filter(l -> triedAgain.getOrDefault(l.run(), 0) < 3).limit(5).forEach(l -> {
            triedAgain.merge(l.run(), 1, Integer::sum);
            try {
                look(l.caseId());
                checkAgain(l.caseId());
            } catch (Problem e) {
                log.info("The details of case {} could not be listed yet: {}", l.caseId(), e.getMessage());
            }
        });
    }

    void checkAgain(UUID id) {
        Packet p = cases.packet(id);
        List<Finding> before = cases.findings(id), after = RuleEngine.stops(now(p, reading(id).at())), fraud = FraudCheck.added(rules.fraud(p, reference.fraudList(), Map.of()), before);
        List<String> known = before.stream().map(f -> f.code() + f.title()).toList();
        List<String> news = Stream.concat(fraud.stream(), after.stream().filter(f -> !known.contains(f.code() + f.title()))).map(Finding::title).toList();
        // The case may only be waiting for the second look at its numbers.
        boolean confirmed = onlyOnce(before) && !onlyOnce(after);
        if (news.isEmpty() && !confirmed) return;
        UUID run = pipeline.whileDeciding(() -> {
            var c = db.sql("select status, (select round from runs where case_id = c.id order by queued_at desc limit 1) as round from cases c where id = :c for update").param("c", id).query().singleRow();
            if (!fraud.isEmpty() && List.of("APPROVED", "REJECTED").contains(c.get("status"))) pipeline.flag(id, fraud);
            if (!"PENDING".equals(c.get("status"))) return null;
            pipeline.audit(id, "System", "RUN_AGAIN", news.isEmpty() ? "A second look has now confirmed the numbers" : "The list of every detail shows something new: " + String.join(", ", news));
            return pipeline.createRun(id, (Integer) c.get("round"), "RERUN", "System");
        });
        if (run != null) pipeline.submit(run);
    }

    private static boolean onlyOnce(List<Finding> all) {
        return all.stream().anyMatch(f -> f.code().equals(Readings.UNCONFIRMED));
    }

    /** Lets AI list every detail of the files where that has not happened yet, such as those of older cases. */
    public int look(UUID id) {
        Reading last = reading(id);
        if (last == null) throw new Problem(409, "This case is still being processed. Try again in a moment");
        Packet p = cases.packet(id);
        List<StoredFile> todo = files(id).stream().filter(f -> p.read.looks().stream().noneMatch(l -> l.fileName().equals(f.fileName()) && !Places.BY_TEXT.equals(l.by()))).toList();
        if (todo.isEmpty()) return 0;
        List<StoredFile> clear = todo.stream().filter(f -> !blurred(p, f)).toList();
        if (clear.isEmpty()) throw new Problem(409, "These pages are too blurred or noisy to read, so there is nothing to list. The vendor has to send a better copy");
        List<Look> found = new ArrayList<>();
        String problem = null;
        try (var pool = Executors.newFixedThreadPool(Limits.filesAtOnce(3))) {
            List<Future<Look>> asked = clear.stream().map(f -> pool.submit(() -> BothAnswers.readable(ai.inspect(f.fileName(), new Contents().of(f), f.pages()), papersIn(f, p)))).toList();
            for (Future<Look> one : asked) {
                try {
                    if (!one.get().details().isEmpty()) found.add(one.get());
                } catch (ExecutionException e) {
                    problem = e.getCause().getMessage();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (found.isEmpty()) throw new Problem(503, problem == null ? "AI found nothing on these pages" : "AI could not read the details: " + problem);
        List<String> names = found.stream().map(Look::fileName).toList();
        pipeline.whileDeciding(() -> {
            // Read again under the lock, because the same button may have been pressed twice.
            List<Look> looks = new ArrayList<>(json.readValue(db.sql("select read_result::text from runs where id = :r").param("r", last.run()).query(String.class).single(), ReadResult.class).looks());
            looks.removeIf(l -> names.contains(l.fileName()));
            looks.addAll(found);
            List<String> notes = json.readValue(db.sql("select read_result::text from runs where id = :r").param("r", last.run()).query(String.class).single(), ReadResult.class).notes().stream()
                    .filter(n -> names.stream().noneMatch(f -> n.startsWith(DocumentReader.NOT_LISTED + f))).toList();
            db.sql("update runs set read_result = jsonb_set(jsonb_set(read_result, '{looks}', cast(:l as jsonb)), '{notes}', cast(:n as jsonb)) where id = :r")
                    .param("l", json.writeValueAsString(looks)).param("n", json.writeValueAsString(notes)).param("r", last.run()).update();
            pipeline.audit(id, "System", "DETAILS_LISTED", names.stream().collect(Collectors.joining(", ")));
            return null;
        });
        return found.size();
    }
}
