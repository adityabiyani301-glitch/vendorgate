package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Original;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.ReferenceData;
import com.vendorgate.rules.TaxIds;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Looks up vendors and the made-up tax, bank and blocklist records in PostgreSQL. */
@Component
public class DbReference implements ReferenceData {
    static final String VENDOR_COLUMNS = "id, vendor_code, legal_name, trade_name, entity_type, pan, gstin, state, address, "
            + "contact_name, email, phone, bank_name, account_holder, account_number, ifsc, country, tax_number, bank_code";

    private static final RowMapper<Vendor> ROW = DataClassRowMapper.newInstance(Vendor.class);

    private final JdbcClient db;

    public DbReference(JdbcClient db) {
        this.db = db;
    }

    @Override
    public Optional<Vendor> vendorByPan(String pan) {
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where pan = :pan").param("pan", pan)
                .query(Vendor.class).optional();
    }

    @Override
    public Optional<Vendor> applicant(String pan, String gstin) {
        return db.sql("select " + VENDOR_COLUMNS.replace("vendor_code", "record_code as vendor_code")
                        + " from applicant_records where pan = :pan or gstin = :gstin order by (pan = :pan) desc nulls last limit 1")
                .param("pan", pan, Types.VARCHAR).param("gstin", gstin, Types.VARCHAR).query(Vendor.class).optional();
    }

    @Override
    public Optional<Vendor> vendorByTaxNumber(String country, String taxNumber) {
        return byTaxNumber("select " + VENDOR_COLUMNS + " from vendors", country, taxNumber);
    }

    @Override
    public Optional<Vendor> applicantByTaxNumber(String country, String taxNumber) {
        return byTaxNumber("select " + VENDOR_COLUMNS.replace("vendor_code", "record_code as vendor_code") + " from applicant_records", country, taxNumber);
    }

    /** Compared here and not in SQL, so a number typed into the table with spaces or country letters is found as well. */
    private Optional<Vendor> byTaxNumber(String select, String country, String taxNumber) {
        if (country == null || taxNumber == null) return Optional.empty();
        return db.sql(select + " where upper(country) = upper(:c) and tax_number is not null order by id").param("c", country).query(Vendor.class).list().stream()
                .filter(v -> taxNumber.equals(Countries.taxNumber(country, v.taxNumber()))).findFirst();
    }

    @Override
    public Optional<TaxRecord> taxRecordAbroad(String country, String taxNumber) {
        return db.sql("select country, tax_number, legal_name, status from tax_registry_abroad where upper(country) = upper(:c)").param("c", country)
                .query((rs, i) -> new TaxRecord(rs.getString("tax_number"), null, rs.getString("legal_name"), null, rs.getString("country"), rs.getString("status")))
                .list().stream().filter(t -> taxNumber.equals(Countries.taxNumber(country, t.gstin()))).findFirst();
    }

    @Override
    public Optional<BankRecord> bankRecordAbroad(String accountNumber) {
        return db.sql("select bank_code as ifsc, account_number, holder_name, bank_name from bank_registry_abroad where account_number = :a")
                .param("a", accountNumber).query(BankRecord.class).optional();
    }

    @Override
    public Optional<Vendor> anyRecord(Packet p) {
        return original(p, new UUID(0, 0)).map(Original::vendor);
    }

    /**
     * The original details for a submission, whichever table holds them. Tries the PAN, then the GSTIN, then the
     * bank account, then the name. A record that this same case created is skipped, because it is only a copy of the form.
     */
    public Optional<Original> original(Packet p, UUID caseId) {
        String gstin = p.code(REGISTRATION_FORM, "gstin"), pan = p.code(REGISTRATION_FORM, "pan"), account = p.code(REGISTRATION_FORM, "accountNumber");
        // A form already includes what the other documents prove. One that does not fit the form may be another business's.
        if (!p.formReadable()) {
            gstin = first(gstin, p.code(GST_CERTIFICATE, "gstin"));
            pan = first(pan, p.code(PAN_CARD, "pan"));
            account = first(account, first(p.code(BANK_PROOF, "accountNumber"), TaxIds.clean(p.about("accountNumber"))));
        }
        String theGstin = gstin, theAccount = account;
        String abroad = p.foreign() ? first(p.code(REGISTRATION_FORM, "taxNumber"), TaxIds.clean(p.about("taxNumber"))) : null;
        Optional<Vendor> byTaxNumber = abroad == null ? Optional.empty() : vendorByTaxNumber(p.country(), abroad)
                .or(() -> applicantByTaxNumber(p.country(), abroad));
        if (byTaxNumber.isPresent()) return find("tax number", "vendor_code", byTaxNumber.get().vendorCode(), caseId);
        return find("PAN", "pan", pan, caseId)
                .or(() -> find("GSTIN", "gstin", theGstin, caseId))
                .or(() -> find("bank account", "account_number", theAccount, caseId))
                .or(() -> find("name", "legal_name", p.about("legalName"), caseId));
    }

    /** For a person who looks a vendor up by hand, for example while reading a scan. */
    public Optional<Original> lookUp(String typed, UUID caseId) {
        String code = TaxIds.clean(typed);
        return find("PAN", "pan", code, caseId).or(() -> find("GSTIN", "gstin", code, caseId))
                .or(() -> find("tax number", "tax_number", code, caseId))
                .or(() -> find("bank account", "account_number", code, caseId))
                .or(() -> find("vendor number", "vendor_code", typed, caseId))
                .or(() -> find("name", "legal_name", typed, caseId)).or(() -> find("name", "trade_name", typed, caseId));
    }

    private Optional<Original> find(String matchedBy, String column, String value, UUID caseId) {
        if (value == null || value.isBlank()) return Optional.empty();
        List<Original> found = db.sql("select held_in, " + VENDOR_COLUMNS + " from original_details where (upper(" + column + ") = upper(:v)"
                        // A name can be stored in two alphabets, such as "上海… / Shanghai …".
                        + (column.endsWith("name") ? " or upper(:v) = any(string_to_array(upper(" + column + "), ' / '))" : "") + ") "
                        + "and source_case_id is distinct from :c order by held_in desc")
                .param("v", value.strip()).param("c", caseId)
                .query((rs, i) -> new Original(ROW.mapRow(rs, i), rs.getString("held_in"), matchedBy)).list();
        // Two different businesses can share a name or an account. Showing either one could mislead.
        boolean oneBusiness = found.stream().map(o -> first(o.vendor().pan(), o.vendor().country() + o.vendor().taxNumber())).distinct().count() == 1;
        return oneBusiness ? Optional.of(found.getFirst()) : Optional.empty();
    }

    private static String first(String a, String b) {
        return a != null ? a : b;
    }

    @Override
    public List<Vendor> vendorsByAccount(String accountNumber, String ifsc) {
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where account_number = :a and (cast(:i as text) is null or ifsc = :i) order by id")
                .param("a", accountNumber).param("i", ifsc, Types.VARCHAR).query(Vendor.class).list();
    }

    @Override
    public List<Vendor> vendorsByContact(String email, String phone) {
        if (email == null && phone == null) return List.of();
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where lower(email) = lower(cast(:e as text)) or right(regexp_replace(phone, '\\D', '', 'g'), 10) = cast(:p as text) order by id limit 5")
                .param("e", email, Types.VARCHAR).param("p", phone, Types.VARCHAR).query(Vendor.class).list();
    }

    @Override
    public Optional<TaxRecord> taxRecord(String gstin) {
        return db.sql("select gstin, pan, legal_name, trade_name, state, status from tax_registry where gstin = :g")
                .param("g", gstin).query(TaxRecord.class).optional();
    }

    @Override
    public Optional<BankRecord> bankRecord(String ifsc, String accountNumber) {
        return db.sql("select ifsc, account_number, holder_name, bank_name from bank_registry where ifsc = :i and account_number = :a")
                .param("i", ifsc).param("a", accountNumber).query(BankRecord.class).optional();
    }

    @Override
    public Optional<String> blockedReason(String kind, String value) {
        return db.sql("select reason from blocklist where kind = :k and value = :v")
                .param("k", kind).param("v", value).query(String.class).optional();
    }
}
