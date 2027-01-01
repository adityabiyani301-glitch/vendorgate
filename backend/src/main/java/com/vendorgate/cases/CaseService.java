package com.vendorgate.cases;

import com.vendorgate.config.AppProperties;
import com.vendorgate.config.DatabaseConfig;
import com.vendorgate.docs.Clean;
import com.vendorgate.docs.Hashes;
import com.vendorgate.docs.Kept;
import com.vendorgate.docs.Limits;
import com.vendorgate.docs.SafePdf;
import com.vendorgate.docs.TextReader;
import com.vendorgate.docs.ToPdf;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sorter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Everything a person can do with a case: submit, resubmit, correct, decide. */
@Service
public class CaseService {
    private static final Logger log = LoggerFactory.getLogger(CaseService.class);

    public record Upload(String name, byte[] content) {}

    public record Accepted(UUID id, String ref, String fileName) {}

    public record Refused(String fileName, String reason) {}

    /** A message that is safe and useful to show to the person using the app. */
    public static class Problem extends RuntimeException {
        public final int status;

        public Problem(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** @param pdf what everything works with; @param converted the kind of file it was made from, or null if it was a PDF */
    record Checked(Upload file, int pages, byte[] pdf, String converted) {}

    private static final Set<String> EDITABLE = Set.of("requestType", "legalName", "tradeName", "entityType", "address", "state",
            "pan", "gstin", "msme", "contactName", "email", "phone", "bankName", "accountHolder", "accountNumber", "ifsc",
            "signed", "stamped", "declaration", "country", "taxNumber", "bankCode");

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final Pipeline pipeline;
    private final DbReference reference;
    private final VendorBook vendors;
    private final MailService mail;
    private final RuleEngine rules;
    private final JsonMapper json;
    private final AppProperties props;

    public CaseService(JdbcClient db, TransactionTemplate tx, Pipeline pipeline, DbReference reference, VendorBook vendors,
                       MailService mail, RuleEngine rules, JsonMapper json, AppProperties props) {
        this.rules = rules;
        this.db = db;
        this.tx = tx;
        this.pipeline = pipeline;
        this.reference = reference;
        this.vendors = vendors;
        this.mail = mail;
        this.json = json;
        this.props = props;
    }

    // ----------------------------------------------------------------- submit

    /** All files together are one vendor's submission. */
    public Accepted submit(List<Upload> files, UUID batchId, boolean deepRead, String sample, String actor) {
        return submit(files, batchId, deepRead, sample, actor, false);
    }

    public Accepted submit(List<Upload> files, UUID batchId, boolean deepRead, String sample, String actor, boolean stepMode) {
        return submit(UUID.randomUUID(), files, batchId, deepRead, sample, actor, stepMode);
    }

    /**
     * Files that a person sends for one vendor.
     *
     * @param id made up by the website. When the connection breaks before the answer is there, the same files come again with
     *           the same id. A second case would be rejected, because its files are known already
     */
    public Accepted submitOnce(UUID id, List<Upload> files, boolean deepRead, boolean stepMode) {
        Optional<Accepted> there = there(id, files);
        if (there.isPresent()) return there.get();
        try {
            return submit(id, files, null, deepRead, null, "Uploader", stepMode);
        } catch (DuplicateKeyException e) {
            // The first try was still on its way.
            return there(id, files).orElseThrow(() -> e);
        }
    }

    private Optional<Accepted> there(UUID id, List<Upload> files) {
        return db.sql("select ref from cases where id = :id").param("id", id).query(String.class).optional().map(ref -> new Accepted(id, ref, files.getFirst().name()));
    }

    private Accepted submit(UUID id, List<Upload> files, UUID batchId, boolean deepRead, String sample, String actor, boolean stepMode) {
        List<Checked> checked = checkAll(files);
        UUID[] run = new UUID[1];
        Pipeline.NewCase c = tx.execute(t -> {
            Pipeline.NewCase n = pipeline.newCase(id, batchId, deepRead, sample, stepMode);
            store(n.id(), 1, checked);
            pipeline.audit(n.id(), actor, "SUBMITTED", names(checked));
            run[0] = pipeline.createRun(n.id(), 1, "UPLOAD", actor);
            return n;
        });
        pipeline.submit(run[0]);
        return new Accepted(c.id(), c.ref(), files.getFirst().name());
    }

    /**
     * For a case that holds the files of several vendors. It stays with the vendor who was there first, or with the one who
     * was approved, and every other vendor gets a case of its own.
     *
     * @return how many cases were added
     */
    public int split(UUID caseId, String reviewer) {
        String who = person(reviewer);
        List<UUID> runs = pipeline.whileDeciding(() -> {
            var c = db.sql("select status, round from cases where id = :c for update").param("c", caseId).query().listOfRows();
            if (c.isEmpty()) throw new Problem(404, "This case does not exist");
            if (c.getFirst().get("status").equals("PROCESSING")) throw new Problem(409, "This case is still being processed. Try again in a moment");
            var files = db.sql("select id, file_name from case_files where case_id = :c order by round, uploaded_at, file_name").param("c", caseId).query().listOfRows();
            Packet p = packet(caseId);
            List<List<Integer>> vendors = new ArrayList<>(Sorter.vendors(files.stream().map(f -> new Sorter.Item(null,
                    p.read.docs().stream().filter(d -> d.fileName().equals(f.get("file_name"))).toList())).toList(), true));
            if (vendors.size() < 2) throw new Problem(409, "The files of this case cannot be told apart. Upload one file for each vendor");
            String status = (String) c.getFirst().get("status");
            Object stays = status.equals("APPROVED") ? p.doc(DocType.REGISTRATION_FORM).fileName() : files.getFirst().get("file_name");
            vendors.removeIf(v -> v.stream().anyMatch(i -> files.get(i).get("file_name").equals(stays)));
            List<UUID> started = new ArrayList<>(pipeline.split(caseId, vendors.stream().map(v -> v.stream().map(i -> (UUID) files.get(i).get("id")).toList()).toList(), p.read.docs(), who));
            if (status.equals("PENDING") || status.equals("FAILED")) started.add(pipeline.createRun(caseId, (Integer) c.getFirst().get("round"), "RERUN", who));
            return started;
        });
        runs.forEach(pipeline::submit);
        return db.sql("select count(*) from cases where batch_id = (select batch_id from cases where id = :c)").param("c", caseId).query(Integer.class).single() - 1;
    }

    /** Two files with the same name in one case could not be told apart. */
    static String unique(String name, Set<String> taken) {
        String out = name;
        int dot = name.lastIndexOf('.') > 0 ? name.lastIndexOf('.') : name.length();
        for (int n = 2; !taken.add(out); n++) out = name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
        return out;
    }

    /** More documents for a pending case. Newer documents replace older ones of the same type. */
    public void resubmit(UUID caseId, List<Upload> files, String actor) {
        resubmit(UUID.randomUUID(), caseId, files, actor);
    }

    /** @param id made up by the website, for the same reason as the one of a new case */
    public void resubmit(UUID id, UUID caseId, List<Upload> files, String actor) {
        try {
            addRound(id, caseId, files, actor);
        } catch (Problem | DuplicateKeyException e) {
            // The files are here already, and since then the case may be closed or wait for something else.
            if (db.sql("select count(*) from runs where id = :r and case_id = :c").param("r", id).param("c", caseId).query(Long.class).single() == 0) throw e;
        }
    }

    private void addRound(UUID id, UUID caseId, List<Upload> files, String actor) {
        boolean vendor = actor.equals(VENDOR);
        if (vendor) requireNeeded(caseId);
        List<Checked> checked = checkAll(files);
        UUID run = tx.execute(t -> {
            requirePending(caseId);
            if (vendor) requireNeeded(caseId);
            int round = db.sql("update cases set round = round + 1 where id = :c returning round").param("c", caseId).query(Integer.class).single();
            store(caseId, round, checked);
            pipeline.audit(caseId, actor, "RESUBMITTED", names(checked));
            return pipeline.createRun(id, caseId, round, "RESUBMISSION", actor);
        });
        pipeline.submit(run);
    }

    /** Who sends files through the link in an email. */
    public static final String VENDOR = "Vendor";

    /** What the vendor has to send, in the words they may read. */
    public List<String> needed(UUID caseId) {
        return !"PENDING".equals(status(caseId)) ? List.of() : findings(caseId).stream().map(Finding::vendorMessage).filter(Objects::nonNull).distinct().toList();
    }

    /** Otherwise somebody could wait until a person has checked the papers, and then swap them. */
    private void requireNeeded(UUID caseId) {
        if (List.of("PENDING", "FAILED").contains(status(caseId)) && needed(caseId).isEmpty()) {
            throw new Problem(409, "We do not need anything from you at the moment, because a colleague is checking your registration. If something has changed, please call your usual contact in our team");
        }
    }

    /** Nobody needs more for one vendor. Every round reads all files of the case again, so without an end it would get slower and slower. */
    private static final int MOST_FILES = 60;
    private static final long MOST_BYTES = 200L << 20;

    private void store(UUID caseId, int round, List<Checked> files) {
        Set<String> taken = new HashSet<>(db.sql("select file_name from case_files where case_id = :c").param("c", caseId).query(String.class).list());
        long bytes = db.sql("select coalesce(sum(size_bytes), 0) from case_files where case_id = :c").param("c", caseId).query(Long.class).single()
                + files.stream().mapToLong(f -> f.file().content().length).sum();
        if (taken.size() + files.size() > MOST_FILES || bytes > MOST_BYTES) {
            throw new Problem(409, "There are already " + taken.size() + " files in this case, and it can hold up to " + MOST_FILES + " files or 200 MB. Start a new submission instead");
        }
        for (Checked f : files) {
            db.sql("""
                    insert into case_files (id, case_id, round, file_name, sha256, size_bytes, pages, content, original, original_kind)
                    values (:id,:c,:r,:n,:sha,:size,:p,:content,:original,:kind)""")
                    .param("id", UUID.randomUUID()).param("c", caseId).param("r", round).param("n", unique(f.file().name(), taken))
                    .param("sha", Hashes.sha256(f.file().content())).param("size", f.file().content().length)
                    .param("p", f.pages()).param("content", f.pdf())
                    .param("original", f.converted() == null ? null : f.file().content(), Types.BINARY)
                    .param("kind", f.converted(), Types.VARCHAR).update();
        }
    }

    /**
     * A free online database that is full refuses everything, also a decision and an email. So new files are refused a
     * little earlier, and the rest goes on working. Neon says how much fits into it, and on your own computer nobody does.
     */
    void requireRoom() {
        try {
            if (db.sql("""
                    select coalesce(case when most ~ '^[1-9][0-9]* ?[MGT]B$' then pg_database_size(current_database()) > 0.9 * pg_size_bytes(most) end, false)
                    from (select current_setting('neon.max_cluster_size', true) as most) neon""").query(Boolean.class).single()) throw new Problem(507, DatabaseConfig.FULL);
        } catch (DataAccessException e) {
            if (DatabaseConfig.gone(e)) throw e;
            log.warn("It is not known how full the database is: {}", e.toString());
        }
    }

    private List<Checked> checkAll(List<Upload> files) {
        if (files.isEmpty()) throw new Problem(400, "Choose at least one file");
        requireRoom();
        return files.stream().map(this::check).toList();
    }

    Checked check(Upload f) {
        try {
            ToPdf.Kind kind = ToPdf.kind(f.content());
            if (kind == ToPdf.Kind.PDF) return new Checked(f, SafePdf.check(f.content(), props.maxPages()), f.content(), null);
            // The same photo is asked for when it is chosen, when somebody looks at it and when it is sent.
            ToPdf.Result r = Kept.of(Hashes.sha256(f.content()), 0, "as a PDF", p -> p.pdf().length, () -> ToPdf.convert(f.content(), kind, props.maxPages()));
            return new Checked(f, r.pages(), r.pdf(), kind.name());
        } catch (ToPdf.Refused e) {
            throw new Problem(400, f.name() + " " + e.getMessage());
        } catch (IOException e) {
            throw new UncheckedIOException(e); // the app is being stopped
        }
    }

    /** The file as a PDF. A file that cannot be used is refused with the same words as when it is sent. */
    public byte[] preview(Upload f) {
        return check(f).pdf();
    }

    /**
     * What can be told about a file before it is sent.
     *
     * @param unsure pages that only AI can read, such as a photo or a design that we do not know
     */
    public record Recognised(List<Paper> papers, int unsure) {
        public record Paper(DocType type, int page) {}
    }

    /** Looks at the text of a file only. What is found here is a help for the person who uploads, and decides nothing. */
    public Recognised recognise(Upload f) {
        Checked c = check(f);
        try {
            TextReader.Result r = TextReader.read(f.name(), c.pdf());
            List<Recognised.Paper> papers = r.docs().stream().filter(d -> d.type() != DocType.OTHER).map(d -> new Recognised.Paper(d.type(), d.page())).toList();
            return new Recognised(papers, r.picturePages().size() + r.docs().size() - papers.size());
        } catch (IOException | Limits.Unreadable e) {
            return new Recognised(List.of(), c.pages());
        }
    }

    // ----------------------------------------------------------------- review

    /** Saves values typed by a reviewer and runs all the same checks again. */
    public void correct(UUID caseId, Map<String, String> changes, String reviewer, String note) {
        correct(caseId, null, changes, reviewer, note);
    }

    /** @param seen the run that was on the screen, or null when nobody says which one it was */
    public void correct(UUID caseId, UUID seen, Map<String, String> changes, String reviewer, String note) {
        String who = person(reviewer), why = typed(note, NOTE, "The note");
        if (changes.isEmpty()) throw new Problem(400, "Nothing was changed");
        changes.keySet().forEach(key -> {
            String[] parts = key.split("\\.", 2);
            if (parts.length != 2 || !EDITABLE.contains(parts[1])) throw new Problem(400, "Unknown field " + Clean.text(key, 100));
            try {
                DocType.valueOf(parts[0]);
            } catch (IllegalArgumentException e) {
                throw new Problem(400, "Unknown document " + Clean.text(parts[0], 100));
            }
        });
        UUID run = tx.execute(t -> {
            int round = requirePending(caseId);
            requireNewest(caseId, seen);
            Packet before = packet(caseId);
            Map<String, String> all = pipeline.overrides(caseId);
            all.remove(Packet.OLDER);
            List<String> log = new ArrayList<>();
            changes.forEach((key, value) -> {
                String[] parts = key.split("\\.", 2);
                String clean = typed(value, Clean.VALUE, RuleEngine.label(parts[1]));
                String old = before.written(DocType.valueOf(parts[0]), parts[1]);
                log.add(RuleEngine.label(parts[1]) + " on the " + DocType.valueOf(parts[0]).label + ": \""
                        + (old == null ? "" : old) + "\" to \"" + clean + "\"");
                all.put(key, clean);
                all.put(Packet.ROUND + parts[0], String.valueOf(round));
            });
            db.sql("update cases set overrides = cast(:o as jsonb) where id = :c").param("o", json.writeValueAsString(all)).param("c", caseId).update();
            pipeline.audit(caseId, who, "CORRECTED", String.join("; ", log) + (why.isEmpty() ? "" : ". Note: " + why));
            return pipeline.createRun(caseId, round, "CORRECTION", who);
        });
        pipeline.submit(run);
    }

    /** Runs the case again, for example after an error or once AI becomes available. */
    public void rerun(UUID caseId, String reviewer) {
        String who = person(reviewer);
        UUID run = tx.execute(t -> {
            int round = requirePending(caseId);
            pipeline.audit(caseId, who, "RUN_AGAIN", null);
            return pipeline.createRun(caseId, round, "RERUN", who);
        });
        pipeline.submit(run);
    }

    public void decide(UUID caseId, boolean approve, String reviewer, String note, boolean calledVendor, boolean tellVendor) {
        decide(caseId, null, approve, reviewer, note, calledVendor, false, tellVendor);
    }

    /**
     * @param seen         the run that was on the screen, or null when nobody says which one it was
     * @param somebodyElse the person has compared the vendor with the fraud list and says that it is not the one on it
     */
    public void decide(UUID caseId, UUID seen, boolean approve, String reviewer, String note, boolean calledVendor, boolean somebodyElse, boolean tellVendor) {
        String who = person(reviewer), why = typed(note, NOTE, "The reason");
        if (why.isEmpty()) throw new Problem(400, "Write a short reason. It goes into the audit trail");
        pipeline.whileDeciding(() -> {
            requirePending(caseId);
            requireNewest(caseId, seen);
            List<Finding> findings = findings(caseId);
            String listed = String.join(" and ", findings.stream().map(FraudCheck::entry).filter(Objects::nonNull).distinct().toList());
            Packet p = packet(caseId);
            Vendor onFile = null;
            if (approve) {
                if (!"PENDING".equals(status(caseId))) throw new Problem(409, "This run did not finish, so run it again before approving");
                List<Finding> open = RuleEngine.with(findings, Outcome.VENDOR_ACTION);
                if (!open.isEmpty()) {
                    throw new Problem(409, "This cannot be approved while something is missing or wrong: " + open.getFirst().title());
                }
                if (findings.stream().anyMatch(f -> f.code().equals("MANUAL_READ_NEEDED"))) {
                    throw new Problem(409, "Type in the details from the unread pages first, so the checks can run");
                }
                newInRecords(p, findings).ifPresent(f -> {
                    throw new Problem(409, "Our records have changed since this case was checked: " + f.title() + ". Press \"Run again\" and look at it once more");
                });
                if (findings.stream().anyMatch(f -> RuleEngine.NEEDS_A_CALL.contains(f.code())) && !calledVendor) {
                    throw new Problem(409, "Confirm that you called the vendor on the phone number we already had");
                }
                if (!listed.isEmpty() && !somebodyElse) {
                    throw new Problem(409, "Compare the vendor with " + listed + " on the fraud list and confirm that it is somebody else");
                }
                onFile = reference.known(p).orElse(null);
                if (findings.stream().noneMatch(f -> f.code().endsWith("_CHANGED")) && onFile != null) {
                    throw new Problem(409, "Another case has added this vendor since. Run this case again");
                }
                vendors.save(caseId, p, onFile, who);
            }
            Decision d = new Decision(approve ? Status.APPROVED : Status.REJECTED, null, why);
            db.sql("update cases set status = :s, owner = null, summary = :m, decided_by = :w, updated_at = now(), fraud = case when :s = 'APPROVED' and fraud is not null then 'CLEARED' else fraud end where id = :c")
                    .param("s", d.status().name()).param("m", d.summary()).param("w", who).param("c", caseId).update();
            pipeline.audit(caseId, who, "DECISION_" + d.status(), why + (calledVendor ? " (called the phone number on file)" : "")
                    + (approve && !listed.isEmpty() ? " (compared with " + listed + " on the fraud list, and it is somebody else)" : ""));
            var info = db.sql("select ref, respond_token from cases where id = :c").param("c", caseId).query().singleRow();
            if (onFile == null && !approve) onFile = reference.known(p).orElse(null);
            MailService.Message m = mail.compose((String) info.get("ref"), (String) info.get("respond_token"),
                    p.about("legalName"), p.about("email"), onFile,
                    reference.original(p, caseId).orElse(null), d,
                    approve ? findings.stream().filter(f -> f.code().equals(RuleEngine.TAKEN)).toList() : tellVendor ? findings : List.of(),
                    !approve && tellVendor ? why : null);
            pipeline.send(caseId, m, onFile, findings);
            return null;
        });
    }

    /**
     * A case can wait for days, and other cases go on in the meantime. Then the same bank account may belong to another
     * vendor by now, or an old form would undo a newer change.
     *
     * @return the first problem with our records that the person who decides has not seen
     */
    private Optional<Finding> newInRecords(Packet p, List<Finding> seen) {
        List<String> known = seen.stream().map(CaseService::what).toList();
        // The marks and the other vendors of the same upload are not looked at again here. Without them it seems that nothing else speaks against a new business.
        boolean held = !RuleEngine.stops(seen).isEmpty();
        return Stream.concat(FraudCheck.added(rules.fraud(p, reference.fraudList(), Map.of()), seen).stream(),
                RuleEngine.stops(rules.database(p, reference, List.of())).stream().filter(f -> !known.contains(what(f)) && !(held && RuleEngine.NOTHING_ELSE.contains(f.code())))).findFirst();
    }

    private static String what(Finding f) {
        return f.code() + " " + f.title() + " " + f.evidence();
    }

    // ---------------------------------------------------------------- reading

    public Packet packet(UUID caseId) {
        ReadResult read = db.sql("select read_result::text from runs where case_id = :c and read_result is not null order by queued_at desc limit 1")
                .param("c", caseId).query(String.class).optional()
                .map(s -> json.readValue(s, ReadResult.class))
                .orElse(new ReadResult(List.of(), List.of(), List.of(), List.of(), "nobody yet"));
        return new Packet(read, pipeline.overrides(caseId));
    }

    public List<Finding> findings(UUID caseId) {
        return db.sql("select " + CaseQueries.FINDINGS + " from runs where case_id = :c order by queued_at desc limit 1").param("c", caseId)
                .query(String.class).optional().map(s -> json.readValue(s, new TypeReference<List<Finding>>() {})).orElse(List.of());
    }

    public UUID byToken(String token) {
        return db.sql("select id from cases where respond_token = :t").param("t", Clean.text(token, 100)).query(UUID.class).optional()
                .orElseThrow(() -> new Problem(404, "This link is not valid"));
    }

    private String status(UUID caseId) {
        return db.sql("select status from cases where id = :c").param("c", caseId).query(String.class).single();
    }

    /** Locks the case row so two people cannot act on it at once. Returns the current round. */
    private int requirePending(UUID caseId) {
        var row = db.sql("select status, round from cases where id = :c for update").param("c", caseId).query().listOfRows();
        if (row.isEmpty()) throw new Problem(404, "This case does not exist");
        String status = (String) row.getFirst().get("status");
        if (status.equals("PROCESSING")) throw new Problem(409, "This case is still being processed. Try again in a moment");
        if (!status.equals("PENDING") && !status.equals("FAILED")) {
            throw new Problem(409, "This case is already closed (" + status.toLowerCase() + ")");
        }
        return (Integer) row.getFirst().get("round");
    }

    /** A page can be open for hours, and new papers can come in a second before somebody presses the button. */
    private void requireNewest(UUID caseId, UUID seen) {
        if (seen == null) return;
        UUID newest = db.sql("select id from runs where case_id = :c order by queued_at desc limit 1").param("c", caseId).query(UUID.class).single();
        if (!seen.equals(newest)) throw new Problem(409, "This case has changed since you opened it. Look at the newest papers and checks first");
    }

    private static final int NAME = 100, NOTE = 2000;
    /** The names under which the program writes into the audit trail. */
    private static final Set<String> OURS = Set.of("system", "rules", "vendor", "uploader", "ai investigator");

    public static String person(String name) {
        String s = typed(name, NAME, "Your name");
        if (s.isEmpty()) throw new Problem(400, "Enter your name. It goes into the audit trail");
        if (OURS.contains(s.toLowerCase(Locale.ROOT))) throw new Problem(400, "Enter your own name. In the audit trail, \"" + s + "\" stands for the program itself or for the vendor");
        return s;
    }

    /** What a person typed, without signs that the database cannot save. */
    private static String typed(String text, int most, String what) {
        String s = text == null ? "" : Clean.text(text.strip(), most + 1).strip();
        if (s.length() > most) throw new Problem(400, what + " can have up to " + most + " letters");
        return s;
    }

    private static String names(List<Checked> files) {
        return String.join(", ", files.stream().map(f -> f.file().name()).toList());
    }
}
