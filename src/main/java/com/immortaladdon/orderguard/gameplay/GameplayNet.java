package com.immortaladdon.orderguard.gameplay;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.gameplay.GameplayService.Catalog;
import com.immortaladdon.orderguard.gameplay.GameplayService.ProviderRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class GameplayNet {
    private static final String PROTOCOL = "1";
    private static final int MAX_MESSAGE = 256;
    private static SimpleChannel channel;

    private GameplayNet() { }

    public static void register() {
        var accepts = NetworkRegistry.acceptMissingOr(PROTOCOL::equals);
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation(OrderGuardMod.MODID, "gameplay"),
                () -> PROTOCOL, accepts, accepts);
        channel.registerMessage(0, Query.class, (packet, buffer) -> {}, buffer -> new Query(), GameplayNet::query,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        channel.registerMessage(1, SetFeature.class, SetFeature::encode, SetFeature::decode, GameplayNet::set,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        channel.registerMessage(2, Snapshot.class, Snapshot::encode, Snapshot::decode, GameplayNet::receive,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static boolean present(Connection connection) {
        return channel != null && channel.isRemotePresent(connection);
    }

    public static void query() { channel.sendToServer(new Query()); }

    public static void set(String id, boolean enabled) { channel.sendToServer(new SetFeature(id, enabled)); }

    static boolean clientEnabled(String id, boolean fallback) {
        return FMLEnvironment.dist.isClient() ? GameplayClientState.enabled(id, fallback) : fallback;
    }

    public static void sync(ServerPlayer player) {
        if (player.connection == null || !present(player.connection.connection)) return;
        send(player, GameplayService.catalog(player.getServer()), "");
    }

    static void broadcast(MinecraftServer server, ServerPlayer actor, String message) {
        Catalog catalog = GameplayService.catalog(server);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player, catalog, player == actor ? message : "");
        }
    }

    private static void send(ServerPlayer player, Catalog catalog, String message) {
        if (player.connection == null || !present(player.connection.connection)) return;
        boolean available = GameplayService.ready(player.getServer());
        boolean editable = available && OrderGuardMod.config().enabled && GameplayService.permitted(player);
        String status = message;
        if (status.isEmpty() && !available) status = "等待主机加载玩法设置";
        if (status.isEmpty() && !OrderGuardMod.config().enabled) status = "主机已停用序衡内容管理";
        try {
            channel.send(PacketDistributor.PLAYER.with(() -> player), new Snapshot(catalog.rows(), editable,
                    status.substring(0, Math.min(status.length(), MAX_MESSAGE)), catalog.providers()));
        } catch (RuntimeException failure) {
            OrderGuardMod.LOG.warn("[序衡] 发送玩法状态失败", failure);
        }
    }

    private static void query(Query packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) sync(player);
        });
        context.setPacketHandled(true);
    }

    private static void set(SetFeature packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) return;
            MinecraftServer server = player.getServer();
            try {
                var result = GameplayService.set(server, GameplayService.permitted(player), packet.id(), packet.enabled());
                if (result.changed()) broadcast(server, player, result.message());
                else send(player, GameplayService.catalog(server), result.message());
            } catch (IllegalArgumentException | IllegalStateException denied) {
                send(player, GameplayService.catalog(server), denied.getMessage());
            }
        });
        context.setPacketHandled(true);
    }

    private static void receive(Snapshot packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        Connection source = context.getNetworkManager();
        context.enqueueWork(() -> {
            if (FMLEnvironment.dist.isClient()) GameplayClientState.adopt(source, packet);
        });
        context.setPacketHandled(true);
    }

    private record Query() { }

    private record SetFeature(String id, boolean enabled) {
        private static void encode(SetFeature packet, FriendlyByteBuf buffer) {
            buffer.writeUtf(packet.id(), GameplayRegistration.MAX_ID);
            buffer.writeBoolean(packet.enabled());
        }

        private static SetFeature decode(FriendlyByteBuf buffer) {
            return new SetFeature(buffer.readUtf(GameplayRegistration.MAX_ID), buffer.readBoolean());
        }
    }

    public record Snapshot(List<GameplayService.Row> rows, boolean editable, String message, List<ProviderRow> providers) {
        private static void encode(Snapshot packet, FriendlyByteBuf buffer) {
            buffer.writeVarInt(packet.rows().size());
            for (GameplayService.Row row : packet.rows()) {
                buffer.writeUtf(row.id(), GameplayRegistration.MAX_ID);
                buffer.writeUtf(row.providerTitle(), GameplayRegistration.MAX_TITLE);
                buffer.writeUtf(row.title(), GameplayRegistration.MAX_TITLE);
                buffer.writeUtf(row.description(), GameplayRegistration.MAX_DESCRIPTION);
                buffer.writeUtf(row.parentId(), GameplayRegistration.MAX_ID);
                buffer.writeBoolean(row.preference());
                buffer.writeBoolean(row.enabled());
                buffer.writeUtf(row.blocked(), GameplayRegistration.MAX_TITLE);
            }
            buffer.writeBoolean(packet.editable());
            buffer.writeUtf(packet.message(), MAX_MESSAGE);
            // V1 readers stop at message. The DLC rows are an optional trailing section.
            buffer.writeVarInt(packet.providers().size());
            for (ProviderRow provider : packet.providers()) {
                buffer.writeUtf(provider.owner(), GameplayRegistration.MAX_ID);
                buffer.writeUtf(provider.title(), GameplayRegistration.MAX_TITLE);
                buffer.writeBoolean(provider.enabled());
                buffer.writeUtf(provider.blocked(), GameplayRegistration.MAX_TITLE);
            }
        }

        private static Snapshot decode(FriendlyByteBuf buffer) {
            int count = buffer.readVarInt();
            if (count < 0 || count > GameplayRegistration.MAX_FEATURES) throw new IllegalArgumentException("invalid gameplay row count");
            List<GameplayService.Row> rows = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                rows.add(new GameplayService.Row(buffer.readUtf(GameplayRegistration.MAX_ID),
                        buffer.readUtf(GameplayRegistration.MAX_TITLE), buffer.readUtf(GameplayRegistration.MAX_TITLE),
                        buffer.readUtf(GameplayRegistration.MAX_DESCRIPTION), buffer.readUtf(GameplayRegistration.MAX_ID),
                        buffer.readBoolean(), buffer.readBoolean(), buffer.readUtf(GameplayRegistration.MAX_TITLE)));
            }
            boolean editable = buffer.readBoolean();
            String message = buffer.readUtf(MAX_MESSAGE);
            int providerCount = buffer.isReadable() ? buffer.readVarInt() : 0;
            if (providerCount < 0 || providerCount > count) throw new IllegalArgumentException("invalid gameplay DLC count");
            List<ProviderRow> providers = new ArrayList<>(providerCount);
            for (int i = 0; i < providerCount; i++) {
                providers.add(new ProviderRow(buffer.readUtf(GameplayRegistration.MAX_ID),
                        buffer.readUtf(GameplayRegistration.MAX_TITLE), buffer.readBoolean(), buffer.readUtf(GameplayRegistration.MAX_TITLE)));
            }
            return new Snapshot(List.copyOf(rows), editable, message, List.copyOf(providers));
        }
    }
}
