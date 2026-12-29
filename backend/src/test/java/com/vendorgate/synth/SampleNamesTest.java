package com.vendorgate.synth;

import static org.assertj.core.api.Assertions.assertThat;

import com.vendorgate.docs.Hashes;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** A file is called after its vendor. Nobody may be able to tell from the name what is wrong in it. */
public class SampleNamesTest {
    /** Words that would give it away. None of the made-up vendors has one of them in its name. */
    public static final Pattern TELLS = Pattern.compile("correct|missing|sign|wrong|cancel|block|duplicate|typo|mismatch|unread|scan|clean|change|shared|fraud|honest|mistake|blank|empty|damag|locked|password|pages|stamp|noisy|twice|differ|expired|account|letter|scenario|german|french|spanish|chinese|hindi|english|italian");

    private static Map<String, byte[]> unpacked(InputStream in) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null;) if (!e.isDirectory()) assertThat(out.put(e.getName(), zip.readAllBytes())).as("two files are called " + e.getName()).isNull();
        }
        return out;
    }

    @Test
    void theSamplesAreCalledAfterTheirVendors() {
        Set<String> names = new HashSet<>();
        for (Scenario s : Scenario.values()) {
            for (int v = 0; v < World.VARIANTS; v++) {
                String name = PacketFactory.fileName(s, v);
                assertThat(name).matches("[a-z0-9]+(-[a-z0-9]+)+\\.pdf").doesNotContainPattern(TELLS);
                assertThat(names.add(name)).as("only one file is called " + name).isTrue();
                assertThat(PacketFactory.variant(s, name)).isEqualTo(v);
                assertThat(PacketFactory.variant(s, s.name().toLowerCase().replace('_', '-') + String.format("-%02d.pdf", v + 1))).as("the name it had before").isEqualTo(v);
            }
        }
        assertThat(names).hasSize(225);
        assertThat(PacketFactory.variant(Scenario.CLEAN, "something else.pdf")).isZero();
        assertThat(PacketFactory.fileName(Scenario.UNSIGNED, 0)).isEqualTo(World.fileName(World.fresh(Scenario.UNSIGNED, 0)));
    }

    /** The names change on the way out. The files stay the same, down to the last byte, and the checklist leads to every one of them. */
    @Test
    void theForeignFilesAreCalledAfterTheirVendors() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ForeignPack.write(out);
        Map<String, byte[]> now = unpacked(new ByteArrayInputStream(out.toByteArray())), stored = unpacked(SampleNamesTest.class.getResourceAsStream("/samples/foreign-test-cases.zip"));
        String list = "foreign-checklist.csv";
        String checklist = new String(now.remove(list), StandardCharsets.UTF_8);
        stored.remove(list);
        assertThat(now.values().stream().map(Hashes::sha256).toList()).isEqualTo(stored.values().stream().map(Hashes::sha256).toList());
        for (String name : now.keySet()) {
            String own = name.substring(name.indexOf('/') + 1);
            assertThat(own).matches("\\d\\d-[a-z]+(-[a-z]+)*(-corrected\\.pdf|\\.pdf|/\\d\\d-(form|tax-paper|bank-paper|gst-certificate|pan)\\.[a-z]+)");
            if (!name.startsWith("corrected-files/")) assertThat(own.replaceFirst("/.*", "")).doesNotContainPattern(TELLS);
        }
        List<String> lost = new ArrayList<>(now.keySet());
        int rows = 0;
        for (String line : checklist.lines().skip(1).toList()) {
            List<String> r = Pattern.compile("\"((?:[^\"]|\"\")*)\"").matcher(line).results().map(m -> m.group(1)).toList();
            String file = r.get(1) + "/" + r.get(2).replaceFirst("\\\\ .*", "/"), corrected = r.get(11);
            assertThat(r.get(2)).startsWith(r.get(0) + "-");
            assertThat(lost.removeIf(n -> n.equals(file) || file.endsWith("/") && n.startsWith(file))).as(file).isTrue();
            if (!corrected.isEmpty()) assertThat(lost.remove("corrected-files/" + corrected)).as(corrected).isTrue();
            rows++;
        }
        assertThat(rows).isEqualTo(58);
        assertThat(lost).as("files that no line of the checklist names").isEmpty();
    }
}
