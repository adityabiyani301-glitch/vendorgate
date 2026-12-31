package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.Hashes;
import com.vendorgate.docs.Kept;
import com.vendorgate.docs.Marks;
import com.vendorgate.docs.Marks.Kind;
import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Doubt;
import com.vendorgate.model.Model.Mark;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Packet;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToLongFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Cuts the signature and stamp out of a submitted form and compares them with the pictures in the database. */
@Component
public class MarkCheck {

    /**
     * @param form     what is on the form, or null
     * @param original what the database holds, or null
     * @param seen     true when AI pointed at it, so it is certainly there
     * @param doubt    why it may be no signature at all, or null
     */
    record Compared(Kind kind, BufferedImage form, BufferedImage original, double score, boolean seen, Doubt doubt) {
        Compared(Kind kind, BufferedImage form, BufferedImage original, double score) {
            this(kind, form, original, score, false, null);
        }

        /** Whether the form has it. A stamp that was pointed at counts, even if the first reading missed it. */
        boolean onForm(Packet p) {
            return p.yes(REGISTRATION_FORM, kind.field) || kind == Kind.STAMP && seen && form != null;
        }

        boolean same() {
            return form != null && original != null && score >= kind.same;
        }

        Mark mark() {
            return new Mark(kind.field, original != null, form != null, percent(score), percent(kind.same), same(), doubt);
        }

        private static int percent(double share) {
            return (int) Math.floor(share * 100);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(MarkCheck.class);
    private final JdbcClient db;
    private final AiReader ai;

    public MarkCheck(JdbcClient db, AiReader ai) {
        this.db = db;
        this.ai = ai;
    }

    /** Empty when there is no form page to look at, for example when a person typed the details in. */
    List<Compared> compare(UUID caseId, int round, Packet p, String pan) {
        DocRead form = p.doc(REGISTRATION_FORM);
        if (form == null || form.page() < 1 || "unreadable".equals(form.legibility())) return List.of();
        File file = db.sql("""
                select id, pages from case_files where case_id = :c and round <= :r and file_name = :f
                order by round desc, uploaded_at desc limit 1""").param("c", caseId).param("r", round).param("f", form.fileName())
                .query((rs, i) -> new File(rs.getObject(1, UUID.class), rs.getInt(2))).optional().orElse(null);
        if (file == null) return List.of();
        List<Compared> out = new ArrayList<>();
        try {
            Marks.Layout layout = file.on(form.page(), "layout", l -> 0, pdf -> Marks.layout(pdf, form.page()));
            Map<Integer, Map<String, double[]>> pointed = new HashMap<>();
            for (Kind kind : Kind.values()) {
                List<byte[]> held = pan == null ? List.of() : db.sql("select image from specimens where pan = :p and kind = :k")
                        .param("p", pan).param("k", kind.name()).query((rs, i) -> rs.getBytes(1)).list();
                BufferedImage original = held.isEmpty() ? null : Marks.image(held.getFirst()), onForm;
                // Only businesses with our own form have a specimen, so a scan of theirs has the marks in the usual place.
                boolean ours = layout == Marks.Layout.OURS || layout == Marks.Layout.PICTURE && original != null;
                // A form can go on overleaf, and then the signature is mostly on its last page.
                int listed = ours ? 0 : p.details(form).stream().filter(d -> kind.field.equals(d.field()) && d.value() != null).mapToInt(Detail::page).findFirst().orElse(0), page = listed > 0 ? listed : form.page();
                Doubt doubt = null;
                String where;
                if (ours) {
                    where = "own " + kind;
                    onForm = file.on(page, where, Kept::size, pdf -> Marks.cut(pdf, page, kind).orElse(null));
                } else {
                    if (!pointed.containsKey(page)) pointed.put(page, places(file, page));
                    Map<String, double[]> there = pointed.get(page);
                    double[] place = there == null ? null : there.get(kind.field);
                    where = "at " + Arrays.toString(place);
                    onForm = place == null ? null : file.on(page, where, Kept::size, pdf -> Marks.cut(pdf, page, Map.of(kind.field, place)).get(kind.field));
                    if (kind == Kind.SIGNATURE && original == null) {
                        boolean onlyPage = Math.min(p.lastPage(form), file.pages) <= form.page();
                        if (onForm != null) doubt = file.on(page, "typed " + where, t -> 0, pdf -> Marks.typed(pdf, page, place)) ? Doubt.TYPED : null;
                        else if (there != null && (listed > 0 || onlyPage)) doubt = Doubt.NOT_THERE;
                    }
                }
                double score = onForm == null || original == null ? 0
                        : file.on(page, where + " like " + Hashes.sha256(held.getFirst()), s -> 0, pdf -> Marks.similarity(ours ? onForm : Marks.grey(onForm), original));
                out.add(new Compared(kind, onForm, original, score, !ours && onForm != null, doubt));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** The signatures on the fraud list, ready to be compared, by the fingerprint of the picture. So a new one in the table counts at once. */
    private final Map<String, Optional<Marks.Strokes>> listed = new ConcurrentHashMap<>();

    /** How much the signature on a form looks like each one on the fraud list, in percent, by the number on that list. Empty when the form has none. */
    Map<String, Integer> hands(List<Compared> marks) {
        BufferedImage signed = marks.stream().filter(m -> m.kind() == Kind.SIGNATURE && m.form() != null && m.doubt() == null).map(m -> m.seen() ? Marks.grey(m.form()) : m.form()).findFirst().orElse(null);
        Marks.Strokes strokes = signed == null ? null : Marks.strokes(signed);
        if (strokes == null) return Map.of();
        Map<String, Integer> out = new LinkedHashMap<>();
        db.sql("select fraud_code, signature from fraud_vendors where length(signature) < 1000000 order by id").query((RowCallbackHandler) rs -> {
            String code = rs.getString(1);
            byte[] picture = rs.getBytes(2);
            if (listed.size() > 1000) listed.clear();
            Optional<Marks.Strokes> held = listed.computeIfAbsent(Hashes.sha256(picture), k -> {
                BufferedImage image = Marks.picture(picture);
                if (image == null) log.warn("The signature of {} on the fraud list is not a picture that can be used", code);
                return Optional.ofNullable(image == null ? null : Marks.strokes(Marks.grey(image)));
            });
            held.ifPresent(h -> out.put(code, Compared.percent(Marks.similarity(strokes, h))));
        });
        return out;
    }

    /** Where the marks are on a form in any other layout, or null without AI. Then there is no picture, which never decides anything. */
    private Map<String, double[]> places(File file, int page) throws IOException {
        try {
            return file.on(page, "places", m -> 500, pdf -> {
                try {
                    return ai.findMarks(pdf, page);
                } catch (AiReader.Unavailable e) {
                    throw new NoPlaces(e);
                }
            });
        } catch (NoPlaces e) {
            log.info("No picture of the signature and stamp: {}", e.getCause().getMessage());
            return null;
        }
    }

    private static final class NoPlaces extends IOException {
        NoPlaces(AiReader.Unavailable why) {
            super(why);
        }
    }

    /** The file with the form. It is only fetched when there is something to work out that is not known yet. */
    private final class File {
        private final UUID id;
        private final int pages;
        private byte[] content;

        File(UUID id, int pages) {
            this.id = id;
            this.pages = pages;
        }

        interface Look<T> {
            T at(byte[] pdf) throws IOException;
        }

        <T> T on(int page, String what, ToLongFunction<T> size, Look<T> look) throws IOException {
            return Kept.of(id, page, what, size, () -> {
                if (content == null) content = db.sql("select content from case_files where id = :f").param("f", id).query(byte[].class).single();
                return look.at(content);
            });
        }
    }

    /**
     * AI can overlook a mark on a poor scan. One that matches ours is certainly there. A stamp that does not match also
     * counts as there, because a missing stamp is allowed and a wrong one would otherwise be approved.
     */
    static ReadResult confirm(ReadResult read, Packet p, List<Compared> marks) {
        DocRead form = p.doc(REGISTRATION_FORM);
        List<DocRead> docs = new ArrayList<>(read.docs());
        for (Compared m : marks) {
            boolean strangeStamp = m.kind() == Kind.STAMP && m.form() != null && m.original() != null;
            if (!m.same() && !strangeStamp && !m.onForm(p)) continue;
            docs.replaceAll(d -> d.type() == REGISTRATION_FORM && d.page() == form.page() && d.fileName().equals(form.fileName())
                    ? d.withFields(Map.of(m.kind().field, "yes"), d.readBy()) : d);
        }
        return new ReadResult(docs, read.conflicts(), read.notes(), read.unreadPages(), read.method(), read.looks());
    }
}
