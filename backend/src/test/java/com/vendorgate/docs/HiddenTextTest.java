package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;

class HiddenTextTest {
    private interface Drawing {
        void on(PDPageContentStream c) throws Exception;
    }

    private static void text(PDPageContentStream c, String s, float x, float y, Color color, RenderingMode mode) throws Exception {
        c.beginText();
        c.setRenderingMode(mode);
        c.setNonStrokingColor(color);
        c.setFont(new PDType1Font(FontName.HELVETICA), 11);
        c.newLineAtOffset(x, y);
        c.showText(s);
        c.endText();
    }

    private static byte[] page(Drawing d) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage p = new PDPage();
            doc.addPage(p);
            try (PDPageContentStream c = new PDPageContentStream(doc, p)) {
                text(c, "Bank letter for a made-up business, account number", 50, 700, Color.BLACK, RenderingMode.FILL);
                d.on(c);
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void findsEveryWayToHideANumber() throws Exception {
        String old = "9977 1111 2222", now = "9977 1111 2292";
        byte[] white = page(c -> text(c, old, 50, 650, Color.WHITE, RenderingMode.FILL));
        byte[] invisible = page(c -> text(c, old, 50, 650, Color.BLACK, RenderingMode.NEITHER));
        byte[] covered = page(c -> {
            text(c, old, 50, 650, Color.BLACK, RenderingMode.FILL);
            c.setNonStrokingColor(Color.WHITE);
            c.addRect(45, 645, 120, 16);
            c.fill();
        });
        byte[] replaced = page(c -> {
            text(c, old, 50, 650, Color.BLACK, RenderingMode.FILL);
            c.setNonStrokingColor(Color.WHITE);
            c.addRect(45, 645, 120, 16);
            c.fill();
            text(c, now, 50, 650, Color.BLACK, RenderingMode.FILL);
        });
        for (byte[] pdf : List.of(white, invisible, covered, replaced)) assertThat(HiddenText.find(pdf).getFirst().numbers()).containsExactly("997711112222");

        // What a person sees is another number, so the two are reported.
        List<DocRead> seen = List.of(new DocRead(DocType.BANK_PROOF, "x.pdf", 1, Map.of("accountNumber", now), "good", null, "AI"));
        var conflicts = DocumentReader.misread(seen, List.of("account " + old + " " + now), HiddenText.find(white), List.of());
        assertThat(conflicts).hasSize(1);
        assertThat(conflicts.getFirst().hiddenText()).isEqualTo("997711112222");
        // The same number twice is not an edit.
        List<DocRead> same = List.of(new DocRead(DocType.BANK_PROOF, "x.pdf", 1, Map.of("accountNumber", old), "good", null, "AI"));
        assertThat(DocumentReader.misread(same, List.of("account " + old), HiddenText.find(white), List.of())).isEmpty();
    }

    @Test
    void normalPagesHaveNothingHidden() throws Exception {
        assertThat(HiddenText.find(page(c -> text(c, "9977 1111 2222", 50, 650, Color.GRAY, RenderingMode.FILL))).getFirst().runs()).isEmpty();
        // Some programs print the same letters twice to make them bold.
        assertThat(HiddenText.find(page(c -> {
            text(c, "9977 1111 2222", 50, 650, Color.BLACK, RenderingMode.FILL);
            text(c, "9977 1111 2222", 50.3f, 650, Color.BLACK, RenderingMode.FILL);
        })).getFirst().runs()).isEmpty();
        // White letters on a dark box are easy to see.
        assertThat(HiddenText.find(page(c -> {
            c.setNonStrokingColor(Color.BLUE);
            c.addRect(40, 640, 200, 30);
            c.fill();
            text(c, "9977 1111 2222", 50, 650, Color.WHITE, RenderingMode.FILL);
        })).getFirst().runs()).isEmpty();
        for (int variant = 0; variant < 5; variant++) {
            for (HiddenText.Page p : HiddenText.find(PacketFactory.build(Scenario.CLEAN, variant))) assertThat(p.numbers()).isEmpty();
        }
    }
}
