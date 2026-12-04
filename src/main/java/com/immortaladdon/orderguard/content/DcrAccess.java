package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;

/** DCR is the only world authority. Lifecycle/query boundaries refresh reflection; gameplay only reads. */
public final class DcrAccess {
    private static final DcrBackendResolver resolver = new DcrBackendResolver();
    private static final ContentState EMPTY = ContentState.parse("");
    private static volatile MinecraftServer activeServer;
    private static volatile boolean serverReady;
    private static volatile long worldGeneration;
    private record Cached(long worldGeneration, long backendGeneration, String body, ContentState state, long time) { }
    private static volatile Cached cached = new Cached(-1, -1, "", EMPTY, 0);
    private DcrAccess() { }

    public record Diagnostic(String status, String backend, String profile, long worldGeneration,
                             long backendGeneration, int attempts, String detail) { }
    public static Diagnostic diagnostic() {
        DcrBackendResolver.Resolution current = resolver.current();
        return new Diagnostic(current.status().name(), current.owner(), current.profile(), worldGeneration,
                current.generation(), current.attempts(), current.reason());
    }
    /** Explicit lifecycle boundary, not a per-tick retry. Called before a new world is loaded. */
    public static synchronized void serverStarting(MinecraftServer server) {
        activeServer = server;
        serverReady = false;
        worldGeneration++;
        resolver.invalidate("server starting");
        invalidateState();
    }
    /** DCR loads its SavedData at ServerStarted; LOWEST observes the completed load. */
    public static synchronized void serverStarted(MinecraftServer server) {
        if (activeServer != server) serverStarting(server);
        resolver.refresh("server started");
        serverReady = true;
        invalidateState();
        Diagnostic health = diagnostic();
        OrderGuardMod.LOG.info("[序衡] DCR status={} backend={} profile={} world={} backendGeneration={} detail={}",
                health.status(), health.backend(), health.profile(), health.worldGeneration(), health.backendGeneration(), health.detail());
    }
    public static synchronized void serverStopped(MinecraftServer server) {
        if (activeServer != null && activeServer != server) return;
        activeServer = null;
        serverReady = false;
        worldGeneration++;
        resolver.invalidate("server stopped");
        invalidateState();
    }
    /** Remote session reset cannot reset an integrated server which still owns world state. */
    public static synchronized void clientSessionCleared() {
        if (activeServer != null) return;
        worldGeneration++;
        resolver.invalidate("client session cleared");
        invalidateState();
    }
    private static void invalidateState() { cached = new Cached(-1, -1, "", EMPTY, 0); }
    public static boolean available() { return OrderGuardMod.config().enabled && resolver.resolve().available(); }
    public static String body() {
        DcrBackendResolver.Resolution current = resolver.resolve();
        if (!current.available()) throw new IllegalStateException("当前整合包未安装可用的 DCR 内容开关：" + current.status());
        return current.bridge().body();
    }
    public static ContentState state() {
        if (!OrderGuardMod.config().enabled) return EMPTY;
        DcrBackendResolver.Resolution current = resolver.resolve();
        if (!current.available()) return EMPTY;
        return read(current, true).state();
    }
    public static boolean disabled(String profession, ContentCategory category) { return state().disabled(profession, category); }
    private static ContentStatePort.View read(DcrBackendResolver.Resolution current, boolean permitCached) {
        long world = worldGeneration, now = System.nanoTime();
        Cached previous = cached;
        if (permitCached && previous.worldGeneration() == world && previous.backendGeneration() == current.generation()
                && previous.time() != 0 && now - previous.time() < 50_000_000L)
            return view(current, previous);
        String body = current.bridge().body();
        boolean sameKey = previous.worldGeneration() == world && previous.backendGeneration() == current.generation();
        ContentState parsed = sameKey && body.equals(previous.body()) ? previous.state() : ContentState.parse(body);
        Cached next = new Cached(world, current.generation(), body, parsed, now);
        // A read begun in an old world/backend cannot publish its cache into a new session.
        if (worldGeneration == world && resolver.current().generation() == current.generation()) cached = next;
        return view(current, next);
    }
    private static ContentStatePort.View view(DcrBackendResolver.Resolution current, Cached value) {
        return new ContentStatePort.View(value.body(), value.state(), true, current.status().name(), current.owner(),
                value.worldGeneration(), value.backendGeneration());
    }
    private static void thread(MinecraftServer server) {
        if (server == null || !server.isSameThread()) throw new IllegalStateException("内容开关必须在服务端线程执行");
        if (activeServer != server || !serverReady) throw new IllegalStateException("内容请求不属于已就绪的服务端会话");
    }
    /** Bound query port; one retry per explicit query when unresolved/unready/unsupported, no tick scan. */
    public static ContentStatePort queries(MinecraftServer server) {
        return () -> {
            thread(server);
            if (!OrderGuardMod.config().enabled) return ContentStatePort.View.unavailable("DISABLED");
            // A previous successful bridge is revalidated at management boundaries to observe leader changes.
            DcrBackendResolver.Resolution current = resolver.refresh("management query");
            if (!current.available()) return new ContentStatePort.View("", EMPTY, false, current.status().name(), current.owner(), worldGeneration, current.generation());
            return read(current, false);
        };
    }
    public static DcrCommandPort commands(MinecraftServer server) {
        return (profession, category, enabled) -> {
            set(server, profession, category, enabled);
            return read(resolver.resolve(), false);
        };
    }
    public static void set(MinecraftServer server, String profession, ContentCategory category, boolean enabled) {
        if (!OrderGuardMod.config().enabled) throw new IllegalStateException("序衡已在配置中停用");
        thread(server);
        DcrBackendResolver.Resolution current = resolver.refresh("management change");
        if (!current.available()) throw new IllegalStateException("主机缺少 DCR 内容开关：" + current.status());
        try { current.bridge().set(server, profession, category, enabled); }
        finally { invalidateState(); }
    }

    /** Public so existing signature/compensation harnesses can test a controlled actual backend contract. */
    public static final class Bridge {
        private final Class<?> type;
        private final Method body, whole, category;
        public Bridge(Class<?> type) throws ReflectiveOperationException {
            this.type = type;
            body = type.getMethod("body");
            whole = type.getMethod("toggle", MinecraftServer.class, String.class);
            if (!Modifier.isStatic(body.getModifiers()) || body.getReturnType() != String.class || !Modifier.isStatic(whole.getModifiers()))
                throw new NoSuchMethodException("DCR static body()/toggle() contract");
            Method found = null;
            for (Method candidate : type.getMethods()) {
                Class<?>[] parameters = candidate.getParameterTypes();
                if (!candidate.getName().equals("toggle") || !Modifier.isStatic(candidate.getModifiers()) || parameters.length != 3
                        || parameters[0] != MinecraftServer.class || parameters[1] != String.class || !parameters[2].isEnum()) continue;
                @SuppressWarnings({"unchecked", "rawtypes"}) Class<? extends Enum> categoryType = (Class) parameters[2];
                try {
                    for (String name : List.of("TALENT", "EVENT", "WEAPON")) Enum.valueOf(categoryType, name);
                } catch (IllegalArgumentException unsupported) { continue; }
                if (found != null) throw new NoSuchMethodException("Ambiguous DCR category toggle");
                found = candidate;
            }
            if (found == null) throw new NoSuchMethodException("DCR 类别开关缺失或不支持 TALENT/EVENT/WEAPON");
            category = found;
        }
        Class<?> type() { return type; }
        public String body() { return (String) invoke(body); }
        @SuppressWarnings({"unchecked", "rawtypes"})
        private void toggle(MinecraftServer server, String profession, ContentCategory kind) {
            invoke(category, server, profession, Enum.valueOf((Class) category.getParameterTypes()[2], kind.name()));
        }
        public void set(MinecraftServer server, String profession, ContentCategory kind, boolean enabled) {
            profession = ContentIdentity.backend(profession);
            if (kind == null) throw new IllegalArgumentException("DCR 类别缺失");
            int original = ContentState.parse(body()).mask(profession);
            int desired = ContentChangeService.desired(original, kind, enabled);
            // Never mutate an authority whose existing cached world data cannot be verified.
            if (server != null) verifyPersisted(server, profession, original, false);
            if (original == desired) return;
            try {
                if (kind == ContentCategory.ALL && (desired == 7 || original == 7)) invoke(whole, server, profession);
                else for (ContentCategory one : ContentCategory.values())
                    if (one != ContentCategory.ALL && ((original ^ desired) & one.mask) != 0) toggle(server, profession, one);
                if (ContentState.parse(body()).mask(profession) != desired) throw new IllegalStateException("DCR 未能应用目标开关状态");
                if (server != null) verifyPersisted(server, profession, desired, true);
            } catch (RuntimeException failure) {
                rollback(server, profession, original, failure);
                throw failure;
            }
        }
        /** Verify the authoritative SavedData slated for the normal world save, without creating another Data type. */
        private static void verifyPersisted(MinecraftServer server, String profession, int desired, boolean requireDirty) {
            SavedData data = existingData(server.overworld().getDataStorage());
            if (data == null) throw new IllegalStateException("DCR 世界数据缺失");
            CompoundTag serialized = data.save(new CompoundTag());
            StringBuilder body = new StringBuilder();
            ListTag whole = serialized.getList("Disabled", Tag.TAG_STRING);
            for (int i = 0; i < whole.size(); i++) body.append("P:").append(whole.getString(i)).append('\n');
            ListTag categories = serialized.getList("Categories", Tag.TAG_STRING);
            for (int i = 0; i < categories.size(); i++) body.append("C:").append(categories.getString(i)).append('\n');
            if (requireDirty && !data.isDirty() || ContentState.parse(body.toString()).mask(profession) != desired)
                throw new IllegalStateException("DCR 写后正文与待保存世界数据不一致");
        }
        /** MC 1.20.1-only read boundary. Never invokes get/computeIfAbsent or touches uncached files. */
        private static SavedData existingData(DimensionDataStorage storage) {
            for (String name : List.of("cache", "f_78144_")) {
                try {
                    Field field = DimensionDataStorage.class.getDeclaredField(name);
                    field.setAccessible(true);
                    Object value = field.get(storage);
                    if (!(value instanceof Map<?, ?> entries)) throw new IllegalStateException("DCR 世界数据缓存结构不受支持");
                    Object saved = entries.get("immortal_dlc_switch");
                    if (!(saved instanceof SavedData data)) throw new IllegalStateException("DCR 世界数据尚未缓存");
                    return data;
                } catch (NoSuchFieldException missing) {
                    // Official development and SRG release field names are independently verified.
                } catch (ReflectiveOperationException inaccessible) {
                    throw new IllegalStateException("无法只读验证 DCR 世界数据缓存", inaccessible);
                }
            }
            throw new IllegalStateException("当前 Minecraft 世界数据缓存布局不受支持");
        }
        private void rollback(MinecraftServer server, String profession, int original, RuntimeException cause) {
            for (ContentCategory one : ContentCategory.values()) {
                if (one == ContentCategory.ALL) continue;
                try {
                    int current = ContentState.parse(body()).mask(profession);
                    if (((current ^ original) & one.mask) != 0) toggle(server, profession, one);
                } catch (RuntimeException failure) { cause.addSuppressed(failure); }
            }
            try {
                int restored = ContentState.parse(body()).mask(profession);
                if (restored != original) throw new IllegalStateException("DCR 回滚未恢复原状态：" + original + " → " + restored);
                if (server != null) verifyPersisted(server, profession, original, false);
            } catch (RuntimeException failure) { cause.addSuppressed(failure); }
        }
        private static Object invoke(Method method, Object... arguments) {
            try { return method.invoke(null, arguments); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException("DCR 内容开关调用失败", failure); }
        }
    }
}
