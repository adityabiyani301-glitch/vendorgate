package com.vendorgate.cases;


import com.vendorgate.config.AppProperties;
import com.vendorgate.docs.Hashes;
import com.vendorgate.docs.ToPdf;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.Sorter;
import java.io.IOException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Everything a person can do with a case: submit, resubmit, correct, decide. */
@Service
public class CaseService {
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
    private final JsonMapper json;
    private final AppProperties props;


    public CaseService(JdbcClient db, TransactionTemplate tx, Pipeline pipeline, DbReference reference, VendorBook vendors,
                       MailService mail, JsonMapper json, AppProperties props) {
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
        List<Checked> checked = checkAll(files);
        UUID[] run = new UUID[1];
        Pipeline.NewCase c = tx.execute(t -> {
            Pipeline.NewCase n = pipeline.newCase(batchId, deepRead, sample, stepMode);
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
            List<UUID> started = new ArrayList<>(pipeline.split(caseId, vendors.stream().map(v -> v.stream().map(i -> (UUID) files.get(i).get("id")).toList()).toList(), who));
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
        List<Checked> checked = checkAll(files);
        UUID run = tx.execute(t -> {
            requirePending(caseId);
            int round = db.sql("update cases set round = round + 1 where id = :c returning round").param("c", caseId).query(Integer.class).single();
            store(caseId, round, checked);
            pipeline.audit(caseId, actor, "RESUBMITTED", names(checked));
            return pipeline.createRun(caseId, round, "RESUBMISSION", actor);
        });
        pipeline.submit(run);
    }

    private void store(UUID caseId, int round, List<Checked> files) {
        Set<String> taken = new HashSet<>(db.sql("select file_name from case_files where case_id = :c").param("c", caseId).query(String.class).list());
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

    private List<Checked> checkAll(List<Upload> files) {
        if (files.isEmpty()) throw new Problem(400, "Choose at least one file");
        return files.stream().map(this::check).toList();
    }

    Checked check(Upload f) {
        try {
            ToPdf.Kind kind = ToPdf.kind(f.content());
            if (kind == ToPdf.Kind.PDF) return new Checked(f, pages(f), f.content(), null);
            ToPdf.Result r = ToPdf.convert(f.content(), kind, props.maxPages());
            return new Checked(f, r.pages(), r.pdf(), kind.name());
        } catch (ToPdf.Refused e) {
            throw new Problem(400, f.name() + " " + e.getMessage());
        }
    }

    /** The file as a PDF. A file that cannot be used is refused with the same words as when it is sent. */
    public byte[] preview(Upload f) {
        return check(f).pdf();
    }

    private int pages(Upload f) {
        try (PDDocument doc = Loader.loadPDF(f.content())) {
            int n = doc.getNumberOfPages();
            if (n == 0) throw new Problem(400, f.name() + " has no pages");
            if (n > props.maxPages()) throw new Problem(400, f.name() + " has " + n + " pages. The limit is " + props.maxPages());
            return n;
        } catch (InvalidPasswordException e) {
            throw new Problem(400, f.name() + " is protected by a password. Remove the password and try again");
        } catch (IOException e) {
            throw new Problem(400, f.name() + " is damaged and cannot be opened");
        }
    }

    // ----------------------------------------------------------------- review

    /** Saves values typed by a reviewer and runs all the same checks again. */
    public void correct(UUID caseId, Map<String, String> changes, String reviewer, String note) {
        String who = person(reviewer);
        if (changes.isEmpty()) throw new Problem(400, "Nothing was changed");
        changes.keySet().forEach(key -> {
            String[] parts = key.split("\\.", 2);
            if (parts.length != 2 || !EDITABLE.contains(parts[1])) throw new Problem(400, "Unknown field " + key);
            try {
                DocType.valueOf(parts[0]);
            } catch (IllegalArgumentException e) {
                throw new Problem(400, "Unknown document " + parts[0]);
            }
        });
        UUID run = tx.execute(t -> {
            int round = requirePending(caseId);
            Packet before = packet(caseId);
            Map<String, String> all = new LinkedHashMap<>(pipeline.overrides(caseId));
            List<String> log = new ArrayList<>();
            changes.forEach((key, value) -> {
                String clean = value == null ? "" : value.strip();
                String[] parts = key.split("\\.", 2);
                String old = before.written(DocType.valueOf(parts[0]), parts[1]);
                log.add(RuleEngine.label(parts[1]) + " on the " + DocType.valueOf(parts[0]).label + ": \""
                        + (old == null ? "" : old) + "\" to \"" + clean + "\"");
                all.put(key, clean);
            });
            db.sql("update cases set overrides = cast(:o as jsonb) where id = :c").param("o", json.writeValueAsString(all)).param("c", caseId).update();
            pipeline.audit(caseId, who, "CORRECTED", String.join("; ", log) + (note == null || note.isBlank() ? "" : ". Note: " + note.strip()));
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
        String who = person(reviewer);
        if (note == null || note.isBlank()) throw new Problem(400, "Write a short reason. It goes into the audit trail");
        pipeline.whileDeciding(() -> {
            requirePending(caseId);
            List<Finding> findings = findings(caseId);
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
                if (findings.stream().anyMatch(f -> f.code().equals("BANK_DETAILS_CHANGED")) && !calledVendor) {
                    throw new Problem(409, "Confirm that you called the vendor on the phone number we already had");
                }
                onFile = reference.known(p).orElse(null);
                if (findings.stream().noneMatch(f -> f.code().endsWith("_CHANGED")) && onFile != null) {
                    throw new Problem(409, "Another case has added this vendor since. Run this case again");
                }
                vendors.save(caseId, p, onFile, who);
            }
            Decision d = new Decision(approve ? Status.APPROVED : Status.REJECTED, null, note.strip());
            db.sql("update cases set status = :s, owner = null, summary = :m, decided_by = :w, updated_at = now() where id = :c")
                    .param("s", d.status().name()).param("m", d.summary()).param("w", who).param("c", caseId).update();
            pipeline.audit(caseId, who, "DECISION_" + d.status(), note.strip() + (calledVendor ? " (called the phone number on file)" : ""));
            var info = db.sql("select ref, respond_token from cases where id = :c").param("c", caseId).query().singleRow();
            if (onFile == null && !approve) onFile = reference.known(p).orElse(null);
            MailService.Message m = mail.compose((String) info.get("ref"), (String) info.get("respond_token"),
                    p.about("legalName"), p.about("email"), onFile,
                    reference.original(p, caseId).orElse(null), d,
                    approve ? findings.stream().filter(f -> f.code().equals(RuleEngine.TAKEN)).toList() : tellVendor ? findings : List.of(),
                    !approve && tellVendor ? note.strip() : null);
            pipeline.audit(caseId, "System", "EMAIL_" + m.kind(), mail.deliver(caseId, m));
            return null;
        });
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
        return db.sql("select findings::text from runs where case_id = :c order by queued_at desc limit 1").param("c", caseId)
                .query(String.class).optional().map(s -> json.readValue(s, new TypeReference<List<Finding>>() {})).orElse(List.of());
    }

    public UUID byToken(String token) {
        return db.sql("select id from cases where respond_token = :t").param("t", token).query(UUID.class).optional()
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

    private static String person(String name) {
        if (name == null || name.isBlank()) throw new Problem(400, "Enter your name. It goes into the audit trail");
        return name.strip();
    }

    private static String names(List<Checked> files) {
        return String.join(", ", files.stream().map(f -> f.file().name()).toList());
    }
}
