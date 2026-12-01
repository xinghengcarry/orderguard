package com.immortaladdon.orderguard.content;

/** 仅接收客户端游戏线程上的服务端回复；集成服务端不写这份界面缓存。 */
public final class ContentClientState {
    public static ContentState state = ContentState.parse("");
    public static boolean loaded, editable, available;
    public static int revision;
    public static String message = "";
    private ContentClientState() { }
    public static void adopt(String body, boolean canEdit, boolean backend, String note) {
        state = ContentState.parse(body); loaded = true; editable = canEdit; available = backend; message = note; revision++;
    }
    public static void clear() {
        state = ContentState.parse(""); loaded = false; editable = false; available = false; message = ""; revision++;
    }
}
