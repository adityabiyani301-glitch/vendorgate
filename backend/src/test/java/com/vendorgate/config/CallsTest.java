package com.vendorgate.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Google and Brevo are other people's servers. Whatever they do, a case must not wait for ever. */
@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CallsTest {
    private HttpServer server;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        // The first line and a letter now and then, but never the end
        server.createContext("/drops", x -> {
            x.sendResponseHeaders(200, 0);
            try (OutputStream out = x.getResponseBody()) {
                while (true) {
                    out.write(' ');
                    out.flush();
                    Thread.sleep(50);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/flood", x -> {
            x.sendResponseHeaders(200, 0);
            try (OutputStream out = x.getResponseBody()) {
                byte[] some = new byte[1 << 16];
                while (true) out.write(some);
            }
        });
        server.createContext("/fine", x -> {
            x.sendResponseHeaders(200, 5);
            x.getResponseBody().write("hello".getBytes());
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HttpRequest to(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.getAddress().getPort() + path)).build();
    }

    @Test
    void anAnswerWithoutEndIsGivenUp() throws Exception {
        long begun = System.nanoTime();
        assertThatThrownBy(() -> Calls.send(to("/drops"), Duration.ofSeconds(1), 1000)).isInstanceOf(HttpTimeoutException.class);
        assertThat(System.nanoTime() - begun).isBetween(900_000_000L, 5_000_000_000L);
        assertThatThrownBy(() -> Calls.send(to("/flood"), Duration.ofSeconds(20), 1 << 20)).isInstanceOf(IOException.class).isNotInstanceOf(HttpTimeoutException.class);
        assertThat(Calls.send(to("/fine"), Duration.ofSeconds(5), 1000).body()).isEqualTo("hello");
    }

    @Test
    void aMissingDatabaseIsNotTheFaultOfACase() {
        assertThat(DatabaseConfig.gone(new RuntimeException(new SQLException("connection refused", "08001")))).isTrue();
        assertThat(DatabaseConfig.gone(new RuntimeException(new SQLException("the database is shutting down", "57P01")))).isTrue();
        assertThat(DatabaseConfig.gone(new RuntimeException(new SQLException("duplicate key", "23505")))).isFalse();
        assertThat(DatabaseConfig.gone(new RuntimeException("something else"))).isFalse();
        assertThat(DatabaseConfig.badLetters(new RuntimeException(new SQLException("invalid byte sequence", "22021")))).isTrue();
        assertThat(DatabaseConfig.badLetters(new SQLException("no code at all"))).isFalse();
    }
}
