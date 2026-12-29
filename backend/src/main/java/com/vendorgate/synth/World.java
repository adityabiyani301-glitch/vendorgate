package com.vendorgate.synth;

import com.vendorgate.model.Model.BankRecord;
import com.vendorgate.model.Model.Blocked;
import com.vendorgate.model.Model.TaxRecord;
import com.vendorgate.model.Model.Vendor;
import com.vendorgate.rules.TaxIds;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The made-up world the demo runs in. Everything is invented and always generated the same way:
 * PANs start with "ZZ", banks do not exist, emails end in ".example" and phones start with 00000,
 * so nothing can point to a real person or company.
 */
public final class World {
    private World() {}

    public static final int EXISTING = 60;
    public static final int VARIANTS = 15;

    private static final String[] FIRST = {"Zyvora", "Nimbrix", "Tarkosh", "Velmira", "Kavyon", "Ombrette", "Plinthar",
        "Quorila", "Rudrexa", "Sutravon", "Trivanta", "Ujvalix", "Vistarq", "Wendrio", "Yamniq", "Aarkova", "Brindex",
        "Chandrix", "Dhruvona", "Elovate", "Fennigra", "Girivent", "Hastrova", "Indravex", "Jalvora", "Kiranext",
        "Lohavyn", "Mitravo", "Navyntra", "Orbishka"};
    private static final String[] LAST = {"Fabrications", "Logistics", "Office Supplies", "Packaging", "Textiles",
        "Software", "Facility Services", "Catering", "Print Works", "Electricals", "Chemicals", "Interiors", "Tools",
        "Agro Foods", "Consulting", "Security Services", "Furniture", "Laboratories", "Travels", "Media"};
    /** For the businesses that are in none of our records, 630 to 689, and for those that are compared with the fraud list, 690 to 749. */
    private static final String[] NEW_LAST = {"Ceramics", "Instruments", "Hardware", "Stationery"};
    private static final String[] GIVEN = {"Asha", "Bhavin", "Chitra", "Devraj", "Esha", "Farhan", "Gauri", "Harish",
        "Ishita", "Jatin", "Kavita", "Lokesh", "Meera", "Naveen", "Ojas", "Pallavi", "Qasim", "Rekha", "Sameer",
        "Tanvi", "Uday", "Varsha", "Waman", "Yamini", "Zubin", "Anil", "Bela", "Chetan", "Divya", "Ekta"};
    private static final String[] SURNAME = {"Testwala", "Demokar", "Sampleja", "Namunekar", "Mockery", "Trialkar",
        "Dummani", "Protokar", "Exampuri", "Fictori"};
    private static final String[][] PLACES = {{"27", "Pune"}, {"29", "Bengaluru"}, {"07", "New Delhi"}, {"33", "Chennai"},
        {"24", "Ahmedabad"}, {"36", "Hyderabad"}, {"19", "Kolkata"}, {"08", "Jaipur"}, {"32", "Kochi"}, {"09", "Noida"}};
    private static final String[][] BANKS = {{"Navdeep Demo Bank", "ZNDB"}, {"Sahyog Test Bank", "ZSTB"},
        {"Udaan Sample Bank", "ZUSB"}};

    /** A vendor already in our records. */
    public static Vendor existing(int i) {
        return business(i, "V-" + (1001 + i));
    }

    /** A business we have never dealt with. Each scenario gets its own, so test runs never collide. */
    public static Vendor fresh(Scenario s, int variant) {
        return business(EXISTING + s.ordinal() * VARIANTS + Math.floorMod(variant, VARIANTS), null);
    }

    static Vendor business(int n, String code) {
        // The first 600 use up every pair of names.
        String brand = FIRST[n % FIRST.length] + " " + (n < 600 ? LAST[(n / FIRST.length + n) % LAST.length] : n < 630 ? "Exports" : NEW_LAST[(n - 630) / FIRST.length]);
        String type, legal, trade;
        char letter;
        switch (n % 5) {
            case 0, 1 -> { type = "Private Limited"; letter = 'C'; legal = brand + " Private Limited"; }
            case 2 -> { type = "LLP / Partnership"; letter = 'F'; legal = brand + " LLP"; }
            case 3 -> {
                type = "Sole Proprietor";
                letter = 'P';
                legal = GIVEN[n % GIVEN.length] + " " + SURNAME[(n / GIVEN.length) % SURNAME.length];
            }
            default -> { type = "Public Limited"; letter = 'C'; legal = brand + " Limited"; }
        }
        boolean needsTradeName = (n - EXISTING) / VARIANTS == Scenario.TRADE_NAME_ACCOUNT.ordinal() && n >= EXISTING;
        trade = letter == 'P' || n % 4 == 0 || needsTradeName ? brand : null;
        char initial = letter == 'P' ? legal.charAt(legal.indexOf(' ') + 1) : legal.charAt(0);
        String pan = "ZZ" + (char) ('A' + n % 26) + letter + initial + (1000 + n) + (char) ('A' + (n * 7) % 26);
        String[] place = PLACES[n % PLACES.length];
        String[] bank = BANKS[n % BANKS.length];
        String slug = brand.toLowerCase(Locale.ROOT).replace(" ", "");
        return Vendor.indian(null, code, legal, trade, type, pan, gstin(place[0], pan), TaxIds.STATES.get(place[0]),
                (n + 11) + ", Sample Industrial Estate, " + place[1],
                GIVEN[(n * 7 + 3) % GIVEN.length] + " " + SURNAME[(n * 3 + 1) % SURNAME.length],
                "accounts@" + slug + ".example", "+91 00000 " + (10000 + n),
                bank[0], legal, account(n), bank[1] + "0" + String.format("%06d", 100 + n % 40));
    }

    static String account(int n) {
        return "9900" + String.format("%08d", 10_000_019L + n * 7_919L);
    }

    static String gstin(String state, String pan) {
        String first14 = state + pan + "1Z";
        return first14 + TaxIds.checkChar(first14);
    }

    /** Made-up vendors from other people's test files, so those files have something to be compared with. */
    private static final List<Vendor> GUESTS = List.of(
            Vendor.indian(null, "R-0001", "Nilgiri Office Supplies Private Limited", null, "Private Limited", "XXXCN0101A", "33XXXCN0101A1Z5",
                    "Tamil Nadu", "14 Sample Street, Coimbatore", "Asha Raman", "accounts@nilgiri.example.com", "+91 00000 00001",
                    "Sample Demo Bank", "Nilgiri Office Supplies Private Limited", "900010001111", "SDBK0001234"),
            Vendor.indian(null, "R-0002", "Kaveri Textiles Private Limited", null, "Private Limited", "XXXCK0404D", "33XXXCK0404D1ZW",
                    "Tamil Nadu", "51 Sample Mill Road, Erode, Tamil Nadu, 638001", "Karthik Velu", "accounts@kaveri.example.com",
                    "+91 00000 00004", "Sample Demo Bank", "Kaveri Textiles Private Limited", "90001000444", "SDBK0001234"));

    /** The original details of every business that is not onboarded yet. */
    public static List<Vendor> applicants() {
        List<Vendor> all = new ArrayList<>(GUESTS);
        for (Scenario s : Scenario.values()) {
            for (int i = 0; i < VARIANTS; i++) {
                Vendor v = fresh(s, i);
                all.add(s == Scenario.TRADE_NAME_ACCOUNT ? with(v, "accountHolder", tradingName(v)) : v);
            }
        }
        all.addAll(TestPack.originals());
        List<Vendor> numbered = new ArrayList<>();
        for (Vendor v : all) numbered.add(with(v, "vendorCode", "R-" + String.format("%04d", numbered.size() + 1)));
        return numbered;
    }

    /** The PAN of every business whose signature and stamp we hold. We have never seen those of the guests. */
    public static List<String> signatories() {
        List<Vendor> all = new ArrayList<>(vendors());
        all.addAll(applicants());
        return all.stream().filter(v -> GUESTS.stream().noneMatch(g -> g.pan().equals(v.pan()))).map(Vendor::pan).distinct().toList();
    }

    /** What a file from this vendor is called: its own name, and nothing about what is in the file. */
    static String fileName(Vendor v) {
        String name = v.tradeName() != null ? v.tradeName() : v.legalName().replaceFirst(" (Private Limited|LLP|Limited)$", "");
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "") + ".pdf";
    }

    /** The same business with one detail changed. */
    static Vendor with(Vendor v, String field, String value) {
        return Vendor.indian(v.id(), pick(field, "vendorCode", value, v.vendorCode()), pick(field, "legalName", value, v.legalName()),
                pick(field, "tradeName", value, v.tradeName()), pick(field, "entityType", value, v.entityType()),
                pick(field, "pan", value, v.pan()), pick(field, "gstin", value, v.gstin()), pick(field, "state", value, v.state()),
                pick(field, "address", value, v.address()), pick(field, "contactName", value, v.contactName()),
                pick(field, "email", value, v.email()), pick(field, "phone", value, v.phone()), pick(field, "bankName", value, v.bankName()),
                pick(field, "accountHolder", value, v.accountHolder()), pick(field, "accountNumber", value, v.accountNumber()),
                pick(field, "ifsc", value, v.ifsc()));
    }

    private static String pick(String field, String name, String changed, String old) {
        return field.equals(name) ? changed : old;
    }

    // ------------------------------------------------- made-up outside records

    public static List<Vendor> vendors() {
        List<Vendor> all = new ArrayList<>();
        for (int i = 0; i < EXISTING; i++) all.add(existing(i));
        return all;
    }

    public static List<TaxRecord> taxRegistry() {
        List<TaxRecord> all = new ArrayList<>();
        for (Vendor v : vendors()) all.add(tax(v, "ACTIVE"));
        for (Scenario s : Scenario.values()) {
            for (int i = 0; i < VARIANTS; i++) {
                all.add(tax(fresh(s, i), s == Scenario.GST_CANCELLED ? "CANCELLED" : "ACTIVE"));
            }
        }
        GUESTS.forEach(v -> all.add(tax(v, "ACTIVE")));
        all.addAll(TestPack.taxRecords());
        return all;
    }

    static TaxRecord tax(Vendor v, String status) {
        return new TaxRecord(v.gstin(), v.pan(), v.legalName(), v.tradeName(), v.state(), status);
    }

    public static List<BankRecord> bankRegistry() {
        List<BankRecord> all = new ArrayList<>();
        for (int i = 0; i < EXISTING; i++) {
            Vendor v = existing(i);
            all.add(new BankRecord(v.ifsc(), v.accountNumber(), v.accountHolder(), v.bankName()));
            // The new account in a bank-change request does exist and is in the vendor's name on paper.
            all.add(new BankRecord(v.ifsc(), changedAccount(v), v.accountHolder(), v.bankName()));
        }
        for (Scenario s : Scenario.values()) {
            for (int i = 0; i < VARIANTS; i++) {
                Vendor v = fresh(s, i);
                String holder = switch (s) {
                    case TRADE_NAME_ACCOUNT -> tradingName(v);
                    case ACCOUNT_OTHER_BUSINESS -> "Kestrel Demo Holdings " + (i + 1) + " LLP";
                    default -> v.legalName();
                };
                all.add(new BankRecord(v.ifsc(), v.accountNumber(), holder, v.bankName()));
            }
        }
        GUESTS.forEach(v -> all.add(new BankRecord(v.ifsc(), v.accountNumber(), v.accountHolder(), v.bankName())));
        all.addAll(TestPack.bankRecords());
        return all;
    }

    /** Proprietors trade under a business name. For others, the trading name is the registered brand. */
    static String tradingName(Vendor v) {
        return v.tradeName() != null ? v.tradeName() : v.legalName();
    }

    public static String changedAccount(Vendor v) {
        return "8800" + (Long.parseLong(v.accountNumber().substring(4)) + 52_346_781L);
    }

    public static List<Blocked> blocklist() {
        List<Blocked> all = new ArrayList<>();
        for (int i = 0; i < VARIANTS; i++) {
            all.add(new Blocked("ACCOUNT", fresh(Scenario.BLOCKED_ACCOUNT, i).accountNumber(),
                    "Used by a vendor removed for false invoices (demo case " + (i + 1) + ")."));
        }
        all.add(new Blocked("PAN", "ZZXCB9999Q", "Removed for false invoices (demo case)."));
        all.addAll(TestPack.blocked());
        return all;
    }
}
