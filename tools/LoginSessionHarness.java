import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.net.*;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.client.ClientHint;
import com.immortaladdon.orderguard.content.ContentClientState;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import net.minecraft.network.*;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.common.util.LogicalSidedProvider;
import net.minecraftforge.network.*;
import net.minecraftforge.network.event.EventNetworkChannel;

/** Real LayoutSync listener -> actual Context queue -> actual OrderGuard; only table/I/O ports are fixtures. */
public final class LoginSessionHarness {
    private static int checks;
    private static final LoginQueue queue = new LoginQueue(Thread.currentThread());
    private static final List<Connection> connections = new ArrayList<>();
    private static Object instance;
    private static FakeTable profession, talent;

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("--expect-artifact")) {
            java.nio.file.Path expected = java.nio.file.Path.of(args[1]).toRealPath();
            for (Class<?> type : List.of(LayoutSync.class, OrderGuard.class, LayoutPayload.class, LoginPolicy.class, ClientHint.class, ContentClientState.class)) {
                java.nio.file.Path actual = java.nio.file.Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
                check(actual.equals(expected), "final candidate owns runtime class " + type.getSimpleName());
            }
        }
        setDist(Dist.DEDICATED_SERVER);
        Field provider = LogicalSidedProvider.class.getDeclaredField("clientSide"); provider.setAccessible(true);
        Object previousProvider = provider.get(LogicalSidedProvider.WORKQUEUE);
        provider.set(LogicalSidedProvider.WORKQUEUE, (Function<Object, Object>) ignored -> queue);
        try {
            resetTables(); LayoutSync.register();
            check(LayoutSync.health().channelRegistered() && LayoutSync.health().payloadListenerRegistered() && LayoutSync.gatherHooked(), "production registration and real gather hook available");
            Field channel = LayoutSync.class.getDeclaredField("channel"); channel.setAccessible(true);
            Field owner = EventNetworkChannel.class.getDeclaredField("instance"); owner.setAccessible(true);
            instance = owner.get(channel.get(null));
            readinessAndCollection();
            staleReconnect();
            lateLogout();
            wrongDirectionAndConflicts();
            disconnectAndInvalidPayload();
            skippedAndFailure();
            checkAndAdoptAtomic();
            System.out.println("LOGIN SESSION PASS (" + checks + " checks)");
        } finally {
            closeSessions();
            provider.set(LogicalSidedProvider.WORKQUEUE, previousProvider);
            for (Connection connection : connections) ((EmbeddedChannel) connection.channel()).finishAndReleaseAll();
        }
    }

    private static void readinessAndCollection() throws Exception {
        Connection connection = connection();
        setMessages(connection, collect());
        check(LayoutSync.health().collection() == LoginTransportHealth.Collection.COLLECTED, "real production gather records COLLECTED");
        check(LayoutSync.loginRejection(connection) == null, "required connection with exact collected payload admitted");
        check(LayoutSync.connectionHealth(connection).peer() == LoginTransportHealth.Peer.UNKNOWN, "pre-map peer remains UNKNOWN");
        setPeerChannels(connection, Map.of(LayoutSync.CHANNEL, "og1"));
        check(LayoutSync.connectionHealth(connection).peer() == LoginTransportHealth.Peer.PRESENT && LayoutSync.remoteInstalled(connection), "diagnostic refresh sees actual compatible channel map");
        setPeerChannels(connection, Map.of());
        check(LayoutSync.connectionHealth(connection).peer() == LoginTransportHealth.Peer.ABSENT && !LayoutSync.remoteInstalled(connection), "diagnostic refresh distinguishes known absent channel map");
        setPeerChannels(connection, Map.of(LayoutSync.CHANNEL, "og0"));
        check(LayoutSync.connectionHealth(connection).peer() == LoginTransportHealth.Peer.INCOMPATIBLE && !LayoutSync.remoteInstalled(connection), "diagnostic refresh reports explicit incompatible version");
        OrderGuardMod.config.sendLayoutOnLogin = false;
        setMessages(connection, collect());
        check(LayoutSync.health().collection() == LoginTransportHealth.Collection.SKIPPED, "send-disabled production gather explicitly skipped");
        check(LayoutSync.loginRejection(connection).contains("LOGIN_SENDING_DISABLED"), "required send-disabled connection rejected before world");
        OrderGuardMod.config.sendLayoutOnLogin = true;
        setMessages(connection, List.of());
        check(LayoutSync.loginRejection(connection).contains("LOGIN_PAYLOAD_NOT_COLLECTED"), "required omitted current-connection payload rejected");
        OrderGuardMod.config.requireClientOnDedicatedServer = false;
        check(LayoutSync.loginRejection(connection) == null, "explicit optional policy preserves missing-payload path");
        OrderGuardMod.config.requireClientOnDedicatedServer = true;
        setDist(Dist.CLIENT);
        check(LayoutSync.loginRejection(connection) == null, "integrated-side policy preserves optional path");
        setDist(Dist.DEDICATED_SERVER);
        Field field = LayoutSync.class.getDeclaredField("health"); field.setAccessible(true);
        LoginTransportHealth healthy = LayoutSync.health();
        field.set(null, new LoginTransportHealth(true, true, false, "CONTROLLED_HOOK_FAILURE", 0, LoginTransportHealth.Collection.NEVER, ""));
        setMessages(connection, List.of());
        check(LayoutSync.loginRejection(connection).contains("GATHER_NOT_HOOKED"), "production hook-failure health blocks required negotiation");
        field.set(null, healthy);
    }

    private static void lateLogout() throws Exception {
        resetTables();
        LayoutPayload first = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        LayoutPayload second = payload(List.of("A", "B", "C"), List.of("a", "c", "b"));
        Connection old = connection(), current = connection();
        deliver(old, first.toBytes()); queue.drain();
        deliver(current, second.toBytes());
        ContentClientState.adopt("P:B", true, true, "new session cache");
        long operation = OrderGuard.state().operationId(); int revision = ContentClientState.revision;
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(null, null, old));
        check(OrderGuard.state().operationId() == operation && ContentClientState.revision == revision,
                "actual late logout A cannot clear OrderGuard token or content cache after B queued");
        check(LayoutSync.connectionHealth(current).phase() == LoginTransportHealth.Phase.QUEUED,
                "actual late logout A keeps B queued session alive");
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(null, null, null));
        check(OrderGuard.state().operationId() == operation && ContentClientState.revision == revision,
                "connectionless logout cannot claim new current-session token");
        check(!LayoutSync.clearClientSession(OrderGuard.state().token()),
                "connectionless restoration cannot retire a still-connected queued login");
        queue.drain();
        check(OrderGuard.lastAdopt() != null && OrderGuard.lastAdopt().hostFingerprint.equals(second.fingerprint)
                && LayoutSync.connectionHealth(current).phase() == LoginTransportHealth.Phase.APPLIED,
                "B adoption completes after actual delayed A logout event");
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(null, null, old));
        check(OrderGuard.lastAdopt() != null && ContentClientState.revision == revision,
                "repeated retired A logout preserves B adopted result and content cache");
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(null, null, current));
        check(OrderGuard.lastAdopt() == null && ContentClientState.revision == revision + 1
                && LayoutSync.connectionHealth(current).phase() == LoginTransportHealth.Phase.CLOSED,
                "actual current B logout clears only its owned session and shared state");
    }

    private static void wrongDirectionAndConflicts() throws Exception {
        resetTables();
        LayoutPayload first = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        LayoutPayload different = payload(List.of("A", "B", "C"), List.of("a", "c", "b"));
        Connection valid = connection(), wrong = connection();
        deliver(valid, first.toBytes()); long operation = OrderGuard.state().operationId();
        deliver(wrong, new byte[]{99}, NetworkDirection.LOGIN_TO_SERVER);
        check(!wrong.isConnected() && OrderGuard.state().operationId() == operation
                && LayoutSync.connectionHealth(wrong).reason().equals("INVALID_LOGIN_DIRECTION"),
                "wrong-direction actual event rejects before decoding or reserving an operation");
        queue.drain();
        check(LayoutSync.connectionHealth(valid).phase() == LoginTransportHealth.Phase.APPLIED,
                "wrong-direction event cannot retire an existing valid queued session");

        resetTables(); Connection pending = connection(); int writes = profession.writes + talent.writes;
        deliver(pending, first.toBytes()); operation = OrderGuard.state().operationId();
        deliver(pending, first.toBytes());
        check(OrderGuard.state().operationId() == operation, "same pending layout remains idempotent");
        deliver(pending, different.toBytes());
        check(!pending.isConnected() && OrderGuard.state().operationId() == operation
                && LayoutSync.connectionHealth(pending).reason().equals("CONFLICTING_LOGIN_PAYLOAD"),
                "conflicting pending duplicate retires and disconnects without a new operation");
        queue.drain();
        check(profession.writes + talent.writes == writes && OrderGuard.lastAdopt() == null,
                "conflicting pending duplicate invalidates first queued mutation");

        resetTables(); Connection applied = connection();
        deliver(applied, first.toBytes()); queue.drain(); writes = profession.writes + talent.writes;
        deliver(applied, different.toBytes()); queue.drain();
        check(!applied.isConnected() && profession.writes + talent.writes == writes
                && OrderGuard.lastAdopt().hostFingerprint.equals(first.fingerprint),
                "conflicting completed duplicate disconnects without adopting second layout");
    }

    private static void staleReconnect() throws Exception {
        resetTables();
        LayoutPayload first = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        LayoutPayload second = payload(List.of("A", "B", "C"), List.of("a", "c", "b"));
        Connection old = connection(), current = connection();
        int writes = profession.writes + talent.writes;
        long generation = OrderGuard.generation();
        deliver(old, first.toBytes());
        check(LayoutSync.connectionHealth(old).phase() == LoginTransportHealth.Phase.QUEUED && profession.writes + talent.writes == writes, "listener queues without mutating tables on network thread");
        deliver(current, second.toBytes());
        long operation = OrderGuard.state().operationId();
        deliver(old, first.toBytes());
        check(OrderGuard.state().operationId() == operation, "late payload on retired old connection cannot reserve newer operation");
        queue.drain();
        check(OrderGuard.frozen().equals(second.tables) && OrderGuard.lastAdopt().hostFingerprint.equals(second.fingerprint), "old queued callback cannot overwrite current connection layout");
        check(OrderGuard.generation() == generation + 1, "only current connection publishes a layout generation");
        check(LayoutSync.connectionHealth(old).phase() == LoginTransportHealth.Phase.STALE && LayoutSync.connectionHealth(current).phase() == LoginTransportHealth.Phase.APPLIED, "bounded per-connection observations distinguish stale and applied");
        operation = OrderGuard.state().operationId();
        deliver(current, second.toBytes()); queue.drain();
        check(OrderGuard.state().operationId() == operation, "duplicate current connection payload does not reopen completed session");
    }

    private static void disconnectAndInvalidPayload() throws Exception {
        resetTables(); Connection connection = connection();
        LayoutPayload value = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        int writes = profession.writes + talent.writes;
        deliver(connection, value.toBytes());
        connection.channel().close().syncUninterruptibly(); queue.drain();
        check(profession.writes + talent.writes == writes && LayoutSync.connectionHealth(connection).phase() == LoginTransportHealth.Phase.STALE, "disconnected queued session never writes or publishes adoption");
        Connection invalid = connection(); long operation = OrderGuard.state().operationId();
        deliver(invalid, new byte[]{99});
        check(!invalid.isConnected() && OrderGuard.state().operationId() == operation, "invalid login codec disconnects before operation reservation");
        Connection cleared = connection();
        deliver(cleared, value.toBytes());
        synchronized (OrderGuard.class) {
            check(LayoutSync.clearClientSession(cleared), "current pending connection owns cleanup");
            OrderGuard.clearAdopt();
        }
        queue.drain();
        check(profession.writes + talent.writes == writes && OrderGuard.lastAdopt() == null, "client cleanup invalidates pending session and state token");
    }

    private static void skippedAndFailure() throws Exception {
        resetTables(); Connection skipped = connection();
        LayoutPayload value = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        OrderGuardMod.config.adoptHostLayout = false;
        int writes = profession.writes + talent.writes;
        deliver(skipped, value.toBytes()); queue.drain();
        check(profession.writes + talent.writes == writes && LayoutSync.connectionHealth(skipped).phase() == LoginTransportHealth.Phase.SKIPPED, "explicit disabled adoption is recorded SKIPPED, never APPLIED");
        OrderGuardMod.config.adoptHostLayout = true;
        resetTables(); talent.failWrite = true;
        Connection failure = connection();
        deliver(failure, value.toBytes()); queue.drain();
        check(!failure.isConnected() && OrderGuard.lastAdopt().failed && OrderGuard.payload() == null, "actual later-table write failure rejects connection and suppresses payload");
        check(profession.keys().equals(List.of("A", "B", "C")), "actual earlier-table rollback restored original order");
    }

    private static void checkAndAdoptAtomic() throws Exception {
        resetTables(); Connection first = connection(), second = connection();
        LayoutPayload value = payload(List.of("A", "C", "B"), List.of("a", "c", "b"));
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Thread> contender = new AtomicReference<>();
        profession.duringApply = () -> {
            check(Thread.holdsLock(OrderGuard.class), "actual table apply still owns cross-table OrderGuard monitor");
            Thread thread = new Thread(() -> {
                try { dispatch(second, value.toBytes()); } catch (Throwable error) { failure.set(error); }
            }, "controlled-competing-login");
            contender.set(thread); thread.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (thread.getState() != Thread.State.BLOCKED && thread.isAlive() && System.nanoTime() < deadline) Thread.onSpinWait();
            check(thread.getState() == Thread.State.BLOCKED, "competing connection cannot retire session between token check and actual table write");
            var blocked = java.lang.management.ManagementFactory.getThreadMXBean().getThreadInfo(thread.getId());
            check(blocked != null && blocked.getLockInfo() != null
                    && blocked.getLockInfo().getIdentityHashCode() == System.identityHashCode(OrderGuard.class)
                    && blocked.getLockOwnerId() == Thread.currentThread().getId(),
                    "competing login blocks on the exact OrderGuard monitor owned by table writer");
            profession.duringApply = null;
        };
        deliver(first, value.toBytes()); queue.drain();
        Thread thread = contender.get(); if (thread != null) thread.join(5000);
        check(thread != null && !thread.isAlive() && failure.get() == null, "competing login proceeds after adoption releases monitor without deadlock");
        queue.drain();
        check(LayoutSync.connectionHealth(second).phase() == LoginTransportHealth.Phase.APPLIED, "serialized later connection reaches actual adoption");
    }

    private static void resetTables() {
        closeSessions();
        net.minecraft.client.Minecraft.getInstance().connection = null;
        net.minecraft.client.Minecraft.getInstance().screen = null;
        net.minecraft.client.Minecraft.getInstance().server = null;
        try {
            Field pending = ClientHint.class.getDeclaredField("restorePending"); pending.setAccessible(true); pending.setBoolean(null, false);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
        OrderGuardMod.config.enabled = true; OrderGuardMod.config.reorder = true; OrderGuardMod.config.sendLayoutOnLogin = true;
        OrderGuardMod.config.requireClientOnDedicatedServer = true; OrderGuardMod.config.adoptHostLayout = true;
        OrderGuardMod.config.lockCoreSegment = false; OrderGuardMod.config.semanticTalentOrder = false; OrderGuardMod.config.writeReport = false;
        Tables.TEST.clear(); profession = new FakeTable("profession", List.of("A", "B", "C")); talent = new FakeTable("talent", List.of("a", "b", "c"));
        Tables.TEST.put("profession", profession); Tables.TEST.put("talent", talent);
        OrderGuard.normalize("login-fixture-reset", true);
    }

    private static void closeSessions() {
        for (Connection connection : connections) if (connection.isConnected()) connection.channel().close().syncUninterruptibly();
        OrderGuard.releaseServerLayout();
        LayoutSync.clearClientSession(OrderGuard.state().token()); OrderGuard.clearAdopt();
    }

    private static LayoutPayload payload(List<String> profession, List<String> talent) {
        LinkedHashMap<String, List<String>> tables = new LinkedHashMap<>(); tables.put("profession", profession); tables.put("talent", talent);
        return LayoutPayload.of(tables, "login-session-harness", Fingerprint.hash(tables));
    }

    private static Connection connection() throws Exception {
        Connection connection = new Connection(PacketFlow.CLIENTBOUND);
        Field field = Connection.class.getDeclaredField("channel"); field.setAccessible(true); field.set(connection, new EmbeddedChannel());
        connections.add(connection); return connection;
    }

    private static void setDist(Dist dist) throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Field field = Class.forName("net.minecraftforge.fml.loading.FMLEnvironment").getDeclaredField("dist");
        unsafe.putObject(unsafe.staticFieldBase(field), unsafe.staticFieldOffset(field), dist);
    }

    private static void setMessages(Connection connection, List<NetworkRegistry.LoginPayload> messages) throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Class<?> handler = Class.forName("net.minecraftforge.network.HandshakeHandler"); Object value = unsafe.allocateInstance(handler);
        Field list = handler.getDeclaredField("messageList"); list.setAccessible(true); list.set(value, messages);
        Field keyField = Class.forName("net.minecraftforge.network.NetworkConstants").getDeclaredField("FML_HANDSHAKE_HANDLER"); keyField.setAccessible(true);
        @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) keyField.get(null);
        connection.channel().attr(key).set(value);
    }

    private static void setPeerChannels(Connection connection, Map<net.minecraft.resources.ResourceLocation, String> channels) throws Exception {
        Field keyField = Class.forName("net.minecraftforge.network.NetworkConstants").getDeclaredField("FML_CONNECTION_DATA"); keyField.setAccessible(true);
        @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) keyField.get(null);
        Constructor<?> constructor = ConnectionData.class.getDeclaredConstructor(Map.class, Map.class); constructor.setAccessible(true);
        connection.channel().attr(key).set(constructor.newInstance(Map.of(), channels));
    }

    private static List<NetworkRegistry.LoginPayload> collect() throws Exception {
        List<NetworkRegistry.LoginPayload> result = new ArrayList<>();
        Method method = instance.getClass().getDeclaredMethod("dispatchGatherLogin", List.class, boolean.class); method.setAccessible(true);
        method.invoke(instance, result, false); return result;
    }

    private static void deliver(Connection connection, byte[] data) throws Exception {
        deliver(connection, data, NetworkDirection.LOGIN_TO_CLIENT);
    }

    private static void deliver(Connection connection, byte[] data, NetworkDirection direction) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread network = new Thread(() -> { try { dispatch(connection, data, direction); } catch (Throwable error) { failure.set(error); } }, "controlled-layout-network");
        network.start(); network.join(5000);
        if (network.isAlive()) throw new AssertionError("network callback deadlock");
        if (failure.get() != null) throw new AssertionError(failure.get());
    }

    private static void dispatch(Connection connection, byte[] data) throws Exception {
        dispatch(connection, data, NetworkDirection.LOGIN_TO_CLIENT);
    }

    private static void dispatch(Connection connection, byte[] data, NetworkDirection direction) throws Exception {
        Constructor<NetworkEvent.Context> constructor = NetworkEvent.Context.class.getDeclaredConstructor(Connection.class, NetworkDirection.class, int.class); constructor.setAccessible(true);
        NetworkEvent.Context context = constructor.newInstance(connection, direction, 0);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        try {
            Constructor<NetworkEvent.LoginPayloadEvent> payloadConstructor = NetworkEvent.LoginPayloadEvent.class.getDeclaredConstructor(FriendlyByteBuf.class, Supplier.class, int.class);
            payloadConstructor.setAccessible(true);
            NetworkEvent.LoginPayloadEvent event = payloadConstructor.newInstance(buffer, (Supplier<NetworkEvent.Context>) () -> context, 0);
            Method method = instance.getClass().getDeclaredMethod("dispatchLoginPacket", NetworkEvent.LoginPayloadEvent.class); method.setAccessible(true);
            method.invoke(instance, event);
            if (!context.getPacketHandled()) throw new AssertionError("production listener did not mark actual packet handled");
        } finally { buffer.release(); }
    }

    private static final class LoginQueue extends BlockableEventLoop<Runnable> {
        private final Thread owner;
        LoginQueue(Thread owner) { super("controlled-login-session"); this.owner = owner; }
        @Override protected Runnable wrapRunnable(Runnable value) { return value; }
        @Override protected boolean shouldRun(Runnable value) { return true; }
        @Override protected Thread getRunningThread() { return owner; }
        void drain() { runAllTasks(); }
    }

    private static final class FakeTable implements ManagedTable {
        final String id; final List<String> baseline; List<Entry> entries = new ArrayList<>(); int writes; boolean failWrite; Runnable duringApply;
        FakeTable(String id, List<String> baseline) { this.id = id; this.baseline = baseline;
            for (int index = 0; index < baseline.size(); index++) entries.add(new Entry(baseline.get(index), baseline.get(index), new Object(), index, index)); }
        public String id() { return id; } public boolean rewritable() { return true; } public List<String> baseline() { return baseline; } public String describe() { return id; }
        public Snapshot snapshot(boolean caches, List<String> notes) { return new Snapshot(entries, entries.size(), List.of(), List.of()); }
        public void apply(Snapshot before, List<Entry> ordered, List<String> notes) {
            if (duringApply != null) duringApply.run(); writes++; if (failWrite) throw new IllegalStateException("controlled later-table failure");
            entries = new ArrayList<>(); for (int index = 0; index < ordered.size(); index++) { Entry value = ordered.get(index); entries.add(new Entry(value.key, value.tieBreak, value.element, index, index, value.metadata)); }
        }
        List<String> keys() { return entries.stream().map(value -> value.key).toList(); }
    }
    private static void check(boolean result, String message) { checks++; if (!result) throw new AssertionError(message); System.out.println("PASS " + message); }
}
