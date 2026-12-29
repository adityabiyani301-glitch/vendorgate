package com.vendorgate.cases;

import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.cases.CaseService.Problem;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.Packet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Some checks say that a submission shares something with another one: a bank account, a phone number, a name or the whole
 * file. This names that vendor or case and puts the details of both next to each other, so a person can see at once whether
 * it is one company with two businesses or somebody who poses as two. It only looks. It decides nothing.
 */
@Component
public class Related {
    /** What the two have in common, for every check that names another vendor or case. */
    private static final Map<String, String> SHARED = Map.of("DUPLICATE_FILE", "file", "ACCOUNT_SHARED_IN_UPLOAD", "bank account", "ACCOUNT_USED_BY_OTHER_VENDOR", "bank account",
            "CONTACT_USED_BY_OTHER_VENDOR", "phone number or email address", "NAME_USED_BY_OTHER_VENDOR", "name", "ALREADY_ONBOARDED", "business",
            "ACCOUNT_OTHER_BUSINESS", "bank account");
    private static final Pattern CASE = Pattern.compile("VO-\\d{4}-\\d+"), VENDOR = Pattern.compile("V-F?\\d+");
    /** More than that nobody compares. */
    private static final int MOST = 3;

    /** Another case or a vendor in our list, as a check names it. One of the two numbers is null. */
    private record Named(String ref, String vendorCode, String shared, String check) {}

    private final JdbcClient db;
    private final JsonMapper json;
    private final CaseService cases;
    private final DbReference reference;

    public Related(JdbcClient db, JsonMapper json, CaseService cases, DbReference reference) {
        this.db = db;
        this.json = json;
        this.cases = cases;
        this.reference = reference;
    }

    private static List<Named> named(Finding f) {
        String shared = SHARED.get(f.code());
        if (shared == null) return List.of();
        List<Named> out = new ArrayList<>();
        for (Evidence e : f.evidence()) {
            boolean vendor = e.source().startsWith("Vendor ") || e.source().equals("Existing vendor");
            Matcher m = (vendor ? VENDOR : CASE).matcher(e.source() + " " + e.value());
            if ((vendor || e.source().startsWith("Case ") || e.source().equals("Earlier case")) && m.find()) out.add(new Named(vendor ? null : m.group(), vendor ? m.group() : null, shared, f.title()));
        }
        return out;
    }

    /** One line for the list of all cases. The number of the case is null for a vendor who was in our list from the beginning. */
    public record Mention(String shared, String code, String name, UUID caseId) {}

    /** For every one of these cases that shares something with another one, which one that is. */
    public Map<UUID, Mention> mentions(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        Map<UUID, Named> first = new HashMap<>();
        db.sql("""
                select r.case_id, f::text as finding from (select distinct on (case_id) case_id, findings from runs where case_id in (:ids) order by case_id, queued_at desc) r
                cross join lateral jsonb_array_elements(r.findings) with ordinality x(f, n) where f->>'code' in (:codes) order by n""").param("ids", ids).param("codes", SHARED.keySet())
                .query((rs, i) -> Map.entry(rs.getObject("case_id", UUID.class), named(json.readValue(rs.getString("finding"), Finding.class)))).list()
                .forEach(e -> e.getValue().stream().findFirst().ifPresent(n -> first.putIfAbsent(e.getKey(), n)));
        if (first.isEmpty()) return Map.of();
        record Row(String code, String name, UUID id) {}
        Map<String, Row> found = new HashMap<>();
        List<String> refs = first.values().stream().map(Named::ref).filter(Objects::nonNull).toList(), codes = first.values().stream().map(Named::vendorCode).filter(Objects::nonNull).toList();
        if (!refs.isEmpty()) db.sql("select ref as code, vendor_name as name, id from cases where ref in (:r)").param("r", refs).query(Row.class).list().forEach(r -> found.put(r.code(), r));
        if (!codes.isEmpty()) db.sql("select vendor_code as code, legal_name as name, source_case_id as id from vendors where vendor_code in (:c)").param("c", codes).query(Row.class).list().forEach(r -> found.put(r.code(), r));
        Map<UUID, Mention> out = new HashMap<>();
        first.forEach((id, n) -> {
            String code = n.ref() != null ? n.ref() : n.vendorCode();
            Row r = found.get(code);
            // A vendor whose own case this is says nothing.
            if (r == null || !id.equals(r.id())) out.put(id, new Mention(n.shared(), code, r == null ? null : r.name(), r == null ? null : r.id()));
        });
        return out;
    }

    /** Everybody who shares something with this case, with all details of both side by side. */
    public Map<String, Object> of(UUID id) {
        record Me(String vendorName, String business, String payAccount, String payBank) {}
        Me me = db.sql("select vendor_name, business, pay_account, pay_bank from cases where id = :c").param("c", id).query(Me.class).optional()
                .orElseThrow(() -> new Problem(404, "This case does not exist"));
        List<Finding> findings = cases.findings(id);
        Packet p = cases.packet(id);
        // Two checks can name the same one, such as for its name and for its account.
        Map<String, List<Named>> named = new LinkedHashMap<>();
        findings.stream().flatMap(f -> named(f).stream()).forEach(n -> named.computeIfAbsent(n.ref() != null ? n.ref() : n.vendorCode(), k -> new ArrayList<>()).add(n));
        // The bank only says whose account it is. If that is one of our vendors, a person wants to see which one.
        String account = p.code(REGISTRATION_FORM, "accountNumber");
        findings.stream().filter(f -> f.code().equals("ACCOUNT_OTHER_BUSINESS") && account != null).findFirst().ifPresent(f -> {
            String holder = f.evidence().stream().filter(e -> e.source().equals("Bank record")).map(Evidence::value).findFirst().orElse(null);
            Long own = reference.known(p).map(Vendor::id).orElse(null);
            Stream.concat(reference.vendorsByAccount(account, p.foreign() ? null : p.code(REGISTRATION_FORM, "ifsc")).stream(), holder == null ? Stream.empty() : reference.vendorNamedLike(List.of(holder)).stream())
                    .filter(v -> !v.id().equals(own)).map(Vendor::vendorCode).distinct()
                    .forEach(code -> named.computeIfAbsent(code, k -> new ArrayList<>(List.of(new Named(null, code, SHARED.get(f.code()), f.title())))));
        });

        List<Map<String, Object>> out = new ArrayList<>();
        Set<UUID> shown = new HashSet<>(Set.of(id));
        int more = 0;
        for (Map.Entry<String, List<Named>> e : named.entrySet()) {
            Named n = e.getValue().getFirst();
            Map<String, Object> one = n.ref() != null ? ofCase(p, n.ref()) : ofVendor(p, n.vendorCode());
            // Its own record, which this very case has made.
            if (one.get("caseId") instanceof UUID other && !shown.add(other)) continue;
            if (out.size() == MOST) { more++; continue; }
            one.put("shared", e.getValue().stream().map(Named::shared).distinct().toList());
            one.put("checks", e.getValue().stream().map(Named::check).distinct().toList());
            out.add(one);
        }
        if (me.payAccount() != null) {
            for (DbReference.SameAccount o : reference.casesWithAccount(id, me.payAccount(), me.payBank(), me.vendorName(), me.business())) {
                if (!shown.add(o.id())) continue;
                if (out.size() == MOST) { more++; continue; }
                Map<String, Object> one = ofCase(p, o.ref());
                one.put("shared", List.of("bank account"));
                one.put("checks", List.of());
                out.add(one);
            }
        }
        return Map.of("list", out, "more", more);
    }

    private Map<String, Object> ofCase(Packet p, String ref) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", ref);
        out.put("vendorCode", null);
        Optional<UUID> id = db.sql("select id from cases where ref = :r").param("r", ref).query(UUID.class).optional();
        about(out, id.orElse(null));
        out.put("rows", id.map(c -> FraudCheck.beside(p, vendor(cases.packet(c)))).orElse(List.of()));
        return out;
    }

    private Map<String, Object> ofVendor(Packet p, String code) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("vendorCode", code);
        record Row(UUID id, String name) {}
        Optional<Row> row = db.sql("select source_case_id as id, legal_name as name from vendors where vendor_code = :c").param("c", code).query(Row.class).optional();
        about(out, row.map(Row::id).orElse(null));
        row.ifPresent(r -> out.put("name", r.name()));
        out.put("rows", reference.vendorByCode(code).map(v -> FraudCheck.beside(p, v)).orElse(List.of()));
        return out;
    }

    private void about(Map<String, Object> out, UUID id) {
        Map<String, Object> c = id == null ? null : db.sql("select vendor_name, ref, status, owner, created_at from cases where id = :c").param("c", id).query().singleRow();
        out.put("caseId", id);
        out.put("name", c == null ? null : c.get("vendor_name"));
        out.put("ref", c == null ? null : c.get("ref"));
        out.put("status", c == null ? null : c.get("status"));
        out.put("owner", c == null ? null : c.get("owner"));
        out.put("createdAt", c == null ? null : c.get("created_at"));
    }

    /** What the papers of a case say, in the form of a record. */
    private static Vendor vendor(Packet p) {
        boolean form = p.has(REGISTRATION_FORM);
        java.util.function.UnaryOperator<String> say = f -> form ? p.get(REGISTRATION_FORM, f) : p.about(f);
        return new Vendor(null, null, say.apply("legalName"), say.apply("tradeName"), say.apply("entityType"), say.apply("pan"), say.apply("gstin"), say.apply("state"), say.apply("address"), say.apply("contactName"),
                say.apply("email"), say.apply("phone"), say.apply("bankName"), say.apply("accountHolder"), say.apply("accountNumber"), say.apply("ifsc"), p.foreign() ? p.country() : null, say.apply("taxNumber"), say.apply("bankCode"));
    }
}
