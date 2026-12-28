package com.vendorgate.rules;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.Character.UnicodeScript;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Whether two details are the same or nearly the same, the way somebody looks who knows that the other one may be in
 * disguise: another legal form, swapped words, a letter that only looks the same, another ending of a web address.
 * {@link Names} is for papers of the same vendor. It takes a different word for a different business, and that is not enough here.
 */
final class Alike {
    private Alike() {}

    /** Null stands for two details that have nothing to do with each other. */
    enum Match { SAME, ALMOST }

    static Match best(Match a, Match b) {
        return a == null ? b : b == null ? a : a == Match.SAME ? a : b;
    }

    private static Match almost(boolean yes) {
        return yes ? Match.ALMOST : null;
    }

    /** Takes a text apart only the first time. Every detail is compared with everybody on the list. */
    private static <T> Function<String, T> once(Function<String, T> find) {
        Map<String, T> known = new ConcurrentHashMap<>();
        return s -> {
            T t = known.get(s);
            if (t != null) return t;
            t = find.apply(s);
            if (known.size() >= 5_000) known.clear();
            if (t != null && s.length() <= 300) known.put(s, t);
            return t;
        };
    }

    // ------------------------------------------------------------------ words

    /** Words that very many businesses, people and streets share. Without spaces between words, Chinese ones are cut out of the name. */
    private static final Set<String> COMMON = new HashSet<>();
    private static final List<String> COMMON_CHINESE;

    static {
        try (InputStream in = Alike.class.getResourceAsStream("/common-name-words.txt")) {
            new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().filter(l -> !l.startsWith("#")).flatMap(l -> Arrays.stream(l.split("\\s+"))).filter(w -> !w.isEmpty())
                    .forEach(w -> COMMON.addAll(List.of(Names.normalise(w).split(" "))));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        COMMON_CHINESE = COMMON.stream().filter(w -> Names.script(w) == UnicodeScript.HAN).sorted((a, b) -> b.length() - a.length()).toList();
    }

    private static final Set<String> LEGAL_FORMS = new HashSet<>();

    static {
        for (String w : ("PRIVATE LIMITED LLP LLC INC INCORPORATED CORP CORPORATION COMPANY PLC PTE PTY OPC HUF GMBH AG KG UG OHG MBH SARL SAS SASU EURL SA SL SLU SLP CV BV NV SRL SRLS SPA SNC THE AND "
                + "प्राइवेट लिमिटेड प्रा लि एलएलपी कंपनी एंड एवं और").split(" ")) LEGAL_FORMS.add(Names.normalise(w));
    }

    /**
     * A word and what is compared about it.
     *
     * @param common very many names have it
     * @param rare   it is long enough to tell one business from all others
     */
    private record Word(String text, UnicodeScript script, String shape, String sound, String bones, boolean common, boolean rare) {
        static Word of(String w) {
            UnicodeScript script = Names.script(w);
            boolean common = COMMON.contains(w) || COMMON.contains(w + "S") || COMMON.contains(singular(w));
            // The vowel signs of Hindi count, but not the two signs that only change a letter.
            long letters = w.codePoints().filter(c -> Character.isLetter(c) || c >= 0x0900 && c <= 0x097F && c != 0x094D && c != 0x093C).count();
            String sound = Alike.sound(script == UnicodeScript.DEVANAGARI ? latin(w) : w);
            return new Word(w, script, Alike.shape(w), sound, Alike.bones(sound), common, !common && letters >= (script == UnicodeScript.LATIN || script == UnicodeScript.DEVANAGARI ? 5 : 4));
        }

        int length() {
            return text.length();
        }

        boolean looksLike(Word o) {
            return text.equals(o.text) || shape.equals(o.shape);
        }

        /** The same consonants alone are not enough: Oakenshade is not Conocido. */
        boolean soundsLike(Word o) {
            return sound.length() >= 3 && sound.equals(o.sound) || bones.length() >= 4 && bones.equals(o.bones) && Typos.distance(sound, o.sound) * 3 <= Math.max(sound.length(), o.sound.length());
        }
    }

    private static final Function<String, Word> WORD = once(Word::of);

    private static Word joined(List<Word> words) {
        return WORD.apply(String.join("", words.stream().map(Word::text).toList()));
    }

    private static String singular(String word) {
        return word.length() > 3 && word.endsWith("S") && !word.endsWith("SS") ? word.substring(0, word.length() - 1) : word;
    }

    /** One wrong, missing, added or swapped letter in a longer word, and two of them in a very long one. */
    private static boolean slip(String a, String b, int one, int two) {
        int least = Math.min(a.length(), b.length());
        return least >= one && Math.abs(a.length() - b.length()) <= 2 && Typos.distance(a, b) <= (least >= two ? 2 : 1);
    }

    /** 0 and O, 1 and l, rn and m, and letters of other alphabets that look like ours. */
    private static String shape(String s) {
        return Names.shape(s).replace("RN", "M").replace("VV", "W").replace('5', 'S').replace('8', 'B');
    }

    /** How a word sounds: Shree is Sri, Lakshmi is Laxmi, and Girish is Gireesh. */
    private static String sound(String word) {
        String s = word.replace("SCH", "S").replace("PH", "F").replace("CK", "K").replaceAll("CHH?", "#").replaceAll("C(?=[EIY])", "S").replace('C', 'K').replace("Q", "K").replace("X", "KS")
                .replace("KSH", "KS").replaceAll("([STDBGKJZ])H", "$1").replace('Z', 'J').replace('W', 'V').replace("EE", "I").replace("OO", "U").replace("OU", "U").replace("IE", "I").replace('Y', 'I');
        return s.replaceAll("(.)\\1+", "$1");
    }

    private static final Map<Character, String> CONSONANTS = letters("कK खK गG घG ङN च# छ# जJ झJ ञN टT ठT डD ढD णN तT थT दD धD नN पP फF बB भB मM यY रR लL ळL वV शS षS सS हH"),
            VOWELS = letters("अA आA इI ईI उU ऊU ऋRI एE ऐAI ओO औAU ऑO ाA िI ीI ुU ूU ृRI ेE ैAI ोO ौAU ॉO ॅE"), NASAL = letters("ंN ँN");

    private static Map<Character, String> letters(String all) {
        return Arrays.stream(all.split(" ")).collect(Collectors.toMap(l -> l.charAt(0), l -> l.substring(1)));
    }

    /** A Hindi word in Latin letters, by how it sounds. Between two consonants there is an "a" that nobody writes. */
    private static String latin(String word) {
        // ड with a dot below is an R. The dot changes the other letters only a little.
        String w = word.replace("ड\u093C", "र").replace("ढ\u093C", "र").replace("\u093C", "");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            boolean spoken = CONSONANTS.containsKey(c);
            out.append(spoken ? CONSONANTS.get(c) : VOWELS.getOrDefault(c, NASAL.getOrDefault(c, "")));
            if (spoken && i + 1 < w.length() && (CONSONANTS.containsKey(w.charAt(i + 1)) || NASAL.containsKey(w.charAt(i + 1)))) out.append('A');
        }
        return out.toString();
    }

    /** Only the consonants of how a word sounds. The vowels of a name are written differently from person to person. */
    private static String bones(String sound) {
        return sound.replaceAll("[AEIOUH]", "").replaceAll("(.)\\1+", "$1");
    }

    /** For every word of the first list a partner of its own in the second one, or null where there is none. */
    private static List<Word> partners(List<Word> words, List<Word> others, BiPredicate<Word, Word> same) {
        List<Word> left = new ArrayList<>(others), out = new ArrayList<>();
        for (Word w : words) out.add(left.remove(w) ? w : null);
        for (int i = 0; i < words.size(); i++) {
            Word w = words.get(i);
            if (out.get(i) != null) continue;
            out.set(i, left.stream().filter(o -> same.test(w, o)).findFirst().orElse(null));
            left.remove(out.get(i));
        }
        return out;
    }

    // -------------------------------------------------------------- businesses

    /**
     * A name of a business in one alphabet.
     *
     * @param whole all of it without spaces, once with "u" and once with "ue" for "ü"
     * @param words without what kind of company it is
     * @param all   these words in one piece
     * @param own   the part that is their own, in one piece
     * @param rare  the words that tell them from all others, and brand is those in one piece
     * @param core  the Chinese part that nobody else has
     */
    private record Name(UnicodeScript script, Set<String> whole, List<Word> words, Word all, Word own, List<Word> rare, Word brand, String core) {
        static Name of(String name) {
            Set<String> whole = new HashSet<>();
            for (boolean umlautAsTwo : new boolean[] {false, true}) whole.add(Names.normalise(name, umlautAsTwo).replace(" ", ""));
            whole.remove("");
            String plain = Names.normalise(name), core = plain.replaceAll("\\P{IsHan}", "");
            for (String w : COMMON_CHINESE) core = core.replace(w, "");
            List<Word> words = Arrays.stream(plain.split(" ")).filter(w -> w.length() > 1 && !LEGAL_FORMS.contains(w)).map(Alike::singular).map(WORD).toList(), rare = words.stream().filter(Word::rare).toList();
            return new Name(Names.script(name), whole, words, joined(words), joined(words.stream().filter(w -> !w.common()).toList()), rare, joined(rare), core);
        }
    }

    private static final Function<String, List<Name>> NAMES = once(s -> Names.spellings(s).stream().map(Name::of).toList());

    /** Two names of businesses, without what kind of company it is. */
    static Match business(String a, String b) {
        Match best = null;
        for (Name x : NAMES.apply(a)) for (Name y : NAMES.apply(b)) best = best(best, business(x, y));
        return best;
    }

    private static Match business(Name a, Name b) {
        if (!Collections.disjoint(a.whole(), b.whole())) return Match.SAME;
        if (Math.min(a.core().length(), b.core().length()) >= 2 && (a.core().equals(b.core()) || slip(a.core(), b.core(), 4, 9))) return Match.ALMOST;
        if (a.script() == UnicodeScript.HAN || b.script() == UnicodeScript.HAN || a.words().isEmpty() || b.words().isEmpty()) return null;
        if (a.all().length() >= 4 && a.all().looksLike(b.all())) return Match.ALMOST;
        // Two everyday words are two names, however close they are: Asha Traders and Usha Traders.
        if (a.words().size() > 1 && a.words().size() == b.words().size()
                && !partners(a.words(), b.words(), (v, w) -> v.soundsLike(w) || v.looksLike(w) || slip(v.text(), w.text(), 5, 9) && !(v.common() && w.common())).contains(null)) return Match.ALMOST;
        // The part that is their own can also be cut in two.
        if (Math.min(a.own().length(), b.own().length()) >= 7 && (a.own().looksLike(b.own()) || a.own().soundsLike(b.own()))) return Match.ALMOST;
        if (a.rare().isEmpty() || b.rare().isEmpty()) return null;
        return almost(brand(a.brand(), b.brand()) || a.rare().stream().anyMatch(v -> b.rare().stream().anyMatch(w -> brand(v, w))));
    }

    /** The part of a name that nobody else has. With another ending or a word before it, it is still the same. */
    private static boolean brand(Word a, Word b) {
        return a.looksLike(b) || slip(a.text(), b.text(), 5, 9) || a.soundsLike(b) || Math.min(a.length(), b.length()) >= 7 && (a.text().contains(b.text()) || b.text().contains(a.text()));
    }

    // ------------------------------------------------------------------ people

    private static final Set<String> TITLES = new HashSet<>();

    static {
        for (String w : ("MR MRS MS MISS MASTER DR ER CA CS ADV PROF SHRI SHREE SRI SMT HERR FRAU MONSIEUR MADAME MME MLLE SENOR SENORA SR SRA SRTA DON SIG SIGNORA DOTT ING DIPL DIRECTOR MANAGER MANAGING PARTNER DESIGNATED "
                + "PROPRIETOR OWNER CEO CFO CHAIRMAN PRESIDENT SECRETARY ACCOUNTANT ACCOUNTS SALES PURCHASE FINANCE GENERAL AUTHORISED AUTHORIZED SIGNATORY श्री श्रीमती सुश्री डॉ").split(" ")) TITLES.add(Names.normalise(w));
    }

    private static final Function<String, List<Word>> PERSON = once(name -> Arrays.stream(Names.normalise(name.replaceAll("(先生|女士|小姐|经理)", " ")).split(" "))
            .filter(w -> !TITLES.contains(w) && w.codePoints().anyMatch(Character::isLetter)).map(WORD).toList());

    /** The first and last name have to fit. Ramesh Kumar is not Rakesh Kumar, but M. Farziwala can be Manohar Farziwala. */
    static Match person(String a, String b) {
        if (a == null || b == null) return null;
        List<Word> x = PERSON.apply(a), y = PERSON.apply(b);
        if (x.isEmpty() || y.isEmpty()) return null;
        if (x.getFirst().script() == UnicodeScript.HAN || y.getFirst().script() == UnicodeScript.HAN) return joined(x).length() >= 2 && joined(x).equals(joined(y)) ? Match.SAME : null;
        List<Word> few = x.size() <= y.size() ? x : y, many = few == x ? y : x;
        if (few.size() < 2) return null;
        if (few.size() == many.size() && new HashSet<>(few).equals(new HashSet<>(many))) return Match.SAME;
        List<Word> found = partners(few, many, (v, w) -> v.length() == 1 || w.length() == 1 ? v.text().charAt(0) == w.text().charAt(0) : v.soundsLike(w) || v.looksLike(w) || slip(v.text(), w.text(), 8, 99));
        if (found.contains(null)) return null;
        int full = 0;
        boolean special = false;
        for (int i = 0; i < few.size(); i++) {
            if (few.get(i).length() == 1 || found.get(i).length() == 1) continue;
            full++;
            special |= few.get(i).rare();
        }
        // An initial or a missing middle name leaves too many people with an everyday name.
        return almost(special || full >= 2 && few.size() == many.size());
    }

    // --------------------------------------------------------------- addresses

    private static final Map<String, String> SHORT = new HashMap<>();
    /** Old and new names of the same city. */
    private static final Map<String, String> CITIES = new HashMap<>();
    private static final Set<String> SAYS_NOTHING = Set.of("NO", "NUM", "NUMBER", "NUMERO", "OF", "AT", "IN", "THE", "AND", "DE", "DU", "DES", "DEL", "LA", "LE", "LES", "EL", "DI", "DELLA", "PIN", "PINCODE", "CODE", "DIST", "DISTRICT", "TALUKA",
            "INDIA", "UNIT", "SHOP", "PLOT", "FLAT", "OFFICE", "ROOM", "DOOR", "SHED", "GALA", "BAY", "CABIN", "DESK", "LEVEL", "FLOOR", "BLOCK", "SUITE", "GODOWN", "HOUSE", "NEAR", "OPPOSITE", "BEHIND", "GROUND", "FIRST", "SECOND", "THIRD", "TH", "ND", "RD", "ST");

    static {
        String s = "RD=ROAD ST=STREET STR=STRASSE AVE=AVENUE AV=AVENUE AVDA=AVENIDA LN=LANE BLVD=BOULEVARD BD=BOULEVARD BLDG=BUILDING BLD=BUILDING IND=INDUSTRIAL INDL=INDUSTRIAL INDUS=INDUSTRIAL EST=ESTATE NR=NEAR OPP=OPPOSITE PH=PHASE SEC=SECTOR "
                + "FLR=FLOOR APT=APARTMENT APTS=APARTMENTS EXTN=EXTENSION EXT=EXTENSION HWY=HIGHWAY PK=PARK PLZ=PLAZA PZA=PLAZA PSO=PASEO TWR=TOWER TOWERS=TOWER CTR=CENTRE CENTER=CENTRE SQ=SQUARE MKT=MARKET HSE=HOUSE CPLX=COMPLEX COMPLX=COMPLEX "
                + "CMPD=COMPOUND CMPND=COMPOUND NGR=NAGAR GDN=GARDEN IMP=IMPASSE STE=SUITE NAGER=NAGAR TPKE=TURNPIKE WHF=WHARF YRD=YARD";
        for (String pair : s.split(" ")) SHORT.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
        String c = "bangalore=bengaluru,bombay=mumbai,madras=chennai,calcutta=kolkata,poona=pune,baroda=vadodara,gurgaon=gurugram,cochin=kochi,ernakulam=kochi,trivandrum=thiruvananthapuram,mysore=mysuru,mangalore=mangaluru,allahabad=prayagraj,"
                + "pondicherry=puducherry,vizag=visakhapatnam,vishakhapatnam=visakhapatnam,calicut=kozhikode,hubli=hubballi,belgaum=belagavi,nasik=nashik,trichy=tiruchirappalli,tiruchirapalli=tiruchirappalli,new delhi=delhi,ahmadabad=ahmedabad,"
                + "greater noida=noida,navi mumbai=mumbai,thane=mumbai,sholapur=solapur,tuticorin=thoothukudi,tirupur=tiruppur,bhubaneshwar=bhubaneswar,panjim=panaji";
        for (String pair : c.split(",")) CITIES.put(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
    }

    /**
     * @param text    with the digits 0 to 9
     * @param numbers all but the postal code
     * @param code    the postal code, or null
     */
    private record Place(String text, boolean chinese, Set<String> numbers, String code, String city, List<Word> words) {
        static Place of(String raw) {
            String address = latinDigits(raw), city = null;
            List<Word> words = new ArrayList<>();
            for (String part : address.split("[,\\n;]")) {
                String name = part.replaceAll("[\\d\\-–.:]+", " ").strip();
                if (India.stateOfCity(name) != null || India.state(name) != null || TaxIds.STATES.containsValue(name)) {
                    if (India.stateOfCity(name) != null) city = name.toLowerCase(Locale.ROOT);
                    continue;
                }
                for (String w : Names.normalise(part).split(" ")) {
                    String full = SHORT.getOrDefault(w, w.length() > 6 && w.endsWith("STR") ? w + "ASSE" : w);
                    if (w.length() > 1 && !DIGITS.matcher(w).find() && !SAYS_NOTHING.contains(full)) words.add(WORD.apply(full));
                }
            }
            String code = null;
            Set<String> numbers = new HashSet<>();
            Matcher m = DIGITS.matcher(address.replaceAll("(?<!\\d)([1-9]\\d{2}) (\\d{3})(?!\\d)", "$1$2"));
            while (m.find()) {
                if (m.group().length() > 4) code = m.group();
                else numbers.add(m.group().replaceFirst("^0+(?=.)", ""));
            }
            return new Place(address, Names.script(address) == UnicodeScript.HAN, numbers, code, city == null ? null : CITIES.getOrDefault(city, city), words);
        }
    }

    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Function<String, Place> PLACE = once(Place::of);

    /**
     * The same place, also when it is written in another order, shortened or with a slip in it. The numbers have to be the
     * same ones, because 12 High Street is not 14 High Street. Only the postal code may be missing or have one wrong digit.
     */
    static Match address(String a, String b) {
        if (a == null || b == null) return null;
        Place p = PLACE.apply(a), q = PLACE.apply(b);
        Set<String> few = p.numbers().size() <= q.numbers().size() ? p.numbers() : q.numbers(), many = few == p.numbers() ? q.numbers() : p.numbers();
        if (!many.containsAll(few) || few.isEmpty() != many.isEmpty()) return null;
        if (p.code() != null && q.code() != null && Typos.distance(p.code(), q.code()) > 1) return null;
        if (p.city() != null && q.city() != null && !p.city().equals(q.city())) return null;
        if (Names.sameAddress(p.text(), q.text())) return Match.SAME;
        if (p.chinese()) return almost(!few.isEmpty() && Names.similarity(p.text().replaceAll("\\P{L}", ""), q.text().replaceAll("\\P{L}", "")) >= 0.85);
        List<Word> shorter = p.words().size() <= q.words().size() ? p.words() : q.words(), longer = shorter == p.words() ? q.words() : p.words();
        List<Word> found = partners(shorter, longer, (v, w) -> v.soundsLike(w) || v.looksLike(w) || slip(v.text(), w.text(), 5, 10) && !(v.common() && w.common()));
        long hits = found.stream().filter(Objects::nonNull).count();
        boolean special = false;
        for (int i = 0; i < found.size(); i++) special |= found.get(i) != null && shorter.get(i).rare();
        boolean all = hits > 0 && hits == longer.size() && !few.isEmpty();
        return almost(all || special && hits >= 2 && hits * 4 >= shorter.size() * 3L && hits * 2 >= longer.size());
    }

    /** Numbers can be written with the digits of another alphabet. */
    private static String latinDigits(String s) {
        StringBuilder out = new StringBuilder();
        s.codePoints().forEach(c -> {
            if (Character.isDigit(c)) out.append(Character.digit(c, 10));
            else out.appendCodePoint(c);
        });
        return out.toString();
    }

    // ---------------------------------------------------------- email and phone

    /** Providers that give anybody an address, and names that are only used in examples. Sharing one of them says nothing. */
    private static final Set<String> FOR_EVERYBODY = Set.of(("gmail googlemail yahoo ymail rocketmail hotmail outlook live msn icloud me mac aol protonmail proton pm zoho zohomail rediffmail rediff gmx web t-online freenet mail posteo arcor vodafone "
            + "orange wanadoo laposte free sfr neuf libero virgilio tiscali alice tin qq 163 126 sina sohu foxmail yeah 139 189 aliyun email inbox fastmail hey tutanota tutamail tuta yandex btinternet btopenworld sky virginmedia talktalk ntlworld "
            + "comcast verizon att sbcglobal bellsouth cox charter earthlink juno terra telefonica prodigy sify vsnl bsnl indiatimes airtelmail hushmail mailinator yopmail example test sample").split(" "));
    private static final Set<String> SECOND_ENDINGS = Set.of("co", "com", "org", "net", "gov", "ac", "edu", "firm", "gen", "ind", "nic", "res", "ltd", "plc");

    /** The same address, or one that belongs to the same owner: the same web address with another ending, or one that only looks the same. */
    static Match mail(String a, String b) {
        String x = tidy(a), y = tidy(b);
        if (x == null || y == null) return null;
        if (x.equals(y)) return Match.SAME;
        String mine = own(x.substring(x.indexOf('@') + 1)), theirs = own(y.substring(y.indexOf('@') + 1));
        if (mine != null && theirs != null) return almost(sameSite(mine, theirs));
        String box = plain(x.substring(0, x.indexOf('@'))), other = plain(y.substring(0, y.indexOf('@')));
        // The name of the web address in front of the @ of a free provider.
        if (mine != null || theirs != null) return almost(mine != null && mine.length() >= 6 && other.contains(plain(mine)) || theirs != null && theirs.length() >= 6 && box.contains(plain(theirs)));
        // Two people with the same name often have a different number behind it.
        boolean sameDigits = box.replaceAll("\\D", "").equals(other.replaceAll("\\D", ""));
        return almost(Math.min(box.length(), other.length()) >= 8 && (box.equals(other) || shape(box.toUpperCase(Locale.ROOT)).equals(shape(other.toUpperCase(Locale.ROOT))) || sameDigits && Typos.distance(box, other) == 1));
    }

    /** A web address, compared with the part after the @ of an email address. */
    static Match site(String web, String mail) {
        String y = tidy(mail), host = web.strip().toLowerCase(Locale.ROOT).replaceFirst("^https?:/*", "").replaceFirst("[/?#:\\s].*$", "");
        if (y == null || !host.contains(".")) return null;
        String mine = own(host), theirs = own(y.substring(y.indexOf('@') + 1));
        return almost(mine != null && theirs != null && sameSite(mine, theirs));
    }

    private static boolean sameSite(String a, String b) {
        String x = plain(a).toUpperCase(Locale.ROOT), y = plain(b).toUpperCase(Locale.ROOT);
        return a.equals(b) || x.equals(y) || Math.min(x.length(), y.length()) >= 6 && (shape(x).equals(shape(y)) || Typos.distance(x, y) == 1);
    }

    private static String plain(String s) {
        return s.replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** Small letters, without what makes no difference: a "+tag", and the dots at Gmail. */
    private static String tidy(String mail) {
        if (mail == null) return null;
        String s = mail.strip().toLowerCase(Locale.ROOT).replaceFirst("^mailto:", "");
        int at = s.indexOf('@');
        if (at < 1 || at == s.length() - 1 || s.matches("(?s).*\\s.*")) return null;
        String name = s.substring(0, at).replaceFirst("\\+.*$", ""), domain = s.substring(at + 1).replace("googlemail.com", "gmail.com");
        return (domain.equals("gmail.com") ? name.replace(".", "") : name) + "@" + domain;
    }

    /** "skarvenik" for skarvenik.com, shop.skarvenik.co.in and www.skarvenik.example, or null when it is for everybody. */
    private static String own(String domain) {
        List<String> parts = new ArrayList<>(List.of(domain.replaceFirst("^www\\.", "").split("\\.")));
        if (parts.size() < 2) return null;
        parts.removeLast();
        if (parts.size() > 1 && SECOND_ENDINGS.contains(parts.getLast())) parts.removeLast();
        if (!FOR_EVERYBODY.contains(parts.getLast())) return parts.getLast();
        return parts.size() > 1 ? String.join(".", parts) : null;
    }

    /** There is no "almost" for phones: the numbers of two strangers can differ in one digit. One box can hold several. */
    static Match phone(String a, String b) {
        if (a == null || b == null) return null;
        for (Phone x : PHONES.apply(a)) for (Phone y : PHONES.apply(b)) if (x.same(y)) return Match.SAME;
        return null;
    }

    /** @param world true when it starts with the number of a country */
    private record Phone(String digits, boolean world) {
        static Phone of(String s) {
            String x = latinDigits(s).strip().replaceFirst("(?i)[\\s,]*\\b(ext|extn|extension|x|durchwahl|poste)\\.?\\s*\\d{1,5}$", "").replace("(0)", ""), digits = x.replaceAll("\\D", "");
            // Ten digits that start with two zeros are a number without a country.
            boolean zeros = !x.startsWith("+") && digits.startsWith("00") && digits.length() > 11 && digits.length() < 16;
            return new Phone(zeros ? digits.substring(2) : digits, x.startsWith("+") || zeros);
        }

        String end() {
            return digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
        }

        boolean same(Phone o) {
            if (Math.min(digits.length(), o.digits.length()) < 8) return false;
            // Two numbers that stand one after the other without a sign between them.
            if (Math.max(digits.length(), o.digits.length()) >= 16) return end().length() == 10 && o.digits.contains(end()) || o.end().length() == 10 && digits.contains(o.end());
            return world && o.world ? digits.equals(o.digits) : end().equals(o.end());
        }
    }

    private static final Function<String, List<Phone>> PHONES = once(s -> Arrays.stream(s.split("(?i)[/,;|\\n]|\\bor\\b|\\band\\b")).map(Phone::of).toList());

    // ----------------------------------------------------------------- numbers

    /** A PAN or tax number. One character off is no other business, because the last one is calculated from the rest. */
    static Match code(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return null;
        return a.equals(b) ? Match.SAME : almost(slip(a, b, 8, 99));
    }

    /** An account can also be written with zeros in front, or as the last part of an IBAN or of a longer text. */
    static Match account(String a, String b) {
        if (a == null || b == null) return null;
        String x = a.replaceFirst("^0+", ""), y = b.replaceFirst("^0+", "");
        int least = Math.min(x.length(), y.length());
        if (a.equals(b) && a.length() >= 6 || least >= 8 && (x.endsWith(y) || y.endsWith(x)) || least >= 10 && (x.contains(y) || y.contains(x))) return Match.SAME;
        return almost(slip(x, y, 8, 99));
    }

    /** For a detail in any alphabet, letters and digits only. */
    static String bare(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }
}
