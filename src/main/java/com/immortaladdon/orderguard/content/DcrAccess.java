package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.IdentityHashMap;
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
    private static final ContentState UNCONFIRMED = ContentState.parse("P:*");
    private static volatile MinecraftServer activeServer;
    private static volatile boolean serverReady;
    private static volatile long worldGeneration;
    private record Cached(long worldGeneration, long backendGeneration, String body, ContentState state, long time) { }
    private static volatile Cached cached = new Cached(-1, -1, "", EMPTY, 0);
    private static volatile long nextStateRetry, lastWarning;
    private static volatile String readIssue = "";
    private record Pending(long world, MinecraftServer server, Bridge bridge, String profession, ContentState original) { }
    private static volatile Pending pending;
    private DcrAccess() { }

    public record Diagnostic(String status, String backend, String profile, long worldGeneration,
                             long backendGeneration, int attempts, String detail) { }
    public static Diagnostic diagnostic() {
        DcrBackendResolver.Resolution current = resolver.current();
        return new Diagnostic(readIssue.isEmpty() ? current.status().name() : "DEGRADED", current.owner(), current.profile(), worldGeneration,
                current.generation(), current.attempts(), current.reason() + (readIssue.isEmpty() ? "" : "; " + readIssue));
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
        DcrBackendResolver.Resolution resolved = resolver.current();
        if (resolved.available()) {
            try { read(resolved, false); }
            catch (RuntimeException | LinkageError failure) { degraded(failure); }
        }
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
    private static void invalidateState() {
        cached = new Cached(-1, -1, "", EMPTY, 0);
        nextStateRetry = lastWarning = 0;
        readIssue = "";
        pending = null;
    }
    public static boolean available() { return OrderGuardMod.config().enabled && resolver.resolve().available(); }
    public static String body() {
        DcrBackendResolver.Resolution current = resolver.resolve();
        if (!current.available()) throw new IllegalStateException("当前整合包未安装可用的 DCR 内容开关：" + current.status());
        return current.bridge().body();
    }
    public static ContentState state() {
        if (!OrderGuardMod.config().enabled) return EMPTY;
        DcrBackendResolver.Resolution current = resolver.resolve();
        if (!current.available()) current = resolver.retryUnavailable(System.nanoTime());
        if (!current.available()) return lastGood().state();
        if (System.nanoTime() < nextStateRetry) return lastGood().state();
        try {
            recoverPending();
            return read(current, true).state();
        }
        catch (RuntimeException | LinkageError failure) {
            degraded(failure);
            return lastGood().state();
        }
    }
    public static boolean disabled(String profession, ContentCategory category) { return state().disabled(profession, category); }
    private static ContentStatePort.View read(DcrBackendResolver.Resolution current, boolean permitCached) {
        if (pending != null && pending.world() == worldGeneration)
            throw new IllegalStateException("DCR 上次写入尚未确认回滚，保留原开关状态");
        long world = worldGeneration, now = System.nanoTime();
        Cached previous = cached;
        if (permitCached && previous.worldGeneration() == world && previous.backendGeneration() == current.generation()
                && previous.time() != 0 && now - previous.time() < 50_000_000L)
            return view(current, previous);
        String body = current.bridge().body();
        boolean sameKey = previous.worldGeneration() == world && previous.backendGeneration() == current.generation();
        ContentState parsed = sameKey && body != null && body.equals(previous.body()) ? previous.state() : ContentState.authority(body);
        Cached next = new Cached(world, current.generation(), body, parsed, now);
        // A read begun in an old world/backend cannot publish its cache into a new session.
        if (worldGeneration == world && resolver.current().generation() == current.generation()) {
            cached = next;
            readIssue = "";
            nextStateRetry = 0;
        }
        return view(current, next);
    }
    private static Cached lastGood() {
        Cached previous = cached;
        if (previous.worldGeneration() == worldGeneration) return previous;
        boolean unknownWorld = activeServer != null && resolver.backendPresent();
        return new Cached(worldGeneration, -1, unknownWorld ? "P:*\n" : "", unknownWorld ? UNCONFIRMED : EMPTY, 0);
    }
    private static void degraded(Throwable failure) {
        long now = System.nanoTime();
        readIssue = "DCR read failed; preserving this world's last confirmed state: " + failure.getClass().getSimpleName();
        nextStateRetry = now + 250_000_000L;
        if (lastWarning == 0 || now - lastWarning >= 5_000_000_000L) {
            lastWarning = now;
            OrderGuardMod.LOG.warn("[序衡] DCR 读取异常，保留本世界最后有效开关并限频重试", failure);
        }
    }
    private static ContentStatePort.View unavailable(DcrBackendResolver.Resolution current, String status) {
        Cached previous = lastGood();
        return new ContentStatePort.View(previous.body(), previous.state(), false, status, current.owner(), worldGeneration, current.generation());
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
            if (!current.available()) return unavailable(current, current.status().name());
            try { recoverPending(); return read(current, false); }
            catch (RuntimeException | LinkageError failure) {
                degraded(failure);
                return unavailable(current, "READ_FAILED_LAST_GOOD");
            }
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
        recoverPending();
        ContentState original = read(current, false).state();
        try {
            current.bridge().set(server, profession, category, enabled);
            read(current, false);
        } catch (RuntimeException failure) {
            // A readable body after a failed write is NOT proof of successful persistence/rollback.
            pending = new Pending(worldGeneration, server, current.bridge(), ContentIdentity.backend(profession), original);
            try { recoverPending(); }
            catch (RuntimeException recovery) { failure.addSuppressed(recovery); }
            degraded(failure);
            throw failure;
        }
    }
    private static void recoverPending() {
        Pending previous = pending;
        if (previous == null || previous.world() != worldGeneration) return;
        if (activeServer != previous.server() || !previous.server().isSameThread())
            throw new IllegalStateException("DCR 回滚确认等待所属服务端线程");
        Bridge bridge = previous.bridge();
        RuntimeException recovery = new IllegalStateException("DCR 仍在恢复上次失败的内容修改");
        bridge.rollback(previous.server(), previous.profession(), previous.original().mask(previous.profession()), recovery);
        ContentState restored = ContentState.authority(bridge.body());
        if (!restored.equals(previous.original())) throw recovery;
        bridge.verifyPersisted(previous.server(), previous.original(), false);
        if (pending == previous) pending = null;
    }

    /** Public so existing signature/compensation harnesses can test a controlled actual backend contract. */
    public static final class Bridge {
        private final Class<?> type;
        private final Method body, whole, category, persistence;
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
            Method publicPersistence = null;
            try {
                Method candidate = type.getMethod("persistenceSnapshot", MinecraftServer.class);
                if (!Modifier.isStatic(candidate.getModifiers()) || candidate.getReturnType() != DcrPersistenceSnapshot.class)
                    throw new NoSuchMethodException("static DcrPersistenceSnapshot persistenceSnapshot(MinecraftServer)");
                publicPersistence = candidate;
            } catch (NoSuchMethodException absent) { /* dedicated legacy SavedData adapter remains available */ }
            persistence = publicPersistence;
        }
        Class<?> type() { return type; }
        String persistenceProfile() { return persistence == null ? "legacy-nested-SavedData" : "public-persistence-snapshot-v1"; }
        public String body() { return (String) invoke(body); }
        @SuppressWarnings({"unchecked", "rawtypes"})
        private void toggle(MinecraftServer server, String profession, ContentCategory kind) {
            invoke(category, server, profession, Enum.valueOf((Class) category.getParameterTypes()[2], kind.name()));
        }
        public void set(MinecraftServer server, String profession, ContentCategory kind, boolean enabled) {
            profession = ContentIdentity.backend(profession);
            if (kind == null) throw new IllegalArgumentException("DCR 类别缺失");
            ContentState originalState = ContentState.authority(body());
            int original = originalState.mask(profession);
            int desired = ContentChangeService.desired(original, kind, enabled);
            // Never mutate an authority whose existing cached world data cannot be verified.
            if (server != null) verifyPersisted(server, originalState, false);
            if (original == desired) return;
            try {
                if (kind == ContentCategory.ALL && (desired == 7 || original == 7)) invoke(whole, server, profession);
                else for (ContentCategory one : ContentCategory.values())
                    if (one != ContentCategory.ALL && ((original ^ desired) & one.mask) != 0) toggle(server, profession, one);
                ContentState after = ContentState.authority(body());
                if (after.mask(profession) != desired) throw new IllegalStateException("DCR 未能应用目标开关状态");
                if (server != null) verifyPersisted(server, after, true);
            } catch (RuntimeException failure) {
                rollback(server, profession, original, failure);
                throw failure;
            }
        }
        /** Verify the authoritative SavedData slated for the normal world save, without creating another Data type. */
        private void verifyPersisted(MinecraftServer server, ContentState expected, boolean requireDirty) {
            if (persistence != null) {
                Object value = invoke(persistence, server);
                if (!(value instanceof DcrPersistenceSnapshot snapshot) || snapshot.server() != server
                        || requireDirty && !snapshot.scheduled() || !ContentState.authority(snapshot.body()).equals(expected))
                    throw new IllegalStateException("DCR 公开持久化确认与目标世界/待保存状态不一致");
                return;
            }
            SavedData data = existingData(server.overworld().getDataStorage());
            if (data == null) throw new IllegalStateException("DCR 世界数据缺失");
            CompoundTag serialized = data.save(new CompoundTag());
            StringBuilder body = new StringBuilder();
            ListTag whole = serialized.getList("Disabled", Tag.TAG_STRING);
            for (int i = 0; i < whole.size(); i++) body.append("P:").append(whole.getString(i)).append('\n');
            ListTag categories = serialized.getList("Categories", Tag.TAG_STRING);
            for (int i = 0; i < categories.size(); i++) body.append("C:").append(categories.getString(i)).append('\n');
            if (!serialized.contains("Disabled", Tag.TAG_LIST) || !serialized.contains("Categories", Tag.TAG_LIST))
                throw new IllegalStateException("DCR SavedData 序列化协议不受支持，请提供公开持久化能力");
            if (requireDirty && !data.isDirty() || !ContentState.authority(body.toString()).equals(expected))
                throw new IllegalStateException("DCR 写后正文与待保存世界数据不一致");
        }
        /** MC 1.20.1-only read boundary. Never invokes get/computeIfAbsent or touches uncached files. */
        private SavedData existingData(DimensionDataStorage storage) {
            Set<Class<?>> dataTypes = new java.util.HashSet<>();
            for (Class<?> owner = type; owner != null; owner = owner.getSuperclass())
                for (Class<?> nested : owner.getDeclaredClasses()) if (SavedData.class.isAssignableFrom(nested)) dataTypes.add(nested);
            Set<SavedData> matches = Collections.newSetFromMap(new IdentityHashMap<>());
            RuntimeException inaccessible = null;
            // Match the backend's actual nested Data identity, never a shared filename or field spelling.
            for (Class<?> owner = storage.getClass(); owner != null; owner = owner.getSuperclass()) for (Field field : owner.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !Map.class.isAssignableFrom(field.getType())) continue;
                try {
                    if (!field.trySetAccessible()) continue;
                    Object value = field.get(storage);
                    if (value instanceof Map<?, ?> entries) for (Object saved : entries.values())
                        if (saved instanceof SavedData data && dataTypes.stream().anyMatch(t -> t.isInstance(data))) matches.add(data);
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    inaccessible = new IllegalStateException("无法只读验证 DCR 世界数据缓存", failure);
                }
            }
            if (matches.size() == 1) return matches.iterator().next();
            throw new IllegalStateException(matches.isEmpty() ? "未发现可确认的 DCR 待保存数据，请提供公开持久化能力"
                    : "DCR 待保存数据身份不唯一，请提供公开持久化能力", inaccessible);
        }
        private void rollback(MinecraftServer server, String profession, int original, RuntimeException cause) {
            for (ContentCategory one : ContentCategory.values()) {
                if (one == ContentCategory.ALL) continue;
                try {
                    int current = ContentState.authority(body()).mask(profession);
                    if (((current ^ original) & one.mask) != 0) toggle(server, profession, one);
                } catch (RuntimeException failure) { cause.addSuppressed(failure); }
            }
            try {
                ContentState restoredState = ContentState.authority(body());
                int restored = restoredState.mask(profession);
                if (restored != original) throw new IllegalStateException("DCR 回滚未恢复原状态：" + original + " → " + restored);
                if (server != null) verifyPersisted(server, restoredState, false);
            } catch (RuntimeException failure) { cause.addSuppressed(failure); }
        }
        private static Object invoke(Method method, Object... arguments) {
            try { return method.invoke(null, arguments); }
            catch (ReflectiveOperationException | LinkageError failure) { throw new IllegalStateException("DCR 内容开关调用失败", failure); }
        }
    }
}
