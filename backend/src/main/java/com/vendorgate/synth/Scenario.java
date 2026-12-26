package com.vendorgate.synth;

import com.vendorgate.model.Model.Status;

/** Test situations, each with the answer we expect. The 225-document test compares against these. */
public enum Scenario {
    CLEAN("Everything in order", "A new vendor with a complete, consistent file.",
            Status.APPROVED, null, "DATABASE_OK", false),
    TRADE_NAME_ACCOUNT("Account in a trading name", "The bank account is not in the legal name, but in the trading name registered for tax. Same business, so it should pass.",
            Status.APPROVED, null, "ACCOUNT_IN_TRADE_NAME", false),
    BANK_CHANGE("Known vendor, new bank account", "An existing vendor asks to be paid into a different account. Every document looks right, which is how payment fraud works.",
            Status.PENDING, "REVIEWER", "BANK_DETAILS_CHANGED", false),
    ACCOUNT_OTHER_BUSINESS("Account belongs to someone else", "The form and cheque agree with each other, but the bank says the account is another company's.",
            Status.PENDING, "REVIEWER", "ACCOUNT_OTHER_BUSINESS", false),
    GSTIN_PAN_MISMATCH("Valid tax IDs that do not belong together", "PAN and GSTIN each pass their format check, but the PAN hidden inside the GSTIN is a different one.",
            Status.PENDING, "VENDOR", "GSTIN_PAN_MISMATCH", false),
    WRONG_DOCUMENT("Wrong document attached", "An electricity bill was attached instead of a cancelled cheque.",
            Status.PENDING, "VENDOR", "WRONG_DOCUMENT", false),
    MISSING_DOCUMENT("Missing document", "There is no proof of the bank account.",
            Status.PENDING, "VENDOR", "MISSING_DOCUMENT", false),
    UNSIGNED("Unsigned form", "Everything is filled in, but nobody signed.",
            Status.PENDING, "VENDOR", "NOT_SIGNED", false),
    GSTIN_TYPO("Mistyped GSTIN", "One digit is wrong. The check character catches it.",
            Status.PENDING, "VENDOR", "GSTIN_CHECKSUM", false),
    GST_CANCELLED("Cancelled tax registration", "The certificate looks fine, but the tax registry says it was cancelled.",
            Status.REJECTED, null, "GST_CANCELLED", false),
    BLOCKED_ACCOUNT("Blocked account, new name", "A new business name using a bank account from a vendor removed for fraud.",
            Status.REJECTED, null, "BLOCKLISTED", false),
    DUPLICATE_VENDOR("Already onboarded", "An existing vendor sends the same details again.",
            Status.REJECTED, null, "ALREADY_ONBOARDED", false),
    SHARED_ACCOUNT("Two vendors, one account", "A new vendor gives a bank account that already belongs to another vendor.",
            Status.PENDING, "REVIEWER", "ACCOUNT_USED_BY_OTHER_VENDOR", false),
    CLEAN_SCAN("Scanned and slightly noisy", "A good submission that was printed, signed and scanned at an angle. Needs AI to read it.",
            Status.APPROVED, null, "DATABASE_OK", true),
    UNREADABLE_SCAN("Unreadable scan", "Blurred and full of noise. The process should ask for a better copy, not guess.",
            Status.PENDING, "VENDOR", "UNREADABLE", true);

    public final String title;
    public final String description;
    public final Status expected;
    public final String expectedOwner;
    public final String expectedCode;
    public final boolean scanned;

    Scenario(String title, String description, Status expected, String expectedOwner, String expectedCode, boolean scanned) {
        this.title = title;
        this.description = description;
        this.expected = expected;
        this.expectedOwner = expectedOwner;
        this.expectedCode = expectedCode;
        this.scanned = scanned;
    }
}
