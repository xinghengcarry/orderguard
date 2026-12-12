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
import net.minecraftforge.network.simple.SimpleChannel;

/** Real LayoutSync listener -> actual Context queue -> actual OrderGuard; only table/I/O ports are fixtures. */
public final class LoginSessionHarness {
    private static int checks;
    private static final LoginQueue queue = new LoginQueue(Thread.currentThread());
    private static final List<Connection> connections = new ArrayList<>();
    private static Object instance;
    private static FakeTable profession, talent;

    public static void main(String[] args) throws Exception {
        int expectedArg = Arrays.asList(args).indexOf("--expect-artifact");
        if (expectedArg >= 0) {
            java.nio.file.Path expected = java.nio.file.Path.of(args[expectedArg + 1]).toRealPath();
            List<Class<?>> types = new ArrayList<>(List.of(LayoutSync.class, LoginQueryOwnership.class, OrderGuard.class, LayoutPayload.class, LoginPolicy.class, ClientHint.class, ContentClientState.class));
            if (Arrays.asList(args).contains("--combined-hud")) {
                types.add(Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork"));
                types.add(Class.forName("com.immortaladdon.orderguard.debuff.DebuffContract"));
                types.add(Class.forName("com.immortaladdon.orderguard.debuff.DebuffSnapshot"));
            }
            for (Class<?> type : types) {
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
            Field owner = SimpleChannel.class.getDeclaredField("instance"); owner.setAccessible(true);
            instance = owner.get(channel.get(null));
            if (Arrays.asList(args).contains("--combined-hud")) {
                combinedHud();
                System.out.println("LOGIN COMBINED PASS (" + checks + " checks)");
                return;
            }
            readinessAndCollection();
            publicHandshakeRoundTrip();
            serverChallengeIsolation();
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

    private record Combined(Connection server, Connection client, List<java.util.concurrent.Future<Void>> futures,
                            Object wrapper, Object layoutAck, Object hudAck) {}
    private static final net.minecraft.resources.ResourceLocation HUD = new net.minecraft.resources.ResourceLocation("orderguard", "debuff");
    private static void combinedHud() throws Exception {
        Class<?> hud = Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork");
        hud.getMethod("register").invoke(null);
        wrongHelloIndex(LayoutSync.CHANNEL, 0, 1, 5, 9);
        wrongHelloIndex(HUD, 7, 2, 9, 5);
        for (boolean hudFirst : List.of(false, true)) {
            Combined c = combinedChallenge(hudFirst);
            routeWrapped(c.wrapper(), c.server(), hudFirst ? c.hudAck() : c.layoutAck(), NetworkDirection.LOGIN_TO_SERVER);
            check(HandshakeHandler.packetNeedsResponse(c.server(), hudFirst ? 5 : 9)
                            && !HandshakeHandler.packetNeedsResponse(c.server(), hudFirst ? 9 : 5)
                            && HandshakeHandler.packetNeedsResponse(c.server(), 13),
                    "first final ACK releases only its own real index, order hudFirst=" + hudFirst);
            check(c.futures().get(hudFirst ? 1 : 0).isDone() && !c.futures().get(hudFirst ? 0 : 1).isDone(),
                    "first final ACK completes only its own application future");
            routeWrapped(c.wrapper(), c.server(), hudFirst ? c.layoutAck() : c.hudAck(), NetworkDirection.LOGIN_TO_SERVER);
            check(!HandshakeHandler.packetNeedsResponse(c.server(), 5) && !HandshakeHandler.packetNeedsResponse(c.server(), 9)
                            && HandshakeHandler.packetNeedsResponse(c.server(), 13) && c.futures().stream().allMatch(java.util.concurrent.Future::isDone),
                    "both validated ACKs preserve third-party query index and finish both futures");
        }
        Combined wrongHudIndex = combinedChallenge(false);
        inject(wrongHudIndex.wrapper(), wrongHudIndex.server(), 5, NetworkDirection.LOGIN_TO_SERVER,
                ackBody(wrongHudIndex.hudAck(), null), HUD);
        check(!wrongHudIndex.server().isConnected() && HandshakeHandler.packetNeedsResponse(wrongHudIndex.server(), 5)
                        && HandshakeHandler.packetNeedsResponse(wrongHudIndex.server(), 9),
                "HUD ACK at layout index closes connection without releasing either barrier");
        releasePacket(wrongHudIndex.layoutAck()); releasePacket(wrongHudIndex.hudAck());
        Combined wrongHudToken = combinedChallenge(true);
        inject(wrongHudToken.wrapper(), wrongHudToken.server(), 9, NetworkDirection.LOGIN_TO_SERVER,
                ackBody(wrongHudToken.hudAck(), UUID.randomUUID()), HUD);
        check(!wrongHudToken.server().isConnected() && HandshakeHandler.packetNeedsResponse(wrongHudToken.server(), 5)
                        && HandshakeHandler.packetNeedsResponse(wrongHudToken.server(), 9),
                "wrong HUD session token cannot release layout or HUD query");
        releasePacket(wrongHudToken.layoutAck()); releasePacket(wrongHudToken.hudAck());
        Combined old = combinedChallenge(false);
        old.server().channel().close().syncUninterruptibly(); old.client().channel().close().syncUninterruptibly();
        check(old.futures().stream().allMatch(java.util.concurrent.Future::isDone)
                        && old.server().channel().attr(AttributeKey.valueOf("orderguard:layout-pending")).get() == null
                        && old.server().channel().attr(AttributeKey.valueOf("orderguard:debuff-pending")).get() == null,
                "close retires both unfinished futures and removes only connection-owned pending state");
        Combined fresh = combinedChallenge(true);
        routeWrapped(old.wrapper(), old.server(), old.layoutAck(), NetworkDirection.LOGIN_TO_SERVER);
        routeWrapped(old.wrapper(), old.server(), old.hudAck(), NetworkDirection.LOGIN_TO_SERVER);
        check(fresh.server().isConnected() && fresh.futures().stream().noneMatch(java.util.concurrent.Future::isDone)
                        && HandshakeHandler.packetNeedsResponse(fresh.server(), 5) && HandshakeHandler.packetNeedsResponse(fresh.server(), 9),
                "late old-connection ACKs cannot mutate reconnect tokens, indexes or either future");
        routeWrapped(fresh.wrapper(), fresh.server(), fresh.hudAck(), NetworkDirection.LOGIN_TO_SERVER);
        routeWrapped(fresh.wrapper(), fresh.server(), fresh.layoutAck(), NetworkDirection.LOGIN_TO_SERVER);
        check(fresh.futures().stream().allMatch(java.util.concurrent.Future::isDone) && fresh.server().isConnected(),
                "fresh reconnect completes both channels after rejected stale traffic");
    }
    private static void wrongHelloIndex(net.minecraft.resources.ResourceLocation id, int offerType, int helloType, int ownIndex, int foreignIndex) throws Exception {
        resetTables();
        Object source = instance;
        if (id.equals(HUD)) {
            Field field = Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork").getDeclaredField("channel");field.setAccessible(true);
            Field owner = SimpleChannel.class.getDeclaredField("instance");owner.setAccessible(true);source = owner.get(field.get(null));
        }
        List<NetworkRegistry.LoginPayload> offers = new ArrayList<>();
        Method gather = source.getClass().getDeclaredMethod("dispatchGatherLogin", List.class, boolean.class);gather.setAccessible(true);gather.invoke(source, offers, false);
        Connection server = connection();installHandshake(server, List.of(5,9,13));
        List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();var event = new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(server, null, futures);
        LayoutSync.negotiate(event);Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork").getMethod("negotiate", net.minecraftforge.event.entity.player.PlayerNegotiationEvent.class).invoke(null,event);
        Field wrapperField=HandshakeHandler.class.getDeclaredField("loginWrapper");wrapperField.setAccessible(true);Object wrapper=wrapperField.get(null);
        Method send=wrapper.getClass().getDeclaredMethod("sendServerToClientLoginPacket",net.minecraft.resources.ResourceLocation.class,FriendlyByteBuf.class,int.class,Connection.class);send.setAccessible(true);
        FriendlyByteBuf body=new FriendlyByteBuf(offers.get(0).getData().copy());check(body.readUnsignedByte()==offerType,"wrong-index fixture uses real offer for "+id);UUID nonce=body.readUUID();body.release();
        send.invoke(wrapper,id,new FriendlyByteBuf(offers.get(0).getData().copy()),ownIndex,server);
        releasePacket(((EmbeddedChannel)server.channel()).readOutbound());offers.get(0).getData().release();
        check(LoginQueryOwnership.matches(server,id,nonce,ownIndex)&&!LoginQueryOwnership.matches(server,id,nonce,foreignIndex),"public outbound observation binds exact offer nonce/channel/native index "+id);
        FriendlyByteBuf hello=new FriendlyByteBuf(Unpooled.buffer());hello.writeByte(helloType);hello.writeUUID(nonce);
        inject(wrapper,server,foreignIndex,NetworkDirection.LOGIN_TO_SERVER,hello,id);
        check(!server.isConnected()&&HandshakeHandler.packetNeedsResponse(server,ownIndex)&&HandshakeHandler.packetNeedsResponse(server,foreignIndex)&&HandshakeHandler.packetNeedsResponse(server,13),
                "cross-channel first Hello cannot claim any foreign native query: "+id);
        check(futures.stream().allMatch(java.util.concurrent.Future::isDone)&&server.channel().attr(AttributeKey.valueOf("orderguard:login-query-ownership")).get()==null,
                "rejected Hello close retires both futures and outbound ownership: "+id);
    }
    private static Combined combinedChallenge(boolean hudFirst) throws Exception {
        resetTables();
        Class<?> hud = Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork");
        Field hudChannel = hud.getDeclaredField("channel"); hudChannel.setAccessible(true);
        Field owner = SimpleChannel.class.getDeclaredField("instance"); owner.setAccessible(true);
        List<NetworkRegistry.LoginPayload> offers = new ArrayList<>();
        for (Object source : List.of(instance, owner.get(hudChannel.get(null)))) {
            Method gather = source.getClass().getDeclaredMethod("dispatchGatherLogin", List.class, boolean.class); gather.setAccessible(true);
            gather.invoke(source, offers, false);
        }
        check(offers.size() == 2 && offers.stream().allMatch(NetworkRegistry.LoginPayload::needsResponse),
                "actual layout and HUD generators each contribute an indexed response query");
        Connection server = connection(), client = connection(); installHandshake(server, List.of(5, 9, 13));
        List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
        var event = new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(server, null, futures);
        LayoutSync.negotiate(event); hud.getMethod("negotiate", net.minecraftforge.event.entity.player.PlayerNegotiationEvent.class).invoke(null, event);
        check(futures.size() == 2 && futures.stream().noneMatch(java.util.concurrent.Future::isDone), "same negotiation owns two independent incomplete futures");
        Field wrapperField = HandshakeHandler.class.getDeclaredField("loginWrapper"); wrapperField.setAccessible(true); Object wrapper = wrapperField.get(null);
        Method send = wrapper.getClass().getDeclaredMethod("sendServerToClientLoginPacket", net.minecraft.resources.ResourceLocation.class, FriendlyByteBuf.class, int.class, Connection.class); send.setAccessible(true);
        if (hudFirst) Collections.reverse(offers);
        List<Object> descriptors = new ArrayList<>();
        for (NetworkRegistry.LoginPayload offer : offers) {
            int index = offer.getChannelName().equals(HUD) ? 9 : 5;
            send.invoke(wrapper, offer.getChannelName(), new FriendlyByteBuf(offer.getData().copy()), index, server);
            routeWrapped(wrapper, client, ((EmbeddedChannel)server.channel()).readOutbound(), NetworkDirection.LOGIN_TO_CLIENT);
            routeWrapped(wrapper, server, ((EmbeddedChannel)client.channel()).readOutbound(), NetworkDirection.LOGIN_TO_SERVER);
            descriptors.add(((EmbeddedChannel)server.channel()).readOutbound());
            offer.getData().release();
        }
        check(futures.stream().noneMatch(java.util.concurrent.Future::isDone) && HandshakeHandler.packetNeedsResponse(server, 5)
                        && HandshakeHandler.packetNeedsResponse(server, 9) && HandshakeHandler.packetNeedsResponse(server, 13),
                "both Hello responses preserve layout, HUD and foreign-channel barriers");
        // Cross delivery order deliberately differs from offer/Hello order.
        Object first = descriptors.get(0), second = descriptors.get(1);
        routeWrapped(wrapper, client, second, NetworkDirection.LOGIN_TO_CLIENT);
        routeWrapped(wrapper, client, first, NetworkDirection.LOGIN_TO_CLIENT);
        check(((EmbeddedChannel)client.channel()).readOutbound() == null && futures.stream().noneMatch(java.util.concurrent.Future::isDone),
                "neither descriptor acknowledges before shared real client work queue executes");
        queue.drain();
        Object a = ((EmbeddedChannel)client.channel()).readOutbound(), b = ((EmbeddedChannel)client.channel()).readOutbound();
        check(a != null && b != null && ((EmbeddedChannel)client.channel()).readOutbound() == null, "shared queue produces exactly one semantic ACK per channel");
        Object layoutAck = ((ICustomPacket<?>)a).getIndex() == 5 ? a : b, hudAck = layoutAck == a ? b : a;
        check(((ICustomPacket<?>)layoutAck).getIndex() == 5 && ((ICustomPacket<?>)hudAck).getIndex() == 9,
                "interleaved client ACKs retain their own query index");
        return new Combined(server, client, futures, wrapper, layoutAck, hudAck);
    }
    private static FriendlyByteBuf ackBody(Object packet, UUID replacement) {
        FriendlyByteBuf source = new FriendlyByteBuf(((ICustomPacket<?>)packet).getInternalData().copy());
        try {
            source.readResourceLocation(); source.readVarInt();
            FriendlyByteBuf body = new FriendlyByteBuf(Unpooled.buffer()); body.writeBytes(source);
            if (replacement != null) {body.setLong(1, replacement.getMostSignificantBits());body.setLong(9, replacement.getLeastSignificantBits());}
            return body;
        } finally {source.release();}
    }
    private static void releasePacket(Object packet) {((ICustomPacket<?>)packet).getInternalData().release();}

    /** Real LoginWrapper, SimpleChannel codecs, native query packets and indexed barrier. */
    private static void publicHandshakeRoundTrip() throws Exception {
        resetTables();
        Connection server = connection(), client = connection();
        List<NetworkRegistry.LoginPayload> gathered = collect();
        check(gathered.size() == 1 && gathered.get(0).needsResponse(), "public SimpleChannel offer gathers as a mandatory indexed-response query");
        Object handler = installHandshake(server, List.of(5, 9));
        List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
        LayoutSync.negotiate(new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(server, null, futures));
        check(futures.size() == 1 && !futures.get(0).isDone(), "per-connection application future blocks before any response");
        Field wrapperField = HandshakeHandler.class.getDeclaredField("loginWrapper"); wrapperField.setAccessible(true);
        Object wrapper = wrapperField.get(null);
        Method send = wrapper.getClass().getDeclaredMethod("sendServerToClientLoginPacket", net.minecraft.resources.ResourceLocation.class, FriendlyByteBuf.class, int.class, Connection.class);
        send.setAccessible(true);
        FriendlyByteBuf offer = new FriendlyByteBuf(gathered.get(0).getData().copy());
        send.invoke(wrapper, LayoutSync.CHANNEL, offer, 5, server);
        Object query = ((EmbeddedChannel) server.channel()).readOutbound();
        check(query instanceof net.minecraft.network.protocol.login.ClientboundCustomQueryPacket
                && ((ICustomPacket<?>)query).getIndex() == 5, "actual Forge wrapper emits native offer at the original login index");
        routeWrapped(wrapper, client, query, NetworkDirection.LOGIN_TO_CLIENT);
        Object hello = ((EmbeddedChannel) client.channel()).readOutbound();
        check(hello instanceof net.minecraft.network.protocol.login.ServerboundCustomQueryPacket
                && ((ICustomPacket<?>)hello).getIndex() == 5, "actual channel.reply preserves offer index for Hello");
        routeWrapped(wrapper, server, hello, NetworkDirection.LOGIN_TO_SERVER);
        check(HandshakeHandler.packetNeedsResponse(server, 5) && HandshakeHandler.packetNeedsResponse(server, 9)
                && !futures.get(0).isDone(), "Hello leaves both layout and foreign-channel indexed barriers intact");
        Object descriptor = ((EmbeddedChannel) server.channel()).readOutbound();
        check(descriptor instanceof net.minecraft.network.protocol.login.ClientboundCustomQueryPacket
                && ((ICustomPacket<?>)descriptor).getIndex() == 5, "server challenge reply preserves the same native login index");
        routeWrapped(wrapper, client, descriptor, NetworkDirection.LOGIN_TO_CLIENT);
        check(((EmbeddedChannel)client.channel()).readOutbound() == null && !futures.get(0).isDone(),
                "network receipt cannot acknowledge before the real client work queue applies layout");
        queue.drain();
        Object ack = ((EmbeddedChannel) client.channel()).readOutbound();
        check(ack instanceof net.minecraft.network.protocol.login.ServerboundCustomQueryPacket
                && ((ICustomPacket<?>)ack).getIndex() == 5, "client application emits actual native applied-layout ACK at original index");
        routeWrapped(wrapper, server, ack, NetworkDirection.LOGIN_TO_SERVER);
        check(!HandshakeHandler.packetNeedsResponse(server, 5) && HandshakeHandler.packetNeedsResponse(server, 9)
                && futures.get(0).isDone(), "only semantically validated final ACK releases layout index and its own future");
        check("ACK_VERIFIED".equals(LayoutSync.connectionHealth(server).reason()), "server records applied ACK delivery proof");
        check(LoginPayloadProbe.inspect(server, LayoutSync.CHANNEL).state() == LoginPayloadProbe.State.NOT_READY,
                "diagnostic probe never claims delivery by reading private Forge state");
        gathered.forEach(payload -> payload.getData().release());
    }
    private record Challenge(Connection server, UUID token, String digest, List<java.util.concurrent.Future<Void>> futures, Object wrapper) { }
    private static Challenge challenge() throws Exception {
        Connection server = connection(); installHandshake(server, List.of(5, 9));
        List<NetworkRegistry.LoginPayload> payloads = collect();
        FriendlyByteBuf offer = payloads.get(0).getData();
        check(offer.readUnsignedByte() == 0, "public gather emits only offer discriminator");
        UUID nonce = offer.readUUID(); offer.release();
        List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
        LayoutSync.negotiate(new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(server, null, futures));
        Field field = HandshakeHandler.class.getDeclaredField("loginWrapper"); field.setAccessible(true); Object wrapper = field.get(null);
        // Observe the actual native send before injecting the controlled client Hello.
        Method send = wrapper.getClass().getDeclaredMethod("sendServerToClientLoginPacket", net.minecraft.resources.ResourceLocation.class, FriendlyByteBuf.class, int.class, Connection.class); send.setAccessible(true);
        FriendlyByteBuf issued = new FriendlyByteBuf(Unpooled.buffer()); issued.writeByte(0); issued.writeUUID(nonce);
        send.invoke(wrapper, LayoutSync.CHANNEL, issued, 5, server);
        releasePacket(((EmbeddedChannel)server.channel()).readOutbound());
        FriendlyByteBuf hello = new FriendlyByteBuf(Unpooled.buffer()); hello.writeByte(1); hello.writeUUID(nonce);
        inject(wrapper, server, 5, NetworkDirection.LOGIN_TO_SERVER, hello);
        Object descriptor = ((EmbeddedChannel)server.channel()).readOutbound();
        FriendlyByteBuf bytes = ((ICustomPacket<?>)descriptor).getInternalData();
        bytes.readResourceLocation(); int length = bytes.readVarInt();
        check(bytes.readableBytes() == length && bytes.readUnsignedByte() == 2, "server responds with actual connection-bound descriptor");
        UUID token = bytes.readUUID(); LayoutPayload payload = LayoutPayload.decode(bytes); bytes.release();
        return new Challenge(server, token, payload.contractDigest(), futures, wrapper);
    }
    private static void inject(Object wrapper, Connection target, int index, NetworkDirection direction, FriendlyByteBuf body) throws Exception {
        inject(wrapper, target, index, direction, body, LayoutSync.CHANNEL);
    }
    private static void inject(Object wrapper, Connection target, int index, NetworkDirection direction, FriendlyByteBuf body, net.minecraft.resources.ResourceLocation channel) throws Exception {
        FriendlyByteBuf wrapped = new FriendlyByteBuf(Unpooled.buffer());
        wrapped.writeResourceLocation(channel); wrapped.writeVarInt(body.readableBytes()); wrapped.writeBytes(body); body.release();
        Object packet = direction.buildPacket(org.apache.commons.lang3.tuple.Pair.of(wrapped, index),
                new net.minecraft.resources.ResourceLocation("fml", "loginwrapper")).getThis();
        routeWrapped(wrapper, target, packet, direction);
    }
    private static void ack(Challenge target, int index, UUID token, String digest) throws Exception {
        FriendlyByteBuf body = new FriendlyByteBuf(Unpooled.buffer()); body.writeByte(3); body.writeUUID(token); body.writeUtf(digest, 64);
        inject(target.wrapper(), target.server(), index, NetworkDirection.LOGIN_TO_SERVER, body);
    }
    private static void serverChallengeIsolation() throws Exception {
        resetTables();
        Challenge good = challenge();
        check(!good.futures().get(0).isDone() && HandshakeHandler.packetNeedsResponse(good.server(), 5),
                "real Hello has no authority to complete application future or indexed barrier");
        ack(good, 5, good.token(), good.digest());
        ack(good, 5, good.token(), good.digest());
        check(good.server().isConnected() && good.futures().get(0).isDone()
                && !HandshakeHandler.packetNeedsResponse(good.server(), 5) && HandshakeHandler.packetNeedsResponse(good.server(), 9),
                "identical duplicate ACK is idempotent and never releases foreign index");
        Challenge wrongIndex = challenge();
        ack(wrongIndex, 9, wrongIndex.token(), wrongIndex.digest());
        check(!wrongIndex.server().isConnected() && HandshakeHandler.packetNeedsResponse(wrongIndex.server(), 5)
                && HandshakeHandler.packetNeedsResponse(wrongIndex.server(), 9), "wrong-index ACK closes only its connection before releasing either indexed query");
        Challenge wrongToken = challenge();
        ack(wrongToken, 5, UUID.randomUUID(), wrongToken.digest());
        check(!wrongToken.server().isConnected() && HandshakeHandler.packetNeedsResponse(wrongToken.server(), 5),
                "wrong-session ACK cannot satisfy the connection challenge");
        Challenge wrongDigest = challenge();
        ack(wrongDigest, 5, wrongDigest.token(), "0".repeat(64));
        check(!wrongDigest.server().isConnected() && HandshakeHandler.packetNeedsResponse(wrongDigest.server(), 5),
                "wrong content digest cannot release the layout query");
        Challenge next = challenge();
        ack(wrongToken, 5, wrongToken.token(), wrongToken.digest());
        check(next.server().isConnected() && !next.futures().get(0).isDone() && HandshakeHandler.packetNeedsResponse(next.server(), 5),
                "late old-connection ACK leaves new connection, token, future and query untouched");
        next.server().channel().close().syncUninterruptibly();
        check(next.futures().get(0).isDone(), "connection close retires its unfinished application future");
        Connection noOffer = connection(); installHandshake(noOffer, List.of(5));
        List<java.util.concurrent.Future<Void>> futures = new ArrayList<>();
        LayoutSync.negotiate(new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(noOffer, null, futures));
        check(futures.size() == 1 && !futures.get(0).isDone(), "omitted actual offer never passes by diagnostic collection or empty response");
        noOffer.channel().close().syncUninterruptibly();
        Challenge drift = challenge();
        profession.entries = List.of(profession.entries.get(0), profession.entries.get(2), profession.entries.get(1));
        ack(drift, 5, drift.token(), drift.digest());
        check(!drift.server().isConnected() && HandshakeHandler.packetNeedsResponse(drift.server(), 5),
                "host layout changes before ACK fail without releasing world-entry barrier");
    }

    private static Object installHandshake(Connection connection, List<Integer> indexes) throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Object value = unsafe.allocateInstance(HandshakeHandler.class);
        Field sent = HandshakeHandler.class.getDeclaredField("sentMessages"); sent.setAccessible(true); sent.set(value, new ArrayList<>(indexes));
        Field keyField = Class.forName("net.minecraftforge.network.NetworkConstants").getDeclaredField("FML_HANDSHAKE_HANDLER"); keyField.setAccessible(true);
        @SuppressWarnings("unchecked") AttributeKey<Object> key = (AttributeKey<Object>) keyField.get(null);
        connection.channel().attr(key).set(value);
        return value;
    }
    private static void routeWrapped(Object wrapper, Connection connection, Object packet, NetworkDirection direction) throws Exception {
        ICustomPacket<?> wire = (ICustomPacket<?>)packet;
        FriendlyByteBuf buffer = new FriendlyByteBuf(wire.getInternalData().copy());
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread network = new Thread(() -> {
            try {
                Constructor<NetworkEvent.Context> ctor = NetworkEvent.Context.class.getDeclaredConstructor(Connection.class, NetworkDirection.class, int.class); ctor.setAccessible(true);
                NetworkEvent.Context context = ctor.newInstance(connection, direction, wire.getIndex());
                Constructor<NetworkEvent.LoginPayloadEvent> eventCtor = NetworkEvent.LoginPayloadEvent.class.getDeclaredConstructor(FriendlyByteBuf.class, Supplier.class, int.class); eventCtor.setAccessible(true);
                var event = eventCtor.newInstance(buffer, (Supplier<NetworkEvent.Context>)()->context, wire.getIndex());
                Method receive = wrapper.getClass().getDeclaredMethod("wrapperReceived", NetworkEvent.class); receive.setAccessible(true); receive.invoke(wrapper, event);
                check(context.getPacketHandled(), "real wrapper/codec handler marks " + direction + " login packet handled");
            } catch (Throwable error) { failure.set(error); }
        }, "actual-wrapper-network");
        network.start(); network.join(5000);
        try { if (network.isAlive()) throw new AssertionError("wrapper callback deadlock"); if (failure.get() != null) throw new AssertionError(failure.get()); }
        finally { buffer.release(); wire.getInternalData().release(); }
    }

    private static void readinessAndCollection() throws Exception {
        Connection connection = connection();
        setMessages(connection, collect());
        check(LayoutSync.health().collection() == LoginTransportHealth.Collection.COLLECTED, "real production gather records COLLECTED");
        check(LayoutSync.loginRejection(connection) == null, "required connection with exact collected payload admitted");
        check(LayoutSync.connectionHealth(connection).peer() == LoginTransportHealth.Peer.UNKNOWN, "pre-map peer remains UNKNOWN");
        setPeerChannels(connection, Map.of(LayoutSync.CHANNEL, "og2"));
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
        check(LayoutSync.loginRejection(connection) == null, "missing diagnostic collection does not masquerade as delivery failure; pending ACK is authoritative");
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
        boolean directionRejected = false;
        try { deliver(wrong, first.toBytes(), NetworkDirection.LOGIN_TO_SERVER); }
        catch (AssertionError expected) { directionRejected = true; }
        check(directionRejected && !wrong.isConnected() && OrderGuard.state().operationId() == operation,
                "SimpleChannel rejects wrong direction before reserving an operation");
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
        boolean codecRejected = false;
        try { deliver(invalid, new byte[]{99}); } catch (AssertionError expected) { codecRejected = true; }
        check(codecRejected && OrderGuard.state().operationId() == operation, "invalid login codec rejects before operation reservation");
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
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        AttributeKey<Integer> clientIndex = AttributeKey.valueOf("orderguard:layout-index");
        AttributeKey<UUID> challenge = AttributeKey.valueOf("orderguard:layout-challenge");
        connection.channel().attr(clientIndex).setIfAbsent(0);
        UUID token = connection.channel().attr(challenge).get();
        if (token == null) token = UUID.randomUUID();
        buffer.writeByte(2); buffer.writeUUID(token); buffer.writeBytes(data);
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
