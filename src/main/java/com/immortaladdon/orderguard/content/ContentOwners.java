package com.immortaladdon.orderguard.content;

/** Compatibility facade for the static content capability catalog. */
public final class ContentOwners {
    private ContentOwners() { }
    public static String professionOf(String namespace, String path) {
        return ContentCapabilityCatalog.professionOf(namespace, path);
    }
    public static boolean supported(String profession, ContentCategory kind) {
        return ContentCapabilityCatalog.supported(profession, kind);
    }
    public static boolean noWeapons(String profession) {
        return ContentCapabilityCatalog.noWeapons(profession);
    }
    public static String callbackOwner(String className) {
        return ContentCapabilityCatalog.callbackOwner(className);
    }
    public static boolean talentCallback(String className) {
        return ContentCapabilityCatalog.talentCallback(className);
    }
}
