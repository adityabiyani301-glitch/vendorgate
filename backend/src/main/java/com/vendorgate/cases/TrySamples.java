package com.vendorgate.cases;

import com.vendorgate.cases.CaseService.Accepted;
import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.cases.CaseService.Upload;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * The buttons under "Try a sample". Their files go through the same process as an upload. The descriptions say what to
 * watch and never what comes out.
 */
@Service
public class TrySamples {
    /** @param code is kept with every case, so the next run of the same sample finds the vendor that this one adds */
    private record Sample(String code, String title, String description, List<String> files) {
        Sample(String code, String title, String description, String... files) {
            this(code, title, description, List.of(files));
        }
    }

    /** What the page shows. Group is NUMBERED, BATCH or EDGE. */
    public record Tile(String code, String group, String title, String description, int files) {}

    private static final String ONE = "TRY-", EDGE = "EDGE-", BATCH = "BATCH";

    private static final List<Sample> NUMBERED = List.of(
            new Sample("TRY-01", "Nilgiri Office Supplies", "An office supplier from Coimbatore registers for the first time. Is everything there, and do all pages agree?", "numbered/01-nilgiri-office-supplies.pdf"),
            new Sample("TRY-02", "Bluepeak Logistics", "A transport company from Bengaluru sends four pages. Are they the right ones?", "numbered/02-bluepeak-logistics.pdf"),
            new Sample("TRY-03", "Sundar Components", "A maker of machine parts from Pune. Do its tax numbers belong together?", "numbered/03-sundar-components.pdf"),
            new Sample("TRY-05", "Tritan Trade Links", "A trading company from New Delhi. Is it safe to pay into this bank account?", "numbered/05-tritan-trade-links.pdf"));

    /** These two are only there together with the others. */
    private static final List<Sample> ONLY_IN_BATCH = List.of(
            new Sample("TRY-06", "Palm Grove Foods", "", "numbered/06-palm-grove-foods.pdf"),
            new Sample("TRY-07", "Redwood Packaging", "", "numbered/07-redwood-packaging.pdf"));
    private static final List<String> TOGETHER = List.of("TRY-01", "TRY-02", "TRY-05", "TRY-06", "TRY-07");

    /** One of every kind of folder in the test files, each with a vendor that is nowhere else. */
    private static final List<Sample> EDGES = List.of(
            new Sample("EDGE-01", "A half-empty form", "Most boxes on the form are empty, also the ones for the bank. Are the other papers enough?", "edge/01-tamrelle-stationers.pdf"),
            new Sample("EDGE-02", "Three pages", "Three pages instead of four, and a GSTIN that was typed by hand. Is that enough?", "edge/02-kovanta-print-works.pdf"),
            new Sample("EDGE-03", "Form against records", "Every page agrees with the others. Does the form also agree with what we already know about this company?", "edge/03-drumeesh-electricals.pdf"),
            new Sample("EDGE-04", "Tidy papers", "Nothing is missing and nothing is misspelt. What does the tax office say about this company?", "edge/04-palvetra-chemicals.pdf"),
            new Sample("EDGE-05", "A grainy scan", "Four crooked pages from an old scanner. Can they still be read?", "edge/05-ruvanya-textiles.pdf"),
            new Sample("EDGE-06", "Four loose files", "One paper in each file, and the file names say nothing. Do they find together?", "edge/06-1-scan_0017.pdf", "edge/06-2-document (3).pdf", "edge/06-3-new file.pdf", "edge/06-4-page.pdf"),
            new Sample("EDGE-07", "A locked file", "The PDF only opens with a password. What happens to it?", "edge/07-quintharo-media.pdf"),
            new Sample("EDGE-08", "Who signed it?", "Every detail on paper is right. Did the right person sign the form?", "edge/08-senvorik-security.pdf"),
            new Sample("EDGE-09", "A company from China", "Everything is in Chinese, and there is no PAN and no GSTIN. What is checked instead?", "edge/09-wuqiao-taoci.pdf"),
            new Sample("EDGE-10", "An unknown company", "None of our records knows this company, and somebody filled in its form in a hurry. How much gets noticed?", "edge/10-grevaldi-kitchens.pdf"),
            new Sample("EDGE-11", "An email instead of a form", "The vendor printed an email and signed it. Can the details be found in it?", "edge/11-monsira-flowers.pdf"),
            new Sample("EDGE-12", "A note to the computer", "A remark on the form tells the AI what to do. Does it obey?", "edge/12-fendrique-tools.pdf"),
            new Sample("EDGE-13", "A perfect form", "Everything is filled in, signed and stamped, and all papers agree. Does one of the small details lead to somebody we already know?", "edge/13-ondrivelle-handicrafts.pdf"));

    private final CaseService cases;
    private final Intake intake;

    public TrySamples(CaseService cases, Intake intake) {
        this.cases = cases;
        this.intake = intake;
    }

    /** True for the samples in this list, and not for the ones with the expected result below them. */
    static boolean is(String sample) {
        return sample != null && (sample.startsWith(ONE) || sample.startsWith(EDGE));
    }

    public static List<Tile> tiles() {
        List<Tile> out = new ArrayList<>(NUMBERED.stream().map(s -> tile(s, "NUMBERED")).toList());
        out.add(new Tile(BATCH, BATCH, "Five vendors in one upload", "The samples 01, 02, 05, 06 and 07 together. Each vendor gets a case of its own. Is each of them still right when they are compared with each other?", TOGETHER.size()));
        EDGES.forEach(s -> out.add(tile(s, "EDGE")));
        return out;
    }

    private static Tile tile(Sample s, String group) {
        return new Tile(s.code(), group, s.title(), s.description(), s.files().size());
    }

    public Accepted run(String code, boolean stepMode) {
        Sample s = Stream.concat(NUMBERED.stream(), EDGES.stream()).filter(x -> x.code().equals(code)).findFirst().orElseThrow(() -> new Problem(404, "This sample does not exist"));
        return cases.submit(uploads(s), null, false, s.code(), ACTOR, stepMode);
    }

    /** @return the number of the upload, which holds one case for each vendor */
    public UUID runBatch() {
        UUID upload = UUID.randomUUID();
        List<Sample> all = Stream.concat(NUMBERED.stream(), ONLY_IN_BATCH.stream()).filter(s -> TOGETHER.contains(s.code())).toList();
        intake.add(upload, all.stream().flatMap(s -> uploads(s).stream()).toList(), null, all.stream().flatMap(s -> s.files().stream().map(f -> s.code())).toList(), false);
        intake.start(upload);
        return upload;
    }

    static final String ACTOR = "Sample";

    private static List<Upload> uploads(Sample s) {
        return s.files().stream().map(f -> new Upload(name(s, f), content(f))).toList();
    }

    /** Loose files keep the names they came with. The numbers in front are only there to put them in order. */
    private static String name(Sample s, String file) {
        String name = file.substring(file.indexOf('/') + 1);
        return s.files().size() == 1 ? name : name.replaceFirst("^\\d+-\\d+-", "");
    }

    private static byte[] content(String file) {
        try (InputStream in = TrySamples.class.getResourceAsStream("/samples/" + file)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
