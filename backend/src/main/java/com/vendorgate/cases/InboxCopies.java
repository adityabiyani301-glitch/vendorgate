package com.vendorgate.cases;

import com.vendorgate.config.AppProperties;
import com.vendorgate.config.Calls;
import com.vendorgate.docs.Clean;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a copy of every email to your own inbox, never to a vendor. One after the other and after the decision, so a slow
 * or full email service holds up no case. What could not be sent waits in the database, also over a restart.
 */
@Service
public class InboxCopies {
    private static final Logger log = LoggerFactory.getLogger(InboxCopies.class);
    static final String SENDER = "Sentinel Vendor Onboarding (no reply)";
    /** What each line of a list begins with. */
    static final String POINT = "  - ";
    /** Waiting time after the first, second and third failure, and after every one that follows. */
    private static final List<Duration> PAUSES = List.of(Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofHours(1));
    /** About three days, so a daily limit is always over by then. */
    private static final int MAX_TRIES = 72;
    /** An email that the service calls wrong will not become right by waiting. */
    private static final int MAX_REFUSED = 3;

    private record Copy(UUID id, UUID caseId, String toAddress, String subject, String body, String copyTo, int tries) {}

    /** @param refused the service answered that this one email is wrong, so the others need not wait */
    private record Problem(String why, boolean refused) {}

    private final AppProperties.Mail config;
    private final String website;
    private final JdbcClient db;
    private final JsonMapper json;
    private final TransactionTemplate tx;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("inbox-copies").factory());
    private ScheduledFuture<?> later;

    public InboxCopies(AppProperties props, JdbcClient db, JsonMapper json, TransactionTemplate tx) {
        this.config = props.mail();
        this.website = props.publicUrl();
        this.db = db;
        this.json = json;
        this.tx = tx;
    }

    /** True when an email service and an inbox of your own are set up. */
    public boolean on() {
        return config != null && config.canSend();
    }

    public String inbox() {
        return on() ? config.redirectTo().strip() : null;
    }

    /** What stands in front of an @. */
    private static final Pattern NAME = Pattern.compile("[^\\s\"<>(),:;@]+(?=@)");

    /** Your own address is private and only the email service needs it. Everybody else sees ra**ku**rs**205@demo.test. */
    public static String hidden(String text) {
        return text == null ? null : NAME.matcher(text).replaceAll(m -> Matcher.quoteReplacement(stars(m.group())));
    }

    /** Two letters, two stars, and so on. A number at the end stays. */
    private static String stars(String name) {
        int number = name.length();
        while (number > 0 && name.length() - number < 3 && Character.isDigit(name.charAt(number - 1))) number--;
        // Of a short name nothing would be hidden that way.
        if (number < 3) return name.substring(0, name.length() > 1 ? 1 : 0) + "**";
        return name.substring(0, number).replaceAll("(..)..?", "$1**") + name.substring(number);
    }

    /** The database keeps the address as it is. What the website and the reports get about a copy goes through here. */
    public static void hide(Map<String, Object> row) {
        for (String field : List.of("copyTo", "detail")) row.computeIfPresent(field, (f, words) -> hidden(words.toString()));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void resume() {
        wake();
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
    }

    /** Call this after saving an email. Inside a transaction it waits until the email is really in the database. */
    public void wake() {
        if (!on()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            start();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                start();
            }
        });
    }

    private void start() {
        try {
            worker.execute(this::sendWaiting);
        } catch (RejectedExecutionException e) {
            log.info("The app is stopping. Waiting copies are sent after the next start");
        }
    }

    private void sendWaiting() {
        try {
            while (!Thread.currentThread().isInterrupted() && sendNext()) { }
            if (Thread.currentThread().isInterrupted()) return;
            Instant next = db.sql("select min(copy_next) from emails where copy_status = 'WAITING'")
                    .query((rs, i) -> rs.getTimestamp(1)).list().stream().filter(java.util.Objects::nonNull).map(Timestamp::toInstant).findFirst().orElse(null);
            if (later != null) later.cancel(false);
            later = next == null ? null : worker.schedule(this::sendWaiting, Math.max(1000, Duration.between(Instant.now(), next).toMillis() + 500), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // stopping
        } catch (RuntimeException e) {
            log.error("Copies to your inbox could not be sent. They will be tried again", e);
            if (!worker.isShutdown()) later = worker.schedule(this::sendWaiting, 1, TimeUnit.MINUTES);
        }
    }

    /** @return false when nothing is due */
    private boolean sendNext() {
        // Taken for five minutes, so a second copy of the app does not send the same one.
        List<Copy> due = db.sql("""
                update emails set copy_tries = copy_tries + 1, copy_next = now() + interval '5 minutes'
                where id = (select id from emails where copy_status = 'WAITING' and copy_next <= now()
                            order by kind = 'REMINDER', created_at, id limit 1 for update skip locked)
                returning id, case_id, to_address, subject, body, copy_to, copy_tries as tries""").query(Copy.class).list();
        if (due.isEmpty()) return false;
        Copy c = due.getFirst();
        Problem problem = send(c);
        if (Thread.currentThread().isInterrupted()) return false;
        tx.executeWithoutResult(t -> save(c, problem));
        return true;
    }

    private void save(Copy c, Problem problem) {
        String where = MailService.whereItWent(c.toAddress());
        boolean mailbox = MailService.hasMailbox(c.toAddress());
        if (problem == null) {
            int there = db.sql("""
                    update emails set copy_status = 'SENT', copy_sent_at = now(), copy_next = null, copy_problem = null,
                           status = case when to_address is null then status else 'SENT' end, detail = :d where id = :id""")
                    .param("d", where + ". A no-reply copy was sent to " + c.copyTo()).param("id", c.id()).update();
            // The demo data may have been reset in the meantime.
            if (there == 1) audit(c, "EMAIL_COPY_SENT", "\"" + c.subject() + "\" was also sent to " + c.copyTo());
            // The service works again, so the ones that were only held back need not wait any longer.
            db.sql("update emails set copy_next = now() where copy_status = 'WAITING' and copy_tries = 0 and copy_next > now()").update();
            return;
        }
        boolean over = c.tries() >= (problem.refused() ? MAX_REFUSED : MAX_TRIES);
        Timestamp next = Timestamp.from(Instant.now().plus(PAUSES.get(Math.min(c.tries(), PAUSES.size()) - 1)));
        int there = db.sql("""
                update emails set copy_status = :s, copy_problem = :p, copy_next = :n, detail = :d,
                       status = case when :over and not :mailbox and to_address is not null then 'FAILED' else status end where id = :id""")
                .param("s", over ? "FAILED" : "WAITING").param("p", problem.why()).param("n", over ? null : next, java.sql.Types.TIMESTAMP)
                .param("d", where + ". The copy to " + c.copyTo() + (over ? " was not sent. " : " was not sent yet and is tried again. ") + problem.why())
                .param("over", over).param("mailbox", mailbox).param("id", c.id()).update();
        if (there == 1 && (c.tries() == 1 || over)) audit(c, "EMAIL_COPY_NOT_SENT", "\"" + c.subject() + "\" to " + c.copyTo() + ": " + problem.why() + (over ? "" : ". It is tried again later"));
        // Nothing is wrong with the other emails, but asking for each of them would only be refused again.
        if (!problem.refused()) db.sql("update emails set copy_next = :n where copy_status = 'WAITING' and copy_next < :n").param("n", next).update();
    }

    private void audit(Copy c, String action, String detail) {
        db.sql("insert into audit_log (case_id, actor, action, detail) values (:c,'System',:a,:d)").param("c", c.caseId()).param("a", action).param("d", detail).update();
    }

    /** Sends again whatever never reached your inbox, such as emails from before the email service was set up. */
    public int sendMissing() {
        if (!on()) throw new CaseService.Problem(409, "No email service is set up, so there is no inbox to send to");
        int n = db.sql("""
                update emails set copy_status = 'WAITING', copy_to = :to, copy_tries = 0, copy_next = now(), copy_problem = null
                where copy_status is distinct from 'SENT'""").param("to", inbox()).update();
        wake();
        return n;
    }

    /** What the Mailboxes page shows about your own inbox. */
    public Map<String, Object> state() {
        Map<String, Object> out = new LinkedHashMap<>(db.sql("""
                select count(*) filter (where copy_status = 'SENT') as "sent",
                       count(*) filter (where copy_status = 'SENT' and copy_sent_at > now() - interval '24 hours') as "sentToday",
                       count(*) filter (where copy_status = 'WAITING') as "waiting",
                       count(*) filter (where copy_status = 'FAILED' or copy_status is null) as "missing",
                       min(copy_next) filter (where copy_status = 'WAITING' and copy_problem is not null) as "nextTry",
                       (array_agg(copy_problem order by copy_next) filter (where copy_status = 'WAITING' and copy_problem is not null))[1] as "problem"
                from emails""").query().singleRow());
        out.put("address", hidden(inbox()));
        return out;
    }

    /**
     * The email as a page, because plain text cannot show the icon. The words stay the same. Some of them can come from a
     * paper that somebody sent in, so nothing in them counts as part of the page, and the only link is the one to our own website.
     */
    static String page(String words, String website) {
        String home = HtmlUtils.htmlEscape(website, "UTF-8");
        String safe = HtmlUtils.htmlEscape(words.strip(), "UTF-8").replaceAll(Pattern.quote(home) + "/respond/[0-9a-f]+", "<a href=\"$0\" style=\"color:#123b3a\">$0</a>");
        return "<!DOCTYPE html><html lang=\"en\"><body style=\"margin:0;padding:24px;background:#ffffff;color:#17211f;font:16px/1.5 Arial,Helvetica,sans-serif\"><div style=\"max-width:600px\">"
                // Without a width, the name can be read in full where the picture is not loaded.
                + "<img src=\"" + home + "/brand/sentinel-icon.png\" alt=\"Sentinel\" height=\"56\" style=\"display:block;height:56px;border:0;color:#123b3a;font:bold 24px/56px Arial,Helvetica,sans-serif\">"
                + Arrays.stream(safe.split("\n{2,}")).map(part -> part.startsWith(POINT)
                        ? "<ul style=\"margin:16px 0;padding-left:24px\"><li>" + part.substring(POINT.length()).replace("\n" + POINT, "</li><li>") + "</li></ul>"
                        : "<p style=\"margin:16px 0\">" + part + "</p>").collect(Collectors.joining()).replace("\n", "<br>")
                + "</div></body></html>";
    }

    /** Through Brevo to your own inbox. @return what went wrong, or null */
    private Problem send(Copy c) {
        try {
            String text = "[Demo: " + (c.toAddress() == null ? "no email address is known for this vendor, so only you received this email"
                    : "this email was written for " + c.toAddress()) + "]\n\n" + c.body();
            String body = json.writeValueAsString(Map.of(
                    "sender", Map.of("name", SENDER, "email", config.from().strip()),
                    "to", List.of(Map.of("email", c.copyTo())), "subject", c.subject(), "htmlContent", page(text, website)));
            Duration most = Duration.ofSeconds(20);
            HttpResponse<String> r = Calls.send(HttpRequest.newBuilder(URI.create(config.baseUrl() + "/v3/smtp/email"))
                    .timeout(most).header("api-key", config.apiKey().strip())
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(), most, 100_000);
            if (r.statusCode() / 100 == 2) return null;
            String why, code;
            try {
                var answer = json.readTree(r.body());
                // It can name your address when it complains.
                why = hidden(answer.path("message").asString(""));
                code = answer.path("code").asString("");
            } catch (RuntimeException e) {
                why = code = "";
            }
            return new Problem("Brevo answered with error " + r.statusCode() + (why.isBlank() ? "" : ": " + Clean.text(why, 200)),
                    r.statusCode() == 400 && List.of("invalid_parameter", "missing_parameter").contains(code));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Problem("Stopped before the email was sent", false);
        } catch (Exception e) {
            return new Problem("The email service could not be reached", false);
        }
    }
}
