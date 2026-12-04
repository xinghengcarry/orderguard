package com.immortaladdon.orderguard.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** 不依赖游戏初始化的核心身份与基线目录。四个原始类必须共同匹配同一份记录。 */
public final class CoreProfiles {
    public static final List<String> CLASSES = List.of(
            "com/tearhpi/immortal/profession/Profession.class",
            "com/tearhpi/immortal/profession/Talent.class",
            "com/tearhpi/immortal/profession/TalentRoller.class",
            "com/tearhpi/immortal/effect/DebuffType.class");
    public static final List<String> TABLES = List.of("profession", "talent", "tags", "debuff");
    private CoreProfiles() { }

    /** Typed selector rejection; display wording is never parsed for diagnostics. */
    public static final class UnsupportedException extends IllegalStateException {
        public UnsupportedException() {
            super("不支持的核心类指纹组合；支持公测1.2-测试3、公测1.2j、武器内测3、公测1.3、公测1.3-hotfix1");
        }
    }

    public record Profile(String id, String coreVersion, Map<String, List<String>> tables) {
        public Profile {
            var copy = new LinkedHashMap<String, List<String>>();
            tables.forEach((key, value) -> copy.put(key, List.copyOf(value)));
            tables = Collections.unmodifiableMap(copy);
        }
        public List<String> of(String table) {
            var keys = tables.get(table);
            if (keys == null || keys.isEmpty()) throw new IllegalStateException("内置基线缺失或为空：" + table);
            return keys;
        }
    }

    public static Profile select(Map<String, String> actual) throws IOException {
        if (!actual.keySet().equals(new HashSet<>(CLASSES)))
            throw new IllegalStateException("核心原始类指纹不完整");
        var catalog = read("/data/orderguard/core-profiles.json");
        JsonObject match = null;
        for (var element : catalog.getAsJsonArray("profiles")) {
            var entry = element.getAsJsonObject();
            Map<String, String> expected = new LinkedHashMap<>();
            entry.getAsJsonObject("classes").entrySet().forEach(e -> expected.put(e.getKey(), e.getValue().getAsString()));
            if (expected.equals(actual)) {
                if (match != null) throw new IllegalStateException("核心指纹重复匹配多个基线");
                match = entry;
            }
        }
        if (match == null) throw new UnsupportedException();
        String id = match.get("id").getAsString();
        var root = read(match.get("resource").getAsString());
        Map<String, List<String>> tables = new LinkedHashMap<>();
        for (String table : TABLES) {
            List<String> keys = new ArrayList<>();
            for (var element : root.getAsJsonArray(table)) keys.add(element.getAsString());
            if (keys.isEmpty() || keys.stream().anyMatch(String::isBlank)
                    || new HashSet<>(keys).size() != keys.size()
                    || keys.size() != match.getAsJsonObject("counts").get(table).getAsInt())
                throw new IllegalStateException("内置基线损坏：" + id + "/" + table);
            tables.put(table, keys);
        }
        return new Profile(id, root.get("coreVersion").getAsString(), tables);
    }

    private static JsonObject read(String path) throws IOException {
        try (var stream = CoreProfiles.class.getResourceAsStream(path)) {
            if (stream == null) throw new IOException("内置资源缺失：" + path);
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    public static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
