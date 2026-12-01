package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.sort.DlcCatalog;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;

/** 客户端请求明确目标状态；权限、职业身份及修改均在服务端验证。 */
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
    private static State snapshot(ServerPlayer player, String message) {
        try {
            if (!OrderGuardMod.config().enabled) return new State("", false, false, "序衡已在配置中停用");
            boolean available = DcrAccess.available();
            return new State(available ? DcrAccess.body() : "", permitted(player), available, message);
        } catch (RuntimeException failure) {
            OrderGuardMod.LOG.warn("[序衡] 无法读取内容开关", failure);
            return new State("", false, false, "无法读取 DCR 状态，请检查主机日志");
        }
    }
    private static void reply(ServerPlayer player, String message) {
        if (!present(player.connection.connection)) return;
        channel.send(PacketDistributor.PLAYER.with(() -> player), snapshot(player, message));
    }
    private static void query(Query packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> { if (context.getSender() != null) reply(context.getSender(), ""); });
        context.setPacketHandled(true);
    }
    private static void change(Change packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            try {
                if (!permitted(player)) throw new IllegalArgumentException("需要主机或管理员权限");
                boolean known = OrderGuard.catalog().stream().anyMatch(group -> group.professions().contains(packet.profession));
                if (!known) throw new IllegalArgumentException("只允许修改已加载的 DLC 职业");
                if (!ContentOwners.supported(packet.profession, packet.kind)) throw new IllegalArgumentException("该 DLC 的类别门禁尚未接入");
                DcrAccess.set(player.getServer(), packet.profession, packet.kind, packet.enabled);
                for (ServerPlayer receiver : player.getServer().getPlayerList().getPlayers()) reply(receiver,
                        receiver == player ? "当前世界已更新：" + packet.kind.title + (packet.enabled ? "已启用" : "已关闭") : "");
            } catch (RuntimeException failure) {
                OrderGuardMod.LOG.warn("[序衡] 内容开关请求失败", failure);
                reply(player, "操作失败：" + failure.getMessage());
            }
        });
        context.setPacketHandled(true);
    }
    private static void state(State packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> ContentClientState.adopt(packet.body, packet.editable, packet.available, packet.message));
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
