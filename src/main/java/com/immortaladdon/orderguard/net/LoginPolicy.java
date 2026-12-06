package com.immortaladdon.orderguard.net;

/** Login policy independent of Forge event timing. The og2 carries a connection challenge and applied-layout ACK. */
public final class LoginPolicy {
    private LoginPolicy() { }
    public static boolean required(boolean dedicated, boolean enabled, boolean reorder, boolean requireClient) {
        return dedicated && enabled && reorder && requireClient;
    }
    public static boolean accepts(String version, boolean required, String absent, String vanilla) {
        return "og2".equals(version) || (!required && (absent.equals(version) || vanilla.equals(version)));
    }
    public static String rejection(boolean required, boolean registered, boolean payloadListener,
                                   boolean gatherHooked, boolean sendEnabled, boolean collected) {
        if (!required) return null;
        if (!registered) return "CHANNEL_UNREGISTERED";
        if (!payloadListener) return "PAYLOAD_LISTENER_UNREGISTERED";
        if (!gatherHooked) return "GATHER_NOT_HOOKED";
        if (!sendEnabled) return "LOGIN_SENDING_DISABLED";
        // gathered/collected is diagnostic; the connection future and indexed ACK prove delivery.
        return null;
    }
}
