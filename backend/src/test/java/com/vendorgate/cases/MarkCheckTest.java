package com.vendorgate.cases;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.cases.MarkCheck.Compared;
import com.vendorgate.docs.Marks.Kind;
import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Packet;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What happens when the AI says "no signature" or "no stamp" although there is ink in the box. */
class MarkCheckTest {
    private static final BufferedImage INK = new BufferedImage(20, 20, BufferedImage.TYPE_BYTE_GRAY);

    private static Packet afterChecking(Compared mark) {
        ReadResult read = new ReadResult(List.of(new DocRead(DocType.REGISTRATION_FORM, "scan.pdf", 1, Map.of("signed", "no", "stamped", "no"),
                "good", null, "Gemini")), List.of(), List.of(), List.of(), "Gemini");
        return new Packet(MarkCheck.confirm(read, new Packet(read, Map.of()), List.of(mark)), Map.of());
    }

    @Test
    void anOverlookedStampIsComparedAnyway() {
        assertThat(afterChecking(new Compared(Kind.STAMP, INK, INK, 0.3)).yes(DocType.REGISTRATION_FORM, "stamped")).isTrue();
        assertThat(afterChecking(new Compared(Kind.STAMP, null, INK, 0)).yes(DocType.REGISTRATION_FORM, "stamped")).isFalse();
    }

    @Test
    void anOverlookedSignatureCountsOnlyIfItIsTheRightOne() {
        assertThat(afterChecking(new Compared(Kind.SIGNATURE, INK, INK, 0.95)).yes(DocType.REGISTRATION_FORM, "signed")).isTrue();
        assertThat(afterChecking(new Compared(Kind.SIGNATURE, INK, INK, 0.3)).yes(DocType.REGISTRATION_FORM, "signed")).isFalse();
    }
}
