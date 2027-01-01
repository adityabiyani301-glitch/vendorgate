package com.vendorgate.cases;

import com.vendorgate.docs.Kept;
import com.vendorgate.docs.Marks;
import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Blocked;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.synth.Abroad;
import com.vendorgate.synth.FraudList;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.World;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Fills the database with the made-up world, and puts it back to the start before a demo. */
@Component
public class DemoData {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;

    public DemoData(JdbcTemplate db, TransactionTemplate tx, ApplicationEventPublisher events) {
        this.db = db;
        this.tx = tx;
        this.events = events;
    }

    @Transactional
    public void seedIfEmpty() {
        if (count("vendors") == 0 && count("tax_registry") == 0) vendors();
        // Also fills in records that a newer version of the app has added. Nothing that is already there is changed.
        Long newest = db.queryForObject("select count(*) from applicant_records where pan = ?", Long.class, World.applicants().getLast().pan());
        if (newest == null || newest == 0 || count("specimens") == 0) records();
        if (count("tax_registry_abroad") == 0) add(Abroad.load());
        if (count("fraud_vendors") == 0) fraudList();
        Abroad samples = Abroad.ofSamples();
        if (!db.queryForList("select record_code from applicant_records", String.class).containsAll(samples.applicants().stream().map(Abroad.Business::code).toList())) add(samples);
    }

    private long count(String table) {
        Long n = db.queryForObject("select count(*) from " + table, Long.class);
        return n == null ? 0 : n;
    }

    /** Everything but the saved AI readings, so a rehearsed demo does not use the daily AI allowance again. */
    private static final String TABLES = "investigations, upload_files, uploads, audit_log, emails, run_stages, runs, case_files, vendor_history, cases, vendors, applicant_records, specimens, "
            + "tax_registry, bank_registry, tax_registry_abroad, bank_registry_abroad, blocklist, fraud_vendors";
    private static final int TRIES = 20;

    /** Everything was put back to the start, so what somebody still remembers from before is wrong. */
    public record Reset() {}

    /** Puts everything back to the start, whatever is going on. */
    public void reset() {
        if (!reset(false)) throw new IllegalStateException("The tables are in use");
    }

    /** @return false when a case or an upload is still being worked on. Then nothing has changed */
    public boolean resetWhenIdle() {
        return reset(true);
    }

    /**
     * This needs all tables for itself. Somebody who is saving a case at the same moment has some of them and wants the
     * others, so each would wait for the other until the database stops one of the two. So this one steps back and tries again.
     */
    private boolean reset(boolean onlyWhenIdle) {
        for (int i = 1; i <= TRIES; i++) {
            try {
                boolean done = Boolean.TRUE.equals(tx.execute(t -> {
                    db.execute("set local lock_timeout = '400ms'");
                    db.execute("lock table " + TABLES + " in access exclusive mode");
                    if (onlyWhenIdle && count("runs where status in ('QUEUED', 'RUNNING')") + count("uploads where status = 'SORTING'") > 0) return false;
                    fromTheStart();
                    return true;
                }));
                if (done) {
                    Kept.forget(); // the pictures of files that are gone now
                    events.publishEvent(new Reset());
                }
                return done;
            } catch (DataAccessException e) {
                // The two answers of PostgreSQL for "somebody else has it".
                if (!(e.getRootCause() instanceof SQLException s) || !List.of("55P03", "40P01").contains(String.valueOf(s.getSQLState()))) throw e;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private void fromTheStart() {
        db.execute("truncate " + TABLES + " restart identity");
        db.execute("alter sequence case_ref_seq restart");
        db.execute("alter sequence vendor_code_seq restart");
        vendors();
        records();
        add(Abroad.load());
        add(Abroad.ofSamples());
        fraudList();
        db.update("insert into audit_log (actor, action, detail) values ('System', 'DEMO_RESET', 'All demo data was put back to the start')");
    }

    private void vendors() {
        db.batchUpdate("""
                insert into vendors (vendor_code, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name,
                                     email, phone, bank_name, account_holder, account_number, ifsc, onboarded_at)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?, now() - interval '200 days')""", World.vendors(), 100, DemoData::fill);
    }

    private static void fill(PreparedStatement ps, Vendor x) throws SQLException {
        String[] row = {x.vendorCode(), x.legalName(), x.tradeName(), x.entityType(), x.pan(), x.gstin(), x.state(), x.address(),
            x.contactName(), x.email(), x.phone(), x.bankName(), x.accountHolder(), x.accountNumber(), x.ifsc()};
        for (int i = 0; i < row.length; i++) ps.setString(i + 1, row[i]);
    }

    /** Businesses that were made together with their documents, and what the tax offices and banks say about them. */
    private void add(Abroad all) {
        businesses("vendors", "vendor_code", ", onboarded_at", ", now() - interval '200 days'", all.vendors());
        businesses("applicant_records", "record_code", "", "", all.applicants());
        for (Abroad.Tax t : all.taxRegistry()) {
            if (t.country() == null) {
                db.update("insert into tax_registry (gstin, pan, legal_name, state, status) values (?,?,?,?,?) on conflict do nothing", t.number(), t.pan(), t.legalName(), t.state(), t.status());
            } else {
                db.update("insert into tax_registry_abroad (country, tax_number, legal_name, status) values (?,?,?,?) on conflict do nothing", t.country(), t.number(), t.legalName(), t.status());
            }
        }
        for (Abroad.Account a : all.bankRegistry()) {
            boolean india = Boolean.TRUE.equals(a.india());
            db.update("insert into " + (india ? "bank_registry (ifsc" : "bank_registry_abroad (bank_code") + ", account_number, holder_name, bank_name) values (?,?,?,?) on conflict do nothing",
                    a.code(), a.account(), a.holderName(), a.bankName());
        }
        for (Abroad.Block b : all.blocklist()) {
            db.update("insert into blocklist (kind, value, reason) values (?,?,?) on conflict do nothing", b.kind(), b.value(), b.reason());
        }
        if (all.signatories() == null) return;
        for (Specimen s : drawn(all.signatories().stream())) db.update("insert into specimens (pan, kind, image) values (?,?,?) on conflict do nothing", s.pan(), s.kind().name(), s.png());
    }

    private void businesses(String table, String code, String moreColumns, String moreValues, List<Abroad.Business> all) {
        for (Abroad.Business b : all) {
            db.update("insert into " + table + " (" + code + ", legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name, email, phone, bank_name, account_holder, "
                    + "account_number, ifsc, country, tax_number, bank_code" + moreColumns + ") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?" + moreValues + ") on conflict do nothing",
                    b.code(), b.legalName(), b.tradeName(), b.entityType(), b.pan(), b.gstin(), b.state(), b.address(), b.contactName(), b.email(), b.phone(), b.bankName(), b.accountHolder(),
                    b.accountNumber(), b.ifsc(), b.country(), b.taxNumber(), b.bankCode());
        }
    }

    /** The made-up fraud and defaulter vendors. The database numbers them itself, like the ones that somebody adds later. */
    private void fraudList() {
        for (FraudList.Row x : FraudList.load()) {
            byte[] signature = x.isSigned() ? Marks.png(PacketFactory.specimen(Marks.Kind.SIGNATURE, x.pan())) : null;
            db.update("""
                    insert into fraud_vendors (kind, reason, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name, email, phone, bank_name,
                                               account_holder, account_number, ifsc, country, tax_number, bank_code, signature, listed_on)
                    values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", x.kind(), x.reason(), x.legalName(), x.tradeName(), x.entityType(), x.pan(), x.gstin(), x.state(), x.address(), x.contactName(),
                    x.email(), x.phone(), x.bankName(), x.accountHolder(), x.accountNumber(), x.ifsc(), x.country(), x.taxNumber(), x.bankCode(), signature, LocalDate.parse(x.since()));
        }
    }

    private record Specimen(String pan, Marks.Kind kind, byte[] png) {}

    private List<Specimen> specimens;

    /** Drawing more than a thousand small pictures takes a moment, so it happens once and only when needed. */
    private synchronized List<Specimen> specimens() {
        if (specimens == null) specimens = drawn(World.signatories().parallelStream());
        return specimens;
    }

    private static List<Specimen> drawn(Stream<String> pans) {
        return pans.flatMap(pan -> Stream.of(Marks.Kind.values()).map(k -> new Specimen(pan, k, Marks.png(PacketFactory.specimen(k, pan))))).toList();
    }

    /** The original details of new applicants, and what the made-up tax office, banks and blocklist say. */
    private void records() {
        db.batchUpdate("""
                insert into applicant_records (record_code, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name,
                                               email, phone, bank_name, account_holder, account_number, ifsc)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) on conflict do nothing""", World.applicants(), 100, DemoData::fill);
        db.batchUpdate("insert into specimens (pan, kind, image) values (?,?,?) on conflict do nothing", specimens(), 100, (ps, s) -> {
            ps.setString(1, s.pan());
            ps.setString(2, s.kind().name());
            ps.setBytes(3, s.png());
        });
        db.batchUpdate("insert into tax_registry (gstin, pan, legal_name, trade_name, state, status) values (?,?,?,?,?,?) on conflict do nothing",
                World.taxRegistry(), 100, (ps, t) -> {
                    TaxRecord x = t;
                    ps.setString(1, x.gstin());
                    ps.setString(2, x.pan());
                    ps.setString(3, x.legalName());
                    ps.setString(4, x.tradeName());
                    ps.setString(5, x.state());
                    ps.setString(6, x.status());
                });
        db.batchUpdate("insert into bank_registry (ifsc, account_number, holder_name, bank_name) values (?,?,?,?) on conflict do nothing",
                World.bankRegistry(), 100, (ps, b) -> {
                    BankRecord x = b;
                    ps.setString(1, x.ifsc());
                    ps.setString(2, x.accountNumber());
                    ps.setString(3, x.holderName());
                    ps.setString(4, x.bankName());
                });
        db.batchUpdate("insert into blocklist (kind, value, reason) values (?,?,?) on conflict do nothing", World.blocklist(), 100, (ps, b) -> {
            Blocked x = b;
            ps.setString(1, x.kind());
            ps.setString(2, x.value());
            ps.setString(3, x.reason());
        });
    }
}
