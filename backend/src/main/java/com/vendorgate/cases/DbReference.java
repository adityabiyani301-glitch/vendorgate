package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.GST_CERTIFICATE;
import static com.vendorgate.model.Model.DocType.PAN_CARD;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Original;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.Names;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.ReferenceData;
import com.vendorgate.rules.TaxIds;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.RowCallbackHandler;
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
        if (abroad != null) {
            Optional<Vendor> vendor = vendorByTaxNumber(p.country(), abroad), applicant = applicantByTaxNumber(p.country(), abroad);
            // The vendor can be the copy that this case made. Then the original record is the other one.
            if (vendor.isPresent() || applicant.isPresent()) return vendor.flatMap(v -> find("tax number", "vendor_code", v.vendorCode(), caseId))
                    .or(() -> applicant.flatMap(v -> find("tax number", "vendor_code", v.vendorCode(), caseId)));
        }
        // Many people have the same name. With another PAN, the name of an owner does not say that it is the same business.
        boolean owner = TaxIds.isPerson(pan != null ? pan : TaxIds.gstinChecksumOk(gstin) ? TaxIds.panInside(gstin) : null);
        String trade = p.about("tradeName");
        return find("PAN", "pan", pan, caseId)
                .or(() -> find("GSTIN", "gstin", theGstin, caseId))
                .or(() -> find("bank account", "account_number", theAccount, caseId))
                .or(() -> find("name", "legal_name", p.about("legalName"), caseId)
                        .filter(o -> !owner || trade != null && o.vendor().tradeName() != null && Names.compare(trade, o.vendor().tradeName()) == Names.Match.SAME));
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

    /** The first four letters of an IFSC are the bank. With the code of another branch the money still reaches the same account. */
    @Override
    public List<Vendor> vendorsByAccount(String accountNumber, String ifsc) {
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where " + sameAccount("account_number") + " and (cast(:i as text) is null or left(ifsc, 4) = left(:i, 4)) order by id")
                .param("v", accountNumber).param("i", ifsc, Types.VARCHAR).query(Vendor.class).list();
    }

    /**
     * Other vendors of the same upload who want their money on the same bank account. None of them is in our records yet,
     * so without this the first one would be approved. A second form of the same business is not another vendor.
     */
    List<InUpload> sameAccountInUpload(UUID caseId) {
        record Row(String ref, String vendorName, String business) {}
        record Own(UUID batchId, String payAccount, String payBank, String vendorName, String business) {}
        Own me = db.sql("select batch_id, pay_account, pay_bank, vendor_name, business from cases where id = :c").param("c", caseId).query(Own.class).single();
        if (me.batchId() == null || me.payAccount() == null) return List.of();
        return db.sql("select ref, vendor_name, business from cases where batch_id = :b and id <> :c and pay_account is not null and " + sameAccount("pay_account")
                        + " and (cast(:i as text) is null or pay_bank is null or left(pay_bank, 4) = left(:i, 4)) order by created_at, ref")
                .param("b", me.batchId()).param("c", caseId).param("v", me.payAccount()).param("i", me.payBank(), Types.VARCHAR).query(Row.class).list().stream()
                .filter(o -> otherBusiness(me.vendorName(), me.business(), o.vendorName(), o.business())).map(o -> new InUpload(o.ref(), o.vendorName())).toList();
    }

    /** Another case with the same bank account. */
    record SameAccount(UUID id, String ref) {}

    /** All cases of other businesses that want their money on this account, the newest first, from whatever upload they came. */
    List<SameAccount> casesWithAccount(UUID caseId, String account, String bank, String name, String business) {
        record Row(UUID id, String ref, String vendorName, String business) {}
        return db.sql("select id, ref, vendor_name, business from cases where id <> :c and pay_account is not null and " + sameAccount("pay_account")
                        + " and (cast(:i as text) is null or pay_bank is null or left(pay_bank, 4) = left(:i, 4)) order by created_at desc, ref desc limit 200")
                .param("c", caseId).param("v", account).param("i", bank, Types.VARCHAR).query(Row.class).list().stream()
                .filter(o -> otherBusiness(name, business, o.vendorName(), o.business())).map(o -> new SameAccount(o.id(), o.ref())).toList();
    }

    Optional<Vendor> vendorByCode(String code) {
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where vendor_code = :c").param("c", code).query(Vendor.class).optional();
    }

    /** With the same name, one of the two numbers has a slip in it. Without a name, or in another alphabet, only the numbers can tell. */
    private static boolean otherBusiness(String name, String number, String otherName, String otherNumber) {
        if (number != null && number.equals(otherNumber)) return false;
        Names.Match names = name == null || otherName == null ? Names.Match.OTHER_SCRIPT : Names.compare(name, otherName);
        return names == Names.Match.DIFFERENT || names == Names.Match.OTHER_SCRIPT && number != null && otherNumber != null;
    }

    @Override
    public List<Vendor> vendorsByContact(String email, String phone) {
        if (email == null && phone == null) return List.of();
        return db.sql("select " + VENDOR_COLUMNS + " from vendors where lower(email) = lower(cast(:e as text)) or right(regexp_replace(phone, '\\D', '', 'g'), 10) = cast(:p as text) order by id limit 5")
                .param("e", email, Types.VARCHAR).param("p", phone, Types.VARCHAR).query(Vendor.class).list();
    }

    /** Compared here and not in SQL, because the names can hold letters of other alphabets that only look the same. */
    @Override
    public Optional<Vendor> vendorNamedLike(List<String> names) {
        Set<String> wanted = names.stream().map(Names::looks).filter(n -> !n.isEmpty()).collect(Collectors.toSet());
        if (wanted.isEmpty()) return Optional.empty();
        List<Long> found = new ArrayList<>();
        db.sql("select id, legal_name, trade_name, pan from vendors order by id").query((RowCallbackHandler) rs -> {
            // Many people have the same name, and that says nothing about their businesses.
            boolean same = !TaxIds.isPerson(rs.getString("pan")) && wanted.contains(Names.looks(rs.getString("legal_name")));
            if (same || wanted.contains(Names.looks(rs.getString("trade_name")))) found.add(rs.getLong("id"));
        });
        return found.isEmpty() ? Optional.empty() : db.sql("select " + VENDOR_COLUMNS + " from vendors where id = :id").param("id", found.getFirst()).query(Vendor.class).optional();
    }

    /** With several changes, the value before the first one counts. */
    @Override
    public List<Earlier> earlierContacts(Vendor v) {
        return db.sql("""
                select distinct on (field) field, old_value, to_char(changed_at, 'FMDD FMMonth YYYY') as until from vendor_history
                where vendor_id = :v and field in ('phone', 'email') and old_value is not null and changed_at > now() - interval '180 days'
                order by field, changed_at, id""").param("v", v.id())
                .query((rs, i) -> new Earlier(rs.getString("field"), rs.getString("old_value"), rs.getString("until"))).list();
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
        return db.sql("select reason || case when value <> :v then ' It is on the list as ' || value || '.' else '' end from blocklist where kind = :k and "
                        + (kind.equals("ACCOUNT") ? sameAccount("value") : "value = :v") + " order by value = :v desc limit 1")
                .param("k", kind).param("v", value).query(String.class).optional();
    }

    @Override
    public List<Listed> fraudList() {
        return db.sql("select " + VENDOR_COLUMNS.replace("vendor_code", "fraud_code as vendor_code") + ", kind, reason, listed_on from fraud_vendors order by id")
                .query((rs, i) -> new Listed(ROW.mapRow(rs, i), rs.getString("kind"), rs.getString("reason"), rs.getObject("listed_on", LocalDate.class))).list();
    }

    /**
     * An account can also be written with zeros in front, or as the last part of an IBAN. Then it must not pass for
     * another one. With less than 8 digits that could be a coincidence.
     */
    private static String sameAccount(String column) {
        String held = "ltrim(" + column + ", '0')", asked = "ltrim(:v, '0')";
        return "(" + column + " = :v or least(length(" + held + "), length(" + asked + ")) >= 8 and (right(" + held + ", length(" + asked + ")) = " + asked
                + " or right(" + asked + ", length(" + held + ")) = " + held + "))";
    }
}
