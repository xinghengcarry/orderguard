package com.immortaladdon.orderguard.content;

/** Canonical public identity and the independently versioned backend enum-name mapping. */
public final class ContentIdentity {
    private static final String LEGACY_BACKEND_ENUM = "THUNDER_WALKER";
    private ContentIdentity() { }
    public static String canonical(String name) { return ContentCapabilityCatalog.canonical(name); }
    public static String backend(String name) {
        String canonical = canonical(name);
        if (!"LEIYU".equals(canonical)) return name;
        try {
            Object[] constants = Class.forName("com.tearhpi.immortal.profession.Profession").getEnumConstants();
            for (Object value : constants) if (((Enum<?>) value).name().equals(canonical)) return canonical;
            for (Object value : constants) if (((Enum<?>) value).name().equals(LEGACY_BACKEND_ENUM)) return LEGACY_BACKEND_ENUM;
        } catch (ReflectiveOperationException ignored) { }
        return canonical;
    }
}
