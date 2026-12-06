package com.immortaladdon.orderguard.net;

import com.immortaladdon.orderguard.LayoutState;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import io.netty.buffer.Unpooled;
import io.netty.util.AttributeKey;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import org.apache.commons.lang3.tuple.Pair;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.network.HandshakeHandler;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;

/** Public Forge login transport. An applied-layout ACK releases the indexed response barrier. */
public final class LayoutSync {
    public static final ResourceLocation CHANNEL = new ResourceLocation(OrderGuardMod.MODID, "layout");
    private static final AttributeKey<ClientSession> CLIENT_SESSION = AttributeKey.valueOf("orderguard:layout-client-session");
    private static final AttributeKey<LoginTransportHealth.ConnectionObservation> OBSERVATION = AttributeKey.valueOf("orderguard:layout-observation");
    private static final AttributeKey<Pending> PENDING = AttributeKey.valueOf("orderguard:layout-pending");
    private static final AttributeKey<UUID> CLIENT_CHALLENGE = AttributeKey.valueOf("orderguard:layout-challenge");
    private static final AttributeKey<Integer> CLIENT_INDEX = AttributeKey.valueOf("orderguard:layout-index");
    private static volatile SimpleChannel channel;
    private static final java.util.Map<UUID, Long> ISSUED_OFFERS = new java.util.LinkedHashMap<>();
    private static final long OFFER_LIFETIME_NANOS = java.util.concurrent.TimeUnit.MINUTES.toNanos(2);
    private static final int MAX_OFFERS = 8192;
    private static final class Pending {
        final UUID token = UUID.randomUUID();
        final LayoutPayload payload;
        final String digest;
        final CompletableFuture<Void> done = new CompletableFuture<>();
        int index = -1;
        UUID offer;
        boolean acknowledged;
        Pending(LayoutPayload payload) { this.payload = payload; digest = payload.contractDigest(); }
    }
    public static class Indexed implements IntSupplier {
        private int index;
        public int getAsInt() { return index; }
        public void index(int value) { index = value; }
    }
    public static final class Offer extends Indexed {
        final UUID nonce;
        Offer(UUID nonce) { this.nonce = nonce; }
    }
    public static final class Hello extends Indexed {
        final UUID nonce;
        Hello(UUID nonce) { this.nonce = nonce; }
    }
    public static final class Descriptor extends Indexed {
        final UUID token; final LayoutPayload payload;
        Descriptor(UUID token, LayoutPayload payload) { this.token = token; this.payload = payload; }
        static void encode(Descriptor message, FriendlyByteBuf buffer) {
            buffer.writeUUID(message.token); message.payload.encode(buffer);
        }
        static Descriptor decode(FriendlyByteBuf buffer) {
            if (buffer.readableBytes() > LayoutPayload.MAX_BYTES + 16) throw new IllegalArgumentException("Layout descriptor budget");
            return new Descriptor(buffer.readUUID(), LayoutPayload.decode(buffer));
        }
    }
    public static final class Ack extends Indexed {
        final UUID token; final String digest;
        Ack(UUID token, String digest) { this.token = token; this.digest = digest; }
        static void encode(Ack message, FriendlyByteBuf buffer) { buffer.writeUUID(message.token); buffer.writeUtf(message.digest, 64); }
        static Ack decode(FriendlyByteBuf buffer) {
            if (buffer.readableBytes() > 84) throw new IllegalArgumentException("Layout ACK budget");
            Ack ack = new Ack(buffer.readUUID(), buffer.readUtf(64));
            if (buffer.isReadable()) throw new IllegalArgumentException("Trailing layout ACK");
            return ack;
        }
    }
    private static volatile LoginTransportHealth health = LoginTransportHealth.initial();
    private static byte[] cachedPayload;
    private static String cachedFor = "";
    // These three values and all session admission/retirement are owned by OrderGuard.class.
    private static WeakReference<Connection> activeClient = new WeakReference<>(null);
    private static long nextSession;
    private record ClientSession(long id, LayoutState.Token token, String fingerprint, boolean retired, boolean complete) {
        ClientSession retire() { return new ClientSession(id, token, fingerprint, true, complete); }
    }
    private LayoutSync() { }

    public static synchronized void register() {
        if (channel != null) return;
        try {
            SimpleChannel created = NetworkRegistry.newSimpleChannel(CHANNEL, () -> OrderGuardMod.PROTOCOL,
                    NetworkRegistry.acceptMissingOr(OrderGuardMod.PROTOCOL), LayoutSync::acceptClientVersion);
            created.messageBuilder(Offer.class, 0, NetworkDirection.LOGIN_TO_CLIENT)
                    .encoder((message, buffer) -> buffer.writeUUID(message.nonce)).decoder(buffer -> { UUID nonce = buffer.readUUID(); empty(buffer); return new Offer(nonce); })
                    .loginIndex(Offer::getAsInt, Offer::index)
                    .buildLoginPacketList(local -> {
                        if (payloadBytes() == null) { collected(LoginTransportHealth.Collection.SKIPPED, "LAYOUT_UNAVAILABLE_OR_DISABLED"); return List.of(); }
                        collected(LoginTransportHealth.Collection.COLLECTED, "");
                        return List.of(Pair.of("orderguard-layout-offer", issueOffer()));
                    }).consumerNetworkThread(LayoutSync::offer).add();
            created.messageBuilder(Hello.class, 1, NetworkDirection.LOGIN_TO_SERVER)
                    .encoder((message, buffer) -> buffer.writeUUID(message.nonce)).decoder(buffer -> { UUID nonce = buffer.readUUID(); empty(buffer); return new Hello(nonce); })
                    .loginIndex(Hello::getAsInt, Hello::index).consumerNetworkThread(LayoutSync::hello).add();
            created.messageBuilder(Descriptor.class, 2, NetworkDirection.LOGIN_TO_CLIENT)
                    .encoder(Descriptor::encode).decoder(Descriptor::decode)
                    .loginIndex(Descriptor::getAsInt, Descriptor::index).consumerNetworkThread(LayoutSync::receive).add();
            created.messageBuilder(Ack.class, 3, NetworkDirection.LOGIN_TO_SERVER)
                    .encoder(Ack::encode).decoder(Ack::decode)
                    .loginIndex(Ack::getAsInt, Ack::index).consumerNetworkThread(LayoutSync::acknowledge).add();
            channel = created;
            health = new LoginTransportHealth(true, true, true, "", health.collectionRevision(), health.collection(), health.collectionReason());
            OrderGuardMod.LOG.info("[序衡] 布局通道注册：protocol={}；登录对齐后确认", OrderGuardMod.PROTOCOL);
        } catch (RuntimeException failure) {
            health = new LoginTransportHealth(false, false, false, "REGISTRATION_FAILED: " + failure.getClass().getSimpleName(),
                    health.collectionRevision(), health.collection(), health.collectionReason());
            OrderGuardMod.LOG.error("[序衡] 布局同步通道注册失败", failure);
        }
    }
    private static synchronized Offer issueOffer() {
        long now = System.nanoTime();
        ISSUED_OFFERS.entrySet().removeIf(entry -> now - entry.getValue() > OFFER_LIFETIME_NANOS);
        if (ISSUED_OFFERS.size() >= MAX_OFFERS) throw new IllegalStateException("Too many outstanding layout offers");
        UUID nonce = UUID.randomUUID();
        ISSUED_OFFERS.put(nonce, now);
        return new Offer(nonce);
    }
    private static synchronized boolean claimOffer(UUID nonce) {
        Long issued = ISSUED_OFFERS.remove(nonce);
        return issued != null && System.nanoTime() - issued <= OFFER_LIFETIME_NANOS;
    }
    private static void empty(FriendlyByteBuf buffer) {
        if (buffer.isReadable()) throw new IllegalArgumentException("Trailing layout negotiation bytes");
    }
    private static boolean required() {
        var config = OrderGuardMod.config();
        return LoginPolicy.required(FMLEnvironment.dist == Dist.DEDICATED_SERVER, config.enabled, config.reorder, config.requireClientOnDedicatedServer);
    }
    private static boolean acceptClientVersion(String version) {
        return LoginPolicy.accepts(version, required(), NetworkRegistry.ABSENT.version(), NetworkRegistry.ACCEPTVANILLA);
    }
    private static synchronized void collected(LoginTransportHealth.Collection result, String reason) {
        health = health.collected(result, reason);
    }
    /** Capability preflight only. Collection diagnostics are never used as delivery proof. */
    public static String loginRejection(Connection connection) {
        var current = health;
        String reason = LoginPolicy.rejection(required(), current.channelRegistered(), current.payloadListenerRegistered(),
                current.gatherHooked(), OrderGuardMod.config().sendLayoutOnLogin, true);
        observe(connection, 0, 0, reason == null ? LoginTransportHealth.Phase.NEGOTIATING : LoginTransportHealth.Phase.REJECTED,
                LoginTransportHealth.Payload.UNOBSERVED, reason);
        return reason == null ? null : "序衡无法保证本次登录的职业/天赋序号一致（" + reason + "）。请检查服务端日志和同步配置。";
    }
    /** The future belongs to this connection; Forge's response barrier also waits for our final ACK. */
    public static void negotiate(PlayerNegotiationEvent event) {
        Connection connection = event.getConnection();
        try {
            byte[] bytes = payloadBytes();
            if (bytes == null) return; // Preflight rejects a missing mandatory capability.
            Pending pending = new Pending(LayoutPayload.fromBytes(bytes));
            if (connection.channel().attr(PENDING).setIfAbsent(pending) != null) throw new IllegalStateException("Duplicate layout negotiation");
            LoginQueryOwnership.watch(connection, CHANNEL, 0);
            event.enqueueWork(pending.done);
            connection.channel().closeFuture().addListener(future -> {
                pending.done.complete(null);
                connection.channel().attr(PENDING).compareAndSet(pending, null);
            });
            // No timer starts at preparation: actual Forge negotiation and vanilla's overall
            // login deadline cover missing offers, blocked client work and missing ACKs.
        } catch (RuntimeException failure) {
            OrderGuardMod.LOG.error("[序衡] 布局协商准备失败", failure);
            reject(connection, "布局协商准备失败");
        }
    }
    private static void offer(Offer message, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get(); var connection = context.getNetworkManager(); context.setPacketHandled(true);
        if (!connection.isConnected()) return;
        Integer previous = connection.channel().attr(CLIENT_INDEX).setIfAbsent(message.getAsInt());
        if (previous != null && previous != message.getAsInt()) { reject(connection, "同连接布局询问序号冲突"); return; }
        channel.reply(new Hello(message.nonce), context);
    }
    private static void hello(Hello message, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get(); var connection = context.getNetworkManager(); context.setPacketHandled(true);
        Pending pending = connection.channel().attr(PENDING).get();
        if (pending == null) { reject(connection, "缺少本连接布局协商"); return; }
        synchronized (pending) {
            if (!connection.isConnected() || pending.acknowledged) return;
            if (message.getAsInt() < 0 || !HandshakeHandler.packetNeedsResponse(connection, message.getAsInt())
                    || !LoginQueryOwnership.matches(connection, CHANNEL, message.nonce, message.getAsInt())
                    || (pending.index >= 0 && pending.index != message.getAsInt())) {
                reject(connection, "布局询问序号不匹配"); return;
            }
            if (pending.offer == null) {
                if (!claimOffer(message.nonce)) { reject(connection, "未知或过期的布局询问"); return; }
                pending.offer = message.nonce;
            } else if (!pending.offer.equals(message.nonce)) { reject(connection, "同连接布局询问身份冲突"); return; }
            pending.index = message.getAsInt();
            channel.reply(new Descriptor(pending.token, pending.payload), context);
        }
    }
    private static void acknowledge(Ack message, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get(); var connection = context.getNetworkManager(); context.setPacketHandled(true);
        Pending pending = connection.channel().attr(PENDING).get();
        if (pending == null) { reject(connection, "缺少本连接布局确认"); return; }
        String rejection = null;
        synchronized (pending) {
            if (!connection.isConnected()) return;
            boolean matches = pending.index >= 0 && pending.index == message.getAsInt()
                    && pending.token.equals(message.token) && pending.digest.equals(message.digest);
            if (!matches) rejection = "布局确认会话或摘要不匹配";
            else if (pending.acknowledged) return; // An identical duplicate is harmless.
            else {
                synchronized (OrderGuard.class) {
                    LayoutPayload current = OrderGuard.payload();
                    if (OrderGuard.loginRejection() != null || current == null || !pending.digest.equals(current.contractDigest()))
                        rejection = "登录期间主机布局已变化";
                }
                if (rejection == null) {
                    // Hello and Descriptor never release the query. Only a valid applied ACK does.
                    HandshakeHandler.<Ack>indexFirst((handler, ack, source) -> { }).accept(message, supplier);
                    pending.acknowledged = true;
                    pending.done.complete(null);
                    observe(connection, 0, 0, LoginTransportHealth.Phase.APPLIED, LoginTransportHealth.Payload.COLLECTED, "ACK_VERIFIED");
                }
            }
        }
        if (rejection != null) reject(connection, rejection);
    }
    private static void reject(Connection connection, String reason) {
        Component message = Component.literal("序衡：" + reason);
        if (connection.getPacketListener() instanceof ServerLoginPacketListenerImpl login) login.disconnect(message);
        else connection.disconnect(message);
    }
    private static void receive(Descriptor descriptor, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        Connection connection = context.getNetworkManager();
        Integer index = connection.channel().attr(CLIENT_INDEX).get();
        if (index == null || index != descriptor.getAsInt()) { context.setPacketHandled(true); reject(connection, "未请求的布局描述"); return; }
        UUID old = connection.channel().attr(CLIENT_CHALLENGE).setIfAbsent(descriptor.token);
        if (old != null && !old.equals(descriptor.token)) { context.setPacketHandled(true); reject(connection, "同连接布局会话冲突"); return; }
        onLoginPayload(descriptor.payload, context);
    }

    private static void onLoginPayload(LayoutPayload payload, NetworkEvent.Context context) {
        Connection connection = context.getNetworkManager();
        try {
            if (connection == null || !connection.isConnected()) return;
            if (context.getDirection() != NetworkDirection.LOGIN_TO_CLIENT) {
                observe(connection, 0, 0, LoginTransportHealth.Phase.REJECTED,
                        LoginTransportHealth.Payload.INSPECTION_FAILED, "INVALID_LOGIN_DIRECTION");
                connection.disconnect(Component.literal("序衡拒绝了方向不符的布局载荷。"));
                return;
            }
            ClientSession admitted = null;
            String rejection = null;
            // Global mutation monitor first and only: no LayoutSync monitor is held while entering OrderGuard.
            synchronized (OrderGuard.class) {
                ClientSession previous = connection.channel().attr(CLIENT_SESSION).get();
                if (previous != null) {
                    if (previous.retired()) {
                        observe(connection, previous.id(), previous.token().operationId(), LoginTransportHealth.Phase.STALE,
                                LoginTransportHealth.Payload.COLLECTED, "RETIRED_CONNECTION");
                        return;
                    }
                    if (previous.fingerprint().equals(payload.contractDigest())) {
                        if (previous.complete()) acknowledgeApplied(connection, context, payload);
                        return;
                    }
                    connection.channel().attr(CLIENT_SESSION).set(previous.retire());
                    observe(connection, previous.id(), previous.token().operationId(), LoginTransportHealth.Phase.REJECTED,
                            LoginTransportHealth.Payload.COLLECTED, "CONFLICTING_LOGIN_PAYLOAD");
                    rejection = "序衡收到同一连接中互相冲突的主机布局，本次连接已中止。";
                } else {
                    Connection old = activeClient.get();
                    if (old != null && old != connection) {
                        ClientSession replaced = old.channel().attr(CLIENT_SESSION).get();
                        if (replaced != null) old.channel().attr(CLIENT_SESSION).set(replaced.retire());
                    }
                    admitted = new ClientSession(++nextSession, OrderGuard.beginOperation("hostLoginQueued"), payload.contractDigest(), false, false);
                    activeClient = new WeakReference<>(connection);
                    connection.channel().attr(CLIENT_SESSION).set(admitted);
                    observe(connection, admitted.id(), admitted.token().operationId(), LoginTransportHealth.Phase.QUEUED,
                            LoginTransportHealth.Payload.COLLECTED, "");
                }
            }
            if (rejection != null) {
                connection.disconnect(Component.literal(rejection));
                return;
            }
            ClientSession session = admitted;
            context.enqueueWork(() -> apply(connection, session, payload, context));
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 主机布局载荷无效，已中止连接", failure);
            observe(connection, 0, 0, LoginTransportHealth.Phase.REJECTED, LoginTransportHealth.Payload.INSPECTION_FAILED, "INVALID_LOGIN_PAYLOAD");
            if (connection != null) connection.disconnect(Component.literal("序衡收到无效的主机布局，请检查双端版本与日志。"));
        } finally { context.setPacketHandled(true); }
    }
    private static void apply(Connection connection, ClientSession session, LayoutPayload payload, NetworkEvent.Context context) {
        try {
            String rejection = null;
            synchronized (OrderGuard.class) {
                ClientSession current = connection.channel().attr(CLIENT_SESSION).get();
                if (activeClient.get() != connection || current != session || current.retired() || !connection.isConnected() || !OrderGuard.matches(session.token())) {
                    observe(connection, session.id(), session.token().operationId(), LoginTransportHealth.Phase.STALE, LoginTransportHealth.Payload.COLLECTED, "STALE_OPERATION");
                    return;
                }
                OrderGuard.AdoptOutcome outcome = OrderGuard.adoptFromHost(payload, session.token());
                connection.channel().attr(CLIENT_SESSION).set(new ClientSession(session.id(), session.token(), session.fingerprint(), false, true));
                observe(connection, session.id(), session.token().operationId(), outcome.failed ? LoginTransportHealth.Phase.REJECTED : outcome.skipped ? LoginTransportHealth.Phase.SKIPPED : LoginTransportHealth.Phase.APPLIED,
                        LoginTransportHealth.Payload.COLLECTED, outcome.skipped ? "ADOPTION_SKIPPED" : "");
                OrderGuardMod.LOG.info("[序衡] {}", outcome.message());
                if (outcome.failed || !outcome.aligned)
                    rejection = outcome.message() + "\n本次连接已中止，请检查双端 DLC 与 logs/orderguard-report.json。";
            }
            // Connection.disconnect awaits Netty close, so never hold the cross-table monitor here.
            if (rejection != null) connection.disconnect(Component.literal(rejection));
            else acknowledgeApplied(connection, context, payload);
        } catch (Throwable failure) {
            observe(connection, session.id(), session.token().operationId(), LoginTransportHealth.Phase.REJECTED, LoginTransportHealth.Payload.INSPECTION_FAILED, "ADOPTION_FAILED");
            OrderGuardMod.LOG.error("[序衡] 主机布局处理失败，已中止连接", failure);
            connection.disconnect(Component.literal("序衡无法处理主机布局，请检查客户端日志。"));
        }
    }
    private static void acknowledgeApplied(Connection connection, NetworkEvent.Context context, LayoutPayload payload) {
        UUID token = connection.channel().attr(CLIENT_CHALLENGE).get();
        if (token != null && connection.isConnected()) channel.reply(new Ack(token, payload.contractDigest()), context);
    }
    /** Returns ownership before the caller clears shared state under the same OrderGuard monitor. */
    public static boolean clearClientSession(Connection expectedConnection) {
        synchronized (OrderGuard.class) {
            if (expectedConnection == null) return false;
            Connection active = activeClient.get();
            if (active != null && active != expectedConnection) return false;
            ClientSession current = expectedConnection.channel() == null ? null : expectedConnection.channel().attr(CLIENT_SESSION).get();
            if (current != null && current.retired()) return false;
            retire(expectedConnection);
            activeClient = new WeakReference<>(null);
            return true;
        }
    }
    /** No-connection restoration requires a current token and no still-live login connection. */
    public static boolean clearClientSession(LayoutState.Token expectedToken) {
        synchronized (OrderGuard.class) {
            if (!OrderGuard.canRestoreLocal(expectedToken)) return false;
            Connection active = activeClient.get();
            if (active != null && active.isConnected()) return false;
            retire(active);
            activeClient = new WeakReference<>(null);
            return true;
        }
    }
    private static void retire(Connection connection) {
        if (connection == null || connection.channel() == null) return;
        ClientSession current = connection.channel().attr(CLIENT_SESSION).get();
        if (current == null) return;
        connection.channel().attr(CLIENT_SESSION).set(current.retire());
        observe(connection, current.id(), current.token().operationId(), LoginTransportHealth.Phase.CLOSED,
                LoginTransportHealth.Payload.COLLECTED, "CLIENT_SESSION_CLEARED");
    }
    private static void observe(Connection connection, long session, long operation, LoginTransportHealth.Phase phase,
                                LoginTransportHealth.Payload payload, String reason) {
        if (connection == null || connection.channel() == null) return;
        connection.channel().attr(OBSERVATION).set(new LoginTransportHealth.ConnectionObservation(session, operation, phase, peer(connection), payload, reason));
    }
    private static LoginTransportHealth.Peer peer(Connection connection) {
        if (connection == null || connection.channel() == null) return LoginTransportHealth.Peer.UNKNOWN;
        try {
            var data = NetworkHooks.getConnectionData(connection);
            if (data == null) return LoginTransportHealth.Peer.UNKNOWN;
            String version = data.getChannels().get(CHANNEL);
            return version == null ? LoginTransportHealth.Peer.ABSENT
                    : OrderGuardMod.PROTOCOL.equals(version) ? LoginTransportHealth.Peer.PRESENT : LoginTransportHealth.Peer.INCOMPATIBLE;
        } catch (RuntimeException failure) { return LoginTransportHealth.Peer.UNKNOWN; }
    }
    public static LoginTransportHealth.ConnectionObservation connectionHealth(Connection connection) {
        if (connection == null || connection.channel() == null) return null;
        var observation = connection.channel().attr(OBSERVATION).get();
        if (observation == null) return null;
        return new LoginTransportHealth.ConnectionObservation(observation.sessionId(), observation.operationId(), observation.phase(),
                peer(connection), observation.payload(), observation.reason());
    }
    public static boolean remoteInstalled(Connection connection) { return peer(connection) == LoginTransportHealth.Peer.PRESENT; }
    private static byte[] payloadBytes() {
        synchronized (OrderGuard.class) {
            var config = OrderGuardMod.config();
            if (!config.enabled || !config.reorder || !config.sendLayoutOnLogin) return null;
            LayoutPayload payload = OrderGuard.payload();
            if (payload == null) return null;
            String digest=payload.contractDigest();
            if (cachedPayload != null && digest.equals(cachedFor)) return cachedPayload;
            cachedPayload = payload.toBytes(); cachedFor = digest; return cachedPayload;
        }
    }
    public static LoginTransportHealth health() { return health; }
    public static boolean ready() { return health.channelRegistered() && health.payloadListenerRegistered(); }
    public static boolean gatherHooked() { return health.gatherHooked(); }
}
