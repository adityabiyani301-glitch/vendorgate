package com.vendorgate;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import com.vendorgate.cases.CaseService;
import com.vendorgate.cases.CaseService.Upload;
import com.vendorgate.cases.InboxCopies;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.Scenario;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** The address of your own inbox is private. Only the email service gets it, and everything that leaves the server shows it with stars. */
@SpringBootTest(properties = {"app.ai.api-key=", "app.mail.api-key=test-key", "app.mail.from=" + OwnAddressTest.SENDER, "app.mail.redirect-to=" + OwnAddressTest.OWN})
@AutoConfigureMockMvc
class OwnAddressTest {
    static final String OWN = "ravikumarsen205@demo.test", SENDER = "officepost@demo.test";
    private static final String SHOWN = "ra**ku**rs**205@demo.test";

    private static final List<String> asked = new CopyOnWriteArrayList<>();
    private static volatile boolean refuses;
    private static HttpServer service;

    @DynamicPropertySource
    static void databaseAndEmailService(DynamicPropertyRegistry r) throws IOException {
        String url = TestDb.start();
        r.add("app.database-url", () -> url);
        service = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        service.createContext("/", x -> {
            asked.add(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] answer = (refuses ? "{\"code\":\"not_enough_credits\",\"message\":\"" + SENDER + " has no emails left today\"}" : "{\"messageId\":\"1\"}").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(refuses ? 402 : 201, answer.length);
            x.getResponseBody().write(answer);
            x.close();
        });
        service.start();
        r.add("app.mail.base-url", () -> "http://localhost:" + service.getAddress().getPort());
    }

    @AfterAll
    static void stop() {
        service.stop(0);
    }

    @Autowired CaseService cases;
    @Autowired JdbcClient db;
    @Autowired MockMvcTester web;
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping addresses;

    @Test
    void everySecondPairOfLettersIsHidden() {
        Map.of(OWN, SHOWN,
                "asha.testwala@demo.test", "as**.t**tw**a@demo.test",
                "anna2024@demo.test", "an**2024@demo.test",
                "9876543210@demo.test", "98**54**210@demo.test",
                "abc@demo.test", "ab**@demo.test",
                // Of a short one there would be nothing left to hide.
                "me@demo.test", "m**@demo.test",
                "x@demo.test", "**@demo.test",
                "42@demo.test", "4**@demo.test",
                "\"Hello\" to " + OWN + ": error 402. Office <RAVIKUMARSEN205@demo.test>, again.", "\"Hello\" to " + SHOWN + ": error 402. Office <RA**KU**RS**205@demo.test>, again.",
                "Delivered to the synthetic mailbox", "Delivered to the synthetic mailbox")
                .forEach((address, shown) -> assertThat(InboxCopies.hidden(address)).isEqualTo(shown));
        assertThat(InboxCopies.hidden(null)).isNull();
    }

    private UUID submitted(Scenario s) {
        UUID id = cases.submit(List.of(new Upload("a.pdf", PacketFactory.build(s, 0))), null, false, null, "Test").id();
        TestDb.waitFor("the run", 30, () -> db.sql("select count(*) from runs where status in ('QUEUED','RUNNING')").query(Long.class).single() == 0);
        return id;
    }

    private String one(String sql, UUID id) {
        return db.sql(sql).param("c", id).query(String.class).list().getFirst();
    }

    /** Goes through every address the server has, so also through the ones that are added later. */
    @Test
    void nothingThatLeavesTheServerHasItInFull() throws Exception {
        UUID sent = submitted(Scenario.CLEAN);
        TestDb.waitFor("the copy", 10, () -> db.sql("select count(*) from emails where copy_status = 'SENT'").query(Long.class).single() == 1);
        assertThat(asked.getFirst()).as("the email service needs the real one").contains("\"" + OWN + "\"", "\"" + SENDER + "\"");
        refuses = true;
        UUID waiting = submitted(Scenario.MISSING_DOCUMENT);
        TestDb.waitFor("the refusal", 10, () -> db.sql("select count(*) from emails where copy_problem is not null").query(Long.class).single() == 1);

        Set<String> showIt = new TreeSet<>();
        for (var mapping : addresses.getHandlerMethods().keySet()) {
            if (!mapping.getMethodsCondition().getMethods().contains(RequestMethod.GET)) continue;
            for (String path : mapping.getPatternValues()) {
                // The packs of sample files know nothing about the database.
                if (!path.startsWith("/api/") || path.endsWith(".zip")) continue;
                for (UUID id : List.of(sent, waiting)) {
                    String url = path.replace("{id}", path.startsWith("/api/files/") ? one("select id::text from case_files where case_id = :c", id) : path.startsWith("/api/vendors/") ? "1" : id.toString())
                            .replace("{page}", "1").replace("{scenario}", "CLEAN").replace("{code}", "F-0003").replace("{token}", one("select respond_token from cases where id = :c", id));
                    assertThat(url).as("a new kind of address, so this test has to know what to fill in").doesNotContain("{");
                    var answer = web.get().uri(url).exchange().getResponse();
                    String text = answer.getContentAsString(StandardCharsets.UTF_8);
                    if (String.valueOf(answer.getContentType()).startsWith("application/pdf")) {
                        try (var pdf = Loader.loadPDF(answer.getContentAsByteArray())) {
                            // A long word can go on in the next line.
                            text = new PDFTextStripper().getText(pdf).replaceAll("\\s", "");
                        }
                    }
                    assertThat(text).as(url).isNotEmpty().doesNotContainIgnoringCase("ravikumarsen").doesNotContainIgnoringCase("officepost");
                    if (text.contains(SHOWN)) showIt.add(path);
                }
            }
        }
        assertThat(showIt).containsExactly("/api/cases/{id}", "/api/cases/{id}/report.pdf", "/api/mailboxes", "/api/mailboxes/messages");
        assertThat(db.sql("select distinct copy_to from emails").query(String.class).list()).as("needed for sending").containsExactly(OWN);
    }
}
