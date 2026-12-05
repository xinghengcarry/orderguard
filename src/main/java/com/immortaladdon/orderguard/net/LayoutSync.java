package com.immortaladdon.orderguard.net;

import com.immortaladdon.orderguard.LayoutState;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import io.netty.buffer.Unpooled;
import io.netty.util.AttributeKey;
import java.lang.ref.WeakReference;
import java.util.function.Consumer;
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
import net.minecraftforge.network.event.EventNetworkChannel;

/** Login transport; og1 and needsResponse=false are unchanged. World mutation stays in OrderGuard. */
public final class LayoutSync {
    public static final ResourceLocation CHANNEL = new ResourceLocation(OrderGuardMod.MODID, "layout");
    private static final AttributeKey<ClientSession> CLIENT_SESSION = AttributeKey.valueOf("orderguard:layout-client-session");
    private static final AttributeKey<LoginTransportHealth.ConnectionObservation> OBSERVATION = AttributeKey.valueOf("orderguard:layout-observation");
    private static volatile EventNetworkChannel channel;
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

    public static void register() {
        if (channel != null) return;
        synchronized (LayoutSync.class) {
            if (channel != null) return;
            try {
                channel = NetworkRegistry.newEventChannel(CHANNEL, () -> OrderGuardMod.PROTOCOL,
                        NetworkRegistry.acceptMissingOr(OrderGuardMod.PROTOCOL), LayoutSync::acceptClientVersion);
                health = new LoginTransportHealth(true, false, false, "", health.collectionRevision(), health.collection(), health.collectionReason());
                channel.addListener(LayoutSync::onLoginPayload);
                health = new LoginTransportHealth(true, true, false, "", health.collectionRevision(), health.collection(), health.collectionReason());
                hookGather(channel);
                OrderGuardMod.LOG.info("[序衡] 布局通道注册：protocol={} gatherHooked={}", OrderGuardMod.PROTOCOL, health.gatherHooked());
            } catch (Throwable failure) {
                health = new LoginTransportHealth(channel != null, health.payloadListenerRegistered(), health.gatherHooked(),
                        "REGISTRATION_FAILED: " + failure.getClass().getSimpleName(), health.collectionRevision(), health.collection(), health.collectionReason());
                OrderGuardMod.LOG.error("[序衡] 布局同步通道注册失败，必需对齐的专服登录将被拒绝", failure);
            }
        }
    }
    private static boolean required() {
        var config = OrderGuardMod.config();
        return LoginPolicy.required(FMLEnvironment.dist == Dist.DEDICATED_SERVER, config.enabled, config.reorder, config.requireClientOnDedicatedServer);
    }
    private static boolean acceptClientVersion(String version) {
        return LoginPolicy.accepts(version, required(), NetworkRegistry.ABSENT.version(), NetworkRegistry.ACCEPTVANILLA);
    }
    private static void hookGather(EventNetworkChannel target) {
        Object instance = null;
        try { var field = EventNetworkChannel.class.getDeclaredField("instance"); field.setAccessible(true); instance = field.get(target); }
        catch (ReflectiveOperationException | RuntimeException ignored) { }
        if (instance == null) {
            try { var field = NetworkRegistry.class.getDeclaredField("instances"); field.setAccessible(true);
                Object raw = field.get(null); if (raw instanceof java.util.Map<?, ?> map) instance = map.get(CHANNEL);
            } catch (ReflectiveOperationException | RuntimeException ignored) { }
        }
        if (instance == null) {
            health = new LoginTransportHealth(true, true, false, "NETWORK_INSTANCE_UNAVAILABLE", health.collectionRevision(), health.collection(), health.collectionReason());
            return;
        }
        try {
            Consumer<NetworkEvent.GatherLoginPayloadsEvent> listener = LayoutSync::onGatherLoginPayloads;
            instance.getClass().getMethod("addGatherListener", Consumer.class).invoke(instance, listener);
            health = new LoginTransportHealth(true, true, true, "", health.collectionRevision(), health.collection(), health.collectionReason());
        } catch (ReflectiveOperationException | RuntimeException failure) {
            health = new LoginTransportHealth(true, true, false, "GATHER_HOOK_FAILED: " + failure.getClass().getSimpleName(), health.collectionRevision(), health.collection(), health.collectionReason());
        }
    }
    public static void onGatherLoginPayloads(NetworkEvent.GatherLoginPayloadsEvent event) {
        try {
            byte[] bytes = payloadBytes();
            if (bytes == null || bytes.length == 0) {
                var config = OrderGuardMod.config();
                String reason = !config.enabled ? "DISABLED" : !config.reorder ? "REORDER_DISABLED" : !config.sendLayoutOnLogin ? "LOGIN_SENDING_DISABLED" : "LAYOUT_UNAVAILABLE";
                collected(LoginTransportHealth.Collection.SKIPPED, reason); return;
            }
            event.add(new FriendlyByteBuf(Unpooled.copiedBuffer(bytes)), CHANNEL, "orderguard-layout", false);
            collected(LoginTransportHealth.Collection.COLLECTED, "");
        } catch (Throwable failure) {
            collected(LoginTransportHealth.Collection.FAILED, failure.getClass().getSimpleName());
            OrderGuardMod.LOG.warn("[序衡] 布局载荷采集失败：{}", failure.toString());
        }
    }
    private static synchronized void collected(LoginTransportHealth.Collection result, String reason) {
        health = health.collected(result, reason);
    }

    /** Runs after gather, before first send; an absent peer channel is still UNKNOWN here. */
    public static String loginRejection(Connection connection) {
        var current = health;
        boolean mandatory = required();
        var probe = LoginPayloadProbe.inspect(connection, CHANNEL);
        String reason = LoginPolicy.rejection(mandatory, current.channelRegistered(), current.payloadListenerRegistered(),
                current.gatherHooked(), OrderGuardMod.config().sendLayoutOnLogin, probe.state() == LoginPayloadProbe.State.COLLECTED);
        observe(connection, 0, 0, reason == null ? LoginTransportHealth.Phase.NEGOTIATING : LoginTransportHealth.Phase.REJECTED,
                probe.state() == LoginPayloadProbe.State.COLLECTED ? LoginTransportHealth.Payload.COLLECTED
                        : probe.state() == LoginPayloadProbe.State.MISSING ? LoginTransportHealth.Payload.MISSING : LoginTransportHealth.Payload.INSPECTION_FAILED,
                reason == null ? probe.reason() : reason);
        if (reason != null) return "序衡无法保证本次登录的职业/天赋序号一致（" + reason + "）。请检查服务端日志和同步配置。";
        if (!mandatory && (!current.channelRegistered() || !current.payloadListenerRegistered() || !current.gatherHooked()
                || !OrderGuardMod.config().sendLayoutOnLogin || probe.state() != LoginPayloadProbe.State.COLLECTED))
            OrderGuardMod.LOG.warn("[序衡] 本次登录按可选策略继续；未保证双端职业/天赋序号一致：{}", probe.reason());
        return null;
    }

    private static void onLoginPayload(NetworkEvent.LoginPayloadEvent event) {
        NetworkEvent.Context context = event.getSource().get();
        Connection connection = context.getNetworkManager();
        try {
            if (connection == null || !connection.isConnected()) return;
            if (context.getDirection() != NetworkDirection.LOGIN_TO_CLIENT) {
                observe(connection, 0, 0, LoginTransportHealth.Phase.REJECTED,
                        LoginTransportHealth.Payload.INSPECTION_FAILED, "INVALID_LOGIN_DIRECTION");
                connection.disconnect(Component.literal("序衡拒绝了方向不符的布局载荷。"));
                return;
            }
            LayoutPayload payload = LayoutPayload.decode(event.getPayload());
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
                    if (previous.fingerprint().equals(payload.contractDigest())) return;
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
            context.enqueueWork(() -> apply(connection, session, payload));
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 主机布局载荷无效，已中止连接", failure);
            observe(connection, 0, 0, LoginTransportHealth.Phase.REJECTED, LoginTransportHealth.Payload.INSPECTION_FAILED, "INVALID_LOGIN_PAYLOAD");
            if (connection != null) connection.disconnect(Component.literal("序衡收到无效的主机布局，请检查双端版本与日志。"));
        } finally { context.setPacketHandled(true); }
    }
    private static void apply(Connection connection, ClientSession session, LayoutPayload payload) {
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
                if (outcome.failed || (!outcome.aligned && OrderGuardMod.config().strictFullMatch))
                    rejection = outcome.message() + "\n本次连接已中止，请检查双端 DLC 与 logs/orderguard-report.json。";
            }
            // Connection.disconnect awaits Netty close, so never hold the cross-table monitor here.
            if (rejection != null) connection.disconnect(Component.literal(rejection));
        } catch (Throwable failure) {
            observe(connection, session.id(), session.token().operationId(), LoginTransportHealth.Phase.REJECTED, LoginTransportHealth.Payload.INSPECTION_FAILED, "ADOPTION_FAILED");
            OrderGuardMod.LOG.error("[序衡] 主机布局处理失败，已中止连接", failure);
            connection.disconnect(Component.literal("序衡无法处理主机布局，请检查客户端日志。"));
        }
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
