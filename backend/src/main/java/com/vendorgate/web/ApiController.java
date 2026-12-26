package com.vendorgate.web;

import com.vendorgate.cases.CaseQueries;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Accepted;
import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.cases.CaseService.Refused;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.DemoData;
import com.vendorgate.cases.InboxCopies;
import com.vendorgate.cases.Intake;
import com.vendorgate.cases.MailService;
import com.vendorgate.cases.Sheets;
import com.vendorgate.config.AppProperties;
import com.vendorgate.docs.GeminiReader;
import com.vendorgate.docs.PagePictures;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPack;
import com.vendorgate.synth.World;
import java.io.IOException;
import java.security.MessageDigest;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api")
public class ApiController {
    private final CaseService cases;
    private final CaseQueries queries;
    private final DemoData demo;
    private final GeminiReader ai;
    private final AppProperties props;
    private final JdbcClient db;
    private final InboxCopies copies;
    private final Intake intake;
    private final JsonMapper json;
    private final Sheets sheets;

    public ApiController(CaseService cases, CaseQueries queries, DemoData demo, GeminiReader ai, AppProperties props, JdbcClient db, InboxCopies copies,
                         Intake intake, JsonMapper json, Sheets sheets) {
        this.sheets = sheets;
        this.copies = copies;
        this.intake = intake;
        this.json = json;
        this.cases = cases;
        this.queries = queries;
        this.demo = demo;
        this.ai = ai;
        this.props = props;
        this.db = db;
    }

    private static final String STARTED = Instant.now().toString();

    /** Changes with every start, so a page left open knows when to load the new website. Does not touch the database. */
    @GetMapping("/version")
    Map<String, String> version() {
        return Map.of("started", STARTED);
    }

    @GetMapping("/status")
    Map<String, Object> status() {
        return Map.of("reminderMinutes", props.reminders().max() > 0 ? props.reminders().after().toMinutes() : 0, "aiReady", ai.available(), "aiModel", props.ai().model(), "aiUsedToday", ai.usedToday(),
                "aiDailyLimit", ai.limitToday(), "emailReady", props.mail().canSend(),
                "resetNeedsPin", !props.adminPin().isBlank(), "maxFiles", props.maxFilesPerRequest());
    }

    @GetMapping("/stats")
    Map<String, Object> stats() {
        return queries.stats();
    }

    // ------------------------------------------------------------------ cases

    /** All files are one vendor. If their forms say something else, every vendor gets a case. */
    @PostMapping("/cases")
    Accepted submit(@RequestParam("files") List<MultipartFile> files, @RequestParam(defaultValue = "false") boolean deepRead,
                    @RequestParam(defaultValue = "false") boolean stepMode) {
        return cases.submit(uploads(files), null, deepRead, null, "Uploader", stepMode);
    }

    public record Received(int accepted, List<Refused> refused) {}

    /**
     * A part of a folder or of many files. The id is made up by the website and is the same for all parts.
     *
     * @param folders a JSON list with the place of every file inside the chosen folder. Leave it out if there was no folder.
     */
    @PostMapping("/uploads/{id}/files")
    Received receive(@PathVariable UUID id, @RequestParam("files") List<MultipartFile> files, @RequestParam(required = false) String folders,
                     @RequestParam(defaultValue = "false") boolean deepRead) {
        List<Upload> uploads = uploads(files);
        List<String> where = folders == null ? null : json.readValue(folders, new TypeReference<List<String>>() {}).stream().map(f -> f == null ? "" : f).toList();
        if (where != null && where.size() != uploads.size()) throw new Problem(400, "Every file needs its folder");
        List<Refused> refused = intake.add(id, uploads, where, deepRead);
        return new Received(uploads.size() - refused.size(), refused);
    }

    /** All parts are here: read the files, sort them by vendor and check every vendor. */
    @PostMapping("/uploads/{id}/start")
    void start(@PathVariable UUID id) {
        intake.start(id);
    }

    @GetMapping("/uploads/{id}")
    Map<String, Object> upload(@PathVariable UUID id) {
        return intake.state(id);
    }

    /** For a case that holds the files of several vendors. */
    @PostMapping("/cases/{id}/split")
    Map<String, Integer> split(@PathVariable UUID id, @RequestBody RerunRequest r) {
        return Map.of("added", cases.split(id, r.reviewer()));
    }

    @GetMapping("/cases")
    Map<String, Object> list(@RequestParam(required = false) String status, @RequestParam(required = false) String owner,
                             @RequestParam(required = false) UUID batch, @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return queries.list(blankToNull(status), blankToNull(owner), batch, q, Math.max(0, page), Math.clamp(size, 1, 300));
    }

    @GetMapping("/cases/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return queries.detail(id);
    }

    /** The "Fetch original details" button. */
    @GetMapping("/cases/{id}/original")
    Map<String, Object> original(@PathVariable UUID id, @RequestParam(required = false) String q) {
        return queries.original(id, q);
    }

    @GetMapping("/cases/{id}/marks")
    Map<String, String> marks(@PathVariable UUID id) {
        return queries.marksOnForm(id);
    }

    /** Every detail of every document, with what is known about it and its place on the page. */
    @GetMapping("/cases/{id}/sheet")
    Map<String, Object> sheet(@PathVariable UUID id) {
        return sheets.of(id);
    }

    /** The button "List every detail with AI". */
    @PostMapping("/cases/{id}/look")
    Map<String, Integer> look(@PathVariable UUID id) {
        return Map.of("files", sheets.look(id));
    }

    @GetMapping("/cases/{id}/report.pdf")
    ResponseEntity<byte[]> report(@PathVariable UUID id) throws IOException {
        Map<String, Object> d = queries.detail(id);
        return pdf(ReportPdf.build(d, sheets.of(id), (file, page) -> PagePictures.jpeg(content(file), page, SCREEN_DPI)), d.get("ref") + "-report.pdf", true);
    }

    @GetMapping("/files/{id}")
    ResponseEntity<byte[]> file(@PathVariable UUID id) {
        var rows = db.sql("select file_name, content from case_files where id = :id").param("id", id).query().listOfRows();
        if (rows.isEmpty()) throw new Problem(404, "This file does not exist");
        String name = (String) rows.getFirst().get("file_name");
        return pdf((byte[]) rows.getFirst().get("content"), name.toLowerCase().endsWith(".pdf") ? name : name + ".pdf", false);
    }

    private static final int SCREEN_DPI = 110;

    private byte[] content(UUID file) {
        return db.sql("select content from case_files where id = :id").param("id", file).query(byte[].class).optional().orElseThrow(() -> new Problem(404, "This file does not exist"));
    }

    @GetMapping("/files/{id}/page/{page}")
    ResponseEntity<byte[]> page(@PathVariable UUID id, @PathVariable int page) {
        byte[] pdf = content(id);
        try {
            // A stored file never changes, so the browser may keep the picture.
            return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate()).body(PagePictures.jpeg(pdf, page, SCREEN_DPI));
        } catch (IOException e) {
            throw new Problem(404, "This page cannot be shown");
        }
    }

    /** A photo or Word file as the PDF that would be checked, so it can be looked at before it is sent. Nothing is saved. */
    @PostMapping("/preview")
    ResponseEntity<byte[]> preview(@RequestParam("file") MultipartFile file) {
        Upload u = uploads(List.of(file)).getFirst();
        return pdf(cases.preview(u), u.name() + ".pdf", false);
    }

    /** The photo or Word file exactly as it was sent. Always a download, never opened inside this website. */
    @GetMapping("/files/{id}/original")
    ResponseEntity<byte[]> originalFile(@PathVariable UUID id) {
        var rows = db.sql("select file_name, coalesce(original, content) as content from case_files where id = :id").param("id", id).query().listOfRows();
        if (rows.isEmpty()) throw new Problem(404, "This file does not exist");
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename((String) rows.getFirst().get("file_name"), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                .body((byte[]) rows.getFirst().get("content"));
    }

    @PostMapping("/cases/{id}/files")
    void addFiles(@PathVariable UUID id, @RequestParam("files") List<MultipartFile> files) {
        cases.resubmit(id, uploads(files), "Uploader");
    }

    public record Correction(Map<String, String> fields, String reviewer, String note) {}

    @PostMapping("/cases/{id}/corrections")
    void correct(@PathVariable UUID id, @RequestBody Correction c) {
        cases.correct(id, c.fields() == null ? Map.of() : c.fields(), c.reviewer(), c.note());
    }

    public record DecisionRequest(boolean approve, String reviewer, String note, boolean calledVendor, boolean tellVendor) {}

    @PostMapping("/cases/{id}/decision")
    void decide(@PathVariable UUID id, @RequestBody DecisionRequest d) {
        cases.decide(id, d.approve(), d.reviewer(), d.note(), d.calledVendor(), d.tellVendor());
    }

    public record RerunRequest(String reviewer) {}

    @PostMapping("/cases/{id}/rerun")
    void rerun(@PathVariable UUID id, @RequestBody RerunRequest r) {
        cases.rerun(id, r.reviewer());
    }

    // ------------------------------------------------- the vendor's own page

    /** Only what the vendor may know. Internal reasons are never included. */
    @GetMapping("/respond/{token}")
    Map<String, Object> respondInfo(@PathVariable String token) {
        UUID id = cases.byToken(token);
        db.sql("update cases set vendor_seen_at = now() where id = :id and status = 'PENDING'").param("id", id).update();
        var c = db.sql("select ref, vendor_name, status from cases where id = :id").param("id", id).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ref", c.get("ref"));
        out.put("vendorName", c.get("vendor_name"));
        out.put("status", c.get("status"));
        out.put("needed", "PENDING".equals(c.get("status"))
                ? cases.findings(id).stream().map(Finding::vendorMessage).filter(Objects::nonNull).distinct().toList() : List.of());
        return out;
    }

    @PostMapping("/respond/{token}")
    void respond(@PathVariable String token, @RequestParam("files") List<MultipartFile> files) {
        cases.resubmit(cases.byToken(token), uploads(files), "Vendor");
    }

    // ---------------------------------------------------------------- vendors

    @GetMapping("/vendors")
    List<Map<String, Object>> vendors(@RequestParam(defaultValue = "") String q) {
        return db.sql("""
                select v.id, v.vendor_code as "vendorCode", v.legal_name as "legalName", v.trade_name as "tradeName",
                       v.entity_type as "entityType", v.pan, v.gstin, v.state, v.email, v.phone, v.bank_name as "bankName",
                       v.account_number as "accountNumber", v.ifsc, v.country, v.tax_number as "taxNumber", v.bank_code as "bankCode", v.onboarded_at as "onboardedAt", v.source_case_id as "caseId",
                       (select count(*) from vendor_history h where h.vendor_id = v.id) as "changes"
                from vendors v
                where v.legal_name ilike :q or v.trade_name ilike :q or v.pan ilike :q or v.vendor_code ilike :q
                order by v.id desc limit 300""").param("q", "%" + q.strip() + "%").query().listOfRows();
    }

    @GetMapping("/vendors/{id}/history")
    List<Map<String, Object>> history(@PathVariable long id) {
        return db.sql("""
                select changed_at as "changedAt", field, old_value as "oldValue", new_value as "newValue", actor, case_id as "caseId"
                from vendor_history where vendor_id = :id order by id desc""").param("id", id).query().listOfRows();
    }

    // -------------------------------------------------------------- mailboxes

    /** Stands for the emails to vendors whose address nobody knows. */
    private static final String NO_ADDRESS = "none";
    private static final String MAIL = "\n" + """
            from emails e join cases c on c.id = e.case_id
            where (cast(:q as text) is null or e.to_address ilike :q or e.subject ilike :q or c.vendor_name ilike :q or c.ref ilike :q)
              and (cast(:b as uuid) is null or c.batch_id = cast(:b as uuid))""";

    /** Every email that was ever written is counted here: one row per address, newest first, and the ones without an address. */
    @GetMapping("/mailboxes")
    Map<String, Object> mailboxes(@RequestParam(required = false) String q, @RequestParam(required = false) UUID batch) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("boxes", db.sql("""
                select coalesce(lower(e.to_address), 'none') as "address", count(*) as "count", max(e.created_at) as "latestAt",
                       (array_agg(e.subject order by e.created_at desc))[1] as "latestSubject",
                       (array_agg(c.vendor_name order by e.created_at desc))[1] as "vendorName\"""" + MAIL + " group by 1 order by 3 desc")
                .param("q", like(q)).param("b", batch).query().listOfRows());
        out.put("total", mail("select count(*)" + MAIL, null, q, batch).query(Long.class).single());
        out.put("inbox", copies.state());
        return out;
    }

    /** @param address one mailbox, "none" for the emails without an address, or nothing for all of them */
    @GetMapping("/mailboxes/messages")
    Map<String, Object> messages(@RequestParam(required = false) String address, @RequestParam(required = false) String q,
                                 @RequestParam(required = false) UUID batch, @RequestParam(defaultValue = "50") int size) {
        String which = MAIL + (address == null ? "" : address.equals(NO_ADDRESS) ? " and e.to_address is null" : " and lower(e.to_address) = lower(:a)");
        long total = mail("select count(*)" + which, address, q, batch).query(Long.class).single();
        List<Map<String, Object>> rows = mail("""
                select e.id, e.kind, e.to_address as "to", e.subject, e.body, e.created_at as "createdAt", e.case_id as "caseId", c.ref, c.vendor_name as "vendorName",
                       c.batch_id is not null as "bulk", e.status, e.detail, e.copy_status as "copyStatus", e.copy_to as "copyTo",
                       e.copy_sent_at as "copySentAt", e.copy_next as "copyNext", e.copy_problem as "copyProblem\"""" + which
                + " order by e.created_at desc, e.id limit :size", address, q, batch).param("size", Math.clamp(size, 1, 2000)).query().listOfRows();
        rows.forEach(m -> m.put("from", MailService.FROM));
        return Map.of("total", total, "rows", rows);
    }

    private JdbcClient.StatementSpec mail(String sql, String address, String q, UUID batch) {
        var s = db.sql(sql).param("q", like(q)).param("b", batch);
        return address == null || address.equals(NO_ADDRESS) ? s : s.param("a", address);
    }

    private static String like(String q) {
        return CaseQueries.like(q);
    }

    /** The button "Send them to my inbox". */
    @PostMapping("/mailboxes/copies")
    Map<String, Integer> sendMissingCopies() {
        return Map.of("queued", copies.sendMissing());
    }

    // ---------------------------------------------------------------- samples

    @GetMapping("/samples")
    List<Map<String, Object>> samples() {
        return Arrays.stream(Scenario.values()).map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.name());
            m.put("title", s.title);
            m.put("description", s.description);
            m.put("expected", s.expected.name());
            m.put("expectedOwner", s.expectedOwner);
            m.put("scanned", s.scanned);
            m.put("variants", World.VARIANTS);
            return m;
        }).toList();
    }

    /** Sends a sample through exactly the same process as an uploaded file. */
    @PostMapping("/samples/{scenario}/run")
    Accepted runSample(@PathVariable Scenario scenario, @RequestParam(defaultValue = "0") int variant,
                       @RequestParam(defaultValue = "false") boolean stepMode) {
        int v = Math.floorMod(variant, World.VARIANTS);
        return cases.submit(List.of(new Upload(PacketFactory.fileName(scenario, v), PacketFactory.build(scenario, v))), null, false,
                scenario.name(), "Sample", stepMode);
    }

    @GetMapping("/samples/{scenario}/pdf")
    ResponseEntity<byte[]> samplePdf(@PathVariable Scenario scenario, @RequestParam(defaultValue = "0") int variant,
                                     @RequestParam(defaultValue = "false") boolean corrected) {
        int v = Math.floorMod(variant, World.VARIANTS);
        return corrected ? pdf(PacketFactory.buildCorrected(scenario, v), "corrected-" + PacketFactory.fileName(scenario, v), true)
                : pdf(PacketFactory.build(scenario, v), PacketFactory.fileName(scenario, v), true);
    }

    /** All test files plus the expected answers, for trying the bulk upload. */
    @GetMapping("/samples/pack.zip")
    ResponseEntity<StreamingResponseBody> pack(@RequestParam(defaultValue = "15") int perScenario) {
        int n = Math.clamp(perScenario, 1, World.VARIANTS);
        StreamingResponseBody body = out -> {
            try (ZipOutputStream zip = new ZipOutputStream(out)) {
                StringBuilder answers = new StringBuilder("file,expected_status,waiting_for,main_reason\n");
                for (Scenario s : Scenario.values()) {
                    for (int v = 0; v < n; v++) {
                        zip.putNextEntry(new ZipEntry(PacketFactory.fileName(s, v)));
                        zip.write(PacketFactory.build(s, v));
                        zip.closeEntry();
                        answers.append(PacketFactory.fileName(s, v)).append(',').append(s.expected).append(',')
                                .append(s.expectedOwner == null ? "" : s.expectedOwner).append(',').append(s.expectedCode).append('\n');
                    }
                }
                zip.putNextEntry(new ZipEntry("expected-answers.csv"));
                zip.write(answers.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        };
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"test-submissions.zip\"").body(body);
    }

    /** Hundreds of right, wrong and incomplete submissions for testing by hand, with a checklist. */
    @GetMapping("/samples/test-cases.zip")
    ResponseEntity<StreamingResponseBody> testCases() {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"test-cases.zip\"").body(TestPack::write);
    }

    /** Made-up businesses from other countries and in other languages, in many designs, with a checklist. */
    @GetMapping("/samples/foreign-test-cases.zip")
    ResponseEntity<ClassPathResource> foreignTestCases() {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"foreign-test-cases.zip\"").body(new ClassPathResource("samples/foreign-test-cases.zip"));
    }

    // ------------------------------------------------------------------- demo

    public record ResetRequest(String pin) {}

    @PostMapping("/admin/reset")
    void reset(@RequestBody ResetRequest r) {
        String pin = props.adminPin();
        if (!pin.isBlank() && !MessageDigest.isEqual(pin.getBytes(), String.valueOf(r.pin()).getBytes())) {
            throw new Problem(403, "That PIN is not right");
        }
        if (db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() > 0) {
            throw new Problem(409, "Some cases are still being processed. Try again when they finish");
        }
        demo.reset();
    }

    // ---------------------------------------------------------------- helpers

    private List<Upload> uploads(List<MultipartFile> files) {
        if (files.size() > props.maxFilesPerRequest()) throw new Problem(400, "Send at most " + props.maxFilesPerRequest() + " files at a time");
        return files.stream().map(f -> {
            try {
                String name = f.getOriginalFilename() == null ? "document.pdf" : f.getOriginalFilename().replaceAll(".*[/\\\\]", "");
                name = name.replaceAll("[\\p{Cntrl}\"]", "_");
                return new Upload(name.length() > 120 ? name.substring(name.length() - 120) : name, f.getBytes());
            } catch (IOException e) {
                throw new Problem(400, "A file could not be received. Try again");
            }
        }).toList();
    }

    private static ResponseEntity<byte[]> pdf(byte[] content, String name, boolean download) {
        ContentDisposition d = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(name, java.nio.charset.StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, d.toString())
                .header("X-Content-Type-Options", "nosniff").body(content);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
