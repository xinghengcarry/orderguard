package com.immortaladdon.orderguard.content;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Offline harness injection only. This source is compiled to harness outputs, never the production JAR. */
public final class ContentTestBackend {
    private ContentTestBackend() { }
    public record Snapshot(Object resolution, Object cache) { }
    private static Object resolver() throws Exception {
        Field field = DcrAccess.class.getDeclaredField("resolver"); field.setAccessible(true); return field.get(null);
    }
    public static Snapshot capture() throws Exception {
        Object resolver = resolver();
        Field current = resolver.getClass().getDeclaredField("current"); current.setAccessible(true);
        Field cache = DcrAccess.class.getDeclaredField("cached"); cache.setAccessible(true);
        return new Snapshot(current.get(resolver), cache.get(null));
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void install(DcrAccess.Bridge bridge) throws Exception {
        Object resolver = resolver();
        Class<?> resolution = Class.forName("com.immortaladdon.orderguard.content.DcrBackendResolver$Resolution");
        Class<? extends Enum> status = (Class) Class.forName("com.immortaladdon.orderguard.content.DcrBackendResolver$Status");
        Constructor<?> constructor = resolution.getDeclaredConstructors()[0]; constructor.setAccessible(true);
        Object value = constructor.newInstance(Enum.valueOf(status, "RESOLVED"), "controlled-fixture", "fixture", 1L, 0,
                "test-only controlled backend", bridge);
        Field current = resolver.getClass().getDeclaredField("current"); current.setAccessible(true); current.set(resolver, value);
        invalidate();
    }
    public static void invalidate() throws Exception {
        Method method = DcrAccess.class.getDeclaredMethod("invalidateState"); method.setAccessible(true); method.invoke(null);
    }
    public static void restore(Snapshot snapshot) throws Exception {
        Object resolver = resolver();
        Field current = resolver.getClass().getDeclaredField("current"); current.setAccessible(true); current.set(resolver, snapshot.resolution());
        Field cache = DcrAccess.class.getDeclaredField("cached"); cache.setAccessible(true); cache.set(null, snapshot.cache());
    }
}
