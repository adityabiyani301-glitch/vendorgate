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
import com.vendorgate.cases.Related;
import com.vendorgate.cases.Reminders;
import com.vendorgate.cases.Reserve;
import com.vendorgate.cases.Sheets;
import com.vendorgate.cases.TrySamples;
import com.vendorgate.config.AppProperties;
import com.vendorgate.docs.Clean;
import com.vendorgate.docs.GeminiReader;
import com.vendorgate.docs.Kept;
import com.vendorgate.docs.Marks;
import com.vendorgate.docs.PagePictures;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.synth.ForeignPack;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import com.vendorgate.synth.TestPack;
import com.vendorgate.synth.World;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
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
import tools.jackson.core.JacksonException;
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
    private final Downloads downloads;
    private final Reminders reminders;
    private final TrySamples trying;
    private final Related related;
    private final Reserve reserve;
    private final String otherHome;

    /** @param otherHome the address of a second copy of this website, at another company and with the same database. Or nothing */
    public ApiController(CaseService cases, CaseQueries queries, DemoData demo, GeminiReader ai, AppProperties props, JdbcClient db, InboxCopies copies,
                         Intake intake, JsonMapper json, Sheets sheets, Downloads downloads, Reminders reminders, TrySamples trying, Related related, Reserve reserve,
                         @Value("${OTHER_HOME:}") String otherHome) {
        this.otherHome = AppProperties.address(otherHome);
        this.reserve = reserve;
        this.reminders = reminders;
        this.trying = trying;
        this.related = related;
        this.downloads = downloads;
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

    /**
     * @param aiResting it is set up, but it may not send more pictures before tomorrow
     * @param reserve   whether the second database could take over today, in words
     */
    record Status(long reminderMinutes, boolean aiReady, boolean aiResting, String aiModel, int aiUsedToday, int aiDailyLimit, boolean emailReady, boolean resetNeedsPin,
                  int maxFiles, boolean onReserve, String reserve, String otherHome) {}

    @GetMapping("/status")
    Status status() {
        boolean resting = ai.available() && ai.resting();
        return new Status(props.reminders().max() > 0 ? props.reminders().after().toMinutes() : 0, ai.available() && !resting, resting, props.ai().model(), ai.usedToday(), ai.limitToday(),
                props.mail().canSend(), !props.adminPin().isBlank(), props.maxFilesPerRequest(), reserve.on(), reserve.state(), otherHome);
    }

    @GetMapping("/stats")
    Map<String, Object> stats() {
        return queries.stats();
    }

    // ------------------------------------------------------------------ cases

    /**
     * All files are one vendor. If their forms say something else, every vendor gets a case.
     *
     * @param id made up by the website, and the same when it sends everything once more because it got no answer
     */
    @PostMapping("/cases")
    Accepted submit(@RequestParam("files") List<MultipartFile> files, @RequestParam(defaultValue = "false") boolean deepRead,
                    @RequestParam(defaultValue = "false") boolean stepMode, @RequestParam(required = false) UUID id) throws IOException {
        return take(files, uploads -> cases.submitOnce(id == null ? UUID.randomUUID() : id, uploads, deepRead, stepMode));
    }

    public record Received(int accepted, List<Refused> refused) {}

    /**
     * A part of a folder or of many files. The id is made up by the website and is the same for all parts.
     *
     * @param folders a JSON list with the place of every file inside the chosen folder. Leave it out if there was no folder.
     */
    @PostMapping("/uploads/{id}/files")
    Received receive(@PathVariable UUID id, @RequestParam("files") List<MultipartFile> files, @RequestParam(required = false) String folders,
                     @RequestParam(defaultValue = "false") boolean deepRead) throws IOException {
        List<String> where = folders == null ? null : folders(folders);
        if (where != null && where.size() != files.size()) throw new Problem(400, "Every file needs its folder");
        return take(files, uploads -> {
            List<Refused> refused = intake.add(id, uploads, where, deepRead);
            return new Received(uploads.size() - refused.size(), refused);
        });
    }

    private List<String> folders(String list) {
        try {
            List<String> all = json.readValue(list, new TypeReference<List<String>>() {});
            if (all != null) return all.stream().map(f -> f == null ? "" : Clean.text(f, 500)).toList();
        } catch (JacksonException e) {
            // Not a list, so it did not come from the website.
        }
        throw new Problem(400, "Every file needs its folder");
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
                             @RequestParam(required = false) String fraud, @RequestParam(required = false) UUID batch,
                             @RequestParam(required = false) String reason, @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return queries.list(blankToNull(status), blankToNull(owner), blankToNull(fraud), batch, blankToNull(reason), q, Math.max(0, page), Math.clamp(size, 1, 300));
    }

    @GetMapping("/cases/{id}")
    Map<String, Object> detail(@PathVariable UUID id) {
        return queries.detail(id);
    }

    /** Other vendors and cases that share something with this one, each with the details of both side by side. */
    @GetMapping("/cases/{id}/like")
    Map<String, Object> like(@PathVariable UUID id) {
        return related.of(id);
    }

    /** The "Fetch original details" button. */
    @GetMapping("/cases/{id}/original")
    Map<String, Object> original(@PathVariable UUID id, @RequestParam(required = false) String q) throws IOException {
        return Room.FILES.withBytes(memoryFor(id), () -> queries.original(id, q));
    }

    @GetMapping("/cases/{id}/marks")
    Map<String, String> marks(@PathVariable UUID id) throws IOException {
        return Room.FILES.withBytes(memoryFor(id), () -> queries.marksOnForm(id));
    }

    /** Every detail of every document, with what is known about it and its place on the page. */
    @GetMapping("/cases/{id}/sheet")
    Map<String, Object> sheet(@PathVariable UUID id) throws IOException {
        return Room.FILES.withBytes(memoryFor(id), () -> sheets.of(id));
    }

    /** The button "List every detail with AI". */
    @PostMapping("/cases/{id}/look")
    Map<String, Integer> look(@PathVariable UUID id) {
        return Map.of("files", sheets.look(id));
    }

    @GetMapping("/cases/{id}/report.pdf")
    void report(@PathVariable UUID id, HttpServletResponse answer) throws IOException {
        Map<String, Object> d = queries.detail(id);
        Room.REPORTS.with(() -> Room.FILES.withBytes(memoryFor(id), () -> {
            byte[] report = ReportPdf.build(d, sheets.of(id), this::picture);
            return write(answer, MediaType.APPLICATION_PDF, ContentDisposition.attachment(), d.get("ref") + "-report.pdf", report);
        }));
    }

    @GetMapping("/files/{id}")
    void file(@PathVariable UUID id, HttpServletResponse answer) throws IOException {
        String name = fileName(id);
        Room.FILES.withBytes(memoryFor(id), () -> write(answer, MediaType.APPLICATION_PDF, ContentDisposition.inline(), name.toLowerCase().endsWith(".pdf") ? name : name + ".pdf", content(id)));
    }

    private static final int SCREEN_DPI = 110;
    private static final String PICTURE = "picture";

    /** A page as it is shown on the screen and in the report. */
    private byte[] picture(UUID file, int page) throws IOException {
        return Kept.of(file, page, PICTURE, p -> p.length, () -> PagePictures.jpeg(content(file), page, SCREEN_DPI));
    }

    private String fileName(UUID file) {
        return db.sql("select file_name from case_files where id = :id").param("id", file).query(String.class).optional().orElseThrow(() -> new Problem(404, "This file does not exist"));
    }

    private byte[] content(UUID file) {
        return db.sql("select content from case_files where id = :id").param("id", file).query(byte[].class).optional().orElseThrow(() -> new Problem(404, "This file does not exist"));
    }

    /** Bytes of memory that are needed to show the largest file of a case, or one file. The database sends it as text, which is twice as long, and both are there for a moment. */
    private long memoryFor(UUID caseOrFile) {
        return 3 * db.sql("select coalesce(max(greatest(octet_length(content), octet_length(original))), 0) from case_files where case_id = :id or id = :id").param("id", caseOrFile).query(Long.class).single();
    }

    /** The answer keeps it on the disk, so the memory is free again before the first letter is sent. */
    private static Void write(HttpServletResponse answer, MediaType type, ContentDisposition.Builder how, String name, byte[] content) throws IOException {
        answer.setContentType(type.toString());
        answer.setHeader(HttpHeaders.CONTENT_DISPOSITION, how.filename(name, StandardCharsets.UTF_8).build().toString());
        answer.getOutputStream().write(content);
        return null;
    }

    @GetMapping("/files/{id}/page/{page}")
    ResponseEntity<byte[]> page(@PathVariable UUID id, @PathVariable int page) {
        try {
            byte[] known = Kept.known(id, page, PICTURE), picture = known != null ? known : Room.FILES.withBytes(memoryFor(id), () -> picture(id, page));
            // A stored file never changes, so the browser may keep the picture.
            return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.maxAge(Duration.ofDays(7)).cachePrivate()).body(picture);
        } catch (IOException e) {
            throw new Problem(404, "This page cannot be shown");
        }
    }

    /** A photo or Word file as the PDF that would be checked, so it can be looked at before it is sent. Nothing is saved. */
    @PostMapping("/preview")
    ResponseEntity<byte[]> preview(@RequestParam("file") MultipartFile file) throws IOException {
        return take(List.of(file), uploads -> pdf(cases.preview(uploads.getFirst()), uploads.getFirst().name() + ".pdf", false));
    }

    /** Which papers are in a file, for the checklist beside the upload. Nothing is saved, and no AI is asked. */
    @PostMapping("/recognise")
    CaseService.Recognised recognise(@RequestParam("file") MultipartFile file) throws IOException {
        return take(List.of(file), uploads -> cases.recognise(uploads.getFirst()));
    }

    /** The photo or Word file exactly as it was sent. Always a download, never opened inside this website. */
    @GetMapping("/files/{id}/original")
    void originalFile(@PathVariable UUID id, HttpServletResponse answer) throws IOException {
        String name = fileName(id);
        Room.FILES.withBytes(memoryFor(id), () -> write(answer, MediaType.APPLICATION_OCTET_STREAM, ContentDisposition.attachment(), name,
                db.sql("select coalesce(original, content) from case_files where id = :id").param("id", id).query(byte[].class).single()));
    }

    /** @param run made up by the website, and the same when it sends everything once more because it got no answer */
    @PostMapping("/cases/{id}/files")
    void addFiles(@PathVariable UUID id, @RequestParam("files") List<MultipartFile> files, @RequestParam(required = false) UUID run) throws IOException {
        take(files, uploads -> {
            cases.resubmit(run == null ? UUID.randomUUID() : run, id, uploads, "Uploader");
            return null;
        });
    }

    /** Run is the one that was on the screen. */
    public record Correction(UUID run, Map<String, String> fields, String reviewer, String note) {}

    @PostMapping("/cases/{id}/corrections")
    void correct(@PathVariable UUID id, @RequestBody Correction c) {
        cases.correct(id, shown(c.run()), c.fields() == null ? Map.of() : c.fields(), c.reviewer(), c.note());
    }

    /** @param somebodyElse missing on a page that was opened before the fraud list existed */
    public record DecisionRequest(UUID run, boolean approve, String reviewer, String note, boolean calledVendor, Boolean somebodyElse, boolean tellVendor) {}

    @PostMapping("/cases/{id}/decision")
    void decide(@PathVariable UUID id, @RequestBody DecisionRequest d) {
        cases.decide(id, shown(d.run()), d.approve(), d.reviewer(), d.note(), d.calledVendor(), Boolean.TRUE.equals(d.somebodyElse()), d.tellVendor());
    }

    /** A case page that was opened before an update does not say what is on the screen. */
    private static UUID shown(UUID run) {
        if (run == null) throw new Problem(409, "This page is out of date. Reload it and look at the case once more");
        return run;
    }

    public record RerunRequest(String reviewer) {}

    @PostMapping("/cases/{id}/rerun")
    void rerun(@PathVariable UUID id, @RequestBody RerunRequest r) {
        cases.rerun(id, r.reviewer());
    }

    /** The button "Send reminder" beside a case that waits for the vendor. */
    @PostMapping("/cases/{id}/reminder")
    Map<String, String> remind(@PathVariable UUID id, @RequestBody RerunRequest r) {
        return Map.of("result", reminders.sendNow(id, r.reviewer()));
    }

    // ------------------------------------------------- the vendor's own page

    /** Only what the vendor may know. Internal reasons are never included. */
    @GetMapping("/respond/{token}")
    Map<String, Object> respondInfo(@PathVariable String token) {
        UUID id = cases.byToken(token);
        var c = db.sql("select ref, vendor_name, status from cases where id = :id").param("id", id).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ref", c.get("ref"));
        out.put("vendorName", c.get("vendor_name"));
        out.put("status", c.get("status"));
        out.put("needed", cases.needed(id));
        return out;
    }

    /** A person has the page open. A chat or mail program that only looks at the link does not count, because that would hold back the reminders. */
    @PostMapping("/respond/{token}/seen")
    void seen(@PathVariable String token) {
        db.sql("update cases set vendor_seen_at = now() where id = :id and status = 'PENDING'").param("id", cases.byToken(token)).update();
    }

    /** @param run as in addFiles */
    @PostMapping("/respond/{token}")
    void respond(@PathVariable String token, @RequestParam("files") List<MultipartFile> files, @RequestParam(required = false) UUID run) throws IOException {
        UUID id = cases.byToken(token);
        take(files, uploads -> {
            cases.resubmit(run == null ? UUID.randomUUID() : run, id, uploads, CaseService.VENDOR);
            return null;
        });
    }

    // ---------------------------------------------------------------- vendors

    @GetMapping("/vendors")
    List<Map<String, Object>> vendors(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) String country) {
        return db.sql("""
                select v.id, v.vendor_code as "vendorCode", v.legal_name as "legalName", v.trade_name as "tradeName",
                       v.entity_type as "entityType", v.pan, v.gstin, v.state, v.email, v.phone, v.bank_name as "bankName",
                       v.account_number as "accountNumber", v.ifsc, v.country, v.tax_number as "taxNumber", v.bank_code as "bankCode", v.onboarded_at as "onboardedAt", v.source_case_id as "caseId",
                       (select count(*) from vendor_history h where h.vendor_id = v.id) as "changes"
                from vendors v
                where (cast(:q as text) is null or v.legal_name ilike :q or v.trade_name ilike :q or v.pan ilike :q or v.vendor_code ilike :q or v.gstin ilike :q or v.tax_number ilike :q)
                  and (cast(:c as text) is null or coalesce(v.country, 'India') = :c)
                order by v.id desc limit 300""").param("q", like(q)).param("c", blankToNull(country)).query().listOfRows();
    }

    /** Every country with a vendor, and how many there are. A record without a country is an Indian one. */
    @GetMapping("/vendors/countries")
    List<Map<String, Object>> countries() {
        return db.sql("select coalesce(country, 'India') as \"country\", count(*) as \"count\" from vendors group by 1 order by 2 desc, 1").query().listOfRows();
    }

    @GetMapping("/vendors/{id}/history")
    List<Map<String, Object>> history(@PathVariable long id) {
        List<Map<String, Object>> changes = db.sql("""
                select changed_at as "changedAt", field, old_value as "oldValue", new_value as "newValue", actor, case_id as "caseId"
                from vendor_history where vendor_id = :id order by id desc""").param("id", id).query().listOfRows();
        changes.forEach(c -> c.put("field", RuleEngine.label((String) c.get("field"))));
        return changes;
    }

    // ------------------------------------------------------------- fraud list

    /** Everybody on the fraud list, and how many cases each of them has flagged. */
    @GetMapping("/fraud-list")
    List<Map<String, Object>> fraudList(@RequestParam(defaultValue = "") String q) {
        return db.sql("""
                select f.fraud_code as "code", f.kind, f.reason, to_char(f.listed_on, 'YYYY-MM-DD') as "since", f.legal_name as "legalName", f.trade_name as "tradeName", f.entity_type as "entityType",
                       f.pan, f.gstin, f.state, f.address, f.contact_name as "contactName", f.email, f.phone, f.bank_name as "bankName", f.account_holder as "accountHolder", f.account_number as "accountNumber",
                       f.ifsc, f.country, f.tax_number as "taxNumber", f.bank_code as "bankCode", f.signature is not null as "signed",
                       (select count(*) from cases c where c.fraud_code = f.fraud_code) as "cases"
                from fraud_vendors f
                where cast(:q as text) is null or concat_ws(' ', f.fraud_code, f.kind, f.reason, f.legal_name, f.trade_name, f.pan, f.gstin, f.address, f.contact_name, f.email, f.phone, f.bank_name,
                      f.account_holder, f.account_number, f.ifsc, f.country, f.tax_number, f.bank_code) ilike :q
                order by f.id desc limit 300""").param("q", like(q)).query().listOfRows();
    }

    @GetMapping("/fraud-list/{code}/signature")
    ResponseEntity<byte[]> listedSignature(@PathVariable String code) {
        byte[] held = db.sql("select signature from fraud_vendors where fraud_code = :c and length(signature) < 1000000").param("c", Clean.text(code, 40)).query(byte[].class).optional().orElse(null);
        BufferedImage picture = held == null ? null : Marks.picture(held);
        if (picture == null) throw new Problem(404, "There is no signature of this vendor on the fraud list");
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noCache()).body(Marks.png(Marks.bare(picture)));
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
        rows.forEach(InboxCopies::hide);
        return Map.of("total", total, "rows", rows);
    }

    private JdbcClient.StatementSpec mail(String sql, String address, String q, UUID batch) {
        var s = db.sql(sql).param("q", like(q)).param("b", batch);
        return address == null || address.equals(NO_ADDRESS) ? s : s.param("a", Clean.value(address));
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

    /** The buttons under "Try a sample". */
    @GetMapping("/try-samples")
    List<TrySamples.Tile> trySamples() {
        return TrySamples.tiles();
    }

    @PostMapping("/try-samples/{code}")
    Accepted trySample(@PathVariable String code, @RequestParam(defaultValue = "false") boolean stepMode) {
        return trying.run(code, stepMode);
    }

    /** Several vendors in one upload, sorted and checked like any other. */
    @PostMapping("/try-samples/batch")
    Map<String, UUID> tryBatch() {
        return Map.of("batch", trying.runBatch());
    }

    @GetMapping("/samples")
    List<Map<String, Object>> samples() {
        return Arrays.stream(Scenario.values()).map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", s.name());
            m.put("title", s.title);
            m.put("description", s.description);
            m.put("expected", s.expected.name());
            m.put("expectedOwner", s.expectedOwner);
            m.put("needsAi", s.scanned || s == Scenario.WRONG_DOCUMENT); // nobody else can say what an electricity bill is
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
    ResponseEntity<Resource> pack(@RequestParam(defaultValue = "15") int perScenario, HttpServletRequest q) throws IOException {
        int n = Math.clamp(perScenario, 1, World.VARIANTS);
        return zip(q, "test-submissions.zip", downloads.get("pack-" + n, out -> writePack(out, n)));
    }

    private static void writePack(OutputStream out, int n) throws IOException {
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
            zip.write(answers.toString().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    /** Hundreds of right, wrong and incomplete submissions for testing by hand, with a checklist. */
    @GetMapping("/samples/test-cases.zip")
    ResponseEntity<Resource> testCases(HttpServletRequest q) throws IOException {
        return zip(q, "test-cases.zip", downloads.get("test-cases", TestPack::write));
    }

    /** Made-up businesses from other countries and in other languages, in many designs, with a checklist. */
    @GetMapping("/samples/foreign-test-cases.zip")
    ResponseEntity<Resource> foreignTestCases(HttpServletRequest q) throws IOException {
        return zip(q, "foreign-test-cases.zip", downloads.get("foreign-test-cases", ForeignPack::write));
    }

    private ResponseEntity<Resource> zip(HttpServletRequest q, String name, Resource content) throws IOException {
        if (props.online() && !downloads.spare(q, content.contentLength(), Instant.now())) throw new Problem(429, "The large sample files were downloaded too often today. Try again tomorrow");
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip")).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"").body(content);
    }

    // ------------------------------------------------------------------- demo

    public record ResetRequest(String pin) {}

    @PostMapping("/admin/reset")
    void reset(@RequestBody ResetRequest r) {
        checkPin(r.pin());
        if (!demo.resetWhenIdle()) throw new Problem(409, "Some cases are still being processed. Try again when they finish");
    }

    private static final int GUESSES = 5;
    private int wrongPins;
    private Instant nextGuess = Instant.MIN;

    /** After every five wrong ones there is a pause, and each pause is twice as long as the last one. Otherwise a program could try them all. */
    private synchronized void checkPin(String typed) {
        String pin = props.adminPin();
        if (pin == null || pin.isBlank()) {
            if (props.online()) throw new Problem(403, "This is switched off until the server has an ADMIN_PIN, because anyone could use it");
            return;
        }
        Duration left = Duration.between(Instant.now(), nextGuess);
        if (left.isPositive()) throw new Problem(429, "Too many wrong PINs. Try again in " + (left.toMinutes() + 1) + " min");
        if (MessageDigest.isEqual(pin.getBytes(StandardCharsets.UTF_8), String.valueOf(typed).getBytes(StandardCharsets.UTF_8))) {
            wrongPins = 0;
            return;
        }
        if (++wrongPins % GUESSES == 0) nextGuess = Instant.now().plus(Duration.ofMinutes(1L << Math.min(6, wrongPins / GUESSES - 1)));
        throw new Problem(403, "That PIN is not right");
    }

    // ---------------------------------------------------------------- helpers

    /** Takes files in once there is room for them in the memory. Until then they wait on the disk. */
    private <T> T take(List<MultipartFile> files, Function<List<Upload>, T> work) throws IOException {
        if (files.size() > props.maxFilesPerRequest()) throw new Problem(400, "Send at most " + props.maxFilesPerRequest() + " files at a time");
        return Room.FILES.withBytes(files.stream().mapToLong(MultipartFile::getSize).sum(), () -> work.apply(uploads(files)));
    }

    private static List<Upload> uploads(List<MultipartFile> files) {
        return files.stream().map(f -> {
            try {
                return new Upload(safeName(f.getOriginalFilename()), f.getBytes());
            } catch (IOException e) {
                throw new Problem(400, "A file could not be received. Try again");
            }
        }).toList();
    }

    private static final int NAME = 120;

    /** Only the name, without folders and without signs that do harm in a file name. Of a long one the end stays, because the kind of file is there. */
    static String safeName(String sent) {
        String name = sent == null ? "" : sent.substring(Math.max(sent.lastIndexOf('/'), sent.lastIndexOf('\\')) + 1).replaceAll("[\\p{Cntrl}\"]", "_");
        name = Clean.text(name.length() > NAME ? name.substring(name.length() - NAME) : name, NAME).strip();
        return name.isEmpty() ? "document.pdf" : name;
    }

    private static ResponseEntity<byte[]> pdf(byte[] content, String name, boolean download) {
        ContentDisposition d = (download ? ContentDisposition.attachment() : ContentDisposition.inline()).filename(name, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header(HttpHeaders.CONTENT_DISPOSITION, d.toString()).body(content);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
