package com.vendorgate.config;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Asks another service and waits for the whole answer, but never for ever. The time limit of a normal request ends with
 * the first line of the answer, so a service that goes quiet after that would hold up everything until the next restart.
 */
public final class Calls {
    private Calls() {}

    private static volatile HttpClient http = client();

    private static HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** One client for everybody. A full memory can end its only thread, and then it would refuse every call from then on. */
    private static HttpClient working() {
        if (http.isTerminated()) {
            synchronized (Calls.class) {
                if (http.isTerminated()) http = client();
            }
        }
        return http;
    }

    /**
     * For somebody who has something else to do meanwhile. Whoever does not want the answer any more has to cancel it.
     *
     * @param longest bytes that are taken at most, so a broken service cannot fill the memory
     */
    public static CompletableFuture<HttpResponse<String>> start(HttpRequest request, long longest) {
        return working().sendAsync(request, HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofString(), longest));
    }

    /** @param most time for the whole answer */
    public static HttpResponse<String> send(HttpRequest request, Duration most, long longest) throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> answer = start(request, longest);
        try {
            return answer.get(most.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException("No complete answer after " + most.toSeconds() + " seconds");
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException(e.getCause());
        } finally {
            // Closes the connection when the answer is still on its way.
            answer.cancel(true);
        }
    }
}
