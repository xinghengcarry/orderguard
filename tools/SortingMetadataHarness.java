import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.*;
import java.util.*;

/** No Forge, core JAR, classpath stubs or mutable game objects. */
public final class SortingMetadataHarness {
    private static int checks;
    public static void main(String[] args) {
        Object raw = new Object();
        Entry legacy = new Entry("OLD", "content", raw, 7, 9);
        check(legacy.metadata.kind() == Entry.Kind.OTHER && legacy.title().equals("OLD"), "legacy constructor is neutral");
        check(legacy.element == raw && legacy.index == 7 && legacy.ordinal == 9, "raw object and indices retained");
        List<Entry> professions = List.of(profession("NONE", "None", 0), profession("ALPHA", "Alpha", 1), profession("ZULU", "Zulu", 2));
        List<Entry> talents = List.of(talent("CORE", "Core", "NONE", false, 0, 0),
                talent("a_zulu", "Zulu", "ZULU", false, 1, 1), talent("z_alpha", "Alpha", "ALPHA", false, 1, 2),
                talent("zz_team", "Team", "ALPHA", true, 5, 3), talent("aa_rare", "Rare", "ALPHA", false, 4, 4),
                talent("general", "General", "NONE", false, 3, 5), talent("no_theme", "Other", "", false, 2, 6));
        Map<String, Snapshot> snapshots = new LinkedHashMap<>();
        snapshots.put("profession", snapshot(professions)); snapshots.put("talent", snapshot(talents));
        Map<String, List<String>> baselines = Map.of("profession", List.of("NONE"), "talent", List.of("CORE"));
        List<DlcGroup> catalog = DlcCatalog.from(snapshots, baselines.get("profession"), baselines.get("talent"));
        Map<String, DlcGroup> groups = new HashMap<>(); catalog.forEach(group -> groups.put(group.id(), group));
        check(groups.get("ALPHA").talents().equals(List.of("z_alpha", "zz_team", "aa_rare")), "theme metadata associates crossed ids");
        check(groups.get("_OTHER_TALENTS").talents().equals(List.of("general", "no_theme")), "core theme and absent theme use other group");
        check(LayoutOrdering.semanticPins(snapshot(talents), List.of("CORE")).equals(List.of("zz_team", "a_zulu", "z_alpha", "no_theme", "general", "aa_rare")), "semantic team rarity id order");
        check(LayoutOrdering.semanticPins(snapshot(List.of(legacy)), List.of()).isEmpty(), "untyped fake entries are not guessed as talents");
        List<String> menu = new ArrayList<>(List.of("ALPHA", "ZULU"));
        List<String> mutablePins = new ArrayList<>(List.of("ignored"));
        Map<String, List<String>> inputPins = new LinkedHashMap<>(); inputPins.put("talent", mutablePins);
        LayoutOrdering.Options options = new LayoutOrdering.Options(true, true, true, false, menu, inputPins);
        menu.clear(); mutablePins.clear(); inputPins.clear();
        check(options.dlcOrder().equals(List.of("ALPHA", "ZULU")) && options.pins().get("talent").equals(List.of("ignored")), "options deeply copy config values");
        rejects(() -> options.pins().clear(), "options map immutable");
        rejects(() -> options.pins().get("talent").clear(), "options nested list immutable");
        LayoutOrdering.Rules rules = LayoutOrdering.resolve(options, snapshots, baselines);
        check(rules.lockCore(), "menu always locks core segment");
        check(rules.pinsOf("talent").equals(List.of("zz_team", "z_alpha", "aa_rare", "a_zulu", "no_theme", "general")), "menu grouping precedes semantic sort");
        int[] validations = {0};
        LayoutPreview preview = LayoutPreview.query(rules, snapshots, baselines, (id, ordered) -> {
            validations[0]++;
            if (id.equals("profession") && !ordered.get(0).key.equals("NONE")) throw new IllegalStateException("NONE");
        });
        check(validations[0] == 2, "preview validates both table plans through adapter callback");
        check(preview.rules() == rules, "preview retains the exact resolved immutable rules");
        for (String id : List.of("profession", "talent")) {
            Plan actual = rules.plan(id, snapshots.get(id), baselines.get(id));
            check(preview.table(id).keys().equals(actual.keys), "preview equals actual plan: " + id);
            for (LayoutPreview.Row row : preview.table(id).rows()) {
                check(actual.keys.get(row.after()).equals(row.key()), "preview numeric target matches identity");
                check(snapshots.get(id).entries.get(row.before()).key.equals(row.key()), "preview numeric source matches identity");
            }
            check(Fingerprint.contentHash(snapshots.get(id).entries).equals(Fingerprint.contentHash(actual.ordered)), "metadata changes no content signature");
        }
        check(preview.table("talent").rows().stream().filter(row -> row.key().equals("no_theme")).findFirst().orElseThrow().owner().equals("_OTHER_TALENTS"), "preview owner uses same metadata grouping");
        rejects(() -> preview.tables().clear(), "preview tables immutable");
        rejects(() -> preview.table("talent").rows().clear(), "preview rows immutable");
        rejects(() -> preview.table("talent").keys().clear(), "preview sequences immutable");
        snapshots.clear();
        check(preview.table("talent").keys().size() == talents.size(), "preview detached from input map");
        DlcOrder.PreferenceUpdate reset = DlcOrder.preferences(Map.of("talent", List.of("old"), "tags", List.of("keep")), catalog, List.of("ABSENT"), true);
        check(reset.dlcOrder().isEmpty() && reset.pins().get("talent").isEmpty() && reset.pins().get("tags").equals(List.of("keep")), "pure reset preserves unrelated preferences");
        check(DlcOrder.preferences(Map.of(), catalog, List.of("ABSENT"), false).dlcOrder().contains("ABSENT"), "pure save preserves absent DLC");
        Map<String, Snapshot> invalid = Map.of("profession", snapshot(List.of(profession("NONE", "N", 0), profession("DUP", "A", 1), profession("DUP", "B", 2))), "talent", snapshot(talents));
        try {
            LayoutPreview.query(new LayoutOrdering.Rules(true, Map.of()), invalid, baselines, (id, list) -> {});
            throw new AssertionError("duplicate accepted");
        } catch (IllegalStateException expected) { checks++; }
        try {
            DlcCatalog.from(Map.of("profession", snapshot(List.of(profession("NONE", "N", 0), legacy)), "talent", snapshot(talents)),
                    baselines.get("profession"), baselines.get("talent"));
            throw new AssertionError("missing metadata guessed as a profession");
        } catch (IllegalStateException expected) { checks++; }
        System.out.println("SORTING METADATA PASS (" + checks + " checks)");
    }
    private static Entry profession(String id, String title, int index) {
        return new Entry(id, id, new Object(), index, index, Entry.SortMetadata.profession(title));
    }
    private static Entry talent(String id, String title, String theme, boolean team, int rarity, int index) {
        return new Entry(id, id, new Object(), index, index, Entry.SortMetadata.talent(title, theme, team, rarity));
    }
    private static Snapshot snapshot(List<Entry> entries) { return new Snapshot(entries, entries.size(), List.of(), List.of()); }
    private static void check(boolean value, String name) { checks++; if (!value) throw new AssertionError(name); }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (UnsupportedOperationException expected) { checks++; return; }
        throw new AssertionError(name);
    }
}
