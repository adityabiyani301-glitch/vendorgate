package com.vendorgate.rules;

import static com.vendorgate.model.Model.DocType.BANK_PROOF;
import static com.vendorgate.model.Model.DocType.OTHER;
import static com.vendorgate.model.Model.DocType.REGISTRATION_FORM;

import com.vendorgate.model.Model.DocRead;
import com.vendorgate.model.Model.DocType;
import com.vendorgate.model.Model.ReadResult;
import com.vendorgate.rules.Names.Match;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Finds out which files belong to the same vendor. A registration form stands for a vendor. Papers without a form go to
 * the form with the same PAN, tax number, account or name, and otherwise to the only form in their folder.
 */
public final class Sorter {
    /** More files than this in one folder are hardly the papers of one vendor. */
    private static final int ONE_VENDORS_FOLDER = 8;

    /**
     * @param folder inside the chosen folder, "" for the chosen folder itself, null for files that were chosen one by one
     * @param pages  of the file, or 0. Nothing else is known about a file that nobody could read
     */
    public record Item(String folder, List<DocRead> docs, int pages) {
        public Item(String folder, List<DocRead> docs) {
            this(folder, docs, 0);
        }

        boolean hasForm() {
            return docs.stream().anyMatch(d -> d.type() == REGISTRATION_FORM);
        }

        boolean onlyLetter() {
            return docs.stream().filter(d -> d.type() == REGISTRATION_FORM).allMatch(DocRead::standsIn);
        }
    }

    private static final class Vendor {
        final List<Integer> files = new ArrayList<>();
        final List<DocRead> docs = new ArrayList<>();
        final String folder;

        Vendor(String folder) {
            this.folder = folder;
        }

        Vendor add(int file, Item item) {
            files.add(file);
            docs.addAll(item.docs());
            return this;
        }

        List<DocRead> forms() {
            return docs.stream().filter(d -> d.type() == REGISTRATION_FORM).toList();
        }

        /** The kinds of document that this vendor still has to send. */
        List<DocType> open() {
            Packet p = new Packet(new ReadResult(docs, List.of(), List.of(), List.of(), ""), Map.of());
            return RuleEngine.documentsFor(p).stream().filter(t -> !p.has(t)).toList();
        }
    }

    private Sorter() {}

    /**
     * @param oneVendor the person said that everything is one vendor. That is believed unless there are forms of different
     *                  businesses. Otherwise every file with a form is a submission of its own, also a second one of the
     *                  same business, because the rules have to see both.
     * @return the numbers of the files that belong together, first the vendors with a form
     */
    public static List<List<Integer>> vendors(List<Item> files, boolean oneVendor) {
        List<Vendor> vendors = new ArrayList<>();
        List<Integer> rest = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            Item f = files.get(i);
            // A letter only counts as a form when there is no real one of the same business.
            if (!f.hasForm() || f.onlyLetter() && files.stream().anyMatch(o -> o.hasForm() && !o.onlyLetter() && Identity.of(f.docs()).fit(Identity.of(o.docs())) > 0)) {
                rest.add(i);
                continue;
            }
            Vendor known = !oneVendor ? null : vendors.stream()
                    .filter(v -> v.forms().stream().anyMatch(a -> f.docs().stream().anyMatch(b -> b.type() == REGISTRATION_FORM && sameBusiness(a, b)))).findFirst().orElse(null);
            if (known != null) known.add(i, f);
            else vendors.add(new Vendor(f.folder()).add(i, f));
        }
        if (oneVendor && vendors.size() <= 1) return List.of(IntStream.range(0, files.size()).boxed().toList());

        rest.removeIf(i -> join(vendors, i, files.get(i)));
        // A paper that names nobody, or somebody else, still belongs to the only form beside it that is waiting for one.
        rest.removeIf(i -> {
            Item f = files.get(i);
            List<Vendor> beside = vendors.stream().filter(v -> oneVendor ? !v.open().isEmpty() : f.folder() != null && f.folder().equals(v.folder)).toList();
            if (beside.size() != 1 || beside.getFirst().open().isEmpty() || f.docs().size() > 2) return false;
            beside.getFirst().add(i, f);
            return true;
        });

        List<Vendor> formless = new ArrayList<>();
        for (int i : rest) {
            Item f = files.get(i);
            List<Vendor> near = formless.stream().filter(v -> Objects.equals(v.folder, f.folder())).toList();
            if (!join(near, i, f)) formless.add(new Vendor(f.folder()).add(i, f));
        }
        for (String folder : formless.stream().map(v -> v.folder).filter(n -> n != null && !n.isEmpty()).distinct().toList()) {
            if (vendors.stream().anyMatch(v -> folder.equals(v.folder))) continue;
            List<Vendor> here = formless.stream().filter(v -> folder.equals(v.folder)).toList();
            // Without AI only the pages can be counted. If all files are thick, each holds the whole papers of a vendor. Single papers have some of one page among them.
            if (here.stream().flatMap(v -> v.files.stream()).map(files::get).allMatch(f -> f.docs().isEmpty() && f.pages() > 2)) continue;
            boolean one = here.stream().filter(v -> !Identity.of(v.docs).isEmpty()).count() <= 1 && here.stream().mapToInt(v -> v.files.size()).sum() <= ONE_VENDORS_FOLDER
                    && here.stream().allMatch(v -> v.files.stream().allMatch(i -> files.get(i).docs().size() <= 2));
            if (!one) continue;
            here.stream().skip(1).forEach(v -> v.files.forEach(i -> here.getFirst().add(i, files.get(i))));
            formless.removeAll(here.subList(1, here.size()));
        }
        vendors.addAll(formless);
        return vendors.stream().map(v -> v.files.stream().sorted().toList()).toList();
    }

    /** The forms of each business, so more than one entry means that different vendors are mixed up. */
    public static List<List<DocRead>> businesses(List<DocRead> docs) {
        List<List<DocRead>> out = new ArrayList<>();
        for (DocRead d : docs) {
            if (d.type() != REGISTRATION_FORM || "unreadable".equals(d.legibility())) continue;
            List<DocRead> known = out.stream().filter(b -> b.stream().anyMatch(o -> sameBusiness(o, d))).findFirst().orElse(null);
            if (known != null) known.add(d);
            else out.add(new ArrayList<>(List.of(d)));
        }
        return out;
    }

    /** Two forms are from different businesses only when something on them says so. */
    private static boolean sameBusiness(DocRead a, DocRead b) {
        Identity x = Identity.of(List.of(a)), y = Identity.of(List.of(b));
        if (x.sharesId(y)) return true;
        String one = a.get("legalName"), other = b.get("legalName");
        Match names = one == null || other == null ? null : Names.compare(one, other);
        if (names == Match.SAME || names == Match.CLOSE) return true;
        return names != Match.DIFFERENT && (x.ids().isEmpty() || y.ids().isEmpty());
    }

    /** Adds the file to the vendor it fits best. */
    private static boolean join(List<Vendor> vendors, int file, Item item) {
        Identity mine = Identity.of(item.docs());
        Vendor best = null;
        int most = 0;
        for (Vendor v : vendors) {
            int fit = mine.fit(Identity.of(v.docs));
            if (fit == 0) continue;
            if (item.folder() != null && item.folder().equals(v.folder)) fit += 3;
            if (item.docs().stream().map(DocRead::type).anyMatch(v.open()::contains)) fit++;
            if (fit > most) {
                most = fit;
                best = v;
            }
        }
        if (best == null) return false;
        best.add(file, item);
        return true;
    }

    /** Whose a paper is, as far as it says so. */
    private record Identity(Set<String> ids, Set<String> accounts, List<String> names) {
        static Identity of(List<DocRead> docs) {
            Set<String> ids = new LinkedHashSet<>(), accounts = new LinkedHashSet<>(), names = new LinkedHashSet<>();
            for (DocRead d : docs) {
                if ("unreadable".equals(d.legibility())) continue;
                String gstin = plain(d.get("gstin"));
                // A bank letter can also show the tax number of the bank.
                if (d.type() != BANK_PROOF) add(ids, plain(d.get("taxNumber")));
                add(ids, plain(d.get("pan")));
                if (gstin.length() == 15) add(ids, gstin.substring(2, 12));
                add(accounts, plain(d.get("accountNumber")));
                for (String f : List.of("legalName", "tradeName", "accountHolder")) if (d.get(f) != null && d.type() != OTHER) names.add(d.get(f));
                if (d.type() == OTHER && d.get("legalName") != null) names.add(d.get("legalName"));
            }
            return new Identity(ids, accounts, List.copyOf(names));
        }

        private static void add(Set<String> to, String v) {
            if (v.length() >= 6) to.add(v);
        }

        private static String plain(String v) {
            return v == null ? "" : v.toUpperCase().replaceAll("[^\\p{L}\\p{N}]", "");
        }

        boolean isEmpty() {
            return ids.isEmpty() && accounts.isEmpty() && names.isEmpty();
        }

        /** A tax number may stand with and without the country in front. */
        boolean sharesId(Identity o) {
            return ids.stream().anyMatch(a -> o.ids.stream().anyMatch(b -> a.equals(b) || Math.min(a.length(), b.length()) >= 8 && (a.endsWith(b) || b.endsWith(a))));
        }

        /** 0 when nothing says that both belong together. */
        int fit(Identity o) {
            int n = 0;
            if (sharesId(o)) n += 8;
            if (accounts.stream().anyMatch(o.accounts::contains)) n += 4;
            List<Match> matches = names.stream().flatMap(a -> o.names.stream().map(b -> Names.compare(a, b))).toList();
            boolean otherNumber = !ids.isEmpty() && !o.ids.isEmpty() && !sharesId(o);
            if (matches.contains(Match.SAME)) n += 4;
            else if (matches.contains(Match.CLOSE) && !otherNumber) n += 2;
            return n;
        }
    }
}
