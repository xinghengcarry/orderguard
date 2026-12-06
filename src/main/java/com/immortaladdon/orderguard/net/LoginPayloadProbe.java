package com.immortaladdon.orderguard.net;

import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;

/** Diagnostic snapshot only. Successful delivery is established by the applied ACK, not private Forge fields. */
public final class LoginPayloadProbe {
    public enum State { COLLECTED, MISSING, NOT_READY, INSPECTION_FAILED }
    public record Result(State state, String reason) { }
    private LoginPayloadProbe() { }
    public static Result inspect(Connection connection, ResourceLocation channel) {
        if (connection == null || connection.channel() == null) return new Result(State.NOT_READY, "NO_CONNECTION_CHANNEL");
        // Forge does not publish a channel-to-login-query collection map. Do not infer
        // absence from diagnostic access: LayoutSync owns the real per-connection ACK.
        return new Result(State.NOT_READY, "ACK_CONFIRMATION_REQUIRED");
    }
}
