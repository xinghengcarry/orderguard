package com.immortaladdon.orderguard.net;

import io.netty.util.AttributeKey;
import java.lang.reflect.Field;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;

/** Narrow read-only inspection after gather and before the handshake sends its first payload. */
public final class LoginPayloadProbe {
    public enum State { COLLECTED, MISSING, NOT_READY, INSPECTION_FAILED }
    public record Result(State state, String reason) { }
    private LoginPayloadProbe() { }
    public static Result inspect(Connection connection, ResourceLocation channel) {
        if (connection == null || connection.channel() == null) return new Result(State.NOT_READY, "NO_CONNECTION_CHANNEL");
        try {
            Class<?> constants = Class.forName("net.minecraftforge.network.NetworkConstants");
            Field keyField = constants.getDeclaredField("FML_HANDSHAKE_HANDLER"); keyField.setAccessible(true);
            @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) keyField.get(null);
            Object handshake = connection.channel().attr(key).get();
            if (handshake == null) return new Result(State.NOT_READY, "NO_HANDSHAKE_HANDLER");
            Field messagesField = handshake.getClass().getDeclaredField("messageList"); messagesField.setAccessible(true);
            Object value = messagesField.get(handshake);
            if (!(value instanceof java.util.List<?> messages)) return new Result(State.INSPECTION_FAILED, "MESSAGE_LIST_UNAVAILABLE");
            int count = 0;
            for (Object entry : messages) if (entry instanceof NetworkRegistry.LoginPayload payload && channel.equals(payload.getChannelName())) {
                if (!"orderguard-layout".equals(payload.getMessageContext()) || payload.needsResponse()
                        || payload.getData() == null || payload.getData().readableBytes() == 0)
                    return new Result(State.INSPECTION_FAILED, "INVALID_LAYOUT_COLLECTION");
                count++;
            }
            return count == 1 ? new Result(State.COLLECTED, "") : new Result(State.MISSING, count == 0 ? "LAYOUT_NOT_COLLECTED" : "DUPLICATE_LAYOUT_COLLECTION");
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return new Result(State.INSPECTION_FAILED, failure.getClass().getSimpleName());
        }
    }
}
