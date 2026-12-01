package com.immortaladdon.orderguard.content;

import java.lang.reflect.*;
import java.util.*;
import java.util.function.Supplier;

/** 框架回调按所属职业分别门禁；不改 PackState，也不移除已注册的回调。 */
public final class ContentCallbacks {
    private static final Map<Object, Object> WRAPPERS = new IdentityHashMap<>();
    private ContentCallbacks() { }
    public static Object wrap(Object listener) {
        if (listener == null || ContentOwners.callbackOwner(listener.getClass().getName()) == null) return listener;
        synchronized (WRAPPERS) {
            return WRAPPERS.computeIfAbsent(listener, value -> wrap(value, value.getClass().getName(), DcrAccess::state));
        }
    }
    /** 状态在执行时读取，已创建的包装无需重新注册即可关闭、恢复。 */
    public static Object wrap(Object listener, String sourceClass, Supplier<ContentState> states) {
        String owner = ContentOwners.callbackOwner(sourceClass);
        if (listener == null || owner == null) return listener;
        Set<Class<?>> interfaces = new LinkedHashSet<>();
        for (Class<?> type = listener.getClass(); type != null; type = type.getSuperclass()) interfaces.addAll(List.of(type.getInterfaces()));
        if (interfaces.isEmpty()) throw new IllegalArgumentException("DLC 回调没有接口：" + sourceClass);
        boolean talent = ContentOwners.talentCallback(sourceClass);
        return Proxy.newProxyInstance(listener.getClass().getClassLoader(), interfaces.toArray(Class<?>[]::new), (proxy, method, args) -> {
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
        });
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
