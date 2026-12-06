package com.immortaladdon.orderguard.content;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Runtime shape faults supplement launch-time bytecode capability checks. No gameplay exceptions. */
public final class ContentRuntimeCapabilities {
    private static final Map<String, String> FAULTS = new ConcurrentHashMap<>();
    private ContentRuntimeCapabilities() { }
    static void unsupported(String owner, String detail) {
        FAULTS.putIfAbsent(owner == null ? "*" : ContentIdentity.canonical(owner), detail);
    }
    public static Optional<String> disabledReason(String profession) {
        preflight();
        String global = FAULTS.get("*");
        return Optional.ofNullable(global != null ? global : FAULTS.get(ContentIdentity.canonical(profession)));
    }
    public static Map<String, String> unsupportedAdapters() { preflight(); return Map.copyOf(FAULTS); }
    /** Inspect descriptor types at management boundaries before a manager can promise a reliable gate. */
    private static void preflight() {
        for (String name : new String[]{"com.immortaldlc.core.ContentRegistry", "com.immortaldlc.core.SkillRuntime"}) {
            try {
                Class<?> type = Class.forName(name, false, ContentRuntimeCapabilities.class.getClassLoader());
                for (Method method : type.getMethods()) {
                    if (!(method.getName().equals("grantProfession") || method.getName().equals("cast"))) continue;
                    Class<?>[] parameters = method.getParameterTypes();
                    if (parameters.length >= 2 && !parameters[1].isEnum()) ContentGate.inspect(parameters[1]);
                }
            } catch (ClassNotFoundException absent) { /* optional framework absent */ }
            catch (RuntimeException | LinkageError failure) { unsupported(null, "无法检查框架描述能力：" + name); }
        }
    }
}
