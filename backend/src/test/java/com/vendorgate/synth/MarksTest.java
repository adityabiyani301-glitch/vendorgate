package com.vendorgate.synth;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.docs.Marks;
import com.vendorgate.docs.Marks.Kind;
import com.vendorgate.model.Model.Vendor;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The right signature and stamp must match and all others must not, also through tilt, blur and white noise. */
class MarksTest {
    private static final int BUSINESSES = 24, OTHERS = 6;

    @Test
    void aMarkMatchesOnlyItsOwner() {
        for (Kind kind : Kind.values()) {
            // Not the businesses that were used to choose the limits.
            List<Vendor> all = IntStream.range(0, BUSINESSES).mapToObj(i -> World.business(300 + i, null)).toList();
            List<BufferedImage> held = all.stream().map(v -> PacketFactory.specimen(kind, v.pan())).toList();
            List<String> wrong = Stream.of("", "GOOD", "NOISY").flatMap(scan -> IntStream.range(0, BUSINESSES).parallel().boxed().flatMap(i -> {
                BufferedImage cut = cut(all.get(i), scan, i, kind);
                return IntStream.rangeClosed(0, OTHERS).mapToObj(n -> {
                    int other = (i + n * 3) % BUSINESSES;
                    double score = Marks.similarity(cut, held.get(other));
                    return score >= kind.same == (i == other) ? null : kind + " " + scan + " " + i + " and " + other + ": " + score;
                });
            })).filter(Objects::nonNull).toList();
            assertThat(wrong).isEmpty();
        }
    }

    @Test
    void anEmptyBoxHasNoMark() throws Exception {
        TestPack.Draft d = new TestPack.Draft(World.existing(0));
        d.signed = d.stamped = false;
        for (String scan : List.of("", "GOOD", "NOISY")) {
            d.scan = scan;
            byte[] pdf = PacketFactory.build(d, List.of("FORM"), 1);
            for (Kind kind : Kind.values()) assertThat(Marks.cut(pdf, 1, kind)).as(scan + " " + kind).isEmpty();
        }
    }

    private static BufferedImage cut(Vendor v, String scan, int number, Kind kind) {
        try {
            return Marks.cut(TestPacket.form(v, scan, kind == Kind.SIGNATURE ? 2 : 0, number), 1, kind).orElseThrow();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
