package com.immortaladdon.orderguard.content;

import net.minecraft.client.Minecraft;

/** Loaded only by the PLAY_TO_CLIENT task. Dedicated servers never load Minecraft client types. */
final class ContentClientReceiver {
    private ContentClientReceiver() { }
    static void adopt(Object source, long session, String body, boolean editable, boolean available, String message) {
        var listener = Minecraft.getInstance().getConnection();
        Object current = listener == null ? null : listener.getConnection();
        ContentClientState.adoptFrom(source, current, session, body, editable, available, message);
    }
}
