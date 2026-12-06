package com.immortaladdon.orderguard.net;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.util.AttributeKey;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.login.ClientboundCustomQueryPacket;
import net.minecraft.resources.ResourceLocation;

/** Observes our actual outbound native queries through public Netty/packet APIs.
 * Forge's gather callback precedes transaction-index assignment, so its offer
 * encoder cannot prove which pending native index belongs to which channel. */
public final class LoginQueryOwnership {
    private static final ResourceLocation WRAPPER = new ResourceLocation("fml", "loginwrapper");
    private static final AttributeKey<Observer> KEY = AttributeKey.valueOf("orderguard:login-query-ownership");
    private record Query(UUID nonce, int index) {}
    private static final class Observer extends ChannelOutboundHandlerAdapter {
        final Map<ResourceLocation, Integer> watched = new ConcurrentHashMap<>();
        final Map<ResourceLocation, Query> sent = new ConcurrentHashMap<>();
        @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
            if (message instanceof ClientboundCustomQueryPacket packet && WRAPPER.equals(packet.getIdentifier())) {
                // A duplicate view leaves the packet's original reader index and reference count intact.
                FriendlyByteBuf data = new FriendlyByteBuf(packet.getData().duplicate());
                ResourceLocation channel = data.readResourceLocation();
                Integer discriminator = watched.get(channel);
                if (discriminator != null) {
                    int length = data.readVarInt();
                    if (length == 17 && data.readableBytes() == length && data.readUnsignedByte() == discriminator) {
                        Query query = new Query(data.readUUID(), packet.getTransactionId());
                        Query previous = sent.putIfAbsent(channel, query);
                        if (previous != null && !previous.equals(query)) throw new IllegalStateException("Conflicting native login offer: " + channel);
                    }
                }
            }
            super.write(context, message, promise);
        }
    }
    private LoginQueryOwnership() {}
    public static void watch(Connection connection, ResourceLocation channel, int offerDiscriminator) {
        Observer created = new Observer();
        Observer observer = connection.channel().attr(KEY).setIfAbsent(created);
        if (observer == null) {
            observer = created;
            observer.watched.put(channel, offerDiscriminator);
            connection.channel().pipeline().addLast("orderguard-login-query-ownership", observer);
            Observer installed = observer;
            connection.channel().closeFuture().addListener(future -> {
                installed.sent.clear(); installed.watched.clear();
                connection.channel().attr(KEY).compareAndSet(installed, null);
            });
        } else observer.watched.put(channel, offerDiscriminator);
    }
    public static boolean matches(Connection connection, ResourceLocation channel, UUID nonce, int index) {
        Observer observer = connection.channel().attr(KEY).get();
        return observer != null && new Query(nonce, index).equals(observer.sent.get(channel));
    }
}
