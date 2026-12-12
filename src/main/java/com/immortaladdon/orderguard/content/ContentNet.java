package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

/** Inbound transport delegates synchronous management use cases; protocol 1 stays unchanged. */
public final class ContentNet {
    private static SimpleChannel channel;
    private ContentNet() { }
    public static void register() {
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation("orderguard", "content"), () -> "1", ContentNet::accepts, ContentNet::accepts);
        channel.registerMessage(0, Query.class, (p, b) -> {}, b -> new Query(), ContentNet::query, java.util.Optional.of(NetworkDirection.PLAY_TO_SERVER));
        channel.registerMessage(1, Change.class, Change::encode, Change::decode, ContentNet::change, java.util.Optional.of(NetworkDirection.PLAY_TO_SERVER));
        channel.registerMessage(2, State.class, State::encode, State::decode, ContentNet::state, java.util.Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    public static boolean present(Connection connection) { return channel != null && channel.isRemotePresent(connection); }
    public static boolean accepts(String version) { return NetworkRegistry.acceptMissingOr("1"::equals).test(version); }
    public static void query() { channel.sendToServer(new Query()); }
    public static void change(String profession, ContentCategory kind, boolean enabled) { channel.sendToServer(new Change(profession, kind, enabled)); }
    private static boolean permitted(ServerPlayer player) {
        return player.hasPermissions(2) || player.getServer() != null && player.getServer().isSingleplayerOwner(player.getGameProfile());
    }
    private static void reply(ServerPlayer player, ContentStatePort.View view, String message) {
        try {
            if (!present(player.connection.connection)) return;
            boolean configured = OrderGuardMod.config().enabled;
            String note = message;
            if (note.isEmpty() && !view.available()) note = "DCR 尚未恢复，显示本世界最后确认状态，暂不可修改：" + view.backendStatus();
            if (note.isEmpty()) note = ContentManagementCapabilities.statusMessage();
            if (note.length() > 512) note = note.substring(0, 512);
            channel.send(PacketDistributor.PLAYER.with(() -> player), new State(view.body(),
                    configured && permitted(player), configured && view.available(), note));
        } catch (RuntimeException sendFailure) {
            // A disconnect/send failure must not stop delivery to other online recipients or retry a committed command.
            OrderGuardMod.LOG.warn("[序衡] 内容开关状态发送失败", sendFailure);
        }
    }
    private static void query(Query packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            try {
                ContentQueryService.Reply result = new ContentQueryService(DcrAccess.queries(player.getServer()))
                        .query(OrderGuardMod.config().enabled, permitted(player), "");
                reply(player, result.view(), result.message());
            } catch (RuntimeException failure) {
                OrderGuardMod.LOG.warn("[序衡] 无法读取内容开关", failure);
                reply(player, ContentStatePort.View.unavailable("READ_FAILED"), "无法读取 DCR 状态，请检查主机日志");
            }
        });
        context.setPacketHandled(true);
    }
    private static void change(Change packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            try {
                Set<String> loaded = OrderGuard.catalog().stream().flatMap(group -> group.professions().stream()).collect(Collectors.toUnmodifiableSet());
                ContentChangeService service = new ContentChangeService(DcrAccess.queries(player.getServer()), DcrAccess.commands(player.getServer()), outcome -> {
                    if (outcome.failure() != null) OrderGuardMod.LOG.warn("[序衡] 内容开关请求失败", outcome.failure());
                    if (outcome.broadcast() && player.getServer() != null) {
                        // One DCR final view for all recipients; only permissions/message differ per player.
                        for (ServerPlayer receiver : player.getServer().getPlayerList().getPlayers())
                            reply(receiver, outcome.view(), receiver == player ? outcome.message() : "");
                    } else reply(player, outcome.view(), outcome.message());
                }, ContentManagementCapabilities::disabledForMask);
                service.change(new ContentChangeService.Actor(OrderGuardMod.config().enabled, permitted(player), loaded),
                        new ContentChangeService.Request(packet.profession, packet.kind, packet.enabled));
            } catch (RuntimeException preparationFailure) {
                OrderGuardMod.LOG.warn("[序衡] 内容开关请求准备失败", preparationFailure);
                reply(player, ContentStatePort.View.unavailable("REQUEST_FAILED"), "操作失败：无法准备内容开关请求，请检查主机日志");
            }
        });
        context.setPacketHandled(true);
    }
    private static void state(State packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        Object source = context.getNetworkManager();
        long session = ContentClientState.session();
        context.enqueueWork(() -> ContentClientReceiver.adopt(source, session, packet.body, packet.editable, packet.available, packet.message));
        context.setPacketHandled(true);
    }
    private record Query() { }
    private record Change(String profession, ContentCategory kind, boolean enabled) {
        static void encode(Change packet, FriendlyByteBuf buffer) { buffer.writeUtf(packet.profession, 128); buffer.writeEnum(packet.kind); buffer.writeBoolean(packet.enabled); }
        static Change decode(FriendlyByteBuf buffer) { return new Change(buffer.readUtf(128), buffer.readEnum(ContentCategory.class), buffer.readBoolean()); }
    }
    private record State(String body, boolean editable, boolean available, String message) {
        static void encode(State packet, FriendlyByteBuf buffer) {
            buffer.writeUtf(packet.body, 32767); buffer.writeBoolean(packet.editable); buffer.writeBoolean(packet.available); buffer.writeUtf(packet.message, 512);
        }
        static State decode(FriendlyByteBuf buffer) { return new State(buffer.readUtf(32767), buffer.readBoolean(), buffer.readBoolean(), buffer.readUtf(512)); }
    }
}
