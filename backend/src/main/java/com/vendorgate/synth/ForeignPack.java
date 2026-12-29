package com.vendorgate.synth;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * The test files of businesses in other countries. They were drawn once with sample-maker/make.mjs and are called after their
 * language and design, such as 24-german-official. Whoever downloads them gets them with the name of the vendor instead.
 */
public final class ForeignPack {
    private ForeignPack() {}

    /** At the start of a name: the number, and then the design or the word "corrected". */
    private static final Pattern NAME = Pattern.compile("^(\\d\\d)-(corrected|[a-z]+-[a-z]+)(?=[./\\\\])"), CELL = Pattern.compile("(?<=\")\\d\\d-[^\"]*");

    public static void write(OutputStream out) throws IOException {
        Map<String, String> vendors;
        try (InputStream in = new ClassPathResource("samples/foreign-names.json").getInputStream()) {
            vendors = JsonMapper.shared().readTree(in).properties().stream().collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().asString()));
        }
        try (ZipInputStream in = new ZipInputStream(new ClassPathResource("samples/foreign-test-cases.zip").getInputStream()); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null;) {
                if (e.isDirectory()) continue;
                byte[] content = in.readAllBytes();
                int folder = e.getName().indexOf('/') + 1;
                // In the checklist, a name is always at the start of its cell.
                if (e.getName().endsWith(".csv")) content = CELL.matcher(new String(content, StandardCharsets.UTF_8)).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(named(m.group(), vendors))).getBytes(StandardCharsets.UTF_8);
                zip.putNextEntry(new ZipEntry(e.getName().substring(0, folder) + named(e.getName().substring(folder), vendors)));
                zip.write(content);
                zip.closeEntry();
            }
        }
    }

    private static String named(String name, Map<String, String> vendors) {
        return NAME.matcher(name).replaceFirst((MatchResult m) -> m.group(1) + "-" + vendors.get(m.group(1)) + (m.group(2).equals("corrected") ? "-corrected" : ""));
    }
}
