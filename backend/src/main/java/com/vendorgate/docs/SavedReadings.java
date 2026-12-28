package com.vendorgate.docs;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the AI answered about the samples on the upload page, saved once and delivered with the app. So a sample gives the
 * same result on every computer and on every day, also without a key, and it costs no call.
 *
 * An answer only counts for the question it was given to, see {@link GeminiReader#fingerprint}. After a question has
 * changed the samples have to be read once more, and RecordSamples in the tests does that.
 */
public final class SavedReadings {
    /** Stands behind the name of the model, so that every page says where a reading came from. */
    static final String SAVED = ", saved result";
    /** For the page of the case. */
    public static final String NOTE = "Read from saved result: Gemini read this sample once before, and its saved answers are used here. Every check after that runs live.";

    /** @param question the question with its fingerprint, as in the table read_cache, but without the model */
    public record Answer(String sha256, String question, String model, JsonNode result) {}

    private SavedReadings() {}

    private static final class All {
        static final Map<String, List<Answer>> BY_FILE = load();

        private static Map<String, List<Answer>> load() {
            try (InputStream in = SavedReadings.class.getResourceAsStream("/samples/readings.json")) {
                if (in == null) return Map.of();
                return List.of(JsonMapper.builder().build().readValue(in, Answer[].class)).stream().collect(Collectors.groupingBy(Answer::sha256));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    static boolean about(String sha256) {
        return All.BY_FILE.containsKey(sha256);
    }

    /** The oldest one first, which is the one that was used when the sample was read. */
    static List<Answer> of(String sha256, String question) {
        return All.BY_FILE.getOrDefault(sha256, List.of()).stream().filter(a -> a.question().equals(question)).toList();
    }
}
