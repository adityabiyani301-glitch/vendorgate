package com.vendorgate.cases;

import com.vendorgate.docs.Marks;
import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Blocked;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.synth.Abroad;
import com.vendorgate.synth.PacketFactory;
import com.vendorgate.synth.World;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Fills the database with the made-up world, and puts it back to the start before a demo. */
@Component
public class DemoData {
    private final JdbcTemplate db;

    public DemoData(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional
    public void seedIfEmpty() {
        if (count("vendors") == 0 && count("tax_registry") == 0) vendors();
        // Also fills in records that a newer version of the app has added. Nothing that is already there is changed.
        Long newest = db.queryForObject("select count(*) from applicant_records where pan = ?", Long.class, World.applicants().getLast().pan());
        if (newest == null || newest == 0 || count("specimens") == 0) records();
        if (count("tax_registry_abroad") == 0) abroad();
    }

    private long count(String table) {
        Long n = db.queryForObject("select count(*) from " + table, Long.class);
        return n == null ? 0 : n;
    }

    /** Saved AI readings are kept, so a rehearsed demo does not use the daily AI allowance again. */
    @Transactional
    public void reset() {
        db.execute("""
                truncate upload_files, uploads, audit_log, emails, run_stages, runs, case_files, vendor_history, cases, vendors, applicant_records, specimens,
                         tax_registry, bank_registry, tax_registry_abroad, bank_registry_abroad, blocklist restart identity""");
        db.execute("alter sequence case_ref_seq restart");
        db.execute("alter sequence vendor_code_seq restart");
        vendors();
        records();
        abroad();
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

    /** Businesses from other countries and in other languages, with what their own tax offices and banks say. */
    private void abroad() {
        Abroad all = Abroad.load();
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
    }

    private void businesses(String table, String code, String moreColumns, String moreValues, List<Abroad.Business> all) {
        for (Abroad.Business b : all) {
            db.update("insert into " + table + " (" + code + ", legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name, email, phone, bank_name, account_holder, "
                    + "account_number, ifsc, country, tax_number, bank_code" + moreColumns + ") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?" + moreValues + ") on conflict do nothing",
                    b.code(), b.legalName(), b.tradeName(), b.entityType(), b.pan(), b.gstin(), b.state(), b.address(), b.contactName(), b.email(), b.phone(), b.bankName(), b.accountHolder(),
                    b.accountNumber(), b.ifsc(), b.country(), b.taxNumber(), b.bankCode());
        }
    }

    private record Specimen(String pan, Marks.Kind kind, byte[] png) {}

    private List<Specimen> specimens;

    /** Drawing more than a thousand small pictures takes a moment, so it happens once and only when needed. */
    private synchronized List<Specimen> specimens() {
        if (specimens == null) {
            specimens = World.signatories().parallelStream().flatMap(pan -> Stream.of(Marks.Kind.values())
                    .map(k -> new Specimen(pan, k, Marks.png(PacketFactory.specimen(k, pan))))).toList();
        }
        return specimens;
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
