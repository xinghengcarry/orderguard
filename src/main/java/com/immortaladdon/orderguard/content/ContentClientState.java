package com.immortaladdon.orderguard.content;

/** Client-game-thread mirror. Its revision is local UI invalidation, never a server version. */
public final class ContentClientState {
    public static ContentState state = ContentState.parse("");
    public static boolean loaded, editable, available;
    public static int revision;
    public static String message = "";
    private static volatile long session;
    private static Object connection;
    private ContentClientState() { }
    public static long session() { return session; }
    /** Must run on the client game thread; stale network callbacks cannot bind a disconnected session. */
    public static boolean adoptFrom(Object sourceConnection, Object currentConnection, long expectedSession,
                                    String body, boolean canEdit, boolean backend, String note) {
        if (sourceConnection == null || sourceConnection != currentConnection || expectedSession != session) return false;
        if (connection != null && connection != sourceConnection) return false;
        connection = sourceConnection;
        adopt(body, canEdit, backend, note);
        return true;
    }
    public static void adopt(String body, boolean canEdit, boolean backend, String note) {
        state = ContentState.parse(body); loaded = true; editable = canEdit; available = backend; message = note; revision++;
    }
    public static void clear() {
        session++;
        connection = null;
        state = ContentState.parse(""); loaded = false; editable = false; available = false; message = ""; revision++;
        DcrAccess.clientSessionCleared();
    }
}
