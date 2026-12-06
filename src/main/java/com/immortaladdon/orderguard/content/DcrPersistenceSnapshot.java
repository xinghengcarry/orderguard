package com.immortaladdon.orderguard.content;

import net.minecraft.server.MinecraftServer;

/**
 * Optional public DCR contract: static persistenceSnapshot(MinecraftServer) returns this value.
 * Body is the authority's pending world-save body; scheduled means dirty or durably saved.
 * This is a save-plan confirmation, not a claim that Minecraft has flushed the world to disk.
 */
public record DcrPersistenceSnapshot(MinecraftServer server, String body, boolean scheduled) { }
