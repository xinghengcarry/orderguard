package com.immortaladdon.orderguard.content;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Runtime shape faults supplement launch-time bytecode capability checks. No gameplay exceptions. */
public final class ContentRuntimeCapabilities {
    private record Scope(String owner,int mask) { }
    private static final Map<Scope, String> FAULTS = new ConcurrentHashMap<>();
    private static final class Framework {
        static { preflight(); }
        static void ensureChecked() { }
    }
    private ContentRuntimeCapabilities() { }
    static void unsupported(String owner, String detail) {
        FAULTS.putIfAbsent(new Scope(owner == null ? "*" : ContentIdentity.canonical(owner),ContentCategory.ALL.mask),detail);
    }
    static void unsupportedCallback(String owner,String sourceClass,String detail) {
        int mask=ContentCategory.EVENT.mask|(ContentOwners.talentCallback(sourceClass)?ContentCategory.TALENT.mask:0);
        FAULTS.putIfAbsent(new Scope(ContentIdentity.canonical(owner),mask),detail+sourceClass);
    }
    public static Optional<String> disabledReason(String profession) {
        return disabledReason(profession,ContentCategory.ALL.mask);
    }
    static Optional<String> disabledReason(String profession,int mask) {
        Framework.ensureChecked();
        String owner=ContentIdentity.canonical(profession);
        for(var entry:FAULTS.entrySet()) {
            Scope scope=entry.getKey();
            if((scope.mask&mask)!=0&&(scope.owner.equals("*")||scope.owner.equals(owner)))return Optional.of(entry.getValue());
        }
        return Optional.empty();
    }
    public static Map<String, String> unsupportedAdapters() {
        Framework.ensureChecked();
        Map<String,String> result=new java.util.TreeMap<>();
        FAULTS.forEach((scope,detail)->result.merge(scope.owner,detail,(first,second)->first+"；"+second));
        return Map.copyOf(result);
    }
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
