package com.vendorgate.synth;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/**
 * Made-up businesses from other countries, and Indian ones that write in Hindi. The folder sample-maker creates both
 * these records and the documents that belong to them, so the two always agree.
 *
 * @param signatories the PANs of those whose signature and stamp we hold, or null
 */
public record Abroad(List<Business> vendors, List<Business> applicants, List<Tax> taxRegistry, List<Account> bankRegistry, List<Block> blocklist, List<String> signatories) {

    public record Business(String code, String legalName, String tradeName, String entityType, String pan, String gstin, String state, String address,
                           String contactName, String email, String phone, String bankName, String accountHolder, String accountNumber, String ifsc,
                           String country, String taxNumber, String bankCode) {}

    /** @param country null for India, where the number is a GSTIN */
    public record Tax(String country, String number, String pan, String state, String legalName, String status) {}

    /** @param code the IFSC in India, the bank code elsewhere */
    public record Account(Boolean india, String account, String code, String holderName, String bankName) {}

    public record Block(String kind, String value, String reason) {}

    public static Abroad load() {
        return load("/abroad.json");
    }

    /** The vendors of the samples on the upload page. */
    public static Abroad ofSamples() {
        return load("/samples/records.json");
    }

    private static Abroad load(String file) {
        try (InputStream in = Abroad.class.getResourceAsStream(file)) {
            return JsonMapper.builder().build().readValue(in, Abroad.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
