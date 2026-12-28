package com.vendorgate.synth;

import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.Vendor;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import tools.jackson.databind.json.JsonMapper;

/** The made-up businesses on the fraud list. The file is written by fraud.mjs in the folder sample-maker. */
public final class FraudList {
    private FraudList() {}

    /** @param signed true when we have a signature of it */
    public record Row(String kind, String reason, String since, String legalName, String tradeName, String entityType, String pan, String gstin, String state, String address, String contactName, String email,
                      String phone, String bankName, String accountHolder, String accountNumber, String ifsc, String country, String taxNumber, String bankCode, Boolean signed) {
        public boolean isSigned() {
            return Boolean.TRUE.equals(signed);
        }

        Vendor vendor(int n) {
            return new Vendor((long) n, String.format("F-%04d", n), legalName, tradeName, entityType, pan, gstin, state, address, contactName, email, phone, bankName, accountHolder, accountNumber, ifsc, country, taxNumber, bankCode);
        }
    }

    public static List<Row> load() {
        try (InputStream in = FraudList.class.getResourceAsStream("/fraud-list.json")) {
            return List.of(JsonMapper.builder().build().readValue(in, Row[].class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** With the numbers they get in the database, from F-0001 on. */
    public static List<Listed> listed() {
        List<Row> rows = load();
        return new ArrayList<>(IntStream.range(0, rows.size()).mapToObj(i -> new Listed(rows.get(i).vendor(i + 1), rows.get(i).kind(), rows.get(i).reason(), LocalDate.parse(rows.get(i).since()))).toList());
    }
}
