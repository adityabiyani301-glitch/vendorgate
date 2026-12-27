package com.vendorgate.cases;

import com.vendorgate.config.AppProperties;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.rules.Packet;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Asks again when a vendor does not react to a request for missing items. The clock restarts when the vendor opens
 * the link. After the last reminder the case goes to a person.
 */
@Service
public class Reminders {
    private static final Logger log = LoggerFactory.getLogger(Reminders.class);

    /** The newest email of a pending case, if it is one that waits for an answer. */
    private static final String WAITING = """
            select c.id, e.to_address, e.status <> 'RECORDED' as reached, greatest(e.created_at, coalesce(c.vendor_seen_at, e.created_at)) as since,
                   (select count(*) from emails r where r.case_id = c.id and r.kind = 'REMINDER' and r.created_at >
                       (select max(i.created_at) from emails i where i.case_id = c.id and i.kind = 'INFO_NEEDED')) as sent
            from cases c join lateral (select * from emails where case_id = c.id order by created_at desc limit 1) e on true
            where c.status = 'PENDING' and e.kind in ('INFO_NEEDED', 'REMINDER')
              and not exists (select 1 from audit_log a where a.case_id = c.id and a.action in ('NO_RESPONSE', 'NOT_REACHED') and a.at > e.created_at)
            """;

    /** @param reached false when the vendor never got the request, because no usable address is known */
    private record Due(UUID id, String toAddress, boolean reached, int sent) {}

    private final JdbcClient db;
    private final TransactionTemplate tx;
    private final CaseService cases;
    private final Pipeline pipeline;
    private final MailService mail;
    private final DbReference reference;
    private final Duration after;
    private final int max;
    private final Duration checkEvery;
    private Instant nextCheck = Instant.MIN;

    public Reminders(JdbcClient db, TransactionTemplate tx, CaseService cases, Pipeline pipeline, MailService mail, DbReference reference, AppProperties props) {
        this.db = db;
        this.tx = tx;
        this.cases = cases;
        this.pipeline = pipeline;
        this.mail = mail;
        this.reference = reference;
        this.after = props.reminders().after();
        this.max = props.reminders().max();
        // Looking often is fine on a local database. A free online database should be left alone long enough to go to sleep.
        this.checkEvery = props.databaseUrl().contains("localhost") ? Duration.ofSeconds(20) : after.dividedBy(6);
    }

    private boolean on() {
        return max > 0 && after.isPositive();
    }

    @Scheduled(initialDelay = 20, fixedDelay = 20, timeUnit = TimeUnit.SECONDS)
    void check() {
        if (!on() || Instant.now().isBefore(nextCheck)) return;
        nextCheck = Instant.now().plus(checkEvery);
        try {
            sendDue();
        } catch (Exception e) {
            log.error("Reminders could not be sent. They will be tried again", e);
        }
    }

    /** @return how many cases were reminded or handed to a person */
    public int sendDue() {
        List<UUID> due = db.sql("select id from (" + WAITING + ") w where since < now() - make_interval(secs => :s)")
                .param("s", after.toSeconds()).query(UUID.class).list();
        int done = 0;
        for (UUID id : due) {
            try {
                if (Boolean.TRUE.equals(tx.execute(t -> remind(id)))) done++;
            } catch (Exception e) {
                log.error("The reminder for case {} failed", id, e); // one bad case must not stop the others
            }
        }
        return done;
    }

    private boolean remind(UUID id) {
        // Lock the case, then look again: the vendor may have answered a moment ago.
        db.sql("select id from cases where id = :c for update").param("c", id).query(UUID.class).single();
        var still = db.sql("select id, to_address, reached, sent from (" + WAITING + ") w where id = :c and since < now() - make_interval(secs => :s)")
                .param("c", id).param("s", after.toSeconds()).query(Due.class).optional();
        if (still.isEmpty()) return false;
        Due due = still.get();
        if (!due.reached()) {
            // Waiting for an answer to an email that nobody received would never end.
            pipeline.audit(id, "System", "NOT_REACHED", "The vendor could not be emailed, so a person takes over and contacts them another way");
            db.sql("""
                    update cases set owner = 'REVIEWER', updated_at = now(), summary = 'The vendor could not be emailed. Please contact them another way. '
                           || coalesce(summary, '') where id = :c""").param("c", id).update();
            return true;
        }
        if (due.sent() >= max) {
            pipeline.audit(id, "System", "NO_RESPONSE", "No answer after " + due.sent() + " reminders, so a person takes over");
            db.sql("""
                    update cases set owner = 'REVIEWER', updated_at = now(), summary = 'No answer from the vendor after ' || :n || ' reminders. '
                           || coalesce(summary, '') where id = :c""").param("n", String.valueOf(due.sent())).param("c", id).update();
            return true;
        }
        List<String> asks = cases.findings(id).stream().map(Finding::vendorMessage).filter(Objects::nonNull).distinct().toList();
        if (asks.isEmpty()) return false;
        var c = db.sql("select ref, respond_token, vendor_name from cases where id = :c").param("c", id).query().singleRow();
        Packet p = cases.packet(id);
        String name = MailService.greeted((String) c.get("vendor_name"), reference.known(p).orElse(null), reference.original(p, id).orElse(null));
        MailService.Message m = mail.reminder((String) c.get("ref"), (String) c.get("respond_token"), name, due.toAddress(), asks, due.sent() + 1);
        pipeline.audit(id, "System", "EMAIL_REMINDER", mail.deliver(id, m));
        return true;
    }

    /** What the case page shows. Null when this case is not waiting for the vendor. */
    public Map<String, Object> forCase(UUID id) {
        if (!on()) return null;
        return db.sql("select sent, reached, since from (" + WAITING + ") w where id = :c").param("c", id)
                .query((rs, i) -> Map.<String, Object>of("sent", rs.getInt("sent"), "max", max, "reached", rs.getBoolean("reached"),
                        "nextAt", rs.getTimestamp("since").toInstant().plus(after).toString())).optional().orElse(null);
    }
}
