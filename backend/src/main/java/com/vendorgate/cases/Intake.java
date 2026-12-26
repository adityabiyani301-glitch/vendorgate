package com.vendorgate.cases;

import com.vendorgate.cases.CaseService.Checked;
import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.cases.CaseService.Refused;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.config.AppProperties;
import com.vendorgate.docs.DocumentReader;
import com.vendorgate.docs.DocumentReader.InputFile;
import com.vendorgate.docs.Hashes;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Sorter;
import jakarta.annotation.PreDestroy;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes a folder or a pile of files. Every file is read first, then the files are sorted by vendor, and every vendor gets
 * a case of its own. The files wait in the database, so a restart loses nothing.
 */
@Service
public class Intake {
    private static final Logger log = LoggerFactory.getLogger(Intake.class);

    private record Waiting(UUID id, String fileName, byte[] content, String originalKind) {}

    private record Seen(UUID id, String folder, String fileName, String read) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final CaseService cases;
    private final Pipeline pipeline;
    private final DocumentReader reader;
    private final ExecutorService workers;

    public Intake(JdbcClient db, TransactionTemplate tx, JsonMapper json, CaseService cases, Pipeline pipeline, DocumentReader reader, AppProperties props) {
        this.db = db;
        this.tx = tx;
        this.json = json;
        this.cases = cases;
        this.pipeline = pipeline;
        this.reader = reader;
        int n = Math.max(props.workers(), Math.min(6, Runtime.getRuntime().availableProcessors() / 2));
        this.workers = Executors.newFixedThreadPool(Math.max(1, n), Thread.ofPlatform().name("sorting-", 1).factory());
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        db.sql("delete from uploads where status = 'RECEIVING' and created_at < now() - interval '1 day'").update();
        db.sql("select id from uploads where status = 'SORTING' order by created_at").query(UUID.class).list().forEach(this::sort);
    }

    @PreDestroy
    void stop() {
        workers.shutdown();
    }

    /**
     * Can be called many times for one upload, because hundreds of files do not fit into one request.
     *
     * @param folders where each file was inside the chosen folder, or null for files that were chosen one by one
     * @return the files that cannot be used. One bad file must not stop the rest.
     */
    public List<Refused> add(UUID upload, List<Upload> files, List<String> folders, boolean deepRead) {
        db.sql("insert into uploads (id, deep_read) values (:id, :d) on conflict (id) do nothing").param("id", upload).param("d", deepRead).update();
        if (!"RECEIVING".equals(db.sql("select status from uploads where id = :id").param("id", upload).query(String.class).single())) {
            throw new Problem(409, "This upload is already being processed. Start a new one");
        }
        List<Refused> refused = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            Upload f = files.get(i);
            try {
                Checked c = cases.check(f);
                db.sql("""
                        insert into upload_files (id, upload_id, folder, file_name, sha256, size_bytes, pages, content, original, original_kind)
                        values (:id,:u,:folder,:n,:sha,:size,:p,:content,:original,:kind)""")
                        .param("id", UUID.randomUUID()).param("u", upload).param("folder", folders == null ? null : folders.get(i), Types.VARCHAR)
                        .param("n", f.name()).param("sha", Hashes.sha256(f.content())).param("size", f.content().length).param("p", c.pages())
                        .param("content", c.pdf()).param("original", c.converted() == null ? null : f.content(), Types.BINARY)
                        .param("kind", c.converted(), Types.VARCHAR).update();
            } catch (Problem p) {
                // Many folders can hold a "form.pdf", so the message says which one it is.
                String in = folders == null || folders.get(i).isEmpty() ? "" : folders.get(i) + "/";
                refused.add(new Refused(f.name(), in + p.getMessage()));
            }
        }
        return refused;
    }

    /** Every file is here, so the sorting can begin. */
    public void start(UUID upload) {
        if (db.sql("update uploads set status = 'SORTING' where id = :id and status = 'RECEIVING'").param("id", upload).update() == 1) sort(upload);
    }

    private void sort(UUID upload) {
        List<UUID> files = db.sql("select id from upload_files where upload_id = :u and not seen order by position").param("u", upload).query(UUID.class).list();
        boolean deep = db.sql("select deep_read from uploads where id = :u").param("u", upload).query(Boolean.class).single();
        AtomicInteger left = new AtomicInteger(files.size());
        if (files.isEmpty()) finish(upload);
        for (UUID file : files) {
            workers.submit(() -> {
                look(file, deep);
                if (left.decrementAndGet() == 0) finish(upload);
            });
        }
    }

    private void look(UUID file, boolean deep) {
        ReadResult read = null;
        try {
            var found = db.sql("select id, file_name, content, original_kind from upload_files where id = :f").param("f", file).query(Waiting.class).optional();
            if (found.isEmpty()) return; // the demo data was reset
            Waiting w = found.get();
            read = reader.readEarly(new InputFile(w.fileName(), w.content(), w.originalKind() != null), deep);
        } catch (Exception e) {
            // It gets a case of its own, where the same error is shown together with "Run again".
            log.warn("File {} could not be read while sorting", file, e);
        }
        db.sql("update upload_files set seen = true, read_result = cast(:r as jsonb) where id = :f")
                .param("r", read == null ? null : json.writeValueAsString(read), Types.VARCHAR).param("f", file).update();
    }

    private void finish(UUID upload) {
        try {
            List<UUID> runs = tx.execute(t -> makeCases(upload));
            runs.forEach(pipeline::submit);
        } catch (RejectedExecutionException e) {
            log.info("The app is stopping. The upload goes on after the next start");
        } catch (RuntimeException e) {
            log.error("Upload {} could not be sorted", upload, e);
            db.sql("update uploads set status = 'FAILED' where id = :u").param("u", upload).update();
        }
    }

    private List<UUID> makeCases(UUID upload) {
        int open = db.sql("""
                update uploads set status = 'DONE', files = (select count(*) from upload_files where upload_id = :u)
                where id = :u and status = 'SORTING'""").param("u", upload).update();
        if (open == 0) return List.of();
        boolean deep = db.sql("select deep_read from uploads where id = :u").param("u", upload).query(Boolean.class).single();
        List<Seen> files = db.sql("select id, folder, file_name, read_result::text as read from upload_files where upload_id = :u order by position")
                .param("u", upload).query(Seen.class).list();
        List<Sorter.Item> items = files.stream().map(f -> new Sorter.Item(f.folder(), docs(f))).toList();
        List<List<Integer>> vendors = new ArrayList<>(Sorter.vendors(items, false));
        vendors.sort(Comparator.comparing(List::getFirst)); // the case numbers follow the order of the files
        List<UUID> runs = new ArrayList<>();
        for (List<Integer> vendor : vendors) {
            Pipeline.NewCase c = pipeline.newCase(upload, deep, null, false);
            Set<String> names = new HashSet<>();
            List<String> sent = new ArrayList<>();
            for (int i : vendor) {
                Seen f = files.get(i);
                String name = CaseService.unique(f.fileName(), names);
                db.sql("""
                        insert into case_files (id, case_id, round, file_name, sha256, size_bytes, pages, content, original, original_kind)
                        select id, :c, 1, :n, sha256, size_bytes, pages, content, original, original_kind from upload_files where id = :f""")
                        .param("c", c.id()).param("n", name).param("f", f.id()).update();
                sent.add(f.folder() == null || f.folder().isEmpty() ? name : f.folder() + "/" + name);
            }
            pipeline.audit(c.id(), "Uploader", "SUBMITTED", String.join(", ", sent));
            runs.add(pipeline.createRun(c.id(), 1, "UPLOAD", "Uploader"));
        }
        db.sql("delete from upload_files where upload_id = :u").param("u", upload).update();
        return runs;
    }

    private List<DocRead> docs(Seen f) {
        return f.read() == null ? List.of() : json.readValue(f.read(), ReadResult.class).docs();
    }

    /** How far it is. Uploads from before this page existed, and files that were split later, only have their cases. */
    public Map<String, Object> state(UUID upload) {
        long vendors = db.sql("select count(*) from cases where batch_id = :u").param("u", upload).query(Long.class).single();
        var row = db.sql("""
                select u.status, case when u.status in ('DONE', 'FAILED') then u.files else (select count(*) from upload_files where upload_id = u.id) end as files,
                       (select count(*) from upload_files where upload_id = u.id and seen) as read
                from uploads u where u.id = :u""").param("u", upload).query().listOfRows();
        if (!row.isEmpty()) {
            var r = row.getFirst();
            return Map.of("status", r.get("status"), "files", r.get("files"), "read", r.get("read"), "vendors", vendors);
        }
        if (vendors == 0) throw new Problem(404, "This upload does not exist");
        long files = db.sql("select count(*) from case_files f join cases c on c.id = f.case_id where c.batch_id = :u and f.round = 1").param("u", upload).query(Long.class).single();
        return Map.of("status", "DONE", "files", files, "read", files, "vendors", vendors);
    }
}
