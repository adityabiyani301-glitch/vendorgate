package com.vendorgate.cases;

import com.vendorgate.config.AppProperties;
import com.vendorgate.model.Model.Decision;
import com.vendorgate.model.Model.Evidence;
import com.vendorgate.model.Model.Finding;
import com.vendorgate.model.Model.Original;
import com.vendorgate.model.Model.Outcome;
import com.vendorgate.model.Model.Status;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.FraudCheck;
import com.vendorgate.rules.RuleEngine;
import com.vendorgate.rules.TaxIds;
import java.sql.Types;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Writes the no-reply email for each outcome. Every email is stored and goes to the made-up vendor's mailbox inside this
 * app. Without an email service nothing leaves the computer. With one, InboxCopies sends a copy to your own inbox.
 */
@Service
public class MailService {
    public record Message(String kind, String to, String subject, String body) {}

    /** The sender shown in the synthetic mailboxes. */
    public static final String FROM = InboxCopies.SENDER + " <noreply@sentinel.example>";

    private final AppProperties props;
    private final JdbcClient db;
    private final InboxCopies copies;

    public MailService(AppProperties props, JdbcClient db, InboxCopies copies) {
        this.props = props;
        this.db = db;
        this.copies = copies;
    }

    /**
     * @param onFile   the vendor we already work with, if any
     * @param original the original details in our database, if any. That address is used and never the one on the
     *                 form, because a fraudster would put their own address there.
     * @param reason   why a person rejected it, in their own words, or null when nothing should be said
     */
    public Message compose(String ref, String token, String name, String formEmail, Vendor onFile, Original original, Decision d,
                           List<Finding> findings, String reason) {
        String to = onFile != null ? onFile.email() : sure(original) ? original.vendor().email()
                : TaxIds.isEmail(formEmail) ? formEmail.trim() : null;
        String hello = hello(greeted(name, onFile, original));
        List<String> asks = messages(findings, f -> true);
        boolean bankChange = findings.stream().anyMatch(f -> f.code().equals("BANK_DETAILS_CHANGED"));
        String end = end(ref);

        if (d.status() == Status.APPROVED) {
            return onFile != null
                    ? new Message("APPROVED", to, "Your new details are saved (" + ref + ")", hello
                            + "Your updated details have been checked and saved. If you did not ask for this, please call your usual contact in our team straight away." + taken(findings) + end)
                    : new Message("APPROVED", to, "Onboarding successful: you are now an approved vendor (" + ref + ")", hello
                            + "Welcome. We have checked your documents, your onboarding is complete and you are now an approved vendor. "
                            + "You do not need to do anything else." + taken(findings) + end);
        }
        if (d.status() == Status.REJECTED) {
            return new Message("REJECTED", to, "Your vendor registration (" + ref + ")", hello + (reason == null && notNeeded(findings)
                    ? "You do not need this second registration, so we closed it. " + String.join(" ", messages(findings, f -> f.outcome() == Outcome.REJECT))
                    : "We are not able to go ahead with this registration." + rejected(findings, reason)) + end);
        }
        if (bankChange) {
            return new Message("BANK_CHANGE_ALERT", to, "Please confirm: request to change your bank account (" + ref + ")", hello
                    + "We received a request to pay you into a different bank account. We have not changed anything yet. "
                    + "We will call you on the phone number we already have for you to confirm it.\n\n"
                    + "If you did not ask for this, please call your usual contact in our team straight away." + end);
        }
        if (asks.isEmpty()) {
            return new Message("UNDER_REVIEW", to, "We are reviewing your registration (" + ref + ")", hello
                    + "Thank you. We have your registration and a colleague is checking it. " + checking(findings)
                    + "\n\nWe do not need anything more from you now. We will write to you as soon as this is done." + end);
        }
        // Whoever is on file has to hear about it when somebody else asks in their name.
        String changes = changes(findings);
        return new Message("INFO_NEEDED", to, "We need something from you to finish your registration (" + ref + ")", hello
                + (changes == null ? "Thank you for registering. " : changes + "\n\n") + "Before we can finish, we need the following:\n\n" + bullets(asks) + spelling(findings) + "\n\n" + SOON + sendHere(token) + end);
    }

    /** Not worth an email of its own, but a vendor who corrects the form anyway can put these right as well. */
    private static String spelling(List<Finding> findings) {
        List<String> words = findings.stream().filter(f -> f.code().equals("SPELLING")).flatMap(f -> f.evidence().stream())
                .map(e -> withoutLinks(e.source() + ": " + e.value().replace("  ->  ", ", perhaps it should be "))).toList();
        return words.isEmpty() ? "" : "\n\nWhile you are at it, please also check the spelling:\n\n" + bullets(words);
    }

    /** Sent when the vendor has not reacted to a request. Goes to the same address as the request. */
    public Message reminder(String ref, String token, String name, String to, List<String> asks, int number) {
        return new Message("REMINDER", to, "Reminder " + number + ": we are still waiting for your documents (" + ref + ")", hello(name)
                + "We have not heard from you yet. To finish your registration, we still need the following:\n\n"
                + bullets(asks.stream().map(MailService::withoutLinks).toList()) + "\n\n" + SOON + sendHere(token)
                + "\n\nIf you have just sent it, you can ignore this message." + end(ref));
    }

    private static final String SOON = "Please send this at the earliest, so that your onboarding stays smooth and hassle-free.";

    /** The vendor signed for a form without these details, so they should know what we use. */
    private static String taken(List<Finding> findings) {
        List<String> fields = findings.stream().filter(f -> f.code().equals(RuleEngine.TAKEN)).flatMap(f -> f.evidence().stream()).map(Evidence::source).toList();
        return fields.isEmpty() ? "" : "\n\nThese details were blank on your form, so we took them from your documents: " + String.join(", ", fields)
                + ". If one of them is not right, please call your usual contact in our team.";
    }

    /** True for a file that came twice, and for a vendor who is registered already. Nothing has to be corrected for that, whatever is missing. */
    private static boolean notNeeded(List<Finding> findings) {
        List<String> why = findings.stream().filter(f -> f.outcome() == Outcome.REJECT).map(Finding::code).toList();
        return !why.isEmpty() && List.of("DUPLICATE_FILE", "ALREADY_ONBOARDED").containsAll(why);
    }

    private static String rejected(List<Finding> findings, String reason) {
        // Somebody on the fraud list is not told why, and not how to try it again either.
        if (reason == null && findings.stream().anyMatch(f -> f.code().equals(FraudCheck.LISTED))) findings = List.of();
        List<String> reasons = reason != null ? List.of(reason) : messages(findings, f -> f.outcome() == Outcome.REJECT);
        List<String> fixes = messages(findings, f -> f.outcome() != Outcome.REJECT);
        if (reasons.isEmpty() && fixes.isEmpty()) return "\n\nIf you have questions, please call your usual contact in our team.";
        return (reasons.isEmpty() ? "" : "\n\nReason:\n\n" + bullets(reasons))
                + (fixes.isEmpty() ? "" : "\n\nYou can apply again with a new registration. Please correct this first:\n\n" + bullets(fixes));
    }

    /** The details that a vendor on file wants to have changed, or null. */
    private static String changes(List<Finding> findings) {
        return findings.stream().filter(f -> f.code().equals("VENDOR_DETAILS_CHANGED")).findFirst().map(f -> "You asked us to change these details, and we are confirming them first: "
                + String.join(", ", f.evidence().stream().map(Evidence::source).toList())
                + ". If you did not ask for this, please call your usual contact in our team straight away.").orElse(null);
    }

    /** What a colleague is looking at, in words that do not reveal a fraud check. */
    private static String checking(List<Finding> findings) {
        String changes = changes(findings);
        if (changes != null) return changes;
        for (Finding f : findings) {
            if (f.code().equals("MANUAL_READ_NEEDED")) return "A person is reading your documents. You do not need to send anything now.";
            if (f.code().equals(RuleEngine.NEW_BUSINESS)) return "Your documents are complete. You are new to us, so we first confirm your tax registration and your bank account.";
        }
        return "Some details in your documents have to be checked by hand.";
    }

    private static List<String> messages(List<Finding> findings, Predicate<Finding> which) {
        return findings.stream().filter(which).map(Finding::vendorMessage).filter(Objects::nonNull).map(MailService::withoutLinks).distinct().toList();
    }

    private static String bullets(List<String> lines) {
        return String.join("\n", lines.stream().map(a -> InboxCopies.POINT + a).toList());
    }

    /** A match on the name or bank account alone could be another business, so it is not enough to write to them. */
    private static boolean sure(Original original) {
        return original != null && List.of("PAN", "GSTIN", "tax number").contains(original.matchedBy()) && original.vendor().email() != null;
    }

    /** The name in the greeting. Whoever is on file is greeted with the name on file, because the form may come from a stranger. */
    static String greeted(String onForm, Vendor onFile, Original original) {
        return onFile != null ? onFile.legalName() : sure(original) ? original.vendor().legalName() : onForm;
    }

    /** What an email program would turn into a link: with http, with www, or the usual endings. */
    private static final Pattern LINK = Pattern.compile("(?iu)(?:[a-z][a-z0-9+.-]*:/|www\\.)\\S*|(?<![\\p{L}\\p{N}@.-])(?:[\\p{L}\\p{N}-]+\\.)+"
            + "(?:com|net|org|info|biz|io|app|xyz|top|site|online|shop|link|click|live|in|co|me|ru|cn|example)\\b(?:[/?#:]\\S*)?");
    private static final Pattern PHONE = Pattern.compile("\\d{5}");

    /** Our mails go out in our name, and words from the papers can be in them. So the only links are the ones we add ourselves. */
    static String withoutLinks(String text) {
        return LINK.matcher(text).replaceAll("[link removed]");
    }

    private static String hello(String name) {
        boolean looksLikeOne = name != null && name.length() <= 120 && !name.contains("@") && !LINK.matcher(name).find() && !PHONE.matcher(name).find();
        return "Hello" + (looksLikeOne ? " " + name : "") + ",\n\n";
    }

    private String sendHere(String token) {
        return "\n\nSend it here. You only need to upload what is listed above:\n" + props.publicUrl() + "/respond/" + token;
    }

    private static String end(String ref) {
        return "\n\nReference: " + ref + "\nThis is an automatic message. Replies to this address are not read.";
    }

    /** Reserved for examples and tests by the internet standards, so they can never belong to a real person. */
    private static final Pattern SYNTHETIC = Pattern.compile(".*[@.](example|test|invalid|example\\.(com|org|net))", Pattern.CASE_INSENSITIVE);

    static boolean hasSyntheticMailbox(String address) {
        return SYNTHETIC.matcher(address.strip()).matches();
    }

    static boolean hasMailbox(String address) {
        return address != null && hasSyntheticMailbox(address);
    }

    /** Where the vendor's own email went, in words. */
    static String whereItWent(String to) {
        return to == null ? "No valid email address was given, so someone has to contact the vendor another way"
                : hasMailbox(to) ? "Delivered to the synthetic mailbox" : "This is not a made-up address, so nothing was sent to it";
    }

    /** True when the vendor got exactly this email, and nothing else since then. */
    boolean alreadyThere(UUID caseId, Message m) {
        return db.sql("""
                select exists (select 1 from emails where case_id = :c and to_address = :t and subject = :s and body = :b and status <> 'RECORDED'
                  and created_at > coalesce((select max(created_at) from emails where case_id = :c and (subject <> :s or body <> :b)), '-infinity'))""")
                .param("c", caseId).param("t", m.to(), Types.VARCHAR).param("s", m.subject()).param("b", m.body()).query(Boolean.class).single();
    }

    /**
     * Saves the email, puts it into the vendor's mailbox inside this app, and asks for a copy to your own inbox. That is
     * the same for one vendor, for every vendor of a bulk upload and for reminders.
     *
     * @return what happened, in words for the live view
     */
    public String deliver(UUID caseId, Message m) {
        boolean mailbox = hasMailbox(m.to()), copy = copies.on();
        String detail = whereItWent(m.to()) + (copy ? ". The copy to " + copies.inbox() + " is on its way" : "");
        db.sql("""
                insert into emails (id, case_id, kind, to_address, subject, body, status, detail, copy_status, copy_to, copy_next)
                values (:id,:c,:k,:t,:s,:b,:st,:d,:cs,:ct,case when :copy then now() end)""")
                .param("id", UUID.randomUUID()).param("c", caseId).param("k", m.kind()).param("t", m.to())
                .param("s", m.subject()).param("b", m.body()).param("st", mailbox ? "DELIVERED" : "RECORDED").param("d", detail)
                .param("cs", copy ? "WAITING" : null, Types.VARCHAR).param("ct", copies.inbox(), Types.VARCHAR).param("copy", copy).update();
        copies.wake();
        return (mailbox ? "Email delivered to " + m.to() + ": " + m.subject()
                : m.to() == null ? "Email written but not sent to the vendor, because no address is known: " + m.subject()
                : "Email written: " + m.subject()) + (copy ? ". A copy goes to your inbox" : "");
    }
}
