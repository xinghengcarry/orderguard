package com.immortaladdon.orderguard.content;

import com.tearhpi.immortal.profession.*;
import java.lang.reflect.Method;
import net.minecraft.server.level.ServerPlayer;

/** 获取、技能与扩展接口复用同一份世界开关；第三方描述对象只读 handle。 */
public final class ContentGate {
    private ContentGate() { }
    private static final ClassValue<Method> HANDLES = new ClassValue<>() {
        @Override protected Method computeValue(Class<?> type) {
            try { return type.getMethod("handle"); }
            catch (NoSuchMethodException missing) { throw new IllegalArgumentException("扩展描述缺少 handle：" + type.getName(), missing); }
        }
    };
    public static boolean allowed(String owner, ContentCategory category) { return !DcrAccess.disabled(owner, category); }
    public static boolean allowed(Profession profession, ContentCategory category) { return profession == null || allowed(profession.name(), category); }
    public static boolean current(ServerPlayer player, ContentCategory category) { return player == null || allowed(ProfessionService.profession(player), category); }
    public static boolean talent(Talent talent) { return talent == null || allowed(talent.theme(), ContentCategory.TALENT); }
    public static Object handle(Object spec) {
        if (spec == null) return null;
        try { return HANDLES.get(spec.getClass()).invoke(spec); }
        catch (ReflectiveOperationException failure) { throw new IllegalStateException("读取 DLC handle 失败", failure); }
    }
    public static boolean professionSpec(Object spec, ContentCategory category) {
        Object value = handle(spec);
        return !(value instanceof Profession profession) || allowed(profession, category);
    }
}
