package com.immortaladdon.orderguard.gameplay;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

/** Decoder for the Forge IMC contract documented in docs/gameplay-api.md. */
record GameplayRegistration(String owner, String title, Map<String, Feature> features,
                            BiConsumer<BiPredicate<MinecraftServer, String>, Predicate<String>> bind,
                            BiConsumer<MinecraftServer, Map<String, Boolean>> onChanged,
                            BiConsumer<Predicate<MinecraftServer>, BooleanSupplier> bindMaster,
                            BiConsumer<MinecraftServer, Boolean> onMasterChanged) {
    static final String METHOD = "register_gameplay_v1";
    static final int MAX_FEATURES = 256;
    static final int MAX_ID = 128;
    static final int MAX_TITLE = 96;
    static final int MAX_DESCRIPTION = 384;
    private static final Pattern PATH = Pattern.compile("[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*");

    record Feature(String id, String title, String description, boolean defaultEnabled,
                   String parent, Function<MinecraftServer, String> changeGuard, Set<ResourceLocation> cleanupItems) { }

    static GameplayRegistration decode(String owner, Object payload) {
        if (!(payload instanceof Map<?, ?> message)) throw invalid("payload must be a Map");
        String title = text(message.get("title"), "title", MAX_TITLE, false);
        if (!(message.get("features") instanceof List<?> definitions)
                || definitions.isEmpty() || definitions.size() > MAX_FEATURES) {
            throw invalid("features must be a nonempty List with at most " + MAX_FEATURES + " entries");
        }
        Map<String, Feature> features = new LinkedHashMap<>();
        Set<ResourceLocation> assignedItems = new HashSet<>();
        for (Object definition : definitions) {
            if (!(definition instanceof Map<?, ?> row)) throw invalid("feature must be a Map");
            String path = path(owner, row.get("id"), "id");
            String parent = row.containsKey("parent") ? path(owner, row.get("parent"), "parent") : null;
            if (!(row.get("defaultEnabled") instanceof Boolean defaultEnabled)) throw invalid("defaultEnabled must be Boolean");
            Feature feature = new Feature(owner + ":" + path, text(row.get("title"), "feature title", MAX_TITLE, false),
                    optionalText(row, "description", MAX_DESCRIPTION), defaultEnabled, parent, guard(row.get("changeGuard")),
                    cleanupItems(owner, row.get("cleanupItems"), assignedItems));
            if (features.putIfAbsent(path, feature) != null) throw invalid("duplicate feature " + feature.id());
        }
        for (String path : features.keySet()) {
            Set<String> chain = new HashSet<>();
            String next = path;
            while (next != null) {
                if (!chain.add(next)) throw invalid("parent cycle at " + next);
                Feature ancestor = features.get(next);
                if (ancestor == null) throw invalid("unknown parent " + next);
                next = ancestor.parent();
            }
        }
        return new GameplayRegistration(owner, title, java.util.Collections.unmodifiableMap(features),
                consumer(message.get("bind"), "bind", true), consumer(message.get("onChanged"), "onChanged", false),
                consumer(message.get("bindMaster"), "bindMaster", false),
                consumer(message.get("onMasterChanged"), "onMasterChanged", false));
    }

    private static Set<ResourceLocation> cleanupItems(String owner, Object value, Set<ResourceLocation> assigned) {
        if (value == null) return Set.of();
        if (!(value instanceof List<?> ids)) throw invalid("cleanupItems must be a List of local item paths");
        Set<ResourceLocation> items = new HashSet<>();
        for (Object id : ids) {
            ResourceLocation item = new ResourceLocation(owner, path(owner, id, "cleanupItems"));
            if (!assigned.add(item)) throw invalid("item assigned more than once: " + item);
            items.add(item);
        }
        return Set.copyOf(items);
    }

    private static String path(String owner, Object value, String field) {
        String path = text(value, field, MAX_ID - owner.length() - 1, false);
        if (!PATH.matcher(path).matches()) throw invalid("invalid local path for " + field + ": " + path);
        return path;
    }

    private static String optionalText(Map<?, ?> row, String field, int limit) {
        return row.containsKey(field) ? text(row.get(field), field, limit, true) : "";
    }

    private static String text(Object value, String field, int limit, boolean allowEmpty) {
        if (!(value instanceof String text) || text.length() > limit || !allowEmpty && text.isBlank()) {
            throw invalid("invalid " + field);
        }
        return text;
    }

    @SuppressWarnings("unchecked")
    private static <T, U> BiConsumer<T, U> consumer(Object value, String name, boolean required) {
        if (value == null && !required) return (first, second) -> {};
        if (!(value instanceof BiConsumer<?, ?> callback)) throw invalid(name + " must be a BiConsumer");
        return (BiConsumer<T, U>) callback;
    }

    @SuppressWarnings("unchecked")
    private static Function<MinecraftServer, String> guard(Object value) {
        if (value == null) return server -> "";
        if (!(value instanceof Function<?, ?> function)) throw invalid("changeGuard must be a Function");
        return (Function<MinecraftServer, String>) function;
    }

    private static IllegalArgumentException invalid(String problem) {
        return new IllegalArgumentException(problem);
    }
}
