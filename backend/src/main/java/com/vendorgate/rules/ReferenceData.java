package com.vendorgate.rules;

import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.Listed;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import java.util.List;
import java.util.Optional;

/** Everything the rules may look up. In the app this is PostgreSQL. */
public interface ReferenceData {
    Optional<Vendor> vendorByPan(String pan);

    /** The original details of a business that is not onboarded yet. Either number may be null. */
    Optional<Vendor> applicant(String pan, String gstin);

    /** For businesses outside India. */
    Optional<Vendor> vendorByTaxNumber(String country, String taxNumber);

    Optional<Vendor> applicantByTaxNumber(String country, String taxNumber);

    /** Any record of this business, by whatever its documents show: a number, a bank account or a name. */
    Optional<Vendor> anyRecord(Packet p);

    /** The bank code may be null, which means any bank. */
    List<Vendor> vendorsByAccount(String accountNumber, String ifsc);

    /** Another submission of the same upload. The name is null when its papers do not say it. */
    record InUpload(String ref, String legalName) {}

    /** Vendors with this email address or these last ten digits of the phone number. Either may be null. */
    default List<Vendor> vendorsByContact(String email, String phone) {
        return List.of();
    }

    /** A vendor whose legal or trading name looks like one of these on paper. */
    default Optional<Vendor> vendorNamedLike(List<String> names) {
        return Optional.empty();
    }

    /** A phone number or email address that a vendor had until lately. Field is "phone" or "email". */
    record Earlier(String field, String value, String until) {}

    /** What was on file before somebody changed it. Whoever did that may also be behind the next change. */
    default List<Earlier> earlierContacts(Vendor v) {
        return List.of();
    }

    /** The vendor we already work with that this submission is about. */
    default Optional<Vendor> known(Packet p) {
        if (p.foreign()) {
            String number = p.code(DocType.REGISTRATION_FORM, "taxNumber");
            return number == null ? Optional.empty() : vendorByTaxNumber(p.country(), number);
        }
        String pan = p.code(DocType.REGISTRATION_FORM, "pan");
        return pan == null ? Optional.empty() : vendorByPan(pan);
    }

    Optional<TaxRecord> taxRecord(String gstin);

    Optional<BankRecord> bankRecord(String ifsc, String accountNumber);

    /** The made-up tax offices and banks of other countries. */
    Optional<TaxRecord> taxRecordAbroad(String country, String taxNumber);

    Optional<BankRecord> bankRecordAbroad(String accountNumber);

    /** Returns the reason when the value is blocked. Kind is PAN or ACCOUNT. */
    Optional<String> blockedReason(String kind, String value);

    /** Everybody on the fraud list. */
    default List<Listed> fraudList() {
        return List.of();
    }
}
