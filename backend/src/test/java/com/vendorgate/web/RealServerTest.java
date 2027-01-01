package com.vendorgate.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.vendorgate.TestDb;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.docs.Hashes;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** With a real web server and real connections, because some visitors are slow, silent or do not stop talking. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"app.ai.api-key=", "app.mail.api-key="})
class RealServerTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry r) {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
    }

    @LocalServerPort int port;
    @Autowired CaseService cases;
    @Autowired JdbcClient db;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpRequest.Builder to(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).timeout(Duration.ofSeconds(60));
    }

    private HttpResponse<byte[]> get(String path) throws Exception {
        return http.send(to(path).build(), BodyHandlers.ofByteArray());
    }

    /** Long answers take a way over the disk before they are sent. */
    @Test
    void everyDownloadArrivesWhole() throws Exception {
        byte[] sent = PacketFactory.build(Scenario.CLEAN_SCAN, 0);
        UUID id = cases.submit(List.of(new Upload("a scan.pdf", sent)), null, false, null, "Test").id();
        TestDb.waitFor("the run", 60, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
        UUID file = db.sql("select id from case_files where case_id = :c").param("c", id).query(UUID.class).single();
        assertThat(sent.length).isGreaterThan(100_000);
        for (String path : List.of("/api/files/" + file, "/api/files/" + file + "/original")) {
            HttpResponse<byte[]> r = get(path);
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.body()).isEqualTo(sent);
            assertThat(r.headers().firstValueAsLong("Content-Length")).hasValue(sent.length);
            assertThat(r.headers().firstValue("Content-Disposition").orElse("")).contains("a%20scan.pdf");
        }
        HttpResponse<byte[]> report = get("/api/cases/" + id + "/report.pdf"), page = get("/api/files/" + file + "/page/1"), zip = get("/api/samples/pack.zip?perScenario=1");
        try (var doc = Loader.loadPDF(report.body())) {
            assertThat(new PDFTextStripper().getText(doc)).contains(db.sql("select ref from cases where id = :c").param("c", id).query(String.class).single());
        }
        assertThat(page.headers().firstValue("Content-Type")).hasValue("image/jpeg");
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip.body()))) {
            while (in.getNextEntry() != null) entries++;
        }
        assertThat(entries).isEqualTo(Scenario.values().length + 1);
        assertThat(get("/api/files/" + UUID.randomUUID()).statusCode()).isEqualTo(404);
    }

    /** The pages themselves are always new. And the front door only learns whether a copy is there when no browser keeps its picture. */
    @Test
    void browsersKeepOnlyTheProgramOfTheWebsite() throws Exception {
        HttpResponse<byte[]> program = get("/assets/kept.js"), gone = get("/assets/an-older-one.js");
        assertThat(program.statusCode()).isEqualTo(200);
        assertThat(program.headers().firstValue("Cache-Control")).hasValue("max-age=31536000, public, immutable");
        assertThat(gone.statusCode()).isEqualTo(404);
        assertThat(gone.headers().firstValue("Cache-Control")).isEmpty();
        for (String path : List.of("/brand/sentinel-icon.svg", "/robots.txt")) assertThat(get(path).headers().firstValue("Cache-Control")).as(path).hasValue("no-store");
    }

    /** Every file that a search robot reads costs a part of the traffic, and there is nothing in there for it. */
    @Test
    void robotsStayAwayFromTheFiles() throws Exception {
        HttpResponse<byte[]> r = get("/robots.txt");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("text/plain");
        assertThat(new String(r.body(), StandardCharsets.UTF_8).lines()).containsExactly("User-agent: *", "Disallow: /api/");
    }

    /** The website, the emails and the reports take them from here. They are used exactly as they were delivered. */
    @Test
    void theBrandFilesAreServedUnchanged() throws Exception {
        for (var file : Map.of("sentinel-icon.png", "46894079314b077d57a5b1910c8ee1fd78b86fe484158f68b95b28f5ff0a30bd",
                "sentinel-icon.svg", "4b70e768c10155c6580872aa560230608946119b92d4168a946fe1e8e4818fac",
                "sentinel-logo.svg", "4224d2eed63b71d7cd625ba199e9f7a2bededf813b1b26ad7d1fa9caf803ef58",
                "sentinel-logo-dark.svg", "c11464e05395b9a5ca9ec82863adc1dc376f8a591f4e2bbbb257b80c1028a933").entrySet()) {
            HttpResponse<byte[]> r = get("/brand/" + file.getKey());
            assertThat(r.statusCode()).as(file.getKey()).isEqualTo(200);
            assertThat(r.headers().firstValue("Content-Type")).hasValue(file.getKey().endsWith(".png") ? "image/png" : "image/svg+xml");
            assertThat(Hashes.sha256(r.body())).as(file.getKey()).isEqualTo(file.getValue());
        }
    }

    @Test
    void theWebsiteIsAnsweredWhileManyOthersSayNothing() throws Exception {
        List<Socket> silent = new ArrayList<>();
        try {
            for (int i = 0; i < 400; i++) {
                Socket s = new Socket(InetAddress.getLoopbackAddress(), port);
                silent.add(s);
                // Some begin to ask and never finish, others begin to send a file.
                String begin = i % 3 == 0 ? "GET /api/stats HTTP/1.1\r\nHost: loc" : i % 3 == 1 ? "POST /api/cases/" + UUID.randomUUID() + "/decision HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: 5000\r\n\r\n{" : "";
                s.getOutputStream().write(begin.getBytes(StandardCharsets.US_ASCII));
            }
            for (int i = 0; i < 10; i++) {
                long begun = System.nanoTime();
                assertThat(get("/api/stats").statusCode()).isEqualTo(200);
                assertThat(System.nanoTime() - begun).isLessThan(3_000_000_000L);
            }
        } finally {
            for (Socket s : silent) s.close();
        }
    }

    /** 2 KB in a second is less than a phone with a very bad connection can do. */
    @Test
    void onlyVerySlowSendersAreLetGo() throws Exception {
        long second = 1_000_000_000L;
        Door.tooSlow(0, 20 * second);
        Door.tooSlow(10_000_000, 600 * second);
        Door.tooSlow(100_000, 40 * second);
        assertThatThrownBy(() -> Door.tooSlow(1000, 31 * second)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> Door.tooSlow(100_000, 100 * second)).isInstanceOf(IOException.class);
    }

    /** What people type is short. This says how long it is only at its end, so it has to be cut off on the way. */
    @Test
    void aRequestThatDoesNotStopIsCutOff() throws Exception {
        InputStream endless = new InputStream() {
            private long left = 50_000_000;

            @Override
            public int read() {
                return left-- > 0 ? 'x' : -1;
            }
        };
        var r = http.send(to("/api/cases/" + UUID.randomUUID() + "/decision").header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofInputStream(() -> endless)).build(), BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(400);
        var long_ = http.send(to("/api/cases/" + UUID.randomUUID() + "/decision").header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("x".repeat(200_000))).build(), BodyHandlers.ofString());
        assertThat(long_.statusCode()).isEqualTo(413);
        assertThat(get("/api/version").statusCode()).isEqualTo(200);
    }
}
