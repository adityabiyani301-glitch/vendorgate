package com.vendorgate.rules;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Places, postal areas and banks of India, to notice an address or a bank that does not fit the rest of the form. */
public final class India {
    private India() {}

    private static final Map<String, String> STATE_NAMES = new HashMap<>();
    /** City in small letters, and its state. Names that exist in two states are left out. */
    private static final Map<String, String> CITIES = new HashMap<>();
    /** The first two or three digits of a PIN code, and the states that use them. */
    private static final Map<String, Set<String>> POSTAL_AREAS = new HashMap<>();
    /** The four letters at the start of an IFSC code, and how that bank writes its name. */
    private static final Map<String, Pattern> BANKS = new LinkedHashMap<>();
    /** Words that are common on these forms. A word that is one letter away from one of them is probably misspelt. */
    private static final Set<String> WORDS = new HashSet<>();

    static {
        TaxIds.STATES.values().forEach(s -> STATE_NAMES.put(plain(s), s));
        String[] also = {"Orissa=Odisha", "Uttaranchal=Uttarakhand", "Pondicherry=Puducherry", "New Delhi=Delhi", "NCT of Delhi=Delhi", "Delhi NCR=Delhi",
            "Daman and Diu=Dadra and Nagar Haveli and Daman and Diu", "Dadra and Nagar Haveli=Dadra and Nagar Haveli and Daman and Diu",
            "Andaman and Nicobar=Andaman and Nicobar Islands", "Chattisgarh=Chhattisgarh", "Kashmir=Jammu and Kashmir", "Jammu=Jammu and Kashmir",
            "J and K=Jammu and Kashmir", "JK=Jammu and Kashmir", "HP=Himachal Pradesh", "PB=Punjab", "CH=Chandigarh", "UK=Uttarakhand", "HR=Haryana", "DL=Delhi",
            "RJ=Rajasthan", "UP=Uttar Pradesh", "BR=Bihar", "SK=Sikkim", "AR=Arunachal Pradesh", "NL=Nagaland", "MN=Manipur", "MZ=Mizoram", "TR=Tripura",
            "ML=Meghalaya", "AS=Assam", "WB=West Bengal", "JH=Jharkhand", "OD=Odisha", "OR=Odisha", "CG=Chhattisgarh", "CT=Chhattisgarh", "MP=Madhya Pradesh",
            "GJ=Gujarat", "MH=Maharashtra", "KA=Karnataka", "GA=Goa", "LD=Lakshadweep", "KL=Kerala", "TN=Tamil Nadu", "PY=Puducherry", "TS=Telangana",
            "TG=Telangana", "AP=Andhra Pradesh", "LA=Ladakh"};
        for (String a : also) STATE_NAMES.put(plain(a.substring(0, a.indexOf('='))), a.substring(a.indexOf('=') + 1));

        cities("Delhi", "Delhi, New Delhi");
        cities("Maharashtra", "Mumbai, Bombay, Pune, Poona, Nagpur, Nashik, Nasik, Thane, Navi Mumbai, Solapur, Sholapur, Kolhapur, Amravati, Sangli, Satara, Latur, Nanded, Jalgaon, Akola, Ahmednagar, Kalyan, Vasai, Panvel, Bhiwandi");
        cities("Karnataka", "Bengaluru, Bangalore, Mysuru, Mysore, Mangaluru, Mangalore, Hubballi, Hubli, Belagavi, Belgaum, Dharwad, Tumakuru, Tumkur, Udupi, Davanagere, Ballari, Bellary, Shivamogga, Shimoga, Hassan");
        cities("Tamil Nadu", "Chennai, Madras, Coimbatore, Madurai, Tiruchirappalli, Trichy, Salem, Tirunelveli, Erode, Tiruppur, Vellore, Thoothukudi, Tuticorin, Hosur, Tirupur, Tiruchirapalli, Sivakasi, Karur, Thanjavur, Dindigul, Nagercoil");
        cities("Gujarat", "Ahmedabad, Ahmadabad, Surat, Vadodara, Baroda, Rajkot, Bhavnagar, Jamnagar, Gandhinagar, Anand, Bharuch, Vapi, Morbi, Junagadh, Ankleshwar, Mehsana");
        cities("Telangana", "Hyderabad, Secunderabad, Warangal, Nizamabad, Karimnagar, Khammam");
        cities("Andhra Pradesh", "Visakhapatnam, Vishakhapatnam, Vizag, Vijayawada, Guntur, Nellore, Tirupati, Kurnool, Rajahmundry, Kakinada, Anantapur, Kadapa, Ongole");
        cities("West Bengal", "Kolkata, Calcutta, Howrah, Durgapur, Asansol, Siliguri, Kharagpur, Haldia");
        cities("Rajasthan", "Jaipur, Jodhpur, Kota, Ajmer, Bikaner, Alwar, Bhilwara, Sikar, Nagaur, Bhiwadi");
        cities("Kerala", "Kochi, Cochin, Thiruvananthapuram, Trivandrum, Kozhikode, Calicut, Thrissur, Kollam, Kannur, Alappuzha, Kottayam, Palakkad, Ernakulam, Malappuram");
        cities("Uttar Pradesh", "Noida, Greater Noida, Lucknow, Kanpur, Ghaziabad, Agra, Varanasi, Prayagraj, Allahabad, Meerut, Bareilly, Aligarh, Moradabad, Gorakhpur, Jhansi, Mathura, Saharanpur, Firozabad, Rampur, Sitapur");
        cities("Haryana", "Gurugram, Gurgaon, Faridabad, Panipat, Ambala, Karnal, Sonipat, Rohtak, Hisar, Panchkula, Bahadurgarh, Yamunanagar, Sirsa");
        cities("Punjab", "Ludhiana, Amritsar, Jalandhar, Patiala, Bathinda, Mohali, Pathankot, Hoshiarpur");
        cities("Madhya Pradesh", "Indore, Bhopal, Jabalpur, Gwalior, Ujjain, Dewas, Ratlam, Satna, Pithampur");
        cities("Chhattisgarh", "Raipur, Bhilai, Korba, Raigarh");
        cities("Bihar", "Patna, Gaya, Rohtas, Muzaffarpur, Bhagalpur, Darbhanga");
        cities("Jharkhand", "Ranchi, Jamshedpur, Dhanbad, Bokaro");
        cities("Odisha", "Bhubaneswar, Bhubaneshwar, Cuttack, Rourkela, Sambalpur, Puri");
        cities("Assam", "Guwahati, Dibrugarh, Silchar, Jorhat");
        cities("Uttarakhand", "Dehradun, Haridwar, Rishikesh, Haldwani, Roorkee, Rudrapur");
        cities("Himachal Pradesh", "Shimla, Solan, Baddi, Dharamshala, Mandi");
        cities("Jammu and Kashmir", "Srinagar, Jammu");
        cities("Goa", "Panaji, Panjim, Margao, Vasco da Gama, Mapusa");
        cities("Chandigarh", "Chandigarh");
        cities("Puducherry", "Puducherry, Pondicherry");
        cities("Tripura", "Agartala");
        cities("Meghalaya", "Shillong");
        cities("Manipur", "Imphal");
        cities("Mizoram", "Aizawl");
        cities("Nagaland", "Kohima, Dimapur");
        cities("Sikkim", "Gangtok");
        cities("Arunachal Pradesh", "Itanagar");

        String union = "Dadra and Nagar Haveli and Daman and Diu";
        area("11", "Delhi");
        area("12 13", "Haryana");
        area("14 15", "Punjab");
        area("16", "Chandigarh", "Punjab", "Haryana");
        area("17", "Himachal Pradesh");
        area("18", "Jammu and Kashmir");
        area("19", "Jammu and Kashmir", "Ladakh");
        area("20 21 22 23 25 27 28", "Uttar Pradesh");
        area("24 26", "Uttar Pradesh", "Uttarakhand");
        area("30 31 32 33 34", "Rajasthan");
        area("36 37 38 39", "Gujarat");
        area("362 396", "Gujarat", union);
        area("40 41 42 43 44", "Maharashtra");
        area("403", "Goa");
        area("45 46 47 48", "Madhya Pradesh");
        area("49", "Chhattisgarh");
        area("50", "Telangana");
        area("507", "Telangana", "Andhra Pradesh");
        area("51 52 53", "Andhra Pradesh");
        area("533", "Andhra Pradesh", "Puducherry");
        area("56 57 58 59", "Karnataka");
        area("60 61 62 63 64", "Tamil Nadu");
        area("605 607 609", "Tamil Nadu", "Puducherry");
        area("67 68 69", "Kerala");
        area("673", "Kerala", "Puducherry");
        area("682", "Kerala", "Lakshadweep");
        area("70 71 72 73 74", "West Bengal");
        area("737", "Sikkim");
        area("744", "Andaman and Nicobar Islands");
        area("75 76 77", "Odisha");
        area("78", "Assam");
        area("790 791 792", "Arunachal Pradesh");
        area("793 794", "Meghalaya");
        area("795", "Manipur");
        area("796", "Mizoram");
        area("797 798", "Nagaland");
        area("799", "Tripura");
        area("80 81 82 83 84 85", "Bihar", "Jharkhand");

        String[] banks = {"SBIN=state bank of india|\\bsbi\\b", "HDFC=hdfc", "ICIC=icici", "UTIB=axis", "PUNB=punjab national|\\bpnb\\b", "BARB=bank of baroda|\\bbob\\b",
            "CNRB=canara", "UBIN=union bank", "BKID=bank of india(?<!state bank of india)(?<!union bank of india)(?<!central bank of india)|\\bboi\\b", "IDIB=indian bank",
            "IOBA=indian overseas|\\biob\\b", "CBIN=central bank", "KKBK=kotak", "YESB=yes bank", "INDB=indusind", "IDFB=idfc", "FDRL=federal", "SIBL=south indian",
            "KARB=karnataka bank", "KVBL=karur", "CIUB=city union", "TMBL=tamilnad mercantile|tamil nadu mercantile", "UCBA=\\buco\\b", "MAHB=bank of maharashtra",
            "PSIB=punjab (and|&) sind", "RATN=\\brbl\\b|ratnakar", "BDBL=bandhan", "AUBL=\\bau small|\\bau bank", "ESFB=equitas", "UJVN=ujjivan", "DCBL=\\bdcb\\b", "DBSS=\\bdbs\\b",
            "SCBL=standard chartered", "CITI=\\bciti\\b|citibank", "HSBC=hsbc|hongkong", "DEUT=deutsche", "JAKA=jammu|j ?& ?k", "DLXB=dhanlaxmi", "CSBK=\\bcsb\\b|catholic syrian", "SRCB=saraswat",
            "COSB=cosmos", "IPOS=india post", "AIRP=airtel", "IBKL=idbi",
            // The banks of the made-up vendors.
            "ZNDB=navdeep", "ZSTB=sahyog", "ZUSB=udaan", "SDBK=sample demo"};
        for (String b : banks) BANKS.put(b.substring(0, 4), Pattern.compile(b.substring(5), Pattern.CASE_INSENSITIVE));

        String words = "private limited partnership proprietor proprietorship company corporation enterprise enterprises industrial industries industry estate estates street road "
                + "avenue nagar colony sector building tower towers complex floor ground basement market bazaar chowk marg cross junction highway bypass phase layout extension plot "
                + "near opposite behind beside station railway airport hospital school college temple village taluka taluk tehsil district state national international central "
                + "commercial business centre center plaza garden gardens society apartment apartments residency chambers house warehouse godown factory workshop main east west north south "
                + "bank branch savings current account services service solutions technologies technology trading traders suppliers supplies manufacturing manufacturers engineering "
                + "construction electricals electronics textiles textile chemicals pharmaceuticals logistics transport packaging printing consulting consultants "
                + "january february march april august september october november december vendor supplier registered authorised authorized signatory director manager";
        for (String w : words.split(" ")) WORDS.add(w);
        STATE_NAMES.keySet().stream().filter(s -> s.length() > 4).forEach(s -> WORDS.addAll(List.of(s.split(" "))));
        CITIES.keySet().forEach(s -> WORDS.addAll(List.of(s.split(" "))));
    }

    private static void cities(String state, String names) {
        for (String c : names.split(", ")) CITIES.put(plain(c), state);
    }

    private static void area(String starts, String... states) {
        for (String s : starts.split(" ")) POSTAL_AREAS.put(s, Set.of(states));
    }

    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replace("&", " and ").replaceAll("[^\\p{L}\\p{M}]+", " ").strip();
    }

    /** "TN", "Tamilnadu" and "tamil nadu" are "Tamil Nadu". Null when it is not a state or is misspelt. */
    public static String state(String s) {
        if (s == null) return null;
        String p = plain(s);
        if (STATE_NAMES.containsKey(p)) return STATE_NAMES.get(p);
        String joined = p.replace(" ", "");
        for (Map.Entry<String, String> e : STATE_NAMES.entrySet()) if (e.getKey().length() > 4 && e.getKey().replace(" ", "").equals(joined)) return e.getValue();
        // "Maharashtra (27)" and "Kerala, India"
        String without = p.replaceAll("\\b(india|state|code)\\b", " ").replaceAll("\\s+", " ").strip();
        return without.equals(p) ? null : STATE_NAMES.get(without);
    }

    /** The state that a misspelt name most likely means, or null. */
    public static String stateNear(String s) {
        if (s == null || state(s) != null) return null;
        String p = plain(s);
        String best = null;
        int least = 3;
        for (String name : STATE_NAMES.keySet()) {
            if (name.length() < 5) continue;
            int d = Typos.distance(p, name);
            if (d < least && d <= (name.length() < 8 ? 1 : 2)) {
                least = d;
                best = STATE_NAMES.get(name);
            }
        }
        return best;
    }

    /** One spelling for each state, or the text itself. */
    static String stateOr(String s) {
        String known = state(s), near = known == null ? stateNear(s) : null;
        return known != null ? known : near != null ? near : s;
    }

    public static String stateOfCity(String city) {
        return city == null ? null : CITIES.get(plain(city));
    }

    /** The city in an address: a part between two commas that is nothing but the name of a city, the last one if there are several. */
    public static String cityIn(String address) {
        String found = null;
        for (String part : parts(address)) if (CITIES.containsKey(plain(part)) && !(state(part) != null && found != null)) found = part;
        return found;
    }

    /** True for "Pune, Maharashtra - 411001": a city and a state, but no street. */
    static boolean onlyPlaces(String address) {
        List<String> parts = parts(address);
        return !parts.isEmpty() && parts.stream().allMatch(s -> CITIES.containsKey(plain(s)) || state(s) != null || s.equalsIgnoreCase("india"));
    }

    /** The parts of an address without its numbers. */
    private static List<String> parts(String address) {
        List<String> out = new ArrayList<>();
        for (String part : address.split("[,\\n;]")) {
            String words = part.replaceAll("(?i)\\bpin\\b.*", "").replaceAll("[\\d\\-–.:]+", " ").strip();
            if (!words.isEmpty()) out.add(words);
        }
        return out;
    }

    private static final Pattern PIN_LABEL = Pattern.compile("(?i)\\b(?:pin(?:\\s*code)?|pincode|postal\\s*code|post\\s*code|zip)\\b\\s*[:.\\-–]?\\s*(\\d[\\d ]*)");
    private static final Pattern PIN_INSIDE = Pattern.compile("(?<![\\d/])([1-9]\\d{2} ?\\d{3})(?![\\d/])");
    private static final Pattern PIN_LAST = Pattern.compile("(?<=[\\p{L},\\s\\-–])(\\d{5}|\\d{7})\\s*\\.?$");

    /** The PIN code written in an address, also one with a digit too few or too many. Null when there is none. */
    public static String pinIn(String address) {
        if (address == null) return null;
        String s = address.replaceAll("(?i)[,\\s]*\\bindia\\b[\\s.]*$", "").strip();
        Matcher m = PIN_LABEL.matcher(s);
        if (m.find()) return m.group(1).replace(" ", "");
        String found = null;
        m = PIN_INSIDE.matcher(s);
        while (m.find()) found = m.group(1).replace(" ", "");
        if (found != null) return found;
        m = PIN_LAST.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    /** The states that a PIN code can belong to. Empty when that is not known. */
    public static Set<String> statesOfPin(String pin) {
        if (pin == null || !pin.matches("[1-9]\\d{5}")) return Set.of();
        Set<String> exact = POSTAL_AREAS.get(pin.substring(0, 3));
        return exact != null ? exact : POSTAL_AREAS.getOrDefault(pin.substring(0, 2), Set.of());
    }

    /** The first four letters of the bank with this name, or null when the name is not known. */
    static String bankLetters(String name) {
        for (Map.Entry<String, Pattern> b : BANKS.entrySet()) if (b.getValue().matcher(name).find()) return b.getKey();
        return null;
    }

    /** True or false for a bank we know, null for any other. */
    static Boolean isBank(String ifsc, String name) {
        Pattern p = BANKS.get(ifsc.substring(0, 4));
        return p == null ? null : p.matcher(name).find();
    }

    /** Misspelt words in a text and what they should be. Only words that are very close to a common one are found. */
    public static Map<String, String> misspelt(String text, boolean onlyLegalForm) {
        Map<String, String> out = new LinkedHashMap<>();
        if (text == null) return out;
        Set<String> known = onlyLegalForm ? Set.of("private", "limited", "partnership", "company", "corporation", "proprietor") : WORDS;
        for (String word : text.split("[^\\p{L}\\p{M}]+")) {
            String w = word.toLowerCase(Locale.ROOT);
            if (w.length() < 5 || WORDS.contains(w) || WORDS.contains(w + "s") || w.endsWith("s") && WORDS.contains(w.substring(0, w.length() - 1))) continue;
            for (String k : known) {
                if (k.length() < 6 || k.charAt(0) != w.charAt(0) || Typos.distance(w, k) != 1) continue;
                out.put(word, word.equals(word.toUpperCase(Locale.ROOT)) ? k.toUpperCase(Locale.ROOT) : Character.isUpperCase(word.charAt(0)) ? Character.toUpperCase(k.charAt(0)) + k.substring(1) : k);
                break;
            }
        }
        return out;
    }
}
