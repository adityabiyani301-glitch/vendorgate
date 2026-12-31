package com.vendorgate.cases;

import com.vendorgate.config.Calls;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * A free server falls asleep when nobody has opened the website for 15 minutes, even in the middle of a large upload whose
 * sender went to do something else. So the app opens its own website every few minutes, but only while it has work to do.
 */
@Component
class Awake {
    private static final Logger log = LoggerFactory.getLogger(Awake.class);

    private final BooleanSupplier busy;
    private final String site;

    /** @param site the address of the website. Only Render sets it, and on your own computer nothing falls asleep */
    @Autowired
    Awake(Pipeline pipeline, Intake intake, @Value("${RENDER_EXTERNAL_URL:}") String site) {
        this(() -> pipeline.busy() || intake.busy(), site);
    }

    Awake(BooleanSupplier busy, String site) {
        this.busy = busy;
        this.site = site.strip();
    }

    @Scheduled(initialDelay = 5, fixedRate = 5, timeUnit = TimeUnit.MINUTES)
    void stay() {
        if (site.isEmpty() || !busy.getAsBoolean()) return;
        try {
            Calls.send(HttpRequest.newBuilder(URI.create(site + "/api/version")).build(), Duration.ofSeconds(30), 10_000);
        } catch (IOException e) {
            log.info("The website could not be opened from here: {}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
