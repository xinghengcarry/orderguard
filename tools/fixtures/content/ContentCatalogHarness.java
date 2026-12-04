import com.immortaladdon.orderguard.content.*;
import java.util.*;
import java.util.function.Supplier;

/** Differential check against the original ContentOwners plus catalog invariants. */
public final class ContentCatalogHarness {
    private static int checks;
    public static void main(String[] args) {
        String[] professions = {null, "TAIJI", "STELLAR_AXIS", "LEIYU", "THUNDER_WALKER", "leiyu", "thunder_walker",
                "RADIANT", "INVENTOR", "DUELIST", "REDEEMER", "CRITICAL_WALKER", "SENIOR_ENGINEER", "MECHANICAL_PIONEER",
                "PLAGUE", "FANREN_CULTIVATOR", "mojian", "MOJIAN", "NEW_DLC", "", "taiji"};
        for (String profession : professions) {
            for (ContentCategory category : ContentCategory.values())
                same(() -> LegacyContentOwners.supported(profession, category), () -> ContentOwners.supported(profession, category),
                        "category policy " + profession + "/" + category);
            same(() -> LegacyContentOwners.supported(profession, null), () -> ContentOwners.supported(profession, null), "null category " + profession);
            same(() -> LegacyContentOwners.noWeapons(profession), () -> ContentOwners.noWeapons(profession), "no weapon " + profession);
        }
        String[] namespaces = {null, "radiant_cultivator", "inventor", "plague", "immortal_dlc", "immortal", "minecraft", "mojian", "LEIYU", ""};
        String[] paths = {null, "", "pioneer_part", "machina_part", "ultimate_reactor", "ultimate_reactor_extra", "tw_weapon", "stellar_weapon",
                "taiji_weapon", "core_weapon", "TW_weapon", "timeline_menu", "mojian_sword", "pioneer_machina_"};
        for (String namespace : namespaces) for (String path : paths)
            same(() -> LegacyContentOwners.professionOf(namespace, path), () -> ContentOwners.professionOf(namespace, path), "resource " + namespace + ":" + path);
        String[] callbacks = {null, "", "com.immortaldlc.fanren.FanrenTalent", "com.mydlc.SecondChance", "com.mydlc.Other",
                "com.immortaldlc.machina.PioneerDeathHook", "com.immortaldlc.machina.MachinaPioneerTalent", "com.immortaldlc.machina.MachineLearning",
                "com.immortaldlc.machina.PioneerWill", "com.immortaldlc.machina.MachinaTalents", "com.immortaldlc.machina.Other",
                "com.immortaldlc.machina.", "com.immortaldlc.machinaX.PioneerTalent", "com.immortaladdon.mojian.InkTalents", "SecondChance"};
        for (String name : callbacks) {
            same(() -> LegacyContentOwners.callbackOwner(name), () -> ContentOwners.callbackOwner(name), "callback " + name);
            same(() -> LegacyContentOwners.talentCallback(name), () -> ContentOwners.talentCallback(name), "talent marker " + name);
        }
        check(Arrays.equals(Arrays.stream(ContentCategory.values()).map(Enum::name).toArray(String[]::new), new String[]{"ALL", "TALENT", "EVENT", "WEAPON"}), "wire enum order stable");
        check(Arrays.equals(Arrays.stream(ContentCategory.values()).mapToInt(category -> category.mask).toArray(), new int[]{7, 1, 2, 4}), "category masks stable");
        check(ContentCapabilityCatalog.all().size() == 13, "exact declared identities");
        check(ContentCapabilityCatalog.all().values().stream().filter(cap -> cap.categories().contains(ContentCategory.EVENT)).count() == 12, "twelve event declarations");
        check(ContentCapabilityCatalog.all().values().stream().filter(cap -> cap.categories().contains(ContentCategory.WEAPON)).count() == 8, "eight weapon declarations");
        check(ContentCapabilityCatalog.all().values().stream().filter(ContentCapabilityCatalog.Capability::noIndependentWeapon).count() == 4, "four weapon exclusions");
        check(ContentCapabilityCatalog.find("TAIJI").shelved(), "taiji compatibility remains shelved");
        check(ContentCapabilityCatalog.find("THUNDER_WALKER") == ContentCapabilityCatalog.find("LEIYU"), "alias resolves at identity boundary");
        check(ContentCapabilityCatalog.find("mojian").categories().equals(Set.of(ContentCategory.ALL, ContentCategory.TALENT)), "mojian no event or weapon expansion");
        check(ContentCapabilityCatalog.find("UNKNOWN") == null && ContentOwners.professionOf("mojian", "ink_sword") == null, "unknown resource ownership not guessed");
        immutable(() -> ContentCapabilityCatalog.all().clear());
        immutable(() -> ContentCapabilityCatalog.find("LEIYU").aliases().add("OTHER"));
        immutable(() -> ContentCapabilityCatalog.find("LEIYU").categories().clear());
        immutable(() -> ContentCapabilityCatalog.find("LEIYU").adapterIds().clear());
        for (var capability : ContentCapabilityCatalog.all().values()) {
            System.out.println("CAPABILITY|" + capability.id() + "|"
                    + String.join(",", capability.categories().stream().map(Enum::name).sorted().toList()) + "|"
                    + String.join(",", capability.adapterIds().stream().sorted().toList()) + "|" + capability.shelved());
        }
        System.out.println("CONTENT CATALOG PASS (" + checks + " checks)");
    }
    private static void same(Supplier<Object> old, Supplier<Object> next, String name) {
        check(Objects.equals(outcome(old), outcome(next)), name);
    }
    private static Object outcome(Supplier<Object> call) {
        try { return call.get(); } catch (RuntimeException failure) { return failure.getClass(); }
    }
    private static void immutable(Runnable action) {
        try { action.run(); throw new AssertionError("mutable catalog"); } catch (UnsupportedOperationException expected) { checks++; }
    }
    private static void check(boolean condition, String name) {
        checks++; if (!condition) throw new AssertionError(name);
    }
}
