package com.immortaladdon.orderguard.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import sun.misc.Unsafe;

/**
 * 反射 / Unsafe 原语。
 *
 * <p>只做三件事：读静态字段、整体替换静态字段、改 {@link Enum#ordinal}。
 * 所有读写都走 Unsafe 静态偏移（不依赖 {@code setAccessible} 的模块开放），
 * 失败时回退普通反射，仍失败则抛给调用方处理。</p>
 */
@SuppressWarnings("removal")
public final class Reflect {
    private static final Unsafe U = obtain();
    private static final MethodHandle SHOULD_INITIALIZE = initializationProbe();

    private Reflect() {
    }

    private static Unsafe obtain() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (Throwable failure) {
            return null;
        }
    }

    public static boolean available() {
        return U != null;
    }

    /** 取字段（含父类）。找不到或不可访问返回 null。 */
    public static Field field(Class<?> owner, String name) {
        Class<?> cursor = owner;
        while (cursor != null) {
            try {
                Field field = cursor.getDeclaredField(name);
                trySetAccessible(field);
                return field;
            } catch (NoSuchFieldException missing) {
                cursor = cursor.getSuperclass();
            } catch (Throwable other) {
                return null;
            }
        }
        return null;
    }

    public static List<Field> declaredFields(Class<?> owner) {
        List<Field> out = new ArrayList<>();
        try {
            for (Field field : owner.getDeclaredFields()) {
                trySetAccessible(field);
                out.add(field);
            }
        } catch (Throwable ignored) {
            // 类结构异常时按空处理，调用方会记录
        }
        return out;
    }

    /** 最近一次失败原因（供诊断输出）。 */
    private static volatile String lastError = "";

    public static String lastError() {
        return lastError;
    }

    private static void trySetAccessible(Field field) {
        try {
            field.setAccessible(true);
        } catch (Throwable ignored) {
            // 交给 Unsafe 偏移读写
        }
    }

    public static Object getStatic(Class<?> owner, String name) {
        Field field = field(owner, name);
        return field == null ? null : getStatic(owner, field);
    }

    public static Object getStatic(Class<?> owner, Field field) {
        requireReferenceStatic(field);
        initialize(field.getDeclaringClass());
        if (U != null) {
            try {
                return U.getObjectVolatile(U.staticFieldBase(field), U.staticFieldOffset(field));
            } catch (Throwable ignored) {
                // 回退反射
            }
        }
        try {
            return field.get(null);
        } catch (Throwable failure) {
            return null;
        }
    }

    /** 仅探测静态引用，不执行声明类的初始化；未初始化的映射数组保持 null。 */
    public static Object peekStatic(Field field) {
        requireReferenceStatic(field);
        if (U == null || SHOULD_INITIALIZE == null)
            throw new IllegalStateException("当前 JDK 无法安全探测映射类初始化状态：" + field);
        try {
            // 正在初始化的类也跳过，不能把半张数组作为重排依据。
            if ((boolean) SHOULD_INITIALIZE.invokeExact(field.getDeclaringClass())) return null;
            return U.getObjectVolatile(U.staticFieldBase(field), U.staticFieldOffset(field));
        } catch (Throwable failure) {
            throw new IllegalStateException("映射类初始化状态探测失败：" + field, failure);
        }
    }

    private static MethodHandle initializationProbe() {
        if (U == null) return null;
        MethodType signature=MethodType.methodType(boolean.class,Class.class);
        try { return MethodHandles.publicLookup().findVirtual(Unsafe.class,"shouldBeInitialized",signature).bindTo(U); }
        catch (ReflectiveOperationException removedFromPublicUnsafe) {
            // JDK 22+ 移除了 sun.misc 的此入口，VM 内部仍保留同一只读探测能力。
            try {
                Field trustedField=MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
                MethodHandles.Lookup trusted=(MethodHandles.Lookup)U.getObjectVolatile(
                        U.staticFieldBase(trustedField),U.staticFieldOffset(trustedField));
                Class<?> internal=Class.forName("jdk.internal.misc.Unsafe");
                Field singleton=internal.getDeclaredField("theUnsafe");
                Object receiver=U.getObjectVolatile(U.staticFieldBase(singleton),U.staticFieldOffset(singleton));
                return trusted.findVirtual(internal,"shouldBeInitialized",signature).bindTo(receiver);
            } catch (ReflectiveOperationException | RuntimeException unavailable) { return null; }
        }
    }

    /** 读取实例引用字段，供校验 EnumSet 的 universe 使用；不修改目标。 */
    public static Object getReferenceField(Object target, String name) {
        Field field = target == null ? null : field(target.getClass(), name);
        if (field == null || Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) return null;
        try {
            return U != null ? U.getObjectVolatile(target, U.objectFieldOffset(field)) : field.get(target);
        } catch (Throwable failure) {
            lastError = "getReferenceField " + name + ": " + failure;
            return null;
        }
    }

    public static boolean putReferenceField(Object target, String name, Object value) {
        Field field = target == null ? null : field(target.getClass(), name);
        if (field == null || Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()
                || value != null && !field.getType().isInstance(value)) return false;
        try {
            if (U != null) U.putObjectVolatile(target, U.objectFieldOffset(field), value);
            else field.set(target, value);
            return true;
        } catch (Throwable failure) {
            lastError = "putReferenceField " + name + ": " + failure;
            return false;
        }
    }

    public static boolean putStatic(Class<?> owner, String name, Object value) {
        Field field = field(owner, name);
        return field != null && putStatic(owner, field, value);
    }

    public static boolean putStatic(Class<?> owner, Field field, Object value) {
        requireReferenceStatic(field);
        initialize(field.getDeclaringClass());
        if (value != null && !field.getType().isInstance(value)) {
            throw new IllegalArgumentException("字段类型不匹配：" + field);
        }
        if (U != null) {
            try {
                U.putObjectVolatile(U.staticFieldBase(field), U.staticFieldOffset(field), value);
                return true;
            } catch (Throwable ignored) {
                // 回退反射
            }
        }
        try {
            field.set(null, value);
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }

    private static void requireReferenceStatic(Field field) {
        if (!Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
            throw new IllegalArgumentException("只支持静态引用字段：" + field);
        }
    }

    /** Unsafe 不触发 <clinit>；先初始化声明类，防止读到默认 null 或写入后被初始化覆盖。 */
    private static void initialize(Class<?> type) {
        try {
            Class.forName(type.getName(), true, type.getClassLoader());
        } catch (ClassNotFoundException failure) {
            throw new IllegalStateException("静态字段所属类无法初始化：" + type.getName(), failure);
        }
    }

    /**
     * 改枚举常量的 ordinal。
     *
     * <p>{@code ordinal} 声明在 {@link Enum} 上而不是各枚举自身，必须从 {@code Enum.class} 取字段，
     * 用子类 {@code getDeclaredField("ordinal")} 会抛 {@link NoSuchFieldException}。</p>
     */
    public static boolean setOrdinal(Object constant, int ordinal) {
        if (!(constant instanceof Enum<?>) || ordinal < 0) {
            return false;
        }
        try {
            // 不能 setAccessible：ordinal 在 java.base/java.lang，JDK 17 会抛 InaccessibleObjectException。
            // Unsafe 的偏移读写不受模块开放限制，这也正是这里必须用它的原因。
            Field field = Enum.class.getDeclaredField("ordinal");
            if (U != null) {
                U.putInt(constant, U.objectFieldOffset(field), ordinal);
                return true;
            }
            field.setAccessible(true);
            field.setInt(constant, ordinal);
            return true;
        } catch (Throwable failure) {
            lastError = "setOrdinal: " + failure;
            return false;
        }
    }

    /**
     * 清掉 {@code Class} 的枚举缓存。
     *
     * <p>{@code values()} 直接读 {@code $VALUES}，不受影响；但 {@code valueOf} / {@code Enum.valueOf}
     * 用的是 {@code enumConstantDirectory}，不清会继续按旧表解析。</p>
     */
    public static void clearEnumCaches(Class<?> type) {
        for (String name : new String[]{"enumConstants", "enumConstantDirectory"}) {
            try {
                // 同样不能 setAccessible（Class 在 java.base），只能走 Unsafe 偏移
                Field field = Class.class.getDeclaredField(name);
                if (U != null) {
                    U.putObjectVolatile(type, U.objectFieldOffset(field), null);
                } else {
                    field.setAccessible(true);
                    field.set(type, null);
                }
            } catch (Throwable failure) {
                throw new IllegalStateException("枚举缓存清理失败：" + type.getName() + "." + name, failure);
            }
        }
    }

    /**
     * 读实例上的 long 字段（不 setAccessible）。
     *
     * <p>用于 {@code java.util.RegularEnumSet.elements}：它在 java.base，宿主被
     * {@code InaccessibleObjectException} 挡住，只能走 Unsafe 偏移。</p>
     */
    public static Long getLongField(Object target, String name) {
        if (target == null) {
            return null;
        }
        Field field = field(target.getClass(), name);
        if (field == null || field.getType() != long.class) {
            return null;
        }
        try {
            if (U != null) {
                return U.getLong(target, U.objectFieldOffset(field));
            }
            field.setAccessible(true);
            return field.getLong(target);
        } catch (Throwable failure) {
            lastError = "getLongField " + name + ": " + failure;
            return null;
        }
    }

    /** 写实例上的 long 字段（同上，只能走 Unsafe）。 */
    public static boolean putLongField(Object target, String name, long value) {
        if (target == null) {
            return false;
        }
        Field field = field(target.getClass(), name);
        if (field == null || field.getType() != long.class) {
            return false;
        }
        try {
            if (U != null) {
                U.putLong(target, U.objectFieldOffset(field), value);
                return true;
            }
            field.setAccessible(true);
            field.setLong(target, value);
            return true;
        } catch (Throwable failure) {
            lastError = "putLongField " + name + ": " + failure;
            return false;
        }
    }

    /** 读实例上的 long[] 字段（JumboEnumSet 用）。 */
    public static long[] getLongArrayField(Object target, String name) {
        if (target == null) {
            return null;
        }
        Field field = field(target.getClass(), name);
        if (field == null || field.getType() != long[].class) {
            return null;
        }
        Object value = null;
        try {
            if (U != null) {
                value = U.getObject(target, U.objectFieldOffset(field));
            } else {
                field.setAccessible(true);
                value = field.get(target);
            }
        } catch (Throwable failure) {
            lastError = "getLongArrayField " + name + ": " + failure;
        }
        return value instanceof long[] array ? array : null;
    }

    /** 调 {@code values()}（公开 API，作为 $VALUES 读不到时的兜底）。 */
    public static Object callValues(Class<?> enumType) {
        try {
            return enumType.getMethod("values").invoke(null);
        } catch (Throwable failure) {
            return null;
        }
    }

    /** 数组拷贝（null 安全）。 */
    public static int[] copy(int[] source) {
        return source == null ? new int[0] : source.clone();
    }
}
