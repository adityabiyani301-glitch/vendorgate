package com.vendorgate.agent;

import com.vendorgate.config.AppProperties;
import com.vendorgate.config.Calls;
import com.vendorgate.docs.GeminiReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Lets Google Gemini choose the next tool. */
@Component
public class GeminiAgent implements AgentModel {
    private static final Logger log = LoggerFactory.getLogger(GeminiAgent.class);

    /** A model needs so many calls of its day, or it could stop in the middle. The rest is kept for reading documents. */
    public static final int NEEDED = 12;
    /** Many times the longest real answer. */
    private static final long LONGEST = 2L << 20;
    private static final long SHORT_WAIT = 15_000;

    private final AppProperties.Ai config;
    private final GeminiReader reader;
    private final JdbcClient db;
    private final JsonMapper json;
    private final Duration most;
    private final long pauseMillis;
    /** Models that have no calls left at Google, and until when. */
    private final Map<String, Long> restsUntil = new ConcurrentHashMap<>();

    @Autowired
    public GeminiAgent(AppProperties props, GeminiReader reader, JdbcClient db, JsonMapper json) {
        this(props, reader, db, json, Duration.ofSeconds(30), 1500);
    }

    /**
     * @param most        time for one answer
     * @param pauseMillis before the same model is asked a second time
     */
    public GeminiAgent(AppProperties props, GeminiReader reader, JdbcClient db, JsonMapper json, Duration most, long pauseMillis) {
        this.config = props.ai();
        this.reader = reader;
        this.db = db;
        this.json = json;
        this.most = most;
        this.pauseMillis = pauseMillis;
    }

    @Override
    public String problem() {
        if (config.apiKey() == null || config.apiKey().isBlank()) return "AI is not set up, because there is no Gemini key";
        return config.models().stream().anyMatch(this::free) ? null : "Not enough AI calls are left for today";
    }

    /** True when a whole investigation fits into what is left of its day. */
    private boolean free(String model) {
        return restsUntil.getOrDefault(model, 0L) <= System.currentTimeMillis() && config.dailyLimit() - reader.usedToday(model) >= NEEDED;
    }

    @Override
    public List<JsonNode> next(Talk talk, boolean onlyFinish, long until) throws NoAnswer {
        String problem = null;
        int tries = 0;
        boolean refused = false;
        while (true) {
            long left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
            if (left <= 0) throw new NoAnswer(problem == null ? "AI took too long" : problem);
            if (talk.left() <= 0) throw new NoAnswer(problem == null ? "AI did not come to an end" : problem);
            String model = talk.model();
            if (model == null || talk.gaveUp(model) || reader.usedToday(model) >= config.dailyLimit()) {
                model = config.models().stream().filter(m -> !talk.gaveUp(m) && !m.equals(talk.model()) && free(m)).findFirst().orElse(null);
                if (model == null) throw new NoAnswer(problem == null ? "Not enough AI calls are left for today" : problem);
                talk.changeTo(model);
                tries = 0;
            }
            talk.ask();
            try {
                Duration wait = Duration.ofMillis(Math.min(left, most.toMillis()));
                HttpResponse<String> response = Calls.send(HttpRequest.newBuilder(URI.create(config.baseUrl() + "/v1beta/interactions"))
                        .timeout(wait)
                        .header("Content-Type", "application/json")
                        .header("x-goog-api-key", config.apiKey())
                        .header("Api-Revision", "2026-05-20")
                        .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(request(talk, onlyFinish)))).build(), wait, LONGEST);
                int status = response.statusCode();
                long asked = status == 429 ? GeminiReader.askedToWait(response.body()) : 0;
                if (asked > 0) {
                    problem = "Too many AI calls were made in the last minute, or none are left for today";
                    log.info("{} asked the investigator to wait {} ms", model, asked);
                    if (asked <= SHORT_WAIT && asked < left) {
                        Thread.sleep(asked + 200);
                    } else {
                        restsUntil.put(model, System.currentTimeMillis() + asked);
                        talk.giveUp(model);
                    }
                    continue;
                }
                record(talk, model, status == 200, "HTTP " + status);
                if (status == 200) {
                    List<JsonNode> steps = steps(json.readTree(response.body()));
                    talk.answered(steps);
                    return steps;
                }
                problem = "Gemini answered with error " + status;
                log.warn("{} for the investigator by {}", problem, model);
                if (status == 404 || status == 429 || status >= 500) {
                    // Another try can help.
                } else if (refused) {
                    throw new NoAnswer(problem);
                } else {
                    // The same request would be refused again. Another model gets one chance.
                    refused = true;
                    talk.giveUp(model);
                    continue;
                }
            } catch (IOException e) {
                record(talk, model, false, e.getClass().getSimpleName());
                problem = e instanceof HttpTimeoutException ? "Gemini did not answer in time" : "Gemini could not be reached";
                log.warn("{} for the investigator by {}: {}", problem, model, e.toString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new NoAnswer("Stopped while waiting for Gemini");
            } catch (JacksonException | IllegalStateException e) {
                problem = "Gemini's answer could not be understood";
                log.warn("{} by the investigator: {}", problem, e.toString());
            }
            if (++tries == 2) talk.giveUp(model);
            else pause(Math.min(pauseMillis, left));
        }
    }

    private static void pause(long millis) throws NoAnswer {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NoAnswer("Stopped while waiting for Gemini");
        }
    }

    private static Map<String, Object> request(Talk talk, boolean onlyFinish) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("model", talk.model());
        out.put("store", false);
        out.put("system_instruction", talk.instructions);
        out.put("tools", talk.tools);
        // With the usual level of the smallest model, "minimal", work with several steps can end too early.
        out.put("generation_config", Map.of("thinking_level", "medium",
                "tool_choice", onlyFinish ? Map.of("allowed_tools", Map.of("mode", "any", "tools", List.of(CaseTools.FINISH))) : "any"));
        out.put("input", talk.input());
        return out;
    }

    /** All steps, also the thoughts between them. An answer that calls no tool cannot be used. */
    private static List<JsonNode> steps(JsonNode answer) {
        List<JsonNode> out = new ArrayList<>();
        answer.path("steps").forEach(out::add);
        if (out.stream().noneMatch(GeminiAgent::isCall)) throw new IllegalStateException("No tool was called, and the status is " + answer.path("status").asString("missing"));
        return out;
    }

    static boolean isCall(JsonNode step) {
        return step.path("type").asString("").equals("function_call") && !step.path("id").asString("").isBlank() && !step.path("name").asString("").isBlank();
    }

    /** Counts it like every other call, so the number on the dashboard stays right. */
    private void record(Talk talk, String model, boolean ok, String detail) {
        talk.count();
        db.sql("insert into ai_calls (model, ok, detail) values (:m, :ok, :d)").param("m", model).param("ok", ok).param("d", "agent " + detail).update();
    }
}
