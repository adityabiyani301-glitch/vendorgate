package com.vendorgate.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The small page that opens whichever copy of the website answers. It is put online at another company, so nothing else notices a mistake in it. */
class FrontDoorTest {
    private static final Path DOOR = Path.of("../failsafes/front-door"), BRAND = Path.of("src/main/resources/public/brand");

    @Test
    void itsLinksAndItsScriptKnowTheSameHomes() throws IOException {
        String page = Files.readString(DOOR.resolve("index.html"));
        List<String> links = Pattern.compile("<a href=\"(https?:[^\"]+)\"").matcher(page).results().map(m -> m.group(1)).toList();
        String script = page.substring(page.indexOf("const HOMES = [")).lines().findFirst().orElseThrow();
        assertThat(Pattern.compile("'([^']+)'").matcher(script).results().map(m -> m.group(1)).toList()).isEqualTo(links).isNotEmpty().doesNotHaveDuplicates()
                .allSatisfy(home -> assertThat(home).matches("https://[a-z0-9.-]+"));
        assertThat(page).as("the picture that only the website itself can send").contains("home + '/brand/sentinel-icon.svg?'");
        assertThat(BRAND.resolve("sentinel-icon.svg")).exists();
        assertThat(page).as("the saved copy, for a day on which no website answers").contains("<a href=\"saved/\">", "const SAVED = 'saved/'", "location.replace(SAVED)");
        assertThat(Files.readString(Path.of("../frontend/saved/make.mjs"))).as("where that copy is").contains("BASE = '/sentinel/saved/', TO = join(OUT, 'saved')");
        assertThat(Files.readString(DOOR.resolve("404.html"))).as("an address that is not there").contains("startsWith('/sentinel/saved/') ? '/sentinel/saved/' : '/sentinel/')");
    }

    @Test
    void itsLogoIsTheUnchangedFile() throws IOException {
        for (String file : List.of("sentinel-logo.svg", "sentinel-icon.svg")) assertThat(DOOR.resolve(file)).as(file).hasSameBinaryContentAs(BRAND.resolve(file));
    }
}
