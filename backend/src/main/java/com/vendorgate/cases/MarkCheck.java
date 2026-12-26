package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.docs.AiReader;
import com.vendorgate.docs.Marks;
import com.vendorgate.docs.Marks.Kind;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Mark;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Packet;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Cuts the signature and stamp out of a submitted form and compares them with the pictures in the database. */
@Component
public class MarkCheck {

    /**
     * @param form     what is on the form, or null
     * @param original what the database holds, or null
     * @param seen     true when AI pointed at it, so it is certainly there
     */
    record Compared(Kind kind, BufferedImage form, BufferedImage original, double score, boolean seen) {
        Compared(Kind kind, BufferedImage form, BufferedImage original, double score) {
            this(kind, form, original, score, false);
        }

        /** Whether the form has it. A stamp that was pointed at counts, even if the first reading missed it. */
        boolean onForm(Packet p) {
            return p.yes(REGISTRATION_FORM, kind.field) || kind == Kind.STAMP && seen && form != null;
        }

        boolean same() {
            return form != null && original != null && score >= kind.same;
        }

        Mark mark() {
            return new Mark(kind.field, original != null, form != null, percent(score), percent(kind.same), same());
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
        List<byte[]> file = db.sql("""
                select content from case_files where case_id = :c and round <= :r and file_name = :f
                order by round desc, uploaded_at desc limit 1""").param("c", caseId).param("r", round).param("f", form.fileName())
                .query((rs, i) -> rs.getBytes(1)).list();
        if (file.isEmpty()) return List.of();
        List<Compared> out = new ArrayList<>();
        try {
            Marks.Layout layout = Marks.layout(file.getFirst(), form.page());
            Map<String, BufferedImage> pointed = null;
            for (Kind kind : Kind.values()) {
                BufferedImage onForm, original = null;
                List<byte[]> held = pan == null ? List.of() : db.sql("select image from specimens where pan = :p and kind = :k")
                        .param("p", pan).param("k", kind.name()).query((rs, i) -> rs.getBytes(1)).list();
                if (!held.isEmpty()) original = Marks.image(held.getFirst());
                // Only businesses with our own form have a specimen, so a scan of theirs has the marks in the usual place.
                boolean ours = layout == Marks.Layout.OURS || layout == Marks.Layout.PICTURE && original != null;
                if (ours) {
                    onForm = Marks.cut(file.getFirst(), form.page(), kind).orElse(null);
                } else {
                    if (pointed == null) pointed = pointed(file.getFirst(), form.page());
                    onForm = pointed.get(kind.field);
                }
                double score = onForm == null || original == null ? 0 : Marks.similarity(ours ? onForm : Marks.grey(onForm), original);
                out.add(new Compared(kind, onForm, original, score, !ours && onForm != null));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** The marks on a form in any other layout. Without AI there is no picture, which never decides anything. */
    private Map<String, BufferedImage> pointed(byte[] pdf, int page) throws IOException {
        try {
            return Marks.cut(pdf, page, ai.findMarks(pdf, page));
        } catch (AiReader.Unavailable e) {
            log.info("No picture of the signature and stamp: {}", e.getMessage());
            return Map.of();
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
