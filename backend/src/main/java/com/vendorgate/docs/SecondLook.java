package com.vendorgate.docs;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.rules.Countries;
import com.vendorgate.rules.Names;
import com.vendorgate.rules.TaxIds;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AI sometimes leaves out a value that is plainly there, or drops a digit. Before the vendor is asked about it, another
 * model reads the file as well. Only gaps and numbers that fail their own check are taken from the second reading, so a
 * number that is really wrong on the paper stays wrong.
 */
final class SecondLook {
    private SecondLook() {}

    /** What each paper always shows. A form is not here, because vendors do leave boxes empty. */
    private static final Map<DocType, List<String>> ALWAYS = Map.of(
            DocType.GST_CERTIFICATE, List.of("legalName", "gstin"),
            DocType.PAN_CARD, List.of("legalName", "pan"),
            DocType.TAX_DOCUMENT, List.of("legalName", "taxNumber"),
            DocType.BANK_PROOF, List.of("accountHolder", "accountNumber"));
    private static final List<String> NUMBERS = List.of("pan", "gstin", "ifsc", "accountNumber", "taxNumber", "bankCode");

    static boolean needed(List<DocRead> docs, List<String> pageTexts) {
        return docs.stream().anyMatch(d -> !doubtful(d, docs, pageTexts).isEmpty());
    }

    static List<DocRead> combine(List<DocRead> first, List<DocRead> second, List<String> pageTexts) {
        List<DocRead> out = new ArrayList<>();
        for (DocRead d : first) {
            DocRead other = second.stream().filter(s -> s.type() == d.type() && s.page() == d.page()).findFirst().orElse(null);
            Map<String, String> fields = new LinkedHashMap<>(d.fields());
            if (other != null) {
                for (String key : doubtful(d, first, pageTexts)) {
                    String value = other.get(key);
                    if (value != null && !wrong(key, value, country(other, second))) fields.put(key, value);
                }
            }
            out.add(new DocRead(d.type(), d.fileName(), d.page(), fields, d.legibility(), d.note(), d.readBy()));
        }
        return Orders.add(out, second);
    }

    /**
     * True when the name on a picture is not the one on the form. A word may have been skipped. The tax and bank
     * registers check the name as well, so a second reading cannot hide another business.
     */
    static boolean nameNeeded(List<DocRead> docs, String fileName, List<String> pageTexts) {
        return docs.stream().anyMatch(d -> d.fileName().equals(fileName) && otherName(d, docs, pageTexts) != null);
    }

    static List<DocRead> combineNames(List<DocRead> docs, List<DocRead> second, List<String> pageTexts) {
        List<DocRead> out = new ArrayList<>();
        for (DocRead d : docs) {
            String key = second.stream().anyMatch(s -> s.fileName().equals(d.fileName())) ? otherName(d, docs, pageTexts) : null;
            DocRead other = key == null ? null : second.stream().filter(s -> s.type() == d.type() && s.page() == d.page()).findFirst().orElse(null);
            if (other == null || other.get(key) == null || Names.compare(form(docs, key), other.get(key)) == Names.Match.DIFFERENT) {
                out.add(d);
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>(d.fields());
            fields.put(key, other.get(key));
            out.add(new DocRead(d.type(), d.fileName(), d.page(), fields, d.legibility(), d.note(), d.readBy()));
        }
        return out;
    }

    private static String otherName(DocRead d, List<DocRead> docs, List<String> pageTexts) {
        String key = d.type() == DocType.BANK_PROOF ? "accountHolder" : "legalName", form = form(docs, key);
        boolean picture = d.page() < 1 || d.page() > pageTexts.size() || pageTexts.get(d.page() - 1).strip().length() < 40;
        boolean paper = ALWAYS.containsKey(d.type()) && !"unreadable".equals(d.legibility());
        return picture && paper && form != null && d.get(key) != null && Names.compare(form, d.get(key)) == Names.Match.DIFFERENT ? key : null;
    }

    private static String form(List<DocRead> docs, String key) {
        return docs.stream().filter(f -> f.type() == DocType.REGISTRATION_FORM).map(f -> f.get(key)).filter(java.util.Objects::nonNull).findFirst().orElse(null);
    }

    /** The values that are missing or that cannot be right, unless the text inside the PDF says the same. */
    private static List<String> doubtful(DocRead d, List<DocRead> all, List<String> pageTexts) {
        List<String> keys = new ArrayList<>();
        if ("unreadable".equals(d.legibility())) return keys;
        for (String key : ALWAYS.getOrDefault(d.type(), List.of())) if (d.get(key) == null) keys.add(key);
        if (d.type() == DocType.BANK_PROOF && d.get("ifsc") == null && d.get("bankCode") == null) keys.addAll(List.of("ifsc", "bankCode"));
        if (d.type() == DocType.OTHER) return keys;
        String text = d.page() < 1 || d.page() > pageTexts.size() ? "" : Countries.plain(Digits.plain(pageTexts.get(d.page() - 1)));
        for (String key : NUMBERS) {
            String value = d.get(key);
            if (value != null && wrong(key, value, country(d, all)) && !text.contains(Countries.plain(value))) keys.add(key);
        }
        return keys;
    }

    private static String country(DocRead d, List<DocRead> all) {
        String own = d.get("country");
        return TaxIds.country(own != null ? own : form(all, "country"));
    }

    private static boolean wrong(String key, String value, String country) {
        String c = TaxIds.clean(value);
        return switch (key) {
            case "pan" -> !TaxIds.isPan(c);
            case "gstin" -> !TaxIds.gstinChecksumOk(c);
            case "ifsc" -> !TaxIds.isIfsc(c);
            case "accountNumber" -> TaxIds.isIbanShape(c) && !TaxIds.isAccountAbroad(c) || Countries.isClabeShape(country, c) && !Countries.clabeOk(c);
            case "taxNumber" -> Countries.rule(country) != null && !Countries.taxNumberOk(country, value);
            default -> false;
        };
    }
}
