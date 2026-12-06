package com.immortaladdon.orderguard.content;

/** Optional ServiceLoader discovery contract. Existing four DCR packages need no registration. */
public interface DcrBackendProvider {
    String id();
    boolean isLeader();
    Class<?> switchType();
}
