package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;
import static com.vendorgate.model.Model.DocType.TAX_DOCUMENT;

import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.docs.Clean;
import com.vendorgate.docs.Marks;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.Names;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.TaxIds;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.awt.image.BufferedImage;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Read-only views for the screens and the PDF report. */
@Component
public class CaseQueries {
    private static final List<String> FIELDS = List.of("requestType", "legalName", "tradeName", "entityType", "address", "state",
            "pan", "gstin", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc", "signed",
            "stamped", "declaration");
    private static final List<String> CODES = List.of("pan", "gstin", "accountNumber", "ifsc", "taxNumber", "bankCode");
    private static final List<String> ONLY_INDIA = List.of("pan", "gstin", "ifsc"), ONLY_ABROAD = List.of("taxNumber", "bankCode"), MARKS = List.of("signed", "stamped", "declaration");

    /** The problems that a run found. Until 1 January 2027 it saved a detail that our record does not have as "null". */
    static final String FINDINGS = "replace(findings::text, '\"null  ->  ', '\"Not recorded  ->  ')";

    /** The country is always there, so a person can set it when a form does not say it. */
    private static List<String> fields(Packet p) {
        return Stream.concat(FIELDS.stream(), Stream.concat(Stream.of("country"), ONLY_ABROAD.stream()))
                .filter(f -> !(p.foreign() ? ONLY_INDIA : ONLY_ABROAD).contains(f)).toList();
    }

    private final JdbcClient db;
    private final JsonMapper json;
    private final CaseService cases;
    private final DbReference reference;
    private final Reminders reminders;
    private final MarkCheck markCheck;
    private final Related related;

    public CaseQueries(JdbcClient db, JsonMapper json, CaseService cases, DbReference reference, Reminders reminders,
                       MarkCheck markCheck, Related related) {
        this.markCheck = markCheck;
        this.related = related;
        this.db = db;
        this.reminders = reminders;
        this.json = json;
        this.cases = cases;
        this.reference = reference;
    }

    /** For a search with ilike. The signs with a special meaning there are searched for like any other. */
    public static String like(String q) {
        String s = q == null ? "" : Clean.text(q.strip(), 100).strip();
        return s.isEmpty() ? null : "%" + s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    /** What holds a case up. A note or a passed check does not. */
    private static final String HELD_UP = "f->>'outcome' in ('VENDOR_ACTION','REVIEW','REJECT')";

    /**
     * @param owner  with REVIEWER, a case that stopped with an error is there as well, because a person has to start it again
     * @param fraud  "any" for every case that is flagged, or the number of one vendor on the fraud list, then also with the cases that a person has cleared
     * @param reason the title of one check, for the cases that its newest run has held up
     */
    public Map<String, Object> list(String status, String owner, String fraud, UUID batch, String reason, String q, int page, int size) {
        String where = " " + """
                where (cast(:status as text) is null or c.status = :status or c.status = 'FAILED' and :status = 'PENDING' and :owner = 'REVIEWER')
                   and (cast(:reason as text) is null or exists (select 1 from (select findings from runs where case_id = c.id order by queued_at desc limit 1) r
                        cross join lateral jsonb_array_elements(r.findings) f where f->>'title' = :reason and """ + " " + HELD_UP + "))\n" + """
                   and (cast(:owner as text) is null or c.owner = :owner)
                   and (cast(:fraud as text) is null or c.fraud_code = :fraud or :fraud = 'any' and c.fraud <> 'CLEARED')
                   and (cast(:batch as uuid) is null or c.batch_id = :batch)
                   and (cast(:q as text) is null or c.vendor_name ilike :q or c.ref ilike :q)""";
        String like = like(q);
        long total = db.sql("select count(*) from cases c" + where).param("status", status, Types.VARCHAR).param("owner", owner, Types.VARCHAR).param("fraud", fraud)
                .param("batch", batch).param("reason", reason, Types.VARCHAR).param("q", like).query(Long.class).single();
        List<Map<String, Object>> rows = db.sql("""
                select c.id, c.ref, c.vendor_name as "vendorName", c.status, c.owner, c.summary, c.batch_id as "batchId", c.sample,
                       c.round, c.decided_by as "decidedBy", c.created_at as "createdAt", c.updated_at as "updatedAt", c.fraud, c.fraud_code as "fraudCode",
                       w.since as "waitingSince", w.sent as "remindersSent", w.reminded_at as "remindedAt", w.arrived as "remindersArrived",
                       (select extract(epoch from (r.finished_at - r.started_at)) from runs r where r.case_id = c.id
                        order by r.queued_at desc limit 1) as "seconds",
                       (select f.file_name from case_files f where f.case_id = c.id order by f.uploaded_at limit 1) as "fileName"
                from (select c.* from cases c""" + where + " order by c.created_at desc, c.ref desc limit :size offset :skip) c " + Reminders.SINCE + " order by c.created_at desc, c.ref desc")
                .param("status", status, Types.VARCHAR).param("owner", owner, Types.VARCHAR).param("fraud", fraud).param("batch", batch).param("reason", reason, Types.VARCHAR).param("q", like)
                .param("size", size).param("skip", (long) page * size).query().listOfRows();
        Map<UUID, Related.Mention> mentions = related.mentions(rows.stream().map(r -> (UUID) r.get("id")).toList());
        rows.forEach(r -> r.put("like", mentions.get((UUID) r.get("id"))));
        return Map.of("total", total, "rows", rows);
    }

    private final ReentrantLock counting = new ReentrantLock();
    private Map<String, Object> stats;
    private long countAgain;

    /**
     * Every open dashboard asks for these every few seconds. With thousands of cases it takes a while to count them, so
     * everybody gets the same numbers for four times as long as that took. With a few hundred cases nobody can notice it.
     */
    public Map<String, Object> stats() {
        counting.lock();
        try {
            long begun = System.nanoTime();
            if (stats == null || begun - countAgain > 0) {
                stats = count();
                countAgain = System.nanoTime() + 4 * (System.nanoTime() - begun);
            }
            return stats;
        } finally {
            counting.unlock();
        }
    }

    @EventListener(DemoData.Reset.class)
    public void forgetStats() {
        counting.lock();
        try {
            stats = null;
        } finally {
            counting.unlock();
        }
    }

    private Map<String, Object> count() {
        Map<String, Object> out = new LinkedHashMap<>(db.sql("""
                select count(*) as "total",
                       count(*) filter (where status = 'APPROVED') as "approved",
                       count(*) filter (where status = 'REJECTED') as "rejected",
                       count(*) filter (where status = 'PENDING' and owner = 'VENDOR') as "waitingVendor",
                       count(*) filter (where status = 'FAILED' or (status = 'PENDING' and owner = 'REVIEWER')) as "waitingReviewer",
                       count(*) filter (where status = 'PROCESSING') as "processing",
                       count(*) filter (where fraud <> 'CLEARED') as "fraud",
                       count(*) filter (where decided_by = 'Rules' and (status in ('APPROVED','REJECTED')
                                        or (status = 'PENDING' and owner = 'VENDOR'))) as "handledAutomatically"
                from cases""").query().singleRow());
        out.put("sorting", db.sql("""
                select count(*) as "files", count(*) filter (where f.seen) as "read" from upload_files f join uploads u on u.id = f.upload_id where u.status = 'SORTING'""")
                .query().singleRow());
        out.put("medianSeconds", db.sql("""
                select percentile_cont(0.5) within group (order by extract(epoch from (finished_at - started_at)))
                from runs where status = 'DONE'""").query(Double.class).optional().orElse(null));
        out.put("reasons", db.sql("""
                select f->>'title' as "title", count(distinct r.case_id) as "count"
                from cases c
                join lateral (select * from runs where case_id = c.id order by queued_at desc limit 1) r on true
                cross join lateral jsonb_array_elements(r.findings) f
                where """ + " " + HELD_UP + " group by 1 order by 2 desc, 1 limit 6").query().listOfRows());
        return out;
    }

    public Map<String, Object> detail(UUID id) {
        var found = db.sql("""
                select c.id, c.ref, c.vendor_name as "vendorName", c.status, c.owner, c.summary, c.decided_by as "decidedBy", c.round,
                       c.batch_id as "batchId", c.deep_read as "deepRead", c.sample, c.created_at as "createdAt", c.updated_at as "updatedAt", c.fraud, c.fraud_code as "fraudCode",
                       w.since as "waitingSince", w.sent as "remindersSent", w.reminded_at as "remindedAt", w.arrived as "remindersArrived"
                from cases c""" + " " + Reminders.SINCE + " where c.id = :id").param("id", id).query().listOfRows();
        if (found.isEmpty()) throw new Problem(404, "This case does not exist");
        Map<String, Object> out = new LinkedHashMap<>(found.getFirst());

        List<Map<String, Object>> runs = new ArrayList<>();
        for (Map<String, Object> row : db.sql("""
                select id, round, trigger, actor, status, decision, owner, error, queued_at as "queuedAt", started_at as "startedAt",
                       finished_at as "finishedAt", read_result::text as "read",""" + " " + FINDINGS + """
                 as "findings" from runs where case_id = :id order by queued_at desc""").param("id", id).query().listOfRows()) {
            Map<String, Object> run = new LinkedHashMap<>(row);
            run.put("findings", json.readTree((String) row.get("findings")));
            JsonNode read = row.get("read") == null ? null : json.readTree((String) row.get("read"));
            // The long list of details has an address of its own. The screen asks for this answer every few seconds.
            if (read instanceof ObjectNode o) o.remove("looks");
            run.put("read", read);
            run.put("stages", db.sql("""
                    select code, title, status, summary, started_at as "startedAt", finished_at as "finishedAt"
                    from run_stages where run_id = :r order by idx""").param("r", row.get("id")).query().listOfRows());
            runs.add(run);
        }
        out.put("runs", runs);
        out.put("files", db.sql("""
                select id, round, file_name as "fileName", size_bytes as "size", pages, uploaded_at as "uploadedAt", original_kind as "originalKind"
                from case_files where case_id = :id order by round, uploaded_at, file_name""").param("id", id).query().listOfRows());
        // For the link to the corrected file. The samples under "Try a sample" have none.
        out.put("sampleVariant", Stream.of(Scenario.values()).filter(s -> s.name().equals(out.get("sample"))).findFirst()
                .flatMap(s -> db.sql("select file_name from case_files where case_id = :id order by round, uploaded_at, file_name limit 1").param("id", id).query(String.class).optional().map(f -> PacketFactory.variant(s, f))).orElse(null));
        List<Map<String, Object>> emails = db.sql("""
                select id, kind, to_address as "to", subject, body, status, detail, created_at as "createdAt", copy_status as "copyStatus",
                       copy_to as "copyTo", copy_sent_at as "copySentAt", copy_next as "copyNext", copy_problem as "copyProblem"
                from emails where case_id = :id order by created_at desc""").param("id", id).query().listOfRows();
        emails.forEach(InboxCopies::hide);
        out.put("emails", emails);
        out.put("reminders", reminders.forCase(id));
        out.put("vendorSeenAt", db.sql("select vendor_seen_at from cases where id = :c").param("c", id).query().singleRow().get("vendor_seen_at"));
        List<Map<String, Object>> audit = db.sql("select id, at, actor, action, detail from audit_log where case_id = :id order by id")
                .param("id", id).query().listOfRows();
        audit.stream().filter(a -> a.get("action").toString().startsWith("EMAIL_COPY_")).forEach(InboxCopies::hide);
        out.put("audit", audit);

        Packet p = cases.packet(id);
        Vendor known = reference.known(p).orElse(null);
        // Once approved, the vendor's record is this submission, so there is nothing older to compare with.
        UUID source = known == null ? null : db.sql("select source_case_id from vendors where id = :v").param("v", known.id())
                .query((rs, i) -> rs.getObject(1, UUID.class)).list().getFirst();
        out.put("onFile", known == null || id.equals(source) ? null : known);
        out.put("comparison", comparison(p, id.equals(source) ? null : known, id));
        out.put("foreign", p.foreign());
        out.put("blurredForm", p.has(REGISTRATION_FORM) && !p.formReadable());
        out.put("missingDocuments", RuleEngine.documentsFor(p).stream()
                .filter(t -> !p.has(t)).map(Enum::name).toList());
        return out;
    }

    /**
     * Reads the original details from the database at this moment and marks every field on the form that is missing or
     * different. Runs when a person clicks the button, so a change made in the database shows up straight away.
     *
     * @param typed a PAN, GSTIN, account or name to look up instead of what the form says; may be null
     */
    public Map<String, Object> original(UUID id, String typed) {
        int round = db.sql("select round from cases where id = :c").param("c", id).query(Integer.class).optional()
                .orElseThrow(() -> new Problem(404, "This case does not exist"));
        Packet p = cases.packet(id);
        String search = typed == null ? "" : Clean.text(typed.strip(), 200).strip();
        var found = search.isEmpty() ? reference.original(p, id) : reference.lookUp(search, id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", found.isPresent());
        out.put("fetchedAt", Instant.now().toString());
        if (found.isEmpty()) return out;
        Vendor v = found.get().vendor();
        List<String> changed = RuleEngine.changedFields(p, v);
        String pan = p.code(REGISTRATION_FORM, "pan");
        List<Map<String, Object>> marks = new ArrayList<>();
        Map<String, Object> fields = new LinkedHashMap<>();
        for (MarkCheck.Compared m : markCheck.compare(id, round, p, v.pan())) {
            String f = m.kind().field;
            boolean there = m.onForm(p);
            String state = !there ? (f.equals("signed") ? "MISSING" : "OPTIONAL") : m.original() == null ? "NOT_RECORDED"
                    : m.form() == null ? "UNCLEAR" : m.same() ? "SAME" : "DIFFERENT";
            Map<String, Object> mark = new LinkedHashMap<>();
            mark.put("label", RuleEngine.label(f));
            mark.put("state", state);
            mark.put("form", there ? picture(m.form()) : null);
            mark.put("original", picture(m.original()));
            mark.put("likeness", m.mark().likeness());
            mark.put("needed", m.mark().needed());
            marks.add(mark);
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("value", m.original() == null ? null : "On file, shown above");
            field.put("state", state);
            fields.put(f, field);
        }
        for (String f : fields(p)) {
            if (fields.containsKey(f)) continue;
            String value = RuleEngine.onFile(v, f), form = p.get(REGISTRATION_FORM, f);
            boolean tick = f.equals("signed") || f.equals("declaration");
            if (tick) value = "yes";
            if (value == null && form == null) continue;
            // The record can also have been found by the bank account or the name.
            boolean different = f.equals("pan") ? pan != null && !pan.equals(v.pan())
                    : f.equals("taxNumber") ? value != null && form != null && !Objects.equals(p.code(REGISTRATION_FORM, f), Countries.taxNumber(p.country(), value)) : changed.contains(f);
            String state = tick ? (p.yes(REGISTRATION_FORM, f) ? "SAME" : "MISSING")
                    : form == null ? "MISSING" : different ? "DIFFERENT" : value == null ? "NOT_RECORDED" : "SAME";
            // A trading name is optional, so leaving it out is not a mistake.
            if (f.equals("tradeName") && form == null) state = "OPTIONAL";
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("value", tick ? "Required" : value);
            field.put("state", state);
            fields.put(f, field);
        }
        out.put("table", found.get().heldIn());
        out.put("matchedBy", found.get().matchedBy());
        out.put("code", v.vendorCode());
        out.put("legalName", v.legalName());
        out.put("fields", fields);
        out.put("marks", marks);
        return out;
    }

    /** The signature and stamp as they look on the form, for the column with the form's details. */
    public Map<String, String> marksOnForm(UUID id) {
        int round = db.sql("select round from cases where id = :c").param("c", id).query(Integer.class).optional()
                .orElseThrow(() -> new Problem(404, "This case does not exist"));
        Packet p = cases.packet(id);
        String pan = reference.original(p, id).map(o -> o.vendor().pan()).orElse(null);
        Map<String, String> out = new LinkedHashMap<>();
        for (MarkCheck.Compared m : markCheck.compare(id, round, p, pan)) {
            if (m.onForm(p) && m.form() != null) out.put(m.kind().field, picture(m.form()));
        }
        return out;
    }

    private static String picture(BufferedImage image) {
        return image == null ? null : "data:image/png;base64," + Base64.getEncoder().encodeToString(Marks.png(image));
    }

    /** One row per field: what the form says, what each document says, and what we already hold. */
    private List<Map<String, Object>> comparison(Packet p, Vendor known, UUID caseId) {
        Map<String, String> overrides = db.sql("select overrides::text from cases where id = :c").param("c", caseId)
                .query(String.class).optional().map(s -> json.readValue(s, new tools.jackson.core.type.TypeReference<Map<String, String>>() {}))
                .orElse(Map.of());
        List<String> changed = known == null ? List.of() : RuleEngine.changedFields(p, known);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean noForm = !p.has(REGISTRATION_FORM), blurred = !noForm && !p.formReadable();
        for (String f : fields(p)) {
            String used = p.get(REGISTRATION_FORM, f), written = p.written(REGISTRATION_FORM, f);
            // On a page that nobody can read, nobody can say that a signature is missing.
            String form = blurred && (MARKS.contains(f) ? "no".equals(written) : Packet.guessed(p.doc(REGISTRATION_FORM))) ? null : written;
            DocType from = p.takenFrom(f);
            List<Map<String, Object>> documents = new ArrayList<>();
            for (DocType t : List.of(GST_CERTIFICATE, PAN_CARD, TAX_DOCUMENT, BANK_PROOF)) {
                String v = p.get(t, f);
                if (v != null && (p.typed(t) || !Packet.guessed(p.doc(t)))) {
                    documents.add(Map.of("type", t.name(), "label", t.label, "value", v, "match", noForm || blurred && form == null || t == from ? "NONE" : same(p, t, f, used, v),
                            "corrected", overrides.containsKey(t.name() + "." + f)));
                }
            }
            for (DocRead d : p.others()) {
                if (d.get(f) == null || MARKS.contains(f) || Packet.guessed(d)) continue;
                // Not a document we accept, so its values are shown but never judged.
                documents.add(Map.of("type", "OTHER", "label", "Page " + d.page() + ", " + RuleEngine.describe(d), "value", d.get(f), "match", "NONE", "corrected", false));
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("field", f);
            row.put("label", RuleEngine.label(f));
            row.put("form", form);
            // Blank on the form, but another document shows it.
            row.put("taken", from == null ? null : Map.of("value", used, "label", from.label));
            row.put("corrected", form != null && overrides.containsKey("REGISTRATION_FORM." + f));
            row.put("documents", documents);
            row.put("onFile", known == null ? null : RuleEngine.onFile(known, f));
            row.put("changed", changed.contains(f));
            rows.add(row);
        }
        return rows;
    }

    private static String same(Packet p, DocType type, String field, String a, String b) {
        // On a bank letter these belong to the bank, so they are shown but not judged.
        if (List.of("contactName", "email", "phone").contains(field)) return "NONE";
        // Every country and language has its own words for these, and no rule depends on them.
        if (p.foreign() && List.of("entityType", "state", "bankName").contains(field)) return "NONE";
        // Leaving out something optional is not a difference.
        if (a == null) return List.of("tradeName", "bankName", "country").contains(field) ? "NONE" : "DIFFERENT";
        if (CODES.contains(field)) return Objects.equals(p.code(REGISTRATION_FORM, field), p.code(type, field)) ? "SAME" : "DIFFERENT";
        if (field.equals("country")) return TaxIds.country(a).equalsIgnoreCase(TaxIds.country(b)) ? "SAME" : "DIFFERENT";
        if (field.equals("address")) return "SAME"; // written too many ways to compare fairly; shown for a person to judge
        return Names.compare(a, b).name();
    }
}
