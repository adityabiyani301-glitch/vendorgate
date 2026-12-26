package com.vendorgate.cases;


import com.vendorgate.config.AppProperties;
import com.vendorgate.docs.DocumentReader;
import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sorter;
import jakarta.annotation.PreDestroy;
import java.security.SecureRandom;
import java.time.Year;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Runs a submission through every stage and saves each step as it happens, so the screen can follow along. */
@Service
public class Pipeline {
    private static final Logger log = LoggerFactory.getLogger(Pipeline.class);

    private static final long STEP_PAUSE_MILLIS = 650;
    /** Form, GST certificate, PAN and bank proof. */
    private static final int ONE_VENDORS_FILES = 4;

    static final String[][] STAGES = {
        {"RECEIVE", "Receive the files"}, {"READ", "Read the documents"}, {"COMPLETENESS", "Check nothing is missing"},
        {"FORMAT", "Check ID formats"}, {"CROSS_CHECK", "Compare the documents"}, {"DATABASE", "Check our records"},
        {"DECIDE", "Decide"}, {"COMMUNICATE", "Tell the vendor"}};

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final DocumentReader reader;
    private final RuleEngine rules;
    private final DbReference reference;
    private final MailService mail;
    private final VendorBook vendors;
    private final DemoData demo;
    private final MarkCheck markCheck;
    private final ExecutorService workers;
    private final SecureRandom random = new SecureRandom();
    /** One decision at a time, so two uploads of the same vendor cannot both be approved. */
    final ReentrantLock deciding = new ReentrantLock();

    public Pipeline(JdbcClient db, TransactionTemplate tx, JsonMapper json, DocumentReader reader, RuleEngine rules,
                    DbReference reference, MailService mail, VendorBook vendors, DemoData demo, MarkCheck markCheck,
                    AppProperties props) {
        this.db = db;
        this.tx = tx;
        this.json = json;
        this.reader = reader;
        this.rules = rules;
        this.reference = reference;
        this.mail = mail;
        this.vendors = vendors;
        this.demo = demo;
        this.markCheck = markCheck;
        this.workers = Executors.newFixedThreadPool(Math.max(1, props.workers()), Thread.ofPlatform().name("pipeline-", 1).factory());
    }

    /** After a restart, unfinished runs start again from the beginning. Nothing is lost. */
    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        demo.seedIfEmpty();
        List<UUID> open = db.sql("select id from runs where status in ('QUEUED','RUNNING') order by queued_at").query(UUID.class).list();
        open.forEach(this::submit);
    }

    @PreDestroy
    void stop() {
        workers.shutdown();
    }

    public record NewCase(UUID id, String ref) {}

    /** An empty case. Call this inside a transaction. */
    NewCase newCase(UUID batchId, boolean deepRead, String sample, boolean stepMode) {
        UUID id = UUID.randomUUID();
        byte[] token = new byte[18];
        random.nextBytes(token);
        long n = db.sql("select nextval('case_ref_seq')").query(Long.class).single();
        String ref = "VO-" + Year.now() + "-" + String.format("%04d", n);
        db.sql("""
                insert into cases (id, ref, respond_token, batch_id, status, deep_read, sample, step_mode)
                values (:id,:ref,:tok,:batch,'PROCESSING',:deep,:sample,:step)""")
                .param("id", id).param("ref", ref).param("tok", HexFormat.of().formatHex(token)).param("batch", batchId)
                .param("deep", deepRead).param("sample", sample).param("step", stepMode).update();
        return new NewCase(id, ref);
    }

    /**
     * Files of several vendors were uploaded as one. This case keeps its own files, and every other vendor gets a case.
     * Call this inside a transaction, and submit the runs afterwards.
     *
     * @param others the files of each other vendor
     * @return the runs of the new cases
     */
    List<UUID> split(UUID caseId, List<List<UUID>> others, String actor) {
        var c = db.sql("""
                update cases set batch_id = coalesce(batch_id, gen_random_uuid()) where id = :c
                returning ref, batch_id, deep_read, (select count(*) from case_files where case_id = :c) as files""").param("c", caseId).query().singleRow();
        List<UUID> runs = new ArrayList<>();
        List<String> refs = new ArrayList<>(), moved = new ArrayList<>();
        for (List<UUID> files : others) {
            NewCase n = newCase((UUID) c.get("batch_id"), (Boolean) c.get("deep_read"), null, false);
            db.sql("update case_files set case_id = :n, round = 1 where id in (:files)").param("n", n.id()).param("files", files).update();
            List<String> names = db.sql("select file_name from case_files where case_id = :n order by file_name").param("n", n.id()).query(String.class).list();
            audit(n.id(), actor, "SUBMITTED", String.join(", ", names) + ". It was uploaded together with the files of " + c.get("ref"));
            runs.add(createRun(n.id(), 1, "UPLOAD", actor));
            refs.add(n.ref());
            moved.addAll(names);
        }
        // What was read from the other vendors' files does not belong to this case any more.
        db.sql("""
                update runs set read_result = jsonb_set(jsonb_set(read_result, '{docs}', coalesce((select jsonb_agg(d.doc order by d.n)
                       from jsonb_array_elements(read_result -> 'docs') with ordinality as d(doc, n) where d.doc ->> 'fileName' not in (:names)), '[]')),
                       '{looks}', coalesce((select jsonb_agg(l) from jsonb_array_elements(coalesce(nullif(read_result -> 'looks', 'null'), '[]')) as l where l ->> 'fileName' not in (:names)), '[]'))
                where case_id = :c and read_result is not null""").param("names", moved).param("c", caseId).update();
        audit(caseId, "System", "SORTED_BY_VENDOR", c.get("files") + " files belong to " + (others.size() + 1) + " vendors, so each vendor has a case of its own. The other"
                + (refs.size() == 1 ? " one is " + refs.getFirst() : "s are " + refs.getFirst() + " to " + refs.getLast()));
        return runs;
    }

    /** Creates a run with all stages waiting. Call submit after the surrounding transaction has finished. */
    public UUID createRun(UUID caseId, int round, String trigger, String actor) {
        UUID id = UUID.randomUUID();
        db.sql("insert into runs (id, case_id, round, trigger, actor, status) values (:id,:c,:r,:t,:a,'QUEUED')")
                .param("id", id).param("c", caseId).param("r", round).param("t", trigger).param("a", actor).update();
        for (int i = 0; i < STAGES.length; i++) {
            db.sql("insert into run_stages (run_id, idx, code, title, status) values (:r,:i,:c,:t,'WAITING')")
                    .param("r", id).param("i", i).param("c", STAGES[i][0]).param("t", STAGES[i][1]).update();
        }
        db.sql("update cases set status = 'PROCESSING', owner = null, summary = null, updated_at = now() where id = :c")
                .param("c", caseId).update();
        return id;
    }

    /** Runs that are waiting or working. A file uploaded while the app is still starting must not be processed twice. */
    private final Set<UUID> active = ConcurrentHashMap.newKeySet();

    public void submit(UUID runId) {
        if (!active.add(runId)) return;
        workers.submit(() -> {
            try {
                new Run(runId).execute();
            } catch (Exception e) {
                log.error("Run {} failed", runId, e);
                fail(runId, e);
            } finally {
                active.remove(runId);
            }
        });
    }

    private void fail(UUID runId, Exception e) {
        try {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            db.sql("update run_stages set status = 'FAILED', summary = 'Something went wrong here', finished_at = now() where run_id = :r and status = 'RUNNING'")
                    .param("r", runId).update();
            db.sql("update run_stages set status = 'SKIPPED' where run_id = :r and status = 'WAITING'").param("r", runId).update();
            db.sql("update runs set status = 'FAILED', error = :e, finished_at = now() where id = :r").param("e", message).param("r", runId).update();
            db.sql("""
                    update cases set status = 'FAILED', owner = 'REVIEWER', updated_at = now(),
                           summary = 'The process stopped with an error. Use "Run again".'
                    where id = (select case_id from runs where id = :r)""").param("r", runId).update();
            db.sql("insert into audit_log (case_id, actor, action, detail) select case_id, 'System', 'RUN_FAILED', :e from runs where id = :r")
                    .param("e", message).param("r", runId).update();
        } catch (Exception again) {
            log.error("Could not record the failure of run {}", runId, again);
        }
    }

    public void audit(UUID caseId, String actor, String action, String detail) {
        db.sql("insert into audit_log (case_id, actor, action, detail) values (:c,:a,:x,:d)")
                .param("c", caseId).param("a", actor).param("x", action).param("d", detail).update();
    }

    /** Values typed or corrected by a reviewer, such as "REGISTRATION_FORM.pan". */
    public Map<String, String> overrides(UUID caseId) {
        return json.readValue(db.sql("select overrides::text from cases where id = :c").param("c", caseId).query(String.class).single(),
                new TypeReference<Map<String, String>>() {});
    }

    private record CaseInfo(UUID id, String ref, String respondToken, int round, String trigger, String actor, boolean deepRead, boolean stepMode) {}

    private record StoredFile(UUID id, String fileName, byte[] content, String sha256, String originalKind) {}

    private final class Run {
        final UUID runId;
        CaseInfo c;
        final List<Finding> findings = new ArrayList<>();
        int stage = -1;

        Run(UUID runId) {
            this.runId = runId;
        }

        void execute() throws Exception {
            c = db.sql("""
                    select c.id, c.ref, c.respond_token, r.round, r.trigger, r.actor, c.deep_read, c.step_mode
                    from runs r join cases c on c.id = r.case_id where r.id = :r""").param("r", runId).query(CaseInfo.class).single();
            int open = db.sql("update runs set status = 'RUNNING', started_at = now() where id = :r and status in ('QUEUED','RUNNING')")
                    .param("r", runId).update();
            if (open == 0) return; // already finished
            db.sql("update run_stages set status = 'WAITING', summary = null, started_at = null, finished_at = null where run_id = :r")
                    .param("r", runId).update();

            begin();
            List<StoredFile> files = db.sql("""
                    select id, file_name, content, sha256, original_kind from case_files where case_id = :c and round <= :round
                    order by round, uploaded_at, file_name""").param("c", c.id()).param("round", c.round()).query(StoredFile.class).list();
            List<Finding> duplicate = duplicateFiles(files);
            end(duplicate, files.size() + (files.size() == 1 ? " file" : " files") + " received and safe to open");

            begin();
            List<InputFile> input = files.stream().map(f -> new InputFile(f.fileName(), f.content(), f.originalKind() != null)).toList();
            boolean asOne = files.size() > 1 && c.round() == 1 && c.trigger().equals("UPLOAD");
            if (asOne && files.size() > ONE_VENDORS_FILES && splitUp(files, readEach(input))) return;
            ReadResult read = reader.read(input, c.deepRead());
            if (asOne && splitUp(files, read)) return;
            Packet packet = new Packet(read, overrides(c.id()));
            String pan = reference.original(packet, c.id()).map(o -> o.vendor().pan()).orElse(null);
            List<MarkCheck.Compared> marks = markCheck.compare(c.id(), c.round(), packet, pan);
            read = MarkCheck.confirm(read, packet, marks);
            packet = new Packet(read, overrides(c.id()));
            db.sql("update runs set read_result = cast(:j as jsonb) where id = :r")
                    .param("j", json.writeValueAsString(read)).param("r", runId).update();
            String name = packet.about("legalName");
            if (name != null) db.sql("update cases set vendor_name = :n where id = :c").param("n", name).param("c", c.id()).update();
            end(rules.reading(packet), RuleEngine.found(read) + ", read by " + read.method());

            if (RuleEngine.needsManualRead(packet)) {
                for (int i = 0; i < 4; i++) skip("Waiting for a person to read the pages");
                begin();
                finish(packet, rules.decide(findings), null);
                return;
            }
            begin();
            List<Finding> complete = rules.completeness(packet);
            String taken = String.join(", ", complete.stream().filter(f -> f.code().equals(RuleEngine.TAKEN)).flatMap(f -> f.evidence().stream()).map(e -> e.source()).toList());
            end(complete, taken.isEmpty() ? "All documents and fields are present" : "Everything needed is there. Blank on the form, so taken from the other documents: " + taken);
            begin();
            end(rules.format(packet), null);
            begin();
            end(rules.crossCheck(packet), null);

            deciding.lock();
            try {
                begin();
                Vendor onFile = reference.known(packet).orElse(null);
                end(rules.database(packet, reference, marks.stream().map(MarkCheck.Compared::mark).toList()), null);
                begin();
                finish(packet, rules.decide(findings), onFile);
            } finally {
                deciding.unlock();
            }
        }


        /** Many files take long one after the other, and they are probably from several vendors anyway. */
        private ReadResult readEach(List<InputFile> files) throws Exception {
            List<DocRead> docs = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(4, Thread.ofPlatform().name("reading-", 1).factory())) {
                List<Future<ReadResult>> all = files.stream().map(f -> pool.submit(() -> reader.readEarly(f, c.deepRead()))).toList();
                for (Future<ReadResult> one : all) docs.addAll(one.get().docs());
            }
            return new ReadResult(docs, List.of(), List.of(), List.of(), "");
        }

        /** @return true when there were several vendors. Then this case has started again with only its own files. */
        private boolean splitUp(List<StoredFile> files, ReadResult read) throws Exception {
            List<List<Integer>> vendors = Sorter.vendors(files.stream().map(f -> new Sorter.Item(null,
                    read.docs().stream().filter(d -> d.fileName().equals(f.fileName())).toList())).toList(), true);
            if (vendors.size() < 2) return false;
            List<List<UUID>> others = vendors.stream().skip(1).map(v -> v.stream().map(i -> files.get(i).id()).toList()).toList();
            List<UUID> runs = tx.execute(t -> split(c.id(), others, c.actor()));
            runs.forEach(Pipeline.this::submit);
            new Run(runId).execute();
            return true;
        }

        private List<Finding> duplicateFiles(List<StoredFile> files) {
            for (StoredFile f : files) {
                var earlier = db.sql("""
                        select c.ref from case_files f join cases c on c.id = f.case_id
                        where f.sha256 = :sha and c.id <> :id and c.status <> 'REJECTED'
                          and (c.created_at, c.ref) < (select created_at, ref from cases where id = :id)
                        order by c.created_at limit 1""").param("sha", f.sha256()).param("id", c.id()).query(String.class).optional();
                if (earlier.isPresent()) {
                    return List.of(new Finding("DUPLICATE_FILE", Group.READING, Outcome.REJECT, "This exact file was already submitted",
                            "It is identical to the file in case " + earlier.get() + ", which is the one to work on.",
                            List.of(new Evidence("File", f.fileName()), new Evidence("Earlier case", earlier.get())),
                            "We already have this submission and are working on it, so you do not need to send it again."));
                }
            }
            return List.of();
        }

        /** Saves the decision, updates the vendor list if approved, then writes the email. */
        private void finish(Packet packet, Decision d, Vendor onFile) {
            tx.executeWithoutResult(t -> {
                if (d.status() == Status.APPROVED) vendors.save(c.id(), packet, onFile, "System");
                db.sql("""
                        update cases set status = :s, owner = :o, summary = :m, decided_by = 'Rules', updated_at = now()
                        where id = :c""").param("s", d.status().name()).param("o", d.owner()).param("m", d.summary())
                        .param("c", c.id()).update();
                db.sql("update runs set decision = :s, owner = :o where id = :r")
                        .param("s", d.status().name()).param("o", d.owner()).param("r", runId).update();
                audit(c.id(), "System", "DECISION_" + d.status(), d.summary());
            });
            close(d.status() == Status.APPROVED ? "PASSED" : "ATTENTION", switch (d.status()) {
                case APPROVED -> "Approved. " + d.summary();
                case REJECTED -> "Rejected. " + d.summary();
                case PENDING -> ("VENDOR".equals(d.owner()) ? "Pending, waiting for the vendor. " : "Pending, needs a person. ") + d.summary();
            });
            begin();
            MailService.Message m = mail.compose(c.ref(), c.respondToken(), packet.about("legalName"), packet.about("email"), onFile, reference.original(packet, c.id()).orElse(null), d, findings, null);
            String result = mail.deliver(c.id(), m);
            audit(c.id(), "System", "EMAIL_" + m.kind(), result);
            close(m.to() == null ? "ATTENTION" : "PASSED", result);
            db.sql("update runs set status = 'DONE', finished_at = now() where id = :r").param("r", runId).update();
        }

        private void begin() {
            stage++;
            if (c.stepMode()) {
                db.sql("update run_stages set status = 'RUNNING' where run_id = :r and idx = :i").param("r", runId).param("i", stage).update();
                try {
                    Thread.sleep(STEP_PAUSE_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            // The clock starts after the pause, so the times on screen are the real ones.
            db.sql("update run_stages set status = 'RUNNING', started_at = clock_timestamp() where run_id = :r and idx = :i")
                    .param("r", runId).param("i", stage).update();
        }

        /** @param allGood what to say when nothing is wrong, or null to say what was really compared */
        private void end(List<Finding> found, String allGood) {
            findings.addAll(found);
            db.sql("update runs set findings = cast(:j as jsonb) where id = :r")
                    .param("j", json.writeValueAsString(findings)).param("r", runId).update();
            List<Finding> stops = RuleEngine.stops(found);
            // A step that had nothing to compare did not pass. It is shown in grey, never in green.
            Finding idle = found.stream().filter(f -> f.code().equals(RuleEngine.NOT_CHECKED) || f.code().equals(RuleEngine.NEW_BUSINESS)).findFirst().orElse(null);
            String good = allGood != null ? allGood : found.isEmpty() ? "" : found.getFirst().explanation().replaceFirst("\\.$", "");
            String summary = stops.isEmpty() ? idle != null ? idle.title() : good : stops.getFirst().title()
                    + (stops.size() > 1 ? " (+" + (stops.size() - 1) + " more)" : "");
            close(stops.isEmpty() ? idle != null ? "SKIPPED" : "PASSED" : "ATTENTION", summary);
            audit(c.id(), "System", "STAGE_" + STAGES[stage][0], summary);
        }

        private void close(String status, String summary) {
            db.sql("update run_stages set status = :s, summary = :m, finished_at = clock_timestamp() where run_id = :r and idx = :i")
                    .param("s", status).param("m", summary).param("r", runId).param("i", stage).update();
        }

        private void skip(String why) {
            stage++;
            db.sql("update run_stages set status = 'SKIPPED', summary = :m where run_id = :r and idx = :i")
                    .param("m", why).param("r", runId).param("i", stage).update();
        }
    }

    /** Runs a reviewer's action under the same lock as automatic decisions. */
    <T> T whileDeciding(Supplier<T> action) {
        deciding.lock();
        try {
            return tx.execute(t -> action.get());
        } finally {
            deciding.unlock();
        }
    }
}
