package com.immortaladdon.orderguard.gameplay;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;

/** Client display mirror scoped to the live connection. */
public final class GameplayClientState {
    private record View(Connection source, GameplayNet.Snapshot snapshot, Map<String, Boolean> enabled) { }
    private static View current;

    private GameplayClientState() { }

    static void adopt(Connection source, GameplayNet.Snapshot snapshot) {
        if (source == null || source != connection() || !source.isConnected()) return;
        Map<String, Boolean> enabled = new HashMap<>();
        snapshot.rows().forEach(row -> enabled.put(row.id(), row.enabled()));
        snapshot.providers().forEach(provider -> enabled.put(provider.owner(), provider.enabled()));
        current = new View(source, snapshot, Map.copyOf(enabled));
    }

    private static View view() {
        return current != null && current.source() == connection() && current.source().isConnected() ? current : null;
    }

    private static Connection connection() {
        var listener = Minecraft.getInstance().getConnection();
        return listener == null ? null : listener.getConnection();
    }

    public static GameplayNet.Snapshot snapshot() {
        View view = view();
        return view == null ? null : view.snapshot();
    }

    static boolean enabled(String id, boolean fallback) {
        View view = view();
        return view == null ? fallback : view.enabled().getOrDefault(id, fallback);
    }

    public static void clear() { current = null; }
}
