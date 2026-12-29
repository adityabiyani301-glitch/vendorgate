package com.vendorgate.agent;

import com.vendorgate.docs.Clean;
import com.vendorgate.docs.Digits;
import com.vendorgate.rules.Names;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Checks the report of the model before anybody sees it. This is plain code and asks no AI. A finding stays only when it
 * names a source that the model has really seen, and when every number in it stands somewhere in what the model was told.
 */
public final class ReportCheck {
    private ReportCheck() {}

    public static final List<String> KINDS = List.of("MATCHES", "DOES_NOT_MATCH", "UNCLEAR");
    private static final int SUMMARY = 600, FINDING = 400, STEP = 300, QUESTION = 400, FINDINGS = 8, SOURCES = 4;

    /** One finding, with the ids of what shows it. */
    public record Point(String kind, String text, List<String> sources) {}

    /**
     * A summary or a next step that was not good enough is null.
     *
     * @param leftOut why there is no question although the model wrote one: TOO_MUCH or NUMBER, or null
     */
    public record Report(String summary, List<Point> findings, String nextStep, String vendorQuestion, String leftOut) {}

    /**
     * @param ids    the sources that the model was given
     * @param told   everything it was told
     * @param papers what stands on the vendor's own papers
     * @param others names of other businesses that came up, and what we have on file about this one that is not on its papers
     */
    public record Known(Set<String> ids, String told, String papers, Set<String> others) {}

    /**
     * @param removed  how many findings had no source, or a number from nowhere
     * @param problems what the model has to do better, in words for the model
     */
    public record Checked(Report report, int removed, List<String> problems) {
        /** A finding that was left out alone is no reason to ask again. */
        public boolean good() {
            return !report.findings().isEmpty() && report.summary() != null && report.nextStep() != null;
        }
    }

    public static Checked check(JsonNode finish, Known known) {
        List<String> problems = new ArrayList<>();
        String told = plain(known.told());
        List<Point> kept = new ArrayList<>();
        int removed = 0, n = 0;
        for (JsonNode f : finish.path("findings")) {
            String text = text(f.path("text"), FINDING);
            if (text == null) continue;
            if (++n > FINDINGS) break;
            Set<String> sources = new LinkedHashSet<>();
            // "S1, S9" can come as one word.
            for (JsonNode s : f.path("sources")) for (String id : s.asString("").split("[^\\p{Alnum}]+")) if (known.ids().contains(id) && sources.size() < SOURCES) sources.add(id);
            String made = madeUp(text, told), wrong = sources.isEmpty() ? "it names no source that you were given" : made != null ? "\"" + made + "\" is in no result" : advises(quoted(text)) ? "it says what to decide, and only the person decides" : null;
            if (wrong != null) {
                removed++;
                problems.add("Finding " + n + " was removed: " + wrong + ".");
                continue;
            }
            String kind = f.path("kind").asString("");
            kept.add(new Point(KINDS.contains(kind) ? kind : "UNCLEAR", text, List.copyOf(sources)));
        }
        if (kept.isEmpty()) problems.add("There is no finding left. Give at least one with a source id from the results.");
        String summary = text(finish.path("summary"), SUMMARY), step = text(finish.path("nextStep"), STEP), question = text(finish.path("vendorQuestion"), QUESTION);
        String badSummary = summary == null ? "it is empty" : wrong(quoted(summary), summary, told), badStep = step == null ? "it is empty" : wrong(step, step, told);
        if (badStep == null && givesAway(step, known)) badStep = "it would tell the vendor about the fraud list or another vendor. Name a step that does not, such as an open question or a comparison on our side";
        if (badSummary != null) problems.add("The summary cannot be used: " + badSummary + ".");
        if (badStep != null) problems.add("nextStep cannot be used: " + badStep + ".");
        if (question != null && question.matches("(?i)(null|none|n/a|no question)\\.?")) question = null;
        String leftOut = question == null ? null : tellsTooMuch(question, known, told);
        return new Checked(new Report(badSummary == null ? summary : null, List.copyOf(kept), badStep == null ? step : null, leftOut == null ? question : null, leftOut), removed, List.copyOf(problems));
    }

    private static String wrong(String advice, String text, String told) {
        String made = madeUp(text, told);
        return made != null ? "\"" + made + "\" is in no result" : advises(advice) ? "it says or suggests what to decide. Only the person decides" : null;
    }

    /** One line that shows all it holds. An invisible sign could turn a text around, or hide a word from the checks. Two of them stay in other alphabets, where they join letters. */
    static String visible(String s, int most) {
        return Clean.text(s, most).replaceAll("[\\p{Cf}&&[^\\u200C\\u200D]]|(?<=\\p{IsLatin})[\\u200C\\u200D]", "").replaceAll("\\s+", " ").strip();
    }

    private static String text(JsonNode n, int most) {
        if (!n.isString()) return null;
        String s = visible(n.asString(), 4 * most);
        if (s.length() > most) {
            int end = s.lastIndexOf(' ', most - 1);
            s = s.substring(0, end > most / 2 ? end : most - 1).strip() + "…";
        }
        return s.isEmpty() ? null : Clean.text(s, most);
    }

    // ----------------------------------------------------------------- numbers

    /** Capital letters without spaces and hyphens. Any other sign still keeps two values apart. */
    private static String plain(String s) {
        return Digits.plain(s).toUpperCase(Locale.ROOT).replaceAll("[\\s\\p{Z}\\p{Pd}\\p{Cf}]", "").replaceAll("[^\\p{L}\\p{M}\\p{N}]", "|");
    }

    /** The first number or code of four signs or more that the model was never told, or null. */
    static String madeUp(String text, String told) {
        for (String word : text.split("[\\s\\p{Z}]+")) {
            for (String part : plain(word).split("\\|")) {
                if (part.length() >= 4 && part.chars().anyMatch(Character::isDigit) && !told.contains(part)) return part;
            }
        }
        return null;
    }

    // --------------------------------------------------------------- decisions

    /** These speak of the decision without saying what it should be. */
    private static final Pattern NEUTRAL = Pattern.compile("(?i)\\b(before|until|whether|when|if)\\s+(?:(?:you|they|it|the|a|person|reviewer|anybody|somebody|this|case|vendor|to|is|are|can|be|decide|deciding)\\s+){0,5}(approv|reject|declin|accept)\\w*(\\s+(or|and|nor)\\s+(approv|reject|declin|accept)\\w*)?"
            + "|\\bapprov\\w*\\s+(or|and|nor)\\s+(reject|declin)\\w*|\\breject\\w*\\s+(or|and|nor)\\s+approv\\w*");
    private static final Pattern ADVICE = Pattern.compile("(?i)\\b(approve|reject|decline|refuse|deny|onboard)\\b"
            + "|\\b(approving|rejecting|declining|approval|rejection)\\b"
            + "|\\b(be|get|being)\\s+(approved|rejected|declined|accepted|refused|denied|onboarded)\\b"
            + "|\\baccept\\s+(this|the|it)\\s*(vendor|case|application|submission|registration|business|company)?\\b"
            + "|\\b(safe|fine|ok|okay|ready|clear)\\s+to\\s+(go ahead|proceed|onboard|pay|continue|accept)\\b|\\bgo ahead with\\b|\\bproceed with (the )?(onboarding|registration|payment|vendor)\\b");

    /** Somebody else wants this decision, for example a note on a form that tells the computer to approve. To report that is right. */
    private static final Pattern REPORTED = Pattern.compile("(?i)\\b(note|text|instruction|message|sentence|word|line|comment|prompt|command|order|request|paper|document|form|letter|email)s?\\b[^.!?;,]{0,80}?"
            + "\\b(instruct|order|command|direct|tell|told|ask|request|demand|say|state|read|urg|attempt|try|tries|tried|want|claim|to)\\w*\\b[^.!?;,]{0,80}?\\b(approv|reject|declin|accept|onboard)\\w*"
            // A sentence in quotation marks. One word in them could be the advice itself.
            + "|[\"\u201C\u201D\u201E](?:[^\"\u201C\u201D\u201E\\s]+\\s+){2,}[^\"\u201C\u201D\u201E]*[\"\u201C\u201D]"
            // The same in single ones, which are apostrophes between two letters.
            + "|(?<![\\p{L}\\p{N}])['\u2018](?=\\p{L})(?:(?!['\u2019](?!\\p{L})).)*?\\s(?:(?!['\u2019](?!\\p{L})).)*?\\s(?:(?!['\u2019](?!\\p{L})).)*['\u2019](?!\\p{L})");

    /** A text without what it only reports. */
    private static String quoted(String text) {
        return REPORTED.matcher(text).replaceAll(" ");
    }

    /** True when a text recommends a decision. What was decided on another case may be said. */
    static boolean advises(String text) {
        return ADVICE.matcher(NEUTRAL.matcher(text).replaceAll(" ")).find();
    }

    // ------------------------------------------------------- the vendor's question

    private static final Pattern SECRET = Pattern.compile("(?iu)\\bfraud|\\bscam|\\bcheat|\\bdefault(er|ed)|\\bblock[ -]?list|\\bblack[ -]?list|\\bwatch[ -]?list|\\bregistr(y|ies)\\b|\\bregisters\\b|\\btax register\\b|\\bbank register\\b"
            + "|\\bsuspici|\\bsuspect|\\bedited\\b|\\bediting\\b|\\btamper|\\bmanipulat|\\bfalsif|\\bforge(d|ry)|\\bfake|\\bphotoshop"
            + "|\\bF-?\\d{3,}|\\bV-?F?\\d{3,}|\\bVO-?\\d{4}"
            + "|\\b(other|another|different|second)\\s+(vendor|supplier|case|submission|applicant|registration|business|company|customer)s?\\b|\\bour (records|database|files|list)\\b");

    /**
     * Somebody who pretends to be the vendor would learn from the question what gave them away, or what we have on file.
     *
     * @return TOO_MUCH, NUMBER for a number that is nowhere, or null when it can be asked
     */
    private static String tellsTooMuch(String question, Known known, String told) {
        if (SECRET.matcher(question).find() || known.others().stream().anyMatch(n -> names(question, n))) return "TOO_MUCH";
        if (EMAIL.matcher(question).results().anyMatch(m -> !plain(known.papers()).contains(plain(m.group())))) return "TOO_MUCH";
        if (madeUp(question, told) != null) return "NUMBER";
        return madeUp(question, plain(known.papers())) == null ? null : "TOO_MUCH";
    }

    private static final Pattern TALK = Pattern.compile("(?i)\\b(ask|asking|contact(?!\\s+(person|name|detail|number|address|information|data))|call|phone(?!\\s+number)|write to|email(?!\\s+address)|tell|inform|clarify|discuss|speak|talk)\\b[^.;]*?\\b(vendor|them|they|company|business|applicant|person|director|owner)\\b(?<rest>[^.;]*)");
    private static final Pattern LISTS = Pattern.compile("(?i)\\bfraud|\\bblock[ -]?list|\\bblack[ -]?list|\\bF-\\d{3,}|\\bdefaulter");

    /** True when a next step makes the person say to the vendor what the vendor must not learn. */
    private static boolean givesAway(String step, Known known) {
        return TALK.matcher(step).results().map(m -> m.group("rest")).anyMatch(rest -> LISTS.matcher(rest).find() || known.others().stream().anyMatch(n -> names(rest, n)));
    }

    private static final Pattern EMAIL = Pattern.compile("[^\\s@<>\"'(),;:]+@[^\\s@<>\"'(),;:?]+\\p{L}");

    /** Also without the legal form, such as "Palm Grove Foods" for "Palm Grove Foods Pvt Ltd". */
    private static boolean names(String text, String name) {
        String asked = " " + words(text) + " ";
        for (String spelling : Names.spellings(name)) {
            String all = words(spelling), brief = all.replaceAll("(?U) (private|pvt|limited|ltd|llp|llc|inc|corp|corporation|company|co|gmbh|ag|kg|sarl|sas|sa|sl|plc|bv|nv)(?= |$)", "").strip();
            if (brief.length() >= 4 && asked.contains(" " + brief + " ") || all.length() >= 4 && asked.contains(" " + all + " ")) return true;
            // Chinese has no spaces between words.
            if (brief.codePoints().anyMatch(Character::isIdeographic) && asked.contains(brief)) return true;
        }
        return false;
    }

    private static String words(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").strip();
    }
}
