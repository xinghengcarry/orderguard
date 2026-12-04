package com.immortaladdon.orderguard.content;

import java.util.Set;

/** 采用已核对的注册命名空间／前缀；未知内容不猜测归属。 */
public final class LegacyContentOwners {
    private static final Set<String> EVENTS = Set.of("TAIJI", "STELLAR_AXIS", "LEIYU", "RADIANT",
            "INVENTOR", "DUELIST", "REDEEMER", "CRITICAL_WALKER", "SENIOR_ENGINEER", "MECHANICAL_PIONEER", "PLAGUE", "FANREN_CULTIVATOR");
    private static final Set<String> WEAPONS = Set.of("TAIJI", "STELLAR_AXIS", "LEIYU", "RADIANT",
            "INVENTOR", "SENIOR_ENGINEER", "MECHANICAL_PIONEER", "PLAGUE");
    private static final Set<String> NO_WEAPONS = Set.of("DUELIST", "REDEEMER", "CRITICAL_WALKER", "FANREN_CULTIVATOR");
    private LegacyContentOwners() { }
    public static String professionOf(String namespace, String path) {
        if ("radiant_cultivator".equals(namespace)) return "RADIANT";
        if ("inventor".equals(namespace)) return "INVENTOR";
        if ("plague".equals(namespace)) return "PLAGUE";
        // 该框架的物品集中注册在 immortal_dlc；同一个机械包中的两个职业按实际 path 分开。
        if ("immortal_dlc".equals(namespace)) {
            if (path.startsWith("pioneer_")) return "MECHANICAL_PIONEER";
            if (path.startsWith("machina_") || path.equals("ultimate_reactor")) return "SENIOR_ENGINEER";
            return null;
        }
        if (!"immortal".equals(namespace)) return null;
        if (path.startsWith("tw_")) return "LEIYU";
        if (path.startsWith("stellar_")) return "STELLAR_AXIS";
        if (path.startsWith("taiji_")) return "TAIJI";
        return null;
    }
    public static boolean supported(String profession, ContentCategory kind) {
        profession = ContentIdentity.canonical(profession);
        return kind == ContentCategory.ALL || kind == ContentCategory.TALENT
                || kind == ContentCategory.EVENT && EVENTS.contains(profession)
                || kind == ContentCategory.WEAPON && WEAPONS.contains(profession);
    }
    public static boolean noWeapons(String profession) { return NO_WEAPONS.contains(profession); }
    /** 已核对注册回调的所属类；不按共享机械 namespace 整包停用。 */
    public static String callbackOwner(String className) {
        if (className.startsWith("com.immortaldlc.fanren.")) return "FANREN_CULTIVATOR";
        if (className.startsWith("com.mydlc.")) return "CRITICAL_WALKER";
        if (!className.startsWith("com.immortaldlc.machina.")) return null;
        String local = className.substring("com.immortaldlc.machina.".length());
        return local.startsWith("Pioneer") || local.startsWith("MachinaPioneer") || local.startsWith("MachineLearning")
                ? "MECHANICAL_PIONEER" : "SENIOR_ENGINEER";
    }
    public static boolean talentCallback(String className) {
        return className.contains("Talent") || className.contains("PioneerWill") || className.contains("MachineLearning")
                || className.contains("SecondChance");
    }
}
