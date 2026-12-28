package com.vendorgate.synth;

import com.vendorgate.model.Model.Detail;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.Look;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Readings;
import com.vendorgate.rules.RuleEngine;
import java.util.List;

/** Lets tests draw a packet with someone else's signature or stamp, or with white noise on it. */
public final class TestPacket {
    private TestPacket() {}

    /** @param scan empty for a normal PDF, or GOOD or NOISY for a picture of the pages */
    public static byte[] draw(Vendor v, Vendor signer, Vendor stampOwner, String scan) {
        TestPack.Draft d = draft(v, signer, stampOwner, scan);
        return PacketFactory.build(d, d.pages, 1);
    }

    /** Only some pages: FORM, GST, PAN or BANK. */
    public static byte[] pages(Vendor v, String... pages) {
        return PacketFactory.build(draft(v, v, v, ""), List.of(pages), 1);
    }

    /** An older form comes first, and then everything that counts. */
    public static byte[] afterAnOlderForm(Vendor v, Vendor before) {
        TestPack.Draft d = draft(v, v, v, "");
        d.oldForm = before;
        return PacketFactory.build(d, List.of("OLD_FORM", "FORM", "GST", "PAN", "BANK"), 1);
    }

    /** A form with empty boxes, and papers that may belong to someone else. */
    public static byte[] blank(Vendor form, Vendor certificate, Vendor panCard, Vendor bankProof, List<String> pages, String... fields) {
        TestPack.Draft d = draft(form, form, form, "");
        d.certificate = certificate;
        d.panCard = panCard;
        d.bankProof = bankProof;
        d.blank(fields);
        return PacketFactory.build(d, pages, 1);
    }

    /** A second look at a file that finds the same numbers as the first one. */
    public static Look sameAgain(String fileName, List<DocRead> docs) {
        return new Look(fileName, docs.stream().flatMap(d -> Readings.DECIDING.stream().filter(f -> d.get(f) != null)
                .map(f -> new Detail(d.page(), RuleEngine.label(f), null, d.get(f), f, "VENDOR", "clear", null))).toList(), List.of(), "AI");
    }

    /** A business that is in none of the records. */
    public static Vendor unknown(int i) {
        return World.business(630 + i, null);
    }

    public static Vendor with(Vendor v, String field, String value) {
        return World.with(v, field, value);
    }

    static byte[] form(Vendor v, String scan, float shake, int number) {
        TestPack.Draft d = draft(v, v, v, scan);
        d.shake = shake;
        return PacketFactory.build(d, List.of("FORM"), number);
    }

    private static TestPack.Draft draft(Vendor v, Vendor signer, Vendor stampOwner, String scan) {
        TestPack.Draft d = new TestPack.Draft(v);
        d.signer = signer.pan();
        d.stampOwner = stampOwner.pan();
        d.scan = scan;
        return d;
    }
}
