package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.lang.reflect.Method;
import net.minecraft.server.MinecraftServer;

/** 使用已安装 DCR 的 leader，不创建第二份世界开关数据或反射修改静态集合。 */
public final class DcrAccess {
    private static final String[] PACKAGES = {"stellaraxis", "taiji", "leiyu", "thunderwalker"};
    private static volatile Bridge bridge;
    private static volatile boolean resolved;
    private static final ContentState EMPTY = ContentState.parse("");
    private record Cached(String body, ContentState state, long time) { }
    private static volatile Cached cached = new Cached("", EMPTY, 0);
    private DcrAccess() { }
    public static boolean available() { return OrderGuardMod.config().enabled && backend() != null; }
    private static Bridge backend() {
        if (resolved) return bridge;
        synchronized (DcrAccess.class) {
            if (resolved) return bridge;
            for (String owner : PACKAGES) {
                String name = "com.immortaladdon." + owner + ".dcr.";
                try {
                    Class<?> bus = Class.forName(name + "DcrBus");
                    if (Boolean.TRUE.equals(bus.getMethod("isLeader").invoke(null))) {
                        bridge = new Bridge(Class.forName(name + "DcrProfessionSwitch"));
                        break;
                    }
                } catch (ClassNotFoundException absent) { }
                catch (ReflectiveOperationException failure) { OrderGuardMod.LOG.warn("[序衡] DCR 接口不可用：{}", name, failure); }
            }
            resolved = true;
            return bridge;
        }
    }
    public static String body() {
        Bridge backend = backend();
        if (backend == null) throw new IllegalStateException("当前整合包未安装可用的 DCR 内容开关");
        return backend.body();
    }
    public static ContentState state() {
        if (!available()) return EMPTY;
        long now = System.nanoTime();
        Cached current = cached;
        if (current.time != 0 && now - current.time < 50_000_000L) return current.state;
        String body = body();
        current = new Cached(body, body.equals(current.body) ? current.state : ContentState.parse(body), now);
        cached = current;
        return current.state;
    }
    public static boolean disabled(String profession, ContentCategory category) { return state().disabled(profession, category); }
    public static void set(MinecraftServer server, String profession, ContentCategory category, boolean enabled) {
        if (!OrderGuardMod.config().enabled) throw new IllegalStateException("序衡已在配置中停用");
        if (server == null || !server.isSameThread()) throw new IllegalStateException("内容开关必须在服务端线程执行");
        Bridge backend = backend();
        if (backend == null) throw new IllegalStateException("主机缺少 DCR 内容开关");
        try {
            backend.set(server, profession, category, enabled);
        } finally {
            // 失败可能发生在后端已经写入之后；不能继续复用操作前缓存。
            cached = new Cached("", EMPTY, 0);
        }
    }
    /** public 便于用实际签名的可控后端验证显式 on/off、幂等和类别展开。 */
    public static final class Bridge {
        private final Method body, whole, category;
        public Bridge(Class<?> type) throws ReflectiveOperationException {
            body = type.getMethod("body");
            whole = type.getMethod("toggle", MinecraftServer.class, String.class);
            Method found = null;
            for (Method method : type.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getName().equals("toggle") && parameters.length == 3
                        && parameters[0] == MinecraftServer.class && parameters[1] == String.class && parameters[2].isEnum()) found = method;
            }
            if (found == null) throw new NoSuchMethodException("DCR 类别开关缺失");
            category = found;
        }
        public String body() { return (String) invoke(body); }
        @SuppressWarnings({"unchecked", "rawtypes"})
        private void toggle(MinecraftServer server, String profession, ContentCategory kind) {
            invoke(category, server, profession, Enum.valueOf((Class) category.getParameterTypes()[2], kind.name()));
        }
        public void set(MinecraftServer server, String profession, ContentCategory kind, boolean enabled) {
            profession = ContentIdentity.backend(profession);
            int original = ContentState.parse(body()).mask(profession);
            int desired = kind == ContentCategory.ALL ? (enabled ? 0 : 7)
                    : enabled ? original & ~kind.mask : original | kind.mask;
            if (original == desired) return;
            try {
                if (kind == ContentCategory.ALL && (desired == 7 || original == 7)) {
                    invoke(whole, server, profession);
                } else {
                    for (ContentCategory one : ContentCategory.values()) {
                        if (one != ContentCategory.ALL && ((original ^ desired) & one.mask) != 0)
                            toggle(server, profession, one);
                    }
                }
                if (ContentState.parse(body()).mask(profession) != desired)
                    throw new IllegalStateException("DCR 未能应用目标开关状态");
            } catch (RuntimeException failure) {
                rollback(server, profession, original, failure);
                throw failure;
            }
        }

        /** 从实际状态恢复原掩码，兼容后端先写入再抛异常及整职业开关的非对称翻转。 */
        private void rollback(MinecraftServer server, String profession, int original, RuntimeException cause) {
            for (ContentCategory one : ContentCategory.values()) {
                if (one == ContentCategory.ALL) continue;
                try {
                    int current = ContentState.parse(body()).mask(profession);
                    if (((current ^ original) & one.mask) != 0) toggle(server, profession, one);
                } catch (RuntimeException failure) {
                    cause.addSuppressed(failure);
                }
            }
            try {
                int restored = ContentState.parse(body()).mask(profession);
                if (restored != original)
                    throw new IllegalStateException("DCR 回滚未恢复原状态：" + original + " → " + restored);
            } catch (RuntimeException failure) {
                cause.addSuppressed(failure);
            }
        }
        private static Object invoke(Method method, Object... arguments) {
            try { return method.invoke(null, arguments); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException("DCR 内容开关调用失败", failure); }
        }
    }
}
