package com.vendorgate.cases;

import com.vendorgate.config.AppProperties;
import com.vendorgate.config.DatabaseConfig;
import com.vendorgate.docs.Clean;
import com.vendorgate.docs.DocumentReader;
import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.docs.Limits;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Group;
import com.vendorgate.model.Model.Mark;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.ReferenceData.Earlier;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sorter;
import com.vendorgate.rules.TaxIds;
import jakarta.annotation.PreDestroy;
import java.security.SecureRandom;
import java.sql.Types;
import java.time.Instant;
import java.time.Year;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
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
    /** After so many stops of the server in the middle of the same case, the case is probably what stops it. */
    private static final int MOST_INTERRUPTIONS = 3;
    /** About an hour without a database. */
    private static final int MOST_RETRIES = 120;
    /** Any number will do, as long as nothing else in this database uses it. */
    private static final long DECIDING = 5_120_026L;

    static final String[][] STAGES = {
        {"RECEIVE", "Receive the files"}, {"READ", "Read the documents"}, {"COMPLETENESS", "Check nothing is missing"},
        {"FORMAT", "Check ID formats"}, {"CROSS_CHECK", "Compare the documents"}, {"FRAUD", "Compare with the fraud list"},
        {"DATABASE", "Check our records"}, {"DECIDE", "Decide"}, {"COMMUNICATE", "Tell the vendor"}};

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
    /** Opens when our records are complete. At the very first start they are filled in while the website is already there, and no case may be compared with half of them. */
    private final CountDownLatch records = new CountDownLatch(1);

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

    private record Unfinished(UUID id, int interrupted) {}

    /** After a restart, unfinished runs start again from the beginning. Nothing is lost. */
    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        demo.seedIfEmpty();
        records.countDown();
        db.sql("update runs set interrupted = interrupted + 1 where status = 'RUNNING'").update();
        for (Unfinished r : db.sql("select id, interrupted from runs where status in ('QUEUED','RUNNING') order by queued_at").query(Unfinished.class).list()) {
            if (r.interrupted() < MOST_INTERRUPTIONS) submit(r.id());
            // A file that brings the server down would do that after every start, and then nobody could use it.
            else fail(r.id(), "The server stopped " + r.interrupted() + " times while it worked on this case, so it is not tried again by itself");
        }
    }

    @PreDestroy
    void stop() {
        if (records.getCount() == 0) workers.shutdown();
        else workers.shutdownNow(); // they are still waiting for the records
    }

    public record NewCase(UUID id, String ref) {}

    /** An empty case. Call this inside a transaction. */
    NewCase newCase(UUID batchId, boolean deepRead, String sample, boolean stepMode) {
        return newCase(UUID.randomUUID(), batchId, deepRead, sample, stepMode);
    }

    NewCase newCase(UUID id, UUID batchId, boolean deepRead, String sample, boolean stepMode) {
        byte[] token = new byte[18];
        random.nextBytes(token);
        long n = db.sql("select nextval('case_ref_seq')").query(Long.class).single();
        String ref = "VO-" + Year.now() + "-" + String.format("%04d", n);
        db.sql("""
                insert into cases (id, ref, respond_token, batch_id, status, deep_read, sample, step_mode)
                values (:id,:ref,:tok,:batch,'PROCESSING',:deep,:sample,:step)""")
                .param("id", id).param("ref", ref).param("tok", HexFormat.of().formatHex(token)).param("batch", batchId)
                .param("deep", deepRead).param("sample", sample).param("step", stepMode).update();
        clearEarlierRun(id, ref, sample);
        return new NewCase(id, ref);
    }

    private record Cleared(String vendorCode, String legalName, UUID caseId, String ref) {}

    /**
     * A sample starts from the same state every time, so the vendor that another run of it added to our records is taken
     * out. Nothing else is touched: not that case, not its emails, no vendor of anybody else, and never an entry of the
     * audit trail. Call this inside a transaction.
     */
    private void clearEarlierRun(UUID caseId, String ref, String sample) {
        if (!TrySamples.is(sample)) return;
        boolean any = db.sql("select exists (select 1 from vendors where source_case_id in (select id from cases where sample = :s and id <> :c))").param("s", sample).param("c", caseId).query(Boolean.class).single();
        if (!any) return;
        alone();
        for (Cleared v : db.sql("""
                delete from vendors where source_case_id in (select id from cases where sample = :s and id <> :c)
                returning vendor_code, legal_name, source_case_id as case_id, (select ref from cases where id = source_case_id) as ref""")
                .param("s", sample).param("c", caseId).query(Cleared.class).list()) {
            String vendor = v.vendorCode() + " (" + v.legalName() + ")";
            audit(caseId, "System", "EARLIER_RECORD_CLEARED", "The same sample ran before as " + v.ref() + " and added vendor " + vendor + " to our records. That record was cleared, so this run starts from the same state");
            audit(v.caseId(), "System", "VENDOR_RECORD_CLEARED", "Vendor " + vendor + " was taken out of our records, because the same sample was started again as " + ref + ". The rest of this case stays as it is");
        }
    }

    /** What the other vendors of the same upload are compared with. Known as soon as the papers are sorted, and once more after they were read. */
    void compareBy(UUID caseId, Packet p) {
        String gstin = p.code(DocType.REGISTRATION_FORM, "gstin"), pan = p.code(DocType.REGISTRATION_FORM, "pan");
        String business = p.foreign() ? p.code(DocType.REGISTRATION_FORM, "taxNumber") : pan != null ? pan : TaxIds.gstinChecksumOk(gstin) ? TaxIds.panInside(gstin) : null;
        db.sql("update cases set vendor_name = coalesce(:n, vendor_name), pay_account = :a, pay_bank = :b, business = :i where id = :c")
                .param("n", p.about("legalName"), Types.VARCHAR).param("a", p.code(DocType.REGISTRATION_FORM, "accountNumber"), Types.VARCHAR)
                .param("b", p.foreign() ? null : p.code(DocType.REGISTRATION_FORM, "ifsc"), Types.VARCHAR).param("i", business, Types.VARCHAR).param("c", caseId).update();
    }

    /**
     * Files of several vendors were uploaded as one. This case keeps its own files, and every other vendor gets a case.
     * Call this inside a transaction, and submit the runs afterwards.
     *
     * @param others the files of each other vendor
     * @param read   what is known about all these files
     * @return the runs of the new cases
     */
    List<UUID> split(UUID caseId, List<List<UUID>> others, List<DocRead> read, String actor) {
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
            compareBy(n.id(), only(read, names::contains, Map.of()));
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
        compareBy(caseId, only(read, name -> !moved.contains(name), overrides(caseId)));
        audit(caseId, "System", "SORTED_BY_VENDOR", c.get("files") + " files belong to " + (others.size() + 1) + " vendors, so each vendor has a case of its own. The other"
                + (refs.size() == 1 ? " one is " + refs.getFirst() : "s are " + refs.getFirst() + " to " + refs.getLast()));
        return runs;
    }

    private static Packet only(List<DocRead> read, Predicate<String> file, Map<String, String> typed) {
        return new Packet(new ReadResult(read.stream().filter(d -> file.test(d.fileName())).toList(), List.of(), List.of(), List.of(), ""), typed);
    }

    /** Creates a run with all stages waiting. Call submit after the surrounding transaction has finished. */
    public UUID createRun(UUID caseId, int round, String trigger, String actor) {
        return createRun(UUID.randomUUID(), caseId, round, trigger, actor);
    }

    UUID createRun(UUID id, UUID caseId, int round, String trigger, String actor) {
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
    /** Runs that stopped because the database was gone, and how often. */
    private final Map<UUID, Integer> waiting = new ConcurrentHashMap<>();
    /** When a run was last finished here. A start counts as well, because a run may have been finished just before the app stopped. */
    private volatile Instant lastFinished = Instant.now();

    Instant lastFinished() {
        return lastFinished;
    }

    /** True while a case is checked, or waits for its turn or for the database. */
    boolean busy() {
        return !active.isEmpty() || !waiting.isEmpty();
    }

    public void submit(UUID runId) {
        if (!active.add(runId)) return;
        try {
            workers.execute(() -> work(runId));
        } catch (RejectedExecutionException e) {
            active.remove(runId);
            log.info("The app is stopping. Run {} goes on after the next start", runId);
        }
    }

    private void work(UUID runId) {
        try {
            records.await();
            new Run(runId).execute();
            lastFinished = Instant.now();
            waiting.remove(runId);
        } catch (InterruptedException e) {
            log.info("The app is stopping. Run {} goes on after the next start", runId);
        } catch (Throwable e) { // Also a full memory. This thread has to go on with the next case.
            log.error("Run {} failed", runId, e);
            boolean tryAgain = DatabaseConfig.gone(e) && waiting.merge(runId, 1, Integer::sum) < MOST_RETRIES;
            if (!tryAgain && fail(runId, reason(e))) waiting.remove(runId);
            else waiting.putIfAbsent(runId, 1);
        } finally {
            active.remove(runId);
        }
    }

    /** The database was away for a moment. That is not the fault of a case, so it goes on by itself. */
    @Scheduled(initialDelay = 30, fixedDelay = 30, timeUnit = TimeUnit.SECONDS)
    void goOn() {
        waiting.keySet().forEach(this::submit);
    }

    /** What the page of the case says. The rest is in the log of the server. */
    private static String reason(Throwable e) {
        if (e instanceof OutOfMemoryError) return "The server ran out of memory";
        // Its message holds the whole query, which helps nobody on that page.
        if (e instanceof DataAccessException) return "Something could not be saved in the database";
        String said = e.getMessage() == null ? "" : Clean.text(e.getMessage(), 300).strip();
        return e instanceof Error || said.isEmpty() ? e.getClass().getSimpleName() : said;
    }

    /** @return false when not even that could be saved */
    private boolean fail(UUID runId, String message) {
        try {
            tx.executeWithoutResult(t -> {
                // A run that has come to its decision keeps it.
                if (db.sql("update runs set status = 'FAILED', error = :e, finished_at = now() where id = :r and status in ('QUEUED','RUNNING')").param("e", message).param("r", runId).update() == 0) return;
                db.sql("update run_stages set status = 'FAILED', summary = 'Something went wrong here', finished_at = now() where run_id = :r and status = 'RUNNING'")
                        .param("r", runId).update();
                db.sql("update run_stages set status = 'SKIPPED' where run_id = :r and status = 'WAITING'").param("r", runId).update();
                db.sql("""
                        update cases set status = 'FAILED', owner = 'REVIEWER', updated_at = now(),
                               summary = 'The process stopped with an error. Use "Run again".'
                        where id = (select case_id from runs where id = :r)""").param("r", runId).update();
                db.sql("insert into audit_log (case_id, actor, action, detail) select case_id, 'System', 'RUN_FAILED', :e from runs where id = :r")
                        .param("e", message).param("r", runId).update();
            });
            return true;
        } catch (RuntimeException e) {
            log.error("Could not record the failure of run {}", runId, e);
            return false;
        }
    }

    public void audit(UUID caseId, String actor, String action, String detail) {
        db.sql("insert into audit_log (case_id, actor, action, detail) values (:c,:a,:x,:d)")
                .param("c", caseId).param("a", actor).param("x", action).param("d", detail).update();
    }

    /** What the list of all cases shows. The findings come with the strongest match first. */
    private void onFraudList(UUID caseId, List<Finding> findings) {
        Finding match = findings.stream().filter(FraudCheck::isMatch).findFirst().orElse(null);
        db.sql("update cases set fraud = :f, fraud_code = :e where id = :c").param("f", match == null ? null : match.code().equals(FraudCheck.LISTED) ? "LISTED" : "SIMILAR", Types.VARCHAR)
                .param("e", match == null ? null : FraudCheck.entry(match), Types.VARCHAR).param("c", caseId).update();
    }

    /** Something came to light after the decision. That stays as it is, but the case is flagged. Call this inside a transaction. */
    void flag(UUID caseId, List<Finding> matches) {
        db.sql("update runs set findings = findings || cast(:f as jsonb) where id = (select id from runs where case_id = :c order by queued_at desc limit 1)")
                .param("f", json.writeValueAsString(matches)).param("c", caseId).update();
        onFraudList(caseId, matches);
        audit(caseId, "System", "FOUND_AFTER_THE_DECISION", String.join(", ", matches.stream().map(f -> f.title() + " (" + FraudCheck.entry(f) + ")").toList()));
    }

    /**
     * Sends an email and notes it in the audit trail. The address on file may have been changed lately by the one who now
     * wants the money, so with a new bank account the older address is told as well.
     */
    String send(UUID caseId, MailService.Message m, Vendor onFile, List<Finding> findings) {
        String result = mail.deliver(caseId, m);
        audit(caseId, "System", "EMAIL_" + m.kind(), result);
        if (onFile != null && findings.stream().anyMatch(f -> f.code().equals("BANK_DETAILS_CHANGED"))) {
            for (Earlier e : reference.earlierContacts(onFile)) {
                if (!e.field().equals("email") || e.value().equalsIgnoreCase(m.to())) continue;
                audit(caseId, "System", "EMAIL_" + m.kind(), mail.deliver(caseId, new MailService.Message(m.kind(), e.value(), m.subject(), m.body())));
                result += ". The same went to the older address " + e.value();
            }
        }
        return result;
    }

    /** Values typed or corrected by a reviewer, such as "REGISTRATION_FORM.pan", and in which round that was. */
    public Map<String, String> overrides(UUID caseId) {
        var row = db.sql("select overrides::text as typed, round from cases where id = :c").param("c", caseId).query().singleRow();
        Map<String, String> all = new LinkedHashMap<>(json.readValue((String) row.get("typed"), new TypeReference<Map<String, String>>() {}));
        if (!all.isEmpty() && typedUntil(all) < (Integer) row.get("round")) all.put(Packet.OLDER, "yes");
        return all;
    }

    /** The last round that a person has looked at while typing. */
    private static int typedUntil(Map<String, String> overrides) {
        return overrides.isEmpty() ? 0 : overrides.entrySet().stream().filter(e -> e.getKey().startsWith(Packet.ROUND)).mapToInt(e -> Integer.parseInt(e.getValue())).max().orElse(Integer.MAX_VALUE);
    }

    private record CaseInfo(UUID id, String ref, String respondToken, int round, String trigger, String actor, boolean deepRead, boolean stepMode, String sample) {}

    private record StoredFile(UUID id, String fileName, String sha256, String originalKind, int round) {}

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
                    select c.id, c.ref, c.respond_token, r.round, r.trigger, r.actor, c.deep_read, c.step_mode, c.sample
                    from runs r join cases c on c.id = r.case_id where r.id = :r""").param("r", runId).query(CaseInfo.class).single();
            int open = db.sql("update runs set status = 'RUNNING', started_at = now() where id = :r and status in ('QUEUED','RUNNING')")
                    .param("r", runId).update();
            if (open == 0) return; // already finished
            db.sql("update run_stages set status = 'WAITING', summary = null, started_at = null, finished_at = null where run_id = :r")
                    .param("r", runId).update();

            begin();
            List<StoredFile> files = db.sql("""
                    select id, file_name, sha256, original_kind, round from case_files where case_id = :c and round <= :round
                    order by round, uploaded_at, file_name""").param("c", c.id()).param("round", c.round()).query(StoredFile.class).list();
            List<Finding> duplicate = duplicateFiles(files);
            end(duplicate, files.size() + (files.size() == 1 ? " file" : " files") + " received and safe to open");

            begin();
            // The contents are fetched one file at a time. All files of a case together can be larger than the memory.
            int typed = typedUntil(overrides(c.id()));
            List<InputFile> input = files.stream().map(f -> new InputFile(f.fileName(), () -> db.sql("select content from case_files where id = :f").param("f", f.id())
                    .query(byte[].class).single(), f.originalKind() != null, f.round() <= typed)).toList();
            boolean asOne = files.size() > 1 && c.round() == 1 && c.trigger().equals("UPLOAD");
            if (asOne && files.size() > ONE_VENDORS_FILES && splitUp(files, readEach(input))) return;
            ReadResult read = reader.read(input, c.deepRead());
            if (asOne && splitUp(files, read)) return;
            dropOldCorrections(files, read);
            Packet first = new Packet(read, overrides(c.id()));
            String pan = reference.original(first, c.id()).map(o -> o.vendor().pan()).orElse(null);
            List<MarkCheck.Compared> marks = List.of();
            try {
                marks = markCheck.compare(c.id(), c.round(), first, pan);
                read = MarkCheck.confirm(read, first, marks);
            } catch (Limits.Unreadable e) {
                // Nobody has compared the signature then, so a person has to look at the form.
                String form = first.doc(DocType.REGISTRATION_FORM).fileName();
                if (files.stream().noneMatch(f -> f.fileName().equals(form) && f.round() <= typed)) read = read.withUnread("the signature and stamp in " + form + ", which " + e.is);
            }
            Packet packet = new Packet(read, overrides(c.id()));
            List<Mark> onForm = marks.stream().map(MarkCheck.Compared::mark).toList();
            db.sql("update runs set read_result = cast(:j as jsonb), typed = cast(:t as jsonb) where id = :r")
                    .param("j", json.writeValueAsString(read)).param("t", json.writeValueAsString(overrides(c.id()))).param("r", runId).update();
            compareBy(c.id(), packet);
            end(rules.reading(packet), RuleEngine.found(read) + ", read by " + read.method());

            if (RuleEngine.needsManualRead(packet)) {
                for (int i = 0; i < 5; i++) skip("Waiting for a person to read the pages");
                decide(() -> finish(packet, null));
                return;
            }
            begin();
            List<Finding> complete = rules.completeness(packet);
            String taken = String.join(", ", complete.stream().filter(f -> f.code().equals(RuleEngine.TAKEN)).flatMap(f -> f.evidence().stream()).map(e -> e.source()).toList());
            end(complete, taken.isEmpty() ? "All documents and fields are present" : "Everything needed is there. Blank on the form, so taken from the other documents: " + taken);
            begin();
            end(rules.format(packet), null);
            begin();
            List<Finding> compared = new ArrayList<>(rules.crossCheck(packet));
            rules.changedMeanwhile(packet, leftToAPerson(files, read)).ifPresent(compared::add);
            end(compared, null);
            begin();
            end(rules.fraud(packet, reference.fraudList(), markCheck.hands(marks)), null);

            begin(); // its pause is over before the lock is taken
            decide(() -> {
                // Two runs of the same sample can be on their way at the same time.
                if (c.trigger().equals("UPLOAD")) clearEarlierRun(c.id(), c.ref(), c.sample());
                Vendor onFile = reference.known(packet).orElse(null);
                end(rules.database(packet, reference, onForm, reference.sameAccountInUpload(c.id())), null);
                finish(packet, onFile);
            });
        }

        /**
         * Looks at the records and decides without anybody in between, and saves all of it or nothing. A power cut must
         * never leave a vendor in the list whose case does not know that it was approved.
         */
        private void decide(Runnable work) {
            whileDeciding(() -> {
                // During an update two copies of the app can run for a moment. The first one to get here decides.
                boolean open = db.sql("select status from runs where id = :r for update").param("r", runId).query(String.class).optional().orElse("").equals("RUNNING");
                if (open) work.run();
                return null;
            });
        }

        /** A correction is about one paper. When the vendor sends a newer one, that one counts, and not what was typed for the old one. */
        private void dropOldCorrections(List<StoredFile> files, ReadResult read) {
            Map<String, String> all = overrides(c.id());
            all.remove(Packet.OLDER);
            Map<String, Integer> newest = newest(files, read);
            List<String> old = newest.keySet().stream().filter(type -> all.containsKey(Packet.ROUND + type) && newest.get(type) > Integer.parseInt(all.get(Packet.ROUND + type))).toList();
            if (old.isEmpty()) return;
            List<String> gone = all.keySet().stream().filter(k -> old.stream().anyMatch(type -> k.startsWith(type + "."))).toList();
            all.keySet().removeAll(gone);
            old.forEach(type -> all.remove(Packet.ROUND + type));
            db.sql("update cases set overrides = cast(:o as jsonb) where id = :c").param("o", json.writeValueAsString(all)).param("c", c.id()).update();
            audit(c.id(), "System", "CORRECTIONS_DROPPED", "The vendor sent a newer paper, so what was typed for the older one no longer counts: "
                    + String.join(", ", gone.stream().map(k -> RuleEngine.label(k.substring(k.indexOf('.') + 1))).distinct().toList()));
        }

        /** The round in which the newest paper of each kind came in. */
        private Map<String, Integer> newest(List<StoredFile> files, ReadResult read) {
            Map<String, Integer> newest = new HashMap<>();
            for (DocRead d : read.docs()) files.stream().filter(f -> f.fileName().equals(d.fileName())).findFirst().ifPresent(f -> newest.put(d.type().name(), f.round()));
            return newest;
        }

        /** What was read, typed and found in the earlier rounds of this case that a person had to look at. */
        private List<RuleEngine.Round> leftToAPerson(List<StoredFile> files, ReadResult now) {
            if (c.round() == 1) return List.of();
            Map<String, Integer> newest = newest(files, now);
            return db.sql("""
                    select round, (read_result - 'looks')::text as read, coalesce(typed, '{}')::text as typed, findings::text as found from runs r
                    where case_id = :c and round < :r and owner = 'REVIEWER' and read_result is not null
                      and id = (select id from runs x where x.case_id = r.case_id and x.round = r.round and x.status = 'DONE' order by x.queued_at desc limit 1)
                    order by round""").param("c", c.id()).param("r", c.round())
                    .query((rs, i) -> {
                        int round = rs.getInt("round");
                        Map<String, String> typed = json.readValue(rs.getString("typed"), new TypeReference<Map<String, String>>() {}), still = new LinkedHashMap<>(typed);
                        still.keySet().removeIf(k -> k.indexOf('.') < 0 || newest.getOrDefault(k.substring(0, k.indexOf('.')), 0) > round);
                        still.put(Packet.OLDER, "yes");
                        return new RuleEngine.Round(new Packet(json.readValue(rs.getString("read"), ReadResult.class), typed), new Packet(now, still),
                                json.readValue(rs.getString("found"), new TypeReference<List<Finding>>() {}));
                    }).list();
        }

        /** Many files take long one after the other, and they are probably from several vendors anyway. */
        private ReadResult readEach(List<InputFile> files) throws Exception {
            List<DocRead> docs = new ArrayList<>();
            try (ExecutorService pool = Executors.newFixedThreadPool(Limits.filesAtOnce(4), Thread.ofPlatform().name("reading-", 1).factory())) {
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
            List<UUID> runs = tx.execute(t -> split(c.id(), others, read.docs(), c.actor()));
            runs.forEach(Pipeline.this::submit);
            new Run(runId).execute();
            return true;
        }

        private record SentBefore(String ref, String status, String owner) {}

        private List<Finding> duplicateFiles(List<StoredFile> files) {
            for (StoredFile f : files) {
                var earlier = db.sql("""
                        select c.ref, c.status, c.owner from case_files f join cases c on c.id = f.case_id
                        where f.sha256 = :sha and c.id <> :id and c.status <> 'REJECTED'
                          and (c.created_at, c.ref) < (select created_at, ref from cases where id = :id)
                          and (cast(:sample as text) is null or c.sample is distinct from :sample)
                        order by c.created_at limit 1""").param("sha", f.sha256()).param("id", c.id())
                        // A sample always sends the same file, and has to give the same result every time.
                        .param("sample", TrySamples.is(c.sample()) ? c.sample() : null, Types.VARCHAR).query(SentBefore.class).optional();
                if (earlier.isPresent()) {
                    String ref = earlier.get().ref();
                    boolean done = earlier.get().status().equals("APPROVED"), asked = "VENDOR".equals(earlier.get().owner());
                    return List.of(new Finding("DUPLICATE_FILE", Group.READING, Outcome.REJECT, "This exact file was already submitted",
                            "It is identical to the file in case " + ref + ", which is " + (done ? "approved already." : "the one to work on."),
                            List.of(new Evidence("File", f.fileName()), new Evidence("Earlier case", ref)),
                            "We already have this file as " + ref + (done ? ", and that registration is complete."
                                    : asked ? ". We are still waiting for what we asked you for in our email about it." : ", and we are working on it.")));
                }
            }
            return List.of();
        }

        /** Saves the decision, updates the vendor list if approved, and writes the email. */
        private void finish(Packet packet, Vendor onFile) {
            start();
            Decision d = rules.decide(findings);
            if (d.status() == Status.APPROVED) vendors.save(c.id(), packet, onFile, "System");
            db.sql("""
                    update cases set status = :s, owner = :o, summary = :m, decided_by = 'Rules', updated_at = now()
                    where id = :c""").param("s", d.status().name()).param("o", d.owner()).param("m", d.summary())
                    .param("c", c.id()).update();
            onFraudList(c.id(), findings);
            audit(c.id(), "System", "DECISION_" + d.status(), d.summary());
            close(d.status() == Status.APPROVED ? "PASSED" : "ATTENTION", switch (d.status()) {
                case APPROVED -> "Approved. " + d.summary();
                case REJECTED -> "Rejected. " + d.summary();
                case PENDING -> ("VENDOR".equals(d.owner()) ? "Pending, waiting for the vendor. " : "Pending, needs a person. ") + d.summary();
            });
            start();
            MailService.Message m = mail.compose(c.ref(), c.respondToken(), packet.about("legalName"), packet.about("email"), onFile, reference.original(packet, c.id()).orElse(null), d, findings, null);
            // Checked again without anything new from the vendor. The same email once more would only be a nuisance, and every one counts against the limit of the day.
            boolean told = !List.of("UPLOAD", "RESUBMISSION").contains(c.trigger()) && mail.alreadyThere(c.id(), m);
            String result = told ? "The vendor already has this email, so it was not sent again: " + m.subject() : send(c.id(), m, onFile, findings);
            if (told) audit(c.id(), "System", "EMAIL_NOT_REPEATED", result);
            close(m.to() == null ? "ATTENTION" : "PASSED", result);
            db.sql("update runs set status = 'DONE', decision = :s, owner = :o, finished_at = clock_timestamp() where id = :r")
                    .param("s", d.status().name()).param("o", d.owner()).param("r", runId).update();
        }

        private void begin() {
            if (c.stepMode()) {
                db.sql("update run_stages set status = 'RUNNING' where run_id = :r and idx = :i").param("r", runId).param("i", stage + 1).update();
                try {
                    Thread.sleep(STEP_PAUSE_MILLIS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            start();
        }

        /** The clock starts after the pause, so the times on screen are the real ones. */
        private void start() {
            stage++;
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

    /** From here to the end of this transaction nobody else decides. */
    private void alone() {
        db.sql("select 1 from pg_advisory_xact_lock(:n)").param("n", DECIDING).query(Integer.class).single();
    }

    /** One decision at a time, automatic or by a person, also when two copies of the app use the same database. */
    <T> T whileDeciding(Supplier<T> action) {
        deciding.lock();
        try {
            return tx.execute(t -> {
                alone();
                return action.get();
            });
        } finally {
            deciding.unlock();
        }
    }
}
