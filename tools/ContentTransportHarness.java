package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Runs the actual ContentNet/Receiver callbacks against queued transport boundaries; no Forge launch. */
public final class ContentTransportHarness {
    private static int checks;
    private static SimpleChannel channel;
    private static MinecraftServer server;
    private static ServerPlayer admin, other;
    public static void main(String[] args) throws Exception {
        ContentNet.register(); channel = NetworkRegistry.last;
        check("1".equals(NetworkRegistry.protocol), "content wire protocol stays 1");
        check(channel.handlers.keySet().equals(java.util.Set.of(0, 1, 2)), "message ids remain query=0/change=1/state=2");
        check(ContentCategory.ALL.ordinal() == 0 && ContentCategory.TALENT.ordinal() == 1
                && ContentCategory.EVENT.ordinal() == 2 && ContentCategory.WEAPON.ordinal() == 3, "wire enum ordinals unchanged");
        permissions(); duplicate(); broadcastFailure(); preparationFailure(); queryFailure(); clientQueue(); codecs();
        System.out.println("CONTENT TRANSPORT PASS (" + checks + " checks; actual callbacks, controlled transport boundaries)");
    }
    private static void reset() {
        DcrAccess.reset(); OrderGuard.failCatalog = false; OrderGuardMod.config().enabled = true;
        channel.reset(); server = new MinecraftServer();
        admin = new ServerPlayer("admin", server, true); other = new ServerPlayer("other", server, false);
        server.players.add(admin); server.players.add(other);
        Minecraft.getInstance().connection = null; ContentClientState.clear();
    }
    private static NetworkEvent.Context request(String profession, ContentCategory kind, boolean enabled, ServerPlayer sender) {
        ContentNet.change(profession, kind, enabled);
        var context = new NetworkEvent.Context(sender, sender.connection.connection);
        channel.receive(1, channel.outgoing, context);
        check(context.handled, "change callback marks handled before queued execution");
        context.drain(); return context;
    }
    private static void permissions() throws Exception {
        reset(); request("LEIYU", ContentCategory.TALENT, false, other);
        check(DcrAccess.writes == 0 && DcrAccess.commands == 0, "unprivileged request never reaches command port");
        check(text(last(), "message").contains("权限") && !flag(last(), "editable"), "permission rejection replies read-only");
        reset(); request("UNKNOWN", ContentCategory.ALL, false, admin);
        check(DcrAccess.writes == 0 && text(last(), "message").contains("已加载"), "unknown identity rejected before command");
        reset(); request("NEW_DLC", ContentCategory.EVENT, false, admin);
        check(DcrAccess.writes == 0 && text(last(), "message").contains("尚未接入"), "loaded unsupported category rejected before command");
        reset(); OrderGuardMod.config().enabled = false; request("LEIYU", ContentCategory.TALENT, false, admin);
        check(DcrAccess.writes == 0 && !flag(last(), "available"), "disabled configuration sends unavailable without write");
        reset(); other.permitted = false; server.owner = "other";
        request("LEIYU", ContentCategory.TALENT, false, other);
        check(DcrAccess.writes == 1, "singleplayer owner can change without OP level");
    }
    private static void duplicate() throws Exception {
        reset(); request("LEIYU", ContentCategory.TALENT, false, admin);
        request("THUNDER_WALKER", ContentCategory.TALENT, false, admin);
        check(DcrAccess.writes == 1 && DcrAccess.commands == 2, "duplicate target validates twice and toggles once");
        check(ContentState.parse(text(last(), "body")).mask("LEIYU") == 1, "duplicate reply carries canonical final authority");
        check(channel.deliveries.size() == 4, "both target requests publish final state to both players");
    }
    private static void broadcastFailure() throws Exception {
        reset(); admin.failSend = true;
        request("LEIYU", ContentCategory.WEAPON, false, admin);
        check(DcrAccess.writes == 1, "recipient failure never repeats or rolls back committed command");
        check(channel.attempts.equals(List.of(admin, other)), "first recipient failure does not stop second delivery");
        check(channel.deliveries.size() == 1 && channel.deliveries.get(0).player() == other, "second recipient receives final state");
        check(ContentState.parse(text(last(), "body")).mask("LEIYU") == 4, "surviving recipient sees authoritative changed mask");
    }
    private static void preparationFailure() throws Exception {
        reset(); OrderGuard.failCatalog = true;
        request("LEIYU", ContentCategory.TALENT, false, admin);
        check(DcrAccess.commands == 0 && DcrAccess.writes == 0, "catalog preparation failure makes no mutation");
        check(!flag(last(), "available") && text(last(), "message").contains("无法准备"), "catalog failure sends unavailable error instead of timing out");
    }
    private static void queryFailure() throws Exception {
        reset(); DcrAccess.failRead = true;
        ContentNet.query(); var context = new NetworkEvent.Context(admin, admin.connection.connection);
        channel.receive(0, channel.outgoing, context); context.drain();
        check(context.handled && !flag(last(), "available"), "query read failure replies unavailable");
        check(text(last(), "message").contains("无法读取 DCR"), "query read failure gives explanatory message");
        channel.reset(); admin.failSend = true;
        ContentNet.query();
        context = new NetworkEvent.Context(admin, admin.connection.connection);
        channel.receive(0, channel.outgoing, context); context.drain();
        check(channel.attempts.size() == 1 && channel.deliveries.isEmpty(), "failing query fallback send stays contained");
    }
    private static NetworkEvent.Context state(Connection connection, String body, String message) throws Exception {
        Object packet = construct("State", new Class<?>[]{String.class, boolean.class, boolean.class, String.class}, body, true, true, message);
        var context = new NetworkEvent.Context(null, connection); channel.receive(2, packet, context);
        check(context.handled, "state callback marks handled while adoption is queued"); return context;
    }
    private static void clientQueue() throws Exception {
        reset(); Connection old = new Connection(); Minecraft.getInstance().connection = new ClientPacketListener(old);
        var queued = state(old, "P:LEIYU\n", "old");
        check(!ContentClientState.loaded, "actual state callback defers client adoption until game queue");
        ContentClientState.clear(); queued.drain();
        check(!ContentClientState.loaded && ContentClientState.state.mask("LEIYU") == 0, "clear invalidates already queued callback even with same connection");
        Connection fresh = new Connection(); Minecraft.getInstance().connection = new ClientPacketListener(fresh);
        queued = state(old, "P:LEIYU\n", "stale source"); queued.drain();
        check(!ContentClientState.loaded, "old source rejected after reconnect despite latest local session token");
        var first = state(fresh, "C:LEIYU:TALENT\n", "first");
        var second = state(fresh, "C:LEIYU:WEAPON\n", "latest");
        first.drain(); second.drain();
        check(ContentClientState.loaded && ContentClientState.state.mask("LEIYU") == 4 && ContentClientState.message.equals("latest"), "FIFO actual state callbacks leave latest authority visible");
        check(ContentClientState.editable && ContentClientState.available, "current session keeps server permissions and availability");
    }
    private static void codecs() throws Exception {
        codec("Query", new Class<?>[]{}, new Object[]{});
        codec("Change", new Class<?>[]{String.class, ContentCategory.class, boolean.class}, new Object[]{"LEIYU", ContentCategory.WEAPON, false});
        codec("State", new Class<?>[]{String.class, boolean.class, boolean.class, String.class}, new Object[]{"P:LEIYU\n", false, true, "只读"});
    }
    private static void codec(String name, Class<?>[] types, Object[] values) throws Exception {
        // Query uses registration lambdas rather than record methods; its payload remains empty.
        if (name.equals("Query")) { check(construct(name, types, values) != null, "empty query record preserved"); return; }
        Object packet = construct(name, types, values); Class<?> type = packet.getClass();
        Method encode = type.getDeclaredMethod("encode", type, FriendlyByteBuf.class), decode = type.getDeclaredMethod("decode", FriendlyByteBuf.class);
        encode.setAccessible(true); decode.setAccessible(true); FriendlyByteBuf buffer = new FriendlyByteBuf();
        encode.invoke(null, packet, buffer); Object copy = decode.invoke(null, buffer);
        check(packet.equals(copy) && buffer.remaining() == 0, name + " actual codec consumes same ordered fields (buffer API fixture)");
    }
    private static Object construct(String name, Class<?>[] types, Object... values) throws Exception {
        Class<?> type = Class.forName("com.immortaladdon.orderguard.content.ContentNet$" + name);
        Constructor<?> constructor = type.getDeclaredConstructor(types); constructor.setAccessible(true); return constructor.newInstance(values);
    }
    private static Object last() { return channel.deliveries.get(channel.deliveries.size()-1).packet(); }
    private static Object field(Object packet, String name) throws Exception { Method method=packet.getClass().getDeclaredMethod(name);method.setAccessible(true);return method.invoke(packet); }
    private static String text(Object packet, String name) throws Exception { return (String)field(packet,name); }
    private static boolean flag(Object packet, String name) throws Exception { return (boolean)field(packet,name); }
    private static void check(boolean value, String description) { checks++; if (!value) throw new AssertionError(description); }
}
