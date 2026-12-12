package com.immortaladdon.orderguard.content;

import com.tearhpi.immortal.profession.*;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;

/** 获取、技能与扩展接口复用同一份世界开关；第三方描述对象只读 handle。 */
public final class ContentGate {
    private ContentGate() { }
    private record HandleAccess(Method method,java.util.concurrent.atomic.AtomicBoolean warned) {
        HandleAccess(Method method){this(method,new java.util.concurrent.atomic.AtomicBoolean());}
    }
    private static final ClassValue<HandleAccess> HANDLES = new ClassValue<>() {
        @Override protected HandleAccess computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("handle");
                if (!Profession.class.isAssignableFrom(method.getReturnType())) throw new NoSuchMethodException("handle() -> Profession");
                return new HandleAccess(method);
            }
            catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
                ContentRuntimeCapabilities.unsupported(null, "扩展描述缺少可用 handle()：" + type.getName());
                return new HandleAccess(null);
            }
        }
    };
    public static boolean inspect(Class<?> type) { return HANDLES.get(type).method() != null; }
    public static boolean allowed(String owner, ContentCategory category) { return !DcrAccess.disabled(owner, category); }
    public static boolean allowed(Profession profession, ContentCategory category) { return profession == null || allowed(profession.name(), category); }
    public static boolean current(ServerPlayer player, ContentCategory category) { return player == null || allowed(ProfessionService.profession(player), category); }
    public static boolean talent(Talent talent) { return talent == null || allowed(talent.theme(), ContentCategory.TALENT); }
    public static Object handle(Object spec) {
        if (spec == null) return null;
        if (spec instanceof Profession profession) return profession;
        HandleAccess access=HANDLES.get(spec.getClass());
        Method method = access.method();
        if (method == null) return null;
        try { return method.invoke(spec); }
        catch (java.lang.reflect.InvocationTargetException failure) {
            if(access.warned().compareAndSet(false,true))com.immortaladdon.orderguard.OrderGuardMod.LOG.warn(
                    "[序衡] 本次 DLC 描述读取失败，按未知归属检查当前类别：{}",spec.getClass().getName(),failure.getCause());
            return null;
        }
        catch (IllegalAccessException | RuntimeException | LinkageError failure) {
            ContentRuntimeCapabilities.unsupported(null,"无法访问 DLC handle："+spec.getClass().getName());
            return null;
        }
    }
    public static boolean professionSpec(Object spec, ContentCategory category) {
        Object value = handle(spec);
        // An unknown owner cannot bypass a disable whose identity we cannot reliably recover.
        if (spec != null && !(value instanceof Profession)) return !DcrAccess.state().anyDisabled(category);
        return !(value instanceof Profession profession) || allowed(profession, category);
    }
}
