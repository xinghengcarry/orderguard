package com.immortaladdon.orderguard.gameplay;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.gameplay.GameplayRegistration.Feature;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.event.lifecycle.InterModProcessEvent;
import net.minecraftforge.fml.InterModComms.IMCMessage;
import net.minecraftforge.registries.ForgeRegistries;

/** Server authority and lifecycle for gameplay switches. Queries use a world-scoped immutable snapshot. */
public final class GameplayService {
    private static final Map<String, GameplayRegistration> PROVIDERS = new LinkedHashMap<>();
    private static final Map<String, Feature> FEATURES = new LinkedHashMap<>();
    private static volatile World activeWorld;

    private GameplayService() { }

    private record World(MinecraftServer server, GameplaySavedData data,
                         Map<String, Boolean> preferences, Map<String, Boolean> masters, Map<String, Boolean> effective,
                         Set<String> disabledOwners, Set<ResourceLocation> disabledItems) { }

    public record Row(String id, String providerTitle, String title, String description, String parentId,
                      boolean preference, boolean enabled, String blocked) { }

    public record ProviderRow(String owner, String title, boolean enabled, String blocked) { }

    record Catalog(List<Row> rows, List<ProviderRow> providers) { }

    record Change(boolean changed, String message) { }

    public static void receive(InterModProcessEvent event) {
        var messages = event.getIMCStream(GameplayRegistration.METHOD::equals)
                .sorted(Comparator.comparing(IMCMessage::getSenderModId)).toList();
        event.enqueueWork(() -> messages.forEach(message -> {
            String owner = message.getSenderModId();
            try {
                register(GameplayRegistration.decode(owner, message.getMessageSupplier().get()));
            } catch (RuntimeException | LinkageError failure) {
                OrderGuardMod.LOG.warn("[序衡] 玩法接入 {} 注册失败", owner, failure);
            }
        }));
    }

    static void register(GameplayRegistration provider) {
        if (PROVIDERS.containsKey(provider.owner())) throw new IllegalArgumentException("玩法定义已注册");
        if (FEATURES.size() + provider.features().size() > GameplayRegistration.MAX_FEATURES) {
            throw new IllegalStateException("玩法条目超过通道容量");
        }
        provider.bind().accept((server, path) -> enabled(server, provider, path), path -> {
            Feature feature = provider.features().get(path);
            return feature == null || GameplayNet.clientEnabled(feature.id(), defaultEnabled(provider, feature));
        });
        provider.bindMaster().accept(server -> {
            World world = activeWorld;
            return world == null || world.server() != server || masterEnabled(world, provider);
        }, () -> GameplayNet.clientEnabled(provider.owner(), true));
        PROVIDERS.put(provider.owner(), provider);
        for (Feature feature : provider.features().values()) FEATURES.put(feature.id(), feature);
        OrderGuardMod.LOG.info("[序衡] 玩法接入 {} · {} 项", provider.owner(), provider.features().size());
    }

    private static boolean enabled(MinecraftServer server, GameplayRegistration provider, String path) {
        Feature feature = provider.features().get(path);
        if (feature == null) return true;
        World world = activeWorld;
        if (world != null && world.server() == server) {
            Boolean enabled = world.effective().get(feature.id());
            if (enabled != null) return enabled;
        }
        return defaultEnabled(provider, feature);
    }

    private static boolean defaultEnabled(GameplayRegistration provider, Feature feature) {
        return effective(provider, feature, Map.of());
    }

    public static void start(MinecraftServer server) {
        GameplaySavedData data = GameplaySavedData.get(server);
        activeWorld = world(server, data, data.preferences(), data.masters());
    }

    public static void stop(MinecraftServer server) {
        if (ready(server)) activeWorld = null;
    }

    static boolean ready(MinecraftServer server) {
        World world = activeWorld;
        return world != null && world.server() == server;
    }

    static boolean permitted(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        return player.hasPermissions(2) || server != null && server.isSingleplayerOwner(player.getGameProfile());
    }

    static Catalog catalog(MinecraftServer server) {
        World world = activeWorld;
        if (world == null || world.server() != server) return new Catalog(List.of(), List.of());
        List<Row> rows = new ArrayList<>();
        List<ProviderRow> providers = new ArrayList<>();
        for (GameplayRegistration provider : PROVIDERS.values()) {
            String masterBlocked = "";
            for (Feature feature : provider.features().values()) {
                String parent = feature.parent() == null ? "" : provider.features().get(feature.parent()).id();
                String blocked = blocked(server, feature);
                rows.add(new Row(feature.id(), provider.title(), feature.title(), feature.description(), parent,
                        preference(world.preferences(), feature), world.effective().get(feature.id()), blocked));
                if (masterBlocked.isEmpty() && !blocked.isEmpty() && effective(provider, feature, world.preferences())) {
                    masterBlocked = bounded(feature.title() + " · " + blocked);
                }
            }
            providers.add(new ProviderRow(provider.owner(), provider.title(), masterEnabled(world, provider), masterBlocked));
        }
        return new Catalog(List.copyOf(rows), List.copyOf(providers));
    }

    static Change set(MinecraftServer server, boolean permitted, String id, boolean enabled) {
        if (!permitted) throw new IllegalArgumentException("需要主机或管理员权限");
        if (!OrderGuardMod.config().enabled) throw new IllegalStateException("序衡内容管理已停用");
        World before = activeWorld;
        if (before == null || before.server() != server || !server.isSameThread()) {
            throw new IllegalStateException("世界玩法状态尚未就绪");
        }
        int separator = id.indexOf(':');
        boolean master = separator < 0;
        GameplayRegistration provider = PROVIDERS.get(master ? id : id.substring(0, separator));
        Feature feature = FEATURES.get(id);
        if (provider == null || !master && feature == null) throw new IllegalArgumentException("主机未登记该玩法 · " + id);
        boolean current = master ? masterEnabled(before, provider) : preference(before.preferences(), feature);
        if (current == enabled) return new Change(false, "玩法设置已是目标状态");

        Map<String, Boolean> updates = new HashMap<>(master ? before.masters() : before.preferences());
        updates.put(id, enabled);
        World after = world(server, before.data(), master ? before.preferences() : Map.copyOf(updates),
                master ? Map.copyOf(updates) : before.masters());
        if (feature != null) requireEditable(server, feature);
        Map<String, Boolean> changes = new LinkedHashMap<>();
        for (var entry : provider.features().entrySet()) {
            Feature affected = entry.getValue();
            boolean effective = after.effective().get(affected.id());
            if (before.effective().get(affected.id()) != effective) {
                if (affected != feature) requireEditable(server, affected);
                changes.put(entry.getKey(), effective);
            }
        }

        after.data().set(id, enabled, master);
        activeWorld = after;
        notifyProvider(server, provider, master, enabled, changes);
        int removed = enabled ? 0 : server.getPlayerList().getPlayers().stream().mapToInt(GameplayService::enforceInventory).sum();
        String title = master ? provider.title() : feature.title();
        String status = enabled ? "已设为开启" : master ? "玩法已关闭" : "已关闭";
        return new Change(true, title + status + (removed == 0 ? "" : " · 已清理 " + removed + " 件背包物品"));
    }

    static List<String> ids() { return List.copyOf(FEATURES.keySet()); }

    static List<String> owners() { return List.copyOf(PROVIDERS.keySet()); }

    private static boolean masterEnabled(World world, GameplayRegistration provider) {
        return world.masters().getOrDefault(provider.owner(), true);
    }

    private static World world(MinecraftServer server, GameplaySavedData data, Map<String, Boolean> preferences,
                               Map<String, Boolean> masters) {
        Map<String, Boolean> effective = new HashMap<>();
        Set<String> disabledOwners = new HashSet<>();
        Set<ResourceLocation> disabledItems = new HashSet<>();
        for (GameplayRegistration provider : PROVIDERS.values()) {
            boolean master = masters.getOrDefault(provider.owner(), true);
            if (!master) disabledOwners.add(provider.owner());
            for (Feature feature : provider.features().values()) {
                boolean enabled = master && effective(provider, feature, preferences);
                effective.put(feature.id(), enabled);
                if (master && !enabled) disabledItems.addAll(feature.cleanupItems());
            }
        }
        return new World(server, data, preferences, masters, Map.copyOf(effective), Set.copyOf(disabledOwners), Set.copyOf(disabledItems));
    }

    public static int enforceInventory(ServerPlayer player) {
        World world = activeWorld;
        if (world == null || world.server() != player.getServer()
                || world.disabledOwners().isEmpty() && world.disabledItems().isEmpty()) return 0;
        var inventory = player.getInventory();
        int removed = inventory.clearOrCountMatchingItems(stack -> removeItem(world, stack), -1, player.inventoryMenu.getCraftSlots());
        if (removed > 0) {
            inventory.setChanged();
            player.containerMenu.broadcastChanges();
            player.inventoryMenu.slotsChanged(inventory);
        }
        return removed;
    }

    private static boolean removeItem(World world, ItemStack stack) {
        if (stack.isEmpty()) return false;
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id != null && (world.disabledOwners().contains(id.getNamespace()) || world.disabledItems().contains(id));
    }

    private static boolean preference(Map<String, Boolean> preferences, Feature feature) {
        return preferences.getOrDefault(feature.id(), feature.defaultEnabled());
    }

    private static boolean effective(GameplayRegistration provider, Feature feature, Map<String, Boolean> preferences) {
        for (Feature current = feature; current != null;
             current = current.parent() == null ? null : provider.features().get(current.parent())) {
            if (!preference(preferences, current)) return false;
        }
        return true;
    }

    private static void requireEditable(MinecraftServer server, Feature feature) {
        String reason = blocked(server, feature);
        if (!reason.isEmpty()) throw new IllegalStateException(feature.title() + " · " + reason);
    }

    private static String blocked(MinecraftServer server, Feature feature) {
        try {
            String reason = feature.changeGuard().apply(server);
            if (reason == null) return "";
            return bounded(reason);
        } catch (RuntimeException | LinkageError failure) {
            OrderGuardMod.LOG.warn("[序衡] 无法检查玩法 {} 的切换条件", feature.id(), failure);
            return "玩法暂时无法确认切换条件";
        }
    }

    private static String bounded(String value) {
        return value.substring(0, Math.min(value.length(), GameplayRegistration.MAX_TITLE));
    }

    private static void notifyProvider(MinecraftServer server, GameplayRegistration provider, boolean master,
                                       boolean enabled, Map<String, Boolean> changes) {
        if (master) {
            try {
                provider.onMasterChanged().accept(server, enabled);
            } catch (RuntimeException | LinkageError failure) {
                OrderGuardMod.LOG.error("[序衡] 玩法接入 {} 总开关回调失败", provider.owner(), failure);
            }
        }
        if (!changes.isEmpty()) {
            try {
                provider.onChanged().accept(server, Map.copyOf(changes));
            } catch (RuntimeException | LinkageError failure) {
                OrderGuardMod.LOG.error("[序衡] 玩法接入 {} 切换后回调失败 {}", provider.owner(), changes, failure);
            }
        }
    }
}
