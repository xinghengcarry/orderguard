package com.immortaladdon.orderguard.content;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;

/** 框架回调按所属职业分别门禁；不改 PackState，也不移除已注册的回调。 */
public final class ContentCallbacks {
    private static final Map<Object, Object> WRAPPERS = new IdentityHashMap<>();
    /** Internal dispatcher signal; verified framework catch boundaries consume it without error logging. */
    public static final class SkippedDispatch extends RuntimeException {
        private SkippedDispatch() { super(null, null, false, false); }
    }
    private static final SkippedDispatch SKIPPED = new SkippedDispatch();
    private ContentCallbacks() { }
    public static Object wrap(Object listener) {
        return wrapCached(listener, false);
    }
    /** A failed runtime Proxy shape must reach the verified per-listener dispatcher guard,
     * so disabling it never raises an accessor exception on every tick. */
    public static Object wrapForDispatch(Object listener) {
        return wrapCached(listener, true);
    }
    private static Object wrapCached(Object listener, boolean guardedDispatch) {
        if (listener == null || ContentOwners.callbackOwner(listener.getClass().getName()) == null) return listener;
        synchronized (WRAPPERS) {
            Object existing = WRAPPERS.get(listener);
            if (existing != null) return existing;
            Object wrapped = wrap(listener, listener.getClass().getName(), DcrAccess::state, guardedDispatch);
            // Only a proxy reads the current authority on every invocation. An unwrappable listener
            // must be rechecked on every accessor call, including after a different world is loaded.
            if (wrapped != listener) WRAPPERS.put(listener, wrapped);
            return wrapped;
        }
    }
    /** Concrete-return accessors preserve their return identity; the verified dispatcher guards invocation. */
    public static Object guard(Object listener) {
        if (listener == null) return null;
        String sourceClass = listener.getClass().getName();
        String owner = ContentOwners.callbackOwner(sourceClass);
        if (owner == null) return listener;
        ContentRuntimeCapabilities.unsupportedCallback(owner,sourceClass,"DLC 回调返回类型无法安全包装：");
        return listener;
    }
    /** Only selected for a private holder whose complete registry dispatch/registration contract
     * was verified before class loading. Its concrete identity is required by the accessor type. */
    public static Object guardVerified(Object listener) { return listener; }
    /** Only installed where the framework has a verified per-listener catch and neutral continuation. */
    public static void dispatchGuard(Object listener, String eventName) {
        if (listener == null || "onRunEnd".equals(eventName)) return;
        String sourceClass = listener.getClass().getName();
        String owner = ContentOwners.callbackOwner(sourceClass);
        if (owner == null) return;
        ContentState state = DcrAccess.state();
        if (state.disabled(owner, ContentCategory.EVENT)
                || ContentOwners.talentCallback(sourceClass) && state.disabled(owner, ContentCategory.TALENT))
            throw SKIPPED;
    }
    /** 状态在执行时读取，已创建的包装无需重新注册即可关闭、恢复。 */
    public static Object wrap(Object listener, String sourceClass, Supplier<ContentState> states) {
        return wrap(listener, sourceClass, states, false);
    }
    private static Object wrap(Object listener, String sourceClass, Supplier<ContentState> states, boolean guardedDispatch) {
        String owner = ContentOwners.callbackOwner(sourceClass);
        if (listener == null || owner == null) return listener;
        Set<Class<?>> interfaces = new LinkedHashSet<>();
        for (Class<?> type = listener.getClass(); type != null; type = type.getSuperclass()) interfaces.addAll(List.of(type.getInterfaces()));
        if (interfaces.isEmpty()) {
            ContentRuntimeCapabilities.unsupportedCallback(owner,sourceClass,"DLC 回调没有可包装接口：");
            if (!guardedDispatch) rejectDisabled(owner, sourceClass, states);
            return listener;
        }
        boolean talent = ContentOwners.talentCallback(sourceClass);
        try { return Proxy.newProxyInstance(listener.getClass().getClassLoader(), interfaces.toArray(Class<?>[]::new), (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "序衡回调[" + sourceClass + "]";
                default -> throw new IllegalStateException(method.getName());
            };
            // 清理回调继续执行，避免停用时遗留旧世界状态和缓存。
            ContentState state = states.get();
            boolean disabled = !method.getName().equals("onRunEnd") && (state.disabled(owner, ContentCategory.EVENT)
                    || talent && state.disabled(owner, ContentCategory.TALENT));
            if (disabled) return inactive(method, args);
            try { return method.invoke(listener, args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }); } catch (RuntimeException | LinkageError unsupported) {
            ContentRuntimeCapabilities.unsupportedCallback(owner,sourceClass,"DLC 回调接口无法包装：");
            if (!guardedDispatch) rejectDisabled(owner, sourceClass, states);
            return listener;
        }
    }
    private static void rejectDisabled(String owner, String sourceClass, Supplier<ContentState> states) {
        ContentState state = states.get();
        if (state.disabled(owner, ContentCategory.EVENT) || ContentOwners.talentCallback(sourceClass) && state.disabled(owner, ContentCategory.TALENT))
            throw new IllegalStateException("无法执行已关闭 DLC 的未适配回调：" + owner + " / " + sourceClass);
    }
    private static Object inactive(Method method, Object[] args) {
        Class<?> type = method.getReturnType();
        // EntityHeal 返回传入的治疗量，不能用零值取消整个核心治疗事件。
        if (type == float.class && method.getName().equals("onEntityHeal") && args != null && args.length == 2) return args[1];
        // DamagePre 的约定是「true=继续，false=取消这次伤害」：核心拿到 false 会直接 pre.setCanceled(true)。
        // 停用这个 DLC 只应跳过它的效果，不能顺手把整次攻击取消掉（表现为"打了没伤害"）。
        // 框架里唯一的 boolean 回调就是它（其余回调要么 void、要么返回对象）。
        if (type == boolean.class && method.getName().equals("onDamagePre")) return true;
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == long.class) return 0L;
        if (type == char.class) return (char)0;
        if (type == byte.class) return (byte)0;
        if (type == short.class) return (short)0;
        return 0;
    }
}
