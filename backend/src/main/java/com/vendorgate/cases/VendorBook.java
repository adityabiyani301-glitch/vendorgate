package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.Packet;
import com.vendorgate.rules.RuleEngine;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Adds approved vendors to our records, or updates them and keeps the old values as history. */
@Component
public class VendorBook {
    private static final Map<String, String> COLUMNS = Map.ofEntries(
            Map.entry("legalName", "legal_name"), Map.entry("tradeName", "trade_name"), Map.entry("gstin", "gstin"),
            Map.entry("state", "state"), Map.entry("address", "address"), Map.entry("email", "email"),
            Map.entry("phone", "phone"), Map.entry("contactName", "contact_name"), Map.entry("entityType", "entity_type"),
            Map.entry("bankName", "bank_name"), Map.entry("accountHolder", "account_holder"),
            Map.entry("accountNumber", "account_number"), Map.entry("ifsc", "ifsc"), Map.entry("bankCode", "bank_code"));

    private final JdbcClient db;

    public VendorBook(JdbcClient db) {
        this.db = db;
    }

    public void save(UUID caseId, Packet p, Vendor onFile, String actor) {
        boolean abroad = p.foreign();
        if (onFile == null) {
            db.sql("""
                    insert into vendors (vendor_code, legal_name, trade_name, entity_type, pan, gstin, state, address, contact_name,
                                         email, phone, bank_name, account_holder, account_number, ifsc, country, tax_number, bank_code, source_case_id)
                    values ('V-' || nextval('vendor_code_seq'), :legal, :trade, :entity, :pan, :gstin, :state, :address, :contact,
                            :email, :phone, :bank, :holder, :account, :ifsc, :country, :tax, :code, :case)""")
                    .param("country", abroad ? p.country() : null).param("tax", abroad ? p.code(REGISTRATION_FORM, "taxNumber") : null)
                    .param("code", abroad ? p.code(REGISTRATION_FORM, "bankCode") : null)
                    .param("legal", p.get(REGISTRATION_FORM, "legalName")).param("trade", p.get(REGISTRATION_FORM, "tradeName"))
                    .param("entity", p.get(REGISTRATION_FORM, "entityType")).param("pan", abroad ? null : p.code(REGISTRATION_FORM, "pan"))
                    .param("gstin", abroad ? null : p.code(REGISTRATION_FORM, "gstin")).param("state", p.get(REGISTRATION_FORM, "state"))
                    .param("address", p.get(REGISTRATION_FORM, "address")).param("contact", p.get(REGISTRATION_FORM, "contactName"))
                    .param("email", p.get(REGISTRATION_FORM, "email")).param("phone", p.get(REGISTRATION_FORM, "phone"))
                    .param("bank", p.get(REGISTRATION_FORM, "bankName")).param("holder", p.get(REGISTRATION_FORM, "accountHolder"))
                    .param("account", p.code(REGISTRATION_FORM, "accountNumber")).param("ifsc", abroad ? null : p.code(REGISTRATION_FORM, "ifsc"))
                    .param("case", caseId).update();
            return;
        }
        for (String field : RuleEngine.changedFields(p, onFile)) {
            boolean code = List.of("gstin", "accountNumber", "ifsc", "bankCode").contains(field);
            String now = code ? p.code(REGISTRATION_FORM, field) : p.get(REGISTRATION_FORM, field);
            db.sql("insert into vendor_history (vendor_id, field, old_value, new_value, case_id, actor) values (:v,:f,:o,:n,:c,:a)")
                    .param("v", onFile.id()).param("f", field).param("o", RuleEngine.onFile(onFile, field))
                    .param("n", now).param("c", caseId).param("a", actor).update();
            db.sql("update vendors set " + COLUMNS.get(field) + " = :n where id = :v").param("n", now).param("v", onFile.id()).update();
        }
    }
}
