package com.immortaladdon.orderguard.content;

/** Compatibility at the DCR boundary; presentation and new data use the canonical profession name. */
public final class ContentIdentity {
    private static final String LEGACY = "THUNDER_WALKER";
    private ContentIdentity() {}
    public static String canonical(String name) {
        return LEGACY.equalsIgnoreCase(name) || "LEIYU".equalsIgnoreCase(name) ? "LEIYU" : name;
    }
    public static String backend(String name) {
        String canonical = canonical(name);
        if (!"LEIYU".equals(canonical)) return name;
        try {
            Object[] constants = Class.forName("com.tearhpi.immortal.profession.Profession").getEnumConstants();
            for (Object value : constants) if (((Enum<?>) value).name().equals(canonical)) return canonical;
            for (Object value : constants) if (((Enum<?>) value).name().equals(LEGACY)) return LEGACY;
        } catch (ReflectiveOperationException ignored) { }
        return canonical;
    }
}
