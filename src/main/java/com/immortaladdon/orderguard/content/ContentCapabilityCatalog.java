package com.immortaladdon.orderguard.content;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Static content policy only; Mixin configuration and validation evidence remain outside this catalog. */
public final class ContentCapabilityCatalog {
    public record Capability(String id, String displayName, List<String> aliases,
                             Set<ContentCategory> categories, boolean noIndependentWeapon,
                             boolean shelved, Set<String> adapterIds) {
        public Capability {
            Objects.requireNonNull(id);
            Objects.requireNonNull(displayName);
            aliases = List.copyOf(aliases);
            categories = Set.copyOf(categories);
            adapterIds = Set.copyOf(adapterIds);
        }
    }

    private enum Match { NAMESPACE, PREFIX, EXACT }
    private record ResourceRule(String namespace, Match match, String token, String profession) {
        boolean matches(String candidateNamespace, String path) {
            if (!namespace.equals(candidateNamespace)) return false;
            return switch (match) {
                case NAMESPACE -> true;
                case PREFIX -> path.startsWith(token);
                case EXACT -> path.equals(token);
            };
        }
    }
    private record CallbackRule(String packagePrefix, String localPrefix, String profession) {
        boolean matches(String className) {
            return className.startsWith(packagePrefix)
                    && className.substring(packagePrefix.length()).startsWith(localPrefix);
        }
    }

    private static final Set<ContentCategory> EVENTS_AND_WEAPONS = Set.of(
            ContentCategory.ALL, ContentCategory.TALENT, ContentCategory.EVENT, ContentCategory.WEAPON);
    private static final Set<ContentCategory> EVENTS = Set.of(
            ContentCategory.ALL, ContentCategory.TALENT, ContentCategory.EVENT);
    private static final Set<ContentCategory> GENERIC = Set.of(ContentCategory.ALL, ContentCategory.TALENT);
    private static final Map<String, Capability> CAPABILITIES = capabilities();

    // Rule order preserves the existing split of the shared mechanical namespace and callback package.
    private static final List<ResourceRule> RESOURCES = List.of(
            new ResourceRule("radiant_cultivator", Match.NAMESPACE, "", "RADIANT"),
            new ResourceRule("inventor", Match.NAMESPACE, "", "INVENTOR"),
            new ResourceRule("plague", Match.NAMESPACE, "", "PLAGUE"),
            new ResourceRule("immortal_dlc", Match.PREFIX, "pioneer_", "MECHANICAL_PIONEER"),
            new ResourceRule("immortal_dlc", Match.PREFIX, "machina_", "SENIOR_ENGINEER"),
            new ResourceRule("immortal_dlc", Match.EXACT, "ultimate_reactor", "SENIOR_ENGINEER"),
            new ResourceRule("immortal", Match.PREFIX, "tw_", "LEIYU"),
            new ResourceRule("immortal", Match.PREFIX, "stellar_", "STELLAR_AXIS"),
            new ResourceRule("immortal", Match.PREFIX, "taiji_", "TAIJI"));
    private static final List<CallbackRule> CALLBACKS = List.of(
            new CallbackRule("com.immortaldlc.fanren.", "", "FANREN_CULTIVATOR"),
            new CallbackRule("com.mydlc.", "", "CRITICAL_WALKER"),
            new CallbackRule("com.immortaldlc.machina.", "Pioneer", "MECHANICAL_PIONEER"),
            new CallbackRule("com.immortaldlc.machina.", "MachinaPioneer", "MECHANICAL_PIONEER"),
            new CallbackRule("com.immortaldlc.machina.", "MachineLearning", "MECHANICAL_PIONEER"),
            new CallbackRule("com.immortaldlc.machina.", "", "SENIOR_ENGINEER"));
    private static final List<String> TALENT_CALLBACK_MARKERS = List.of(
            "Talent", "PioneerWill", "MachineLearning", "SecondChance");

    private ContentCapabilityCatalog() { }

    public static Map<String, Capability> all() { return CAPABILITIES; }
    /** Historical aliases are normalized only at identity boundaries; unknown names remain untouched. */
    public static String canonical(String profession) {
        if (profession == null) return null;
        for (Capability capability : CAPABILITIES.values()) {
            if (capability.aliases().isEmpty()) continue;
            if (capability.id().equalsIgnoreCase(profession)) return capability.id();
            for (String alias : capability.aliases()) if (alias.equalsIgnoreCase(profession)) return capability.id();
        }
        return profession;
    }
    public static Capability find(String profession) {
        return CAPABILITIES.get(canonical(profession));
    }

    /** ALL/TALENT remain generic request capabilities; actual loaded identity and DCR validation are separate. */
    public static boolean supported(String profession, ContentCategory kind) {
        if (kind == ContentCategory.ALL || kind == ContentCategory.TALENT) return true;
        if (kind != ContentCategory.EVENT && kind != ContentCategory.WEAPON) return false;
        Capability capability = find(Objects.requireNonNull(profession));
        return capability != null && capability.categories().contains(kind);
    }
    public static boolean noWeapons(String profession) {
        Capability capability = find(Objects.requireNonNull(profession));
        return capability != null && capability.noIndependentWeapon();
    }
    public static String professionOf(String namespace, String path) {
        for (ResourceRule rule : RESOURCES) if (rule.matches(namespace, path)) return rule.profession();
        return null;
    }
    public static String callbackOwner(String className) {
        for (CallbackRule rule : CALLBACKS) if (rule.matches(className)) return rule.profession();
        return null;
    }
    public static boolean talentCallback(String className) {
        for (String marker : TALENT_CALLBACK_MARKERS) if (className.contains(marker)) return true;
        return false;
    }

    private static Map<String, Capability> capabilities() {
        Map<String, Capability> entries = new LinkedHashMap<>();
        add(entries, "TAIJI", "太极", List.of(), EVENTS_AND_WEAPONS, false, true,
                "dcr-authority", "talent-acquisition", "reward-pools", "taiji-events");
        add(entries, "STELLAR_AXIS", "星枢", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools");
        add(entries, "LEIYU", "雷狱", List.of("THUNDER_WALKER"), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "leiyu-events");
        add(entries, "RADIANT", "黎明使者", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "radiant-events", "radiant-talents");
        add(entries, "INVENTOR", "发明家", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "inventor-events", "inventor-rewards", "legacy-events");
        add(entries, "DUELIST", "决斗者", List.of(), EVENTS, true, false,
                "dcr-authority", "talent-acquisition", "duelist-events", "legacy-events");
        add(entries, "REDEEMER", "救赎者", List.of(), EVENTS, true, false,
                "dcr-authority", "talent-acquisition", "redeemer-events", "legacy-events");
        add(entries, "CRITICAL_WALKER", "临界行者", List.of(), EVENTS, true, false,
                "dcr-authority", "talent-acquisition", "critical-events", "framework-callbacks");
        add(entries, "SENIOR_ENGINEER", "高级工程师", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "machina-talents", "machina-team-talents",
                "framework-policy", "framework-skills", "framework-items", "framework-callbacks");
        add(entries, "MECHANICAL_PIONEER", "机械先驱", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "machina-talents", "pioneer-events", "pioneer-rewards",
                "framework-policy", "framework-skills", "framework-items", "framework-callbacks");
        add(entries, "PLAGUE", "疫使", List.of(), EVENTS_AND_WEAPONS, false, false,
                "dcr-authority", "talent-acquisition", "reward-pools", "plague-events", "plague-rewards", "legacy-events");
        add(entries, "FANREN_CULTIVATOR", "凡人修仙", List.of(), EVENTS, true, false,
                "dcr-authority", "talent-acquisition", "fanren-events", "framework-callbacks");
        // Existing registration and talent gates are static evidence only; EVENT/WEAPON remain unconnected.
        add(entries, "mojian", "画境御剑宗", List.of(), GENERIC, false, false,
                "dcr-authority", "talent-acquisition");
        return Collections.unmodifiableMap(entries);
    }

    private static void add(Map<String, Capability> entries, String id, String displayName, List<String> aliases,
                            Set<ContentCategory> categories, boolean noWeapon, boolean shelved, String... adapters) {
        if (entries.put(id, new Capability(id, displayName, aliases, categories, noWeapon, shelved, Set.of(adapters))) != null)
            throw new IllegalStateException("Duplicate content identity: " + id);
    }
}
