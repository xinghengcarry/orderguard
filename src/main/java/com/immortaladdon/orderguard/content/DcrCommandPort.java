package com.immortaladdon.orderguard.content;

/** The adapter binds the current server and enforces server-thread ownership. */
public interface DcrCommandPort {
    ContentStatePort.View apply(String profession, ContentCategory category, boolean enabled);
}
