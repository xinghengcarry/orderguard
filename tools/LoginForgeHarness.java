import com.immortaladdon.orderguard.net.LoginPolicy;
import com.immortaladdon.orderguard.net.LoginPayloadProbe;
import com.immortaladdon.orderguard.net.LoginTransportHealth;
import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import net.minecraft.network.Connection;
import net.minecraft.network.ConnectionProtocol;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraftforge.accesstransformer.AccessTransformerEngine;
import net.minecraftforge.common.util.LogicalSidedProvider;
import net.minecraftforge.eventbus.EventSubclassTransformer;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.network.*;
import net.minecraftforge.network.event.EventNetworkChannel;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Real Forge event/predicate execution plus bytecode timing checks, without a game world. */
public final class LoginForgeHarness {
    private static int checks;
    private static final ResourceLocation CHANNEL = new ResourceLocation("loginharness", "layout");
    private static final boolean[] policy = {true, true, true, true}; // dedicated/enabled/reorder/required

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("--prepare")) {
            prepareFixtures(Path.of(args[1]), Path.of(args[2]), Path.of(args[3]));
            return;
        }
        if (args.length == 2 && args[0].equals("--expect-artifact")) {
            Path expected = Path.of(args[1]).toRealPath();
            for (Class<?> type : List.of(LoginPolicy.class, LoginPayloadProbe.class, LoginTransportHealth.class)) {
                Path actual = Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
                check(actual.equals(expected), "final candidate owns runtime class " + type.getSimpleName());
            }
            Class<?> entry = Class.forName("com.immortaladdon.orderguard.OrderGuardMod", false,
                    LoginForgeHarness.class.getClassLoader());
            check(Path.of(entry.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath().equals(expected),
                    "final candidate owns actual negotiation entry point");
            releaseLoginBranch();
        }
        versionPredicates();
        collectionFaults();
        connectionObservation();
        perConnectionCollection();
        negotiationFuture();
        loginDisconnect();
        clientQueue();
        temporalBytecode();
        System.out.println("LOGIN FORGE PASS (" + checks + " checks)");
    }

    private static void versionPredicates() throws Exception {
        registry().clear();
        Predicate<String> accepts = value -> LoginPolicy.accepts(value,
                LoginPolicy.required(policy[0], policy[1], policy[2], policy[3]),
                NetworkRegistry.ABSENT.version(), NetworkRegistry.ACCEPTVANILLA);
        EventNetworkChannel channel = NetworkRegistry.newEventChannel(CHANNEL, () -> "og1",
                NetworkRegistry.acceptMissingOr("og1"), accepts);
        check(validate(true, Map.of(CHANNEL, "og1")).isEmpty(), "current protocol accepted by actual server validation");
        check(validate(true, Map.of()).containsKey(CHANNEL), "required missing channel rejected by actual Forge map validation");
        check(validate(true, Map.of(CHANNEL, "og0")).containsKey(CHANNEL), "old incompatible protocol rejected");
        check(NetworkRegistry.getServerNonVanillaNetworkMods().contains(CHANNEL.toString()), "required vanilla path rejected by actual registry predicate");
        for (int disabled : new int[]{0, 1, 2, 3}) {
            Arrays.fill(policy, true); policy[disabled] = false;
            check(validate(true, Map.of()).isEmpty(), "missing allowed for policy dimension " + disabled);
            check(validate(true, Map.of(CHANNEL, "og1")).isEmpty(), "current protocol preserved for policy dimension " + disabled);
            check(validate(true, Map.of(CHANNEL, "og0")).containsKey(CHANNEL), "unknown protocol still rejected for policy dimension " + disabled);
            check(!NetworkRegistry.getServerNonVanillaNetworkMods().contains(CHANNEL.toString()), "vanilla allowed for policy dimension " + disabled);
        }
        Arrays.fill(policy, true);
        check(validate(false, Map.of()).isEmpty(), "client-side acceptsMissing remains unchanged");
        check(validate(false, Map.of(CHANNEL, "og1")).isEmpty(), "client current protocol accepted");
        check(validate(false, Map.of(CHANNEL, "og0")).containsKey(CHANNEL), "client unknown protocol rejected");
        boolean duplicate = false;
        try { NetworkRegistry.newEventChannel(CHANNEL, () -> "og1", accepts, accepts); }
        catch (IllegalArgumentException expected) { duplicate = true; }
        check(duplicate, "actual duplicate registration fails");
        Field locked = NetworkRegistry.class.getDeclaredField("lock"); locked.setAccessible(true);
        locked.setBoolean(null, true);
        try {
            boolean failed = false;
            try { NetworkRegistry.newEventChannel(new ResourceLocation("loginharness", "locked"), () -> "og1", accepts, accepts); }
            catch (IllegalArgumentException expected) { failed = true; }
            check(failed, "actual locked registration fails");
        } finally { locked.setBoolean(null, false); }
    }

    private static void collectionFaults() throws Exception {
        registry().clear();
        EventNetworkChannel channel = NetworkRegistry.newEventChannel(CHANNEL, () -> "og1",
                NetworkRegistry.acceptMissingOr("og1"), NetworkRegistry.acceptMissingOr("og1"));
        check(gather().isEmpty(), "registered channel with omitted hook collects no payload");
        check(validate(true, Map.of()).isEmpty(), "existing acceptsMissing permits absent client despite empty collection");
        Field field = EventNetworkChannel.class.getDeclaredField("instance"); field.setAccessible(true);
        Object instance = field.get(channel);
        Method hook = instance.getClass().getMethod("addGatherListener", Consumer.class);
        hook.invoke(instance, (Consumer<NetworkEvent.GatherLoginPayloadsEvent>) LoginForgeHarness::collect);
        List<NetworkRegistry.LoginPayload> result = gather();
        check(result.size() == 1, "actual private-instance hook reaches real gather bus");
        check(result.get(0).getChannelName().equals(CHANNEL), "collection has exact layout channel");
        check(!result.get(0).needsResponse(), "collection uses four-argument needsResponse=false");
        check(Arrays.stream(NetworkEvent.GatherLoginPayloadsEvent.class.getDeclaredFields())
                .noneMatch(value -> Connection.class.isAssignableFrom(value.getType())), "gather has no per-connection identity");
        check("GATHER_NOT_HOOKED".equals(LoginPolicy.rejection(true, true, true, false, true, false)), "required missing hook is explicit readiness rejection");
        check("LOGIN_SENDING_DISABLED".equals(LoginPolicy.rejection(true, true, true, true, false, false)), "required send-disabled config is explicit rejection");
        check("LOGIN_PAYLOAD_NOT_COLLECTED".equals(LoginPolicy.rejection(true, true, true, true, true, false)), "required no collection cannot count as delivered");
        check(LoginPolicy.rejection(false, false, false, false, false, false) == null, "optional policy keeps allowed path");
        registry().clear();
        EventNetworkChannel broken = NetworkRegistry.newEventChannel(CHANNEL, () -> "og1",
                NetworkRegistry.acceptMissingOr("og1"), NetworkRegistry.acceptMissingOr("og1"));
        Object brokenInstance = field.get(broken);
        hook.invoke(brokenInstance, (Consumer<NetworkEvent.GatherLoginPayloadsEvent>) LoginForgeHarness::failCollection);
        try {
            check(gather().isEmpty(), "collector exception cannot produce a layout entry");
        } catch (InvocationTargetException failure) {
            check(failure.getCause() != null, "actual event bus propagates collector failure for diagnostics");
        }
    }

    private static void collect(NetworkEvent.GatherLoginPayloadsEvent event) {
        event.add(null, CHANNEL, "orderguard-layout", false);
    }

    private static void failCollection(NetworkEvent.GatherLoginPayloadsEvent event) {
        throw new IllegalStateException("controlled collector failure");
    }

    private static void connectionObservation() throws Exception {
        registry().clear();
        EventNetworkChannel channel = NetworkRegistry.newEventChannel(CHANNEL, () -> "og1",
                NetworkRegistry.acceptMissingOr("og1"), NetworkRegistry.acceptMissingOr("og1"));
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel netty = new EmbeddedChannel();
        Field transport = Connection.class.getDeclaredField("f_129468_"); transport.setAccessible(true); transport.set(connection, netty);
        check(!channel.isRemotePresent(connection), "fresh channel absence means not yet observable");
        Class<?> constants = Class.forName("net.minecraftforge.network.NetworkConstants");
        Field connectionData = constants.getDeclaredField("FML_CONNECTION_DATA"); connectionData.setAccessible(true);
        @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) connectionData.get(null);
        Constructor<?> constructor = ConnectionData.class.getDeclaredConstructor(Map.class, Map.class); constructor.setAccessible(true);
        netty.attr(key).set(constructor.newInstance(Map.of(), Map.of(CHANNEL, "og1")));
        check(channel.isRemotePresent(connection), "actual channel presence after channel map arrives");
        netty.attr(key).set(constructor.newInstance(Map.of(), Map.of()));
        check(!channel.isRemotePresent(connection), "known map without channel means absent");
        netty.attr(key).set(constructor.newInstance(Map.of(), Map.of(CHANNEL, "og0")));
        check(channel.isRemotePresent(connection), "presence alone does not validate incompatible version");
        Connection next = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel nextNetty = new EmbeddedChannel(); transport.set(next, nextNetty);
        check(!channel.isRemotePresent(next), "reconnect starts with independent unknown channel data");
        netty.finishAndReleaseAll(); nextNetty.finishAndReleaseAll();
    }

    private static void negotiationFuture() throws Exception {
        List<Future<Void>> pending = new ArrayList<>();
        PlayerNegotiationEvent event = new PlayerNegotiationEvent(null,
                new GameProfile(new UUID(0, 1), "login-harness"), pending);
        CompletableFuture<Void> barrier = new CompletableFuture<>();
        event.enqueueWork(barrier);
        check(pending.size() == 1 && pending.get(0) == barrier, "actual event future attaches to handshake's supplied list");
        check(!pending.get(0).isDone(), "pending barrier remains explicit and incomplete");
        barrier.complete(null);
        check(pending.get(0).isDone(), "future completion observable without sleeping");
        List<Future<Void>> async = new ArrayList<>();
        PlayerNegotiationEvent work = new PlayerNegotiationEvent(null, null, async);
        Thread current = Thread.currentThread();
        java.util.concurrent.atomic.AtomicReference<Thread> used = new java.util.concurrent.atomic.AtomicReference<>();
        work.enqueueWork(() -> used.set(Thread.currentThread()));
        async.get(0).get(5, TimeUnit.SECONDS);
        check(used.get() != current, "Runnable overload executes outside caller's server thread");
    }

    /** Exercises the real native listener and transport; the release branch is bound below. */
    private static void loginDisconnect() throws Exception {
        String rejection = "序衡无法保证本次登录的职业/天赋序号一致（LOGIN_SENDING_DISABLED）。请检查服务端日志和同步配置。";
        Component reason = Component.m_237113_(rejection);
        List<String> order = new ArrayList<>();
        EmbeddedChannel wire = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
            @Override public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
                order.add("write"); super.write(context, message, promise);
            }
            @Override public void close(ChannelHandlerContext context, ChannelPromise promise) throws Exception {
                order.add("close"); super.close(context, promise);
            }
        });
        Connection connection = loginConnection(PacketFlow.SERVERBOUND, wire);
        ServerLoginPacketListenerImpl listener = new ServerLoginPacketListenerImpl(null, connection);
        connection.m_129505_(listener);
        check(connection.m_129538_() == listener, "negotiating connection exposes actual native login listener");
        listener.m_10053_(reason);
        Object outbound = wire.readOutbound();
        check(outbound instanceof ClientboundLoginDisconnectPacket, "native rejection writes login disconnect packet before close");
        check(order.equals(List.of("write", "close")), "actual transport flushes login rejection before synchronous close");
        check(!connection.m_129536_(), "native rejection closes connection before returning to negotiation tick");
        check(wire.readOutbound() == null, "native rejection emits exactly one disconnect packet");
        ClientboundLoginDisconnectPacket packet = (ClientboundLoginDisconnectPacket) outbound;
        check(packet.m_134819_().getString().equals(rejection), "actual packet retains complete Chinese rejection and machine reason");
        FriendlyByteBuf encoded = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            packet.m_5779_(encoded);
            ClientboundLoginDisconnectPacket decoded = new ClientboundLoginDisconnectPacket(encoded);
            check(decoded.m_134819_().getString().equals(rejection), "native login packet codec round-trips exact rejection");
            EmbeddedChannel clientWire = new EmbeddedChannel();
            Connection client = loginConnection(PacketFlow.CLIENTBOUND, clientWire);
            var clientListener = new net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl(
                    client, null, null, null, false, java.time.Duration.ZERO, ignored -> { });
            decoded.m_5797_(clientListener);
            check(!client.m_129536_() && client.m_129539_().getString().equals(rejection),
                    "actual native client handles server packet with specific rejection reason");
            clientWire.finishAndReleaseAll();
        } finally { encoded.release(); wire.finishAndReleaseAll(); }
        EmbeddedChannel rawWire = new EmbeddedChannel();
        Connection raw = loginConnection(PacketFlow.SERVERBOUND, rawWire);
        raw.m_129507_(reason);
        check(!raw.m_129536_() && rawWire.readOutbound() == null,
                "regression control confirms raw Connection close never transmits rejection");
        rawWire.finishAndReleaseAll();
    }

    private static Connection loginConnection(PacketFlow flow, EmbeddedChannel channel) throws Exception {
        Connection connection = new Connection(flow);
        Field transport = Connection.class.getDeclaredField("f_129468_"); transport.setAccessible(true); transport.set(connection, channel);
        Field address = Connection.class.getDeclaredField("f_129469_"); address.setAccessible(true);
        address.set(connection, new java.net.InetSocketAddress("127.0.0.1", 25565));
        connection.m_129498_(ConnectionProtocol.LOGIN);
        return connection;
    }

    /** Fail old artifacts even when native listener behavior itself is correct. */
    private static void releaseLoginBranch() throws Exception {
        String login = "net/minecraft/server/network/ServerLoginPacketListenerImpl";
        String transport = "net/minecraft/network/Connection";
        MethodNode event = method(node("com/immortaladdon/orderguard/OrderGuardMod"), "playerNegotiating");
        int getListener = call(event, transport, "m_129538_");
        int reject = call(event, login, "m_10053_");
        int fallback = call(event, transport, "m_129507_");
        check(getListener >= 0 && reject > getListener && fallback > reject,
                "final artifact negotiation invokes actual native login disconnect before raw fallback");
        int test = -1;
        for (int index = 0; index < event.instructions.size(); index++)
            if (event.instructions.get(index) instanceof TypeInsnNode type && type.getOpcode() == Opcodes.INSTANCEOF && type.desc.equals(login)) test = index;
        AbstractInsnNode jump = test < 0 ? null : nextOpcode(event.instructions.get(test));
        check(test > getListener && test < reject && jump instanceof JumpInsnNode branch && branch.getOpcode() == Opcodes.IFEQ
                        && event.instructions.indexOf(branch.label) > reject && event.instructions.indexOf(branch.label) < fallback,
                "final artifact type guard routes only non-login listener to raw fallback");
        boolean bypassesFallback = false;
        for (int index = reject + 1; index < fallback; index++)
            if (event.instructions.get(index) instanceof JumpInsnNode branch && branch.getOpcode() == Opcodes.GOTO
                    && event.instructions.indexOf(branch.label) > fallback) bypassesFallback = true;
        check(bypassesFallback, "final artifact native rejection skips raw fallback after native close");
        int layoutCheck = call(event, "com/immortaladdon/orderguard/OrderGuard", "loginRejection");
        int transportCheck = call(event, "com/immortaladdon/orderguard/net/LayoutSync", "loginRejection");
        check(layoutCheck >= 0 && transportCheck > layoutCheck && transportCheck < getListener,
                "final artifact finishes both readiness checks before native disconnect");
        boolean monitor = (event.access & Opcodes.ACC_SYNCHRONIZED) != 0;
        for (var instruction : event.instructions) monitor |= instruction.getOpcode() == Opcodes.MONITORENTER;
        check(!monitor, "final artifact negotiation holds no monitor while native disconnect waits for Netty");
        MethodNode nativeReject = method(node(login), "m_10053_");
        check(call(nativeReject, transport, "m_129512_") >= 0
                        && call(nativeReject, transport, "m_129512_") < call(nativeReject, transport, "m_129507_"),
                "artifact's actual native disconnect target sends packet before closing");
    }

    private static void perConnectionCollection() throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel netty = new EmbeddedChannel();
        Field transport = Connection.class.getDeclaredField("f_129468_"); transport.setAccessible(true); transport.set(connection, netty);
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.NOT_READY, "missing handshake is unknown, never reported collected");
        Class<?> type = Class.forName("net.minecraftforge.network.HandshakeHandler");
        Object handler = unsafe.allocateInstance(type);
        Field messages = type.getDeclaredField("messageList"); messages.setAccessible(true);
        Field keyField = Class.forName("net.minecraftforge.network.NetworkConstants").getDeclaredField("FML_HANDSHAKE_HANDLER"); keyField.setAccessible(true);
        @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) keyField.get(null);
        netty.attr(key).set(handler);
        messages.set(handler, List.of());
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.MISSING, "actual connection handshake without entry is missing");
        var bytes = new net.minecraft.network.FriendlyByteBuf(io.netty.buffer.Unpooled.buffer()); bytes.writeByte(1);
        NetworkRegistry.LoginPayload good = new NetworkRegistry.LoginPayload(bytes, CHANNEL, "orderguard-layout", false);
        messages.set(handler, List.of(good));
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.COLLECTED, "actual connection message list proves exact nonempty collection");
        NetworkRegistry.LoginPayload wrongResponse = new NetworkRegistry.LoginPayload(bytes, CHANNEL, "orderguard-layout", true);
        messages.set(handler, List.of(wrongResponse));
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.INSPECTION_FAILED, "response-demanding layout rejected by proof");
        messages.set(handler, List.of(good, good));
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.MISSING, "duplicate layout not accepted as a valid collection");
        messages.set(handler, null);
        check(LoginPayloadProbe.inspect(connection, CHANNEL).state() == LoginPayloadProbe.State.INSPECTION_FAILED, "unknown list cannot authorize required negotiation");
        bytes.release(); netty.finishAndReleaseAll();
    }

    /** Uses Forge's real AT and event transformer, rather than surrogate network classes. */
    private static void prepareFixtures(Path forge, Path minecraft, Path output) throws Exception {
        EventSubclassTransformer transformer = new EventSubclassTransformer();
        Field loader = EventSubclassTransformer.class.getDeclaredField("gameClassLoader"); loader.setAccessible(true);
        loader.set(transformer, Optional.of(LoginForgeHarness.class.getClassLoader()));
        int count = 0;
        try (var archive = new java.util.jar.JarFile(forge.toFile())) {
            for (var entry : Collections.list(archive.entries())) {
                if (!entry.getName().startsWith("net/minecraftforge/network/NetworkEvent") || !entry.getName().endsWith(".class")) continue;
                ClassNode node = new ClassNode(); new ClassReader(archive.getInputStream(entry)).accept(node, 0);
                if (transformer.transform(node, org.objectweb.asm.Type.getObjectType(node.name)).isEmpty()) continue;
                ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); node.accept(writer);
                Path file = output.resolve(entry.getName()); Files.createDirectories(file.getParent()); Files.write(file, writer.toByteArray()); count++;
            }
            String all = new String(archive.getInputStream(archive.getJarEntry("META-INF/accesstransformer.cfg")).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            String required = all.lines().filter(line -> line.contains("net.minecraft.util.thread.BlockableEventLoop m_18689_")
                    || line.contains("net.minecraft.server.network.ServerLoginPacketListenerImpl f_10021_")).collect(java.util.stream.Collectors.joining("\n"));
            if (required.lines().count() != 2) throw new AssertionError("Forge AT boundary changed");
            Path rules = output.resolve("actual-forge-at.cfg"); Files.createDirectories(output); Files.writeString(rules, required);
            AccessTransformerEngine.INSTANCE.addResource(rules, "login-harness-forge");
        }
        try (var archive = new java.util.jar.JarFile(minecraft.toFile())) {
            for (String name : List.of("net/minecraft/util/thread/BlockableEventLoop", "net/minecraft/server/network/ServerLoginPacketListenerImpl")) {
                ClassNode node = new ClassNode(); new ClassReader(archive.getInputStream(archive.getJarEntry(name + ".class"))).accept(node, 0);
                AccessTransformerEngine.INSTANCE.transform(node, org.objectweb.asm.Type.getObjectType(name));
                ClassWriter writer = new ClassWriter(0); node.accept(writer);
                Path file = output.resolve(name + ".class"); Files.createDirectories(file.getParent()); Files.write(file, writer.toByteArray());
            }
        }
        System.out.println("REAL FORGE PREPARATION PASS (" + count + " event classes; 2 actual access rules)");
    }

    private static void clientQueue() throws Exception {
        LoginQueue queue = new LoginQueue(Thread.currentThread());
        Field provider = LogicalSidedProvider.class.getDeclaredField("serverSide"); provider.setAccessible(true);
        Object original = provider.get(LogicalSidedProvider.WORKQUEUE);
        provider.set(LogicalSidedProvider.WORKQUEUE, (Function<Object, Object>) ignored -> queue);
        try {
            Constructor<NetworkEvent.Context> constructor = NetworkEvent.Context.class.getDeclaredConstructor(Connection.class, NetworkDirection.class, int.class);
            constructor.setAccessible(true);
            NetworkEvent.Context context = constructor.newInstance(null, NetworkDirection.LOGIN_TO_SERVER, 0);
            List<String> order = new ArrayList<>();
            java.util.concurrent.atomic.AtomicReference<CompletableFuture<Void>> task = new java.util.concurrent.atomic.AtomicReference<>();
            Thread network = new Thread(() -> task.set(context.enqueueWork(() -> order.add("adopt"))), "controlled-network-thread");
            network.start(); network.join();
            check(!task.get().isDone() && order.isEmpty(), "actual Context queues adoption without running on network thread");
            Thread packet = new Thread(() -> queue.execute(() -> order.add("first-world-main-task")), "controlled-later-packet");
            packet.start(); packet.join();
            queue.drain();
            check(order.equals(List.of("adopt", "first-world-main-task")), "actual Minecraft work queue preserves earlier adoption order");
            check(task.get().isDone(), "Context returned future completes on queue drain");
            order.clear();
            CompletableFuture<Void> direct = context.enqueueWork(() -> order.add("inline"));
            check(direct.isDone() && order.equals(List.of("inline")), "Context executes immediately on owned loop thread");
        } finally { provider.set(LogicalSidedProvider.WORKQUEUE, original); }
    }

    private static final class LoginQueue extends BlockableEventLoop<Runnable> {
        private final Thread owner;
        LoginQueue(Thread owner) { super("controlled-login-queue"); this.owner = owner; }
        @Override protected Runnable m_6681_(Runnable task) { return task; }
        @Override protected boolean m_6362_(Runnable task) { return true; }
        @Override protected Thread m_6304_() { return owner; }
        void drain() { m_18699_(); }
    }

    private static void temporalBytecode() throws Exception {
        ClassNode handler = node("net/minecraftforge/network/HandshakeHandler");
        MethodNode constructor = method(handler, "<init>");
        check(call(constructor, "gatherLoginPayloads") >= 0, "actual handshake constructor gathers before first tick");
        MethodNode tick = method(handler, "tickServer");
        check(call(tick, "post") < call(tick, "sendServerToClientLoginPacket"), "negotiation event precedes first send");
        check(call(tick, "needsResponse") < call(tick, "sendServerToClientLoginPacket"), "needsResponse consumed before actual send");
        check(fieldIndex(tick, "pendingFutures", Opcodes.GETFIELD) >= 0, "pending futures participate in actual handshake completion");
        MethodNode clientReply = method(handler, "handleClientModListOnServer");
        check(call(clientReply, "validateServerChannels") >= 0 && call(clientReply, "validateServerChannels") < call(clientReply, "m_129507_"),
                "peer version validated before mod-list mismatch disconnect");
        ClassNode wrapper = node("net/minecraftforge/network/LoginWrapper");
        check(call(method(wrapper, "wrapperReceived"), "enqueueWork") < 0, "wrapper never awaits client enqueue future");
        ClassNode context = node("net/minecraftforge/network/NetworkEvent$Context");
        check(call(method(context, "enqueueWork"), "m_18689_") >= 0, "actual Context schedules Forge work queue offthread");
        ClassNode negotiation = node("net/minecraftforge/event/entity/player/PlayerNegotiationEvent");
        check(negotiation.methods.stream().anyMatch(value -> value.name.equals("enqueueWork") && call(value, "runAsync") >= 0), "Runnable overload uses common async pool");
        ClassNode server = node("net/minecraft/server/network/ServerLoginPacketListenerImpl");
        check(server.methods.stream().anyMatch(value -> call(value, "tickNegotiation") >= 0), "patched server waits for Forge negotiation before accept");
        ClassNode client = node("net/minecraft/client/multiplayer/ClientPacketListener");
        check(client.methods.stream().anyMatch(value -> value.name.equals("m_5998_") && call(value, "m_131363_") >= 0), "first play login packet schedules on client queue");
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> registry() throws Exception {
        Field field = NetworkRegistry.class.getDeclaredField("instances"); field.setAccessible(true);
        return (Map<Object, Object>) field.get(null);
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> validate(boolean server, Map<ResourceLocation, String> channels) throws Exception {
        Method method = NetworkRegistry.class.getDeclaredMethod(server ? "validateServerChannels" : "validateClientChannels", Map.class);
        method.setAccessible(true); return (Map<Object, Object>) method.invoke(null, channels);
    }

    @SuppressWarnings("unchecked")
    private static List<NetworkRegistry.LoginPayload> gather() throws Exception {
        Method method = NetworkRegistry.class.getDeclaredMethod("gatherLoginPayloads", NetworkDirection.class, boolean.class);
        method.setAccessible(true); return (List<NetworkRegistry.LoginPayload>) method.invoke(null, NetworkDirection.LOGIN_TO_CLIENT, false);
    }

    private static ClassNode node(String name) throws Exception {
        try (var input = LoginForgeHarness.class.getClassLoader().getResourceAsStream(name + ".class")) {
            if (input == null) throw new IllegalStateException(name);
            ClassNode node = new ClassNode(); new ClassReader(input).accept(node, 0); return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(value -> value.name.equals(name)).findFirst().orElseThrow();
    }

    private static int call(MethodNode method, String name) {
        for (int index = 0; index < method.instructions.size(); index++)
            if (method.instructions.get(index) instanceof MethodInsnNode call && call.name.equals(name)) return index;
        return -1;
    }

    private static int call(MethodNode method, String owner, String name) {
        for (int index = 0; index < method.instructions.size(); index++)
            if (method.instructions.get(index) instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) return index;
        return -1;
    }

    private static AbstractInsnNode nextOpcode(AbstractInsnNode instruction) {
        do { instruction = instruction.getNext(); } while (instruction != null && instruction.getOpcode() < 0);
        return instruction;
    }

    private static int fieldIndex(MethodNode method, String name, int opcode) {
        for (int index = 0; index < method.instructions.size(); index++)
            if (method.instructions.get(index) instanceof FieldInsnNode field && field.getOpcode() == opcode && field.name.equals(name)) return index;
        return -1;
    }

    private static void check(boolean result, String message) {
        checks++; if (!result) throw new AssertionError(message); System.out.println("PASS " + message);
    }
}
