package com.vendorgate.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

class DownloadsTest {
    @TempDir
    Path folder;

    /** Online the files are made while the server is built. Everywhere else, and when that went wrong, they are made when somebody asks. */
    @Test
    void aFileThatIsThereIsNotMadeAgain() throws IOException {
        Files.writeString(folder.resolve("test-cases.zip"), "from the build");
        Downloads downloads = new Downloads(folder);
        AtomicInteger made = new AtomicInteger();
        Downloads.Maker maker = out -> out.write(("made " + made.incrementAndGet()).getBytes());
        assertThat(text(downloads.get("test-cases", maker))).isEqualTo("from the build");
        assertThat(made).hasValue(0);
        for (int i = 0; i < 2; i++) assertThat(text(downloads.get("pack-15", maker))).isEqualTo("made 1");
        assertThat(text(new Downloads(folder.resolve("nothing here")).get("test-cases", maker))).isEqualTo("made 2");
    }

    @Test
    void halfOfAFileIsNeverKept() throws IOException {
        Downloads downloads = new Downloads(folder);
        assertThatThrownBy(() -> downloads.get("pack-3", out -> {
            out.write(new byte[100]);
            throw new IOException("the disk is full");
        })).hasMessage("the disk is full");
        assertThat(text(downloads.get("pack-3", out -> out.write("whole".getBytes())))).isEqualTo("whole");
    }

    /** The names in practice.sh have to be the ones that the website asks for. */
    @Test
    void thePractisedFilesHaveTheRightNames() throws IOException {
        String script = Files.readString(Path.of("practice.sh")), web = Files.readString(Path.of("src/main/java/com/vendorgate/web/ApiController.java"));
        assertThat(script).contains("for name in test-cases foreign-test-cases pack; do", "s/^pack$/pack-15/");
        assertThat(web).contains("downloads.get(\"test-cases\"", "downloads.get(\"foreign-test-cases\"", "downloads.get(\"pack-\" + n", "@RequestParam(defaultValue = \"15\") int perScenario");
        assertThat(Files.readString(Path.of("../Dockerfile"))).contains("sh practice.sh practised", "practised/ practised/");
    }

    private static String text(Resource file) throws IOException {
        return new String(file.getContentAsByteArray());
    }
}
