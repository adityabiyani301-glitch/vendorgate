package com.vendorgate.docs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What is sent piece by piece has to be exactly what would be sent in one go. */
class QuestionTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static byte[] sent(BodyPublisher body) {
        var all = BodySubscribers.ofByteArray();
        body.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                all.onSubscribe(s);
            }

            @Override
            public void onNext(ByteBuffer piece) {
                all.onNext(List.of(piece));
            }

            @Override
            public void onError(Throwable e) {
                all.onError(e);
            }

            @Override
            public void onComplete() {
                all.onComplete();
            }
        });
        return all.getBody().toCompletableFuture().join();
    }

    private static Map<String, Object> asked(List<Object> input) {
        // The order inside of the answer counts, so it must not change.
        Map<String, Object> answer = new LinkedHashMap<>();
        for (String field : List.of("signatureSpace", "signed", "stampSpace", "stamped", "a")) answer.put(field, Map.of("type", List.of("string", "null")));
        return Map.of("model", "", "system_instruction", "Copy \"what\" is visible \\ never guess.\n统一社会信用代码 – Constancia de Situación Fiscal", "input", input,
                "response_format", Map.of("type", "text", "schema", answer));
    }

    @Test
    void theSameAsInOneGo() {
        var random = new Random(3);
        int piece = 3 << 12;
        for (int size : new int[] {1, 2, 3, 100, piece - 1, piece, piece + 1, 2 * piece, 5 * piece + 2, 1_000_000}) {
            byte[] first = new byte[size], second = new byte[size / 2 + 1];
            random.nextBytes(first);
            random.nextBytes(second);
            for (List<Object> input : List.<List<Object>>of(
                    List.of(Map.of("type", "document", "mime_type", "application/pdf", "data", first, "resolution", "high"), Map.of("type", "text", "text", "Read this file.")),
                    List.of(Map.of("type", "text", "text", "Page 1"), Map.of("type", "image", "data", first), Map.of("type", "text", "text", "Page 2"), Map.of("type", "image", "data", second), Map.of("type", "text", "text", "\"End\"")),
                    List.of(Map.of("type", "image", "data", first), Map.of("type", "image", "data", second)),
                    List.of(Map.of("type", "text", "text", "No picture at all")))) {
                Map<String, Object> all = asked(input), whole = new LinkedHashMap<>(all);
                Question question = new Question(all, json);
                for (String model : List.of("gemini-3.5-flash-lite", "a \"strange\" name")) {
                    var moved = new AtomicInteger();
                    BodyPublisher body = question.to(model, moved::incrementAndGet);
                    byte[] got = sent(body);
                    // Whoever waits hears of every piece, and not only of the first one.
                    assertThat(moved).hasValue(input.stream().map(part -> (byte[]) ((Map<?, ?>) part).get("data")).filter(Objects::nonNull).mapToInt(p -> (p.length + piece - 1) / piece).sum());
                    // With a wrong length, the other side would cut it off or wait for more.
                    assertThat(body.contentLength()).isEqualTo(got.length);
                    whole.put("model", model);
                    assertThat(json.readTree(got)).isEqualTo(json.readTree(json.writeValueAsBytes(whole)));
                    // A connection that breaks at the first try gets everything once more.
                    assertThat(sent(body)).isEqualTo(got);
                }
                assertThat(new String(sent(question.to("m", () -> {})), StandardCharsets.UTF_8)).containsSubsequence("signatureSpace", "signed", "stampSpace", "stamped", "\"a\"");
            }
        }
    }

    @Test
    void nothingIsLeftOfThePicturesAfterwards() {
        List<Object> input = new ArrayList<>();
        for (int i = 0; i < 3; i++) input.add(Map.of("type", "image", "data", new byte[1_500_000]));
        Question question = new Question(asked(input), json);
        assertThat(question.size()).as("in MB, rounded up").isEqualTo(5);
        BodyPublisher late = question.to("m", () -> {});
        question.forget();
        assertThat(question.size()).isEqualTo(1);
        // A call that is still on its way then fails, and does not send something else.
        assertThatThrownBy(() -> sent(late)).hasRootCauseInstanceOf(IndexOutOfBoundsException.class);
    }
}
