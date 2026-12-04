package com.immortaladdon.orderguard.content;

/** Read-only authority view. It is an observation of DCR, never another world-data store. */
public interface ContentStatePort {
    View read();
    record View(String body, ContentState state, boolean available, String backendStatus, String backendId,
                long worldGeneration, long backendGeneration) {
        public static View unavailable(String status) {
            return new View("", ContentState.parse(""), false, status, "", 0, 0);
        }
    }
}
