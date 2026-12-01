package com.immortaladdon.orderguard.table;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 受管表的注册表。
 *
 * <p>顺序即报告与指纹里的顺序，必须固定：profession → talent → tags → debuff。
 * 新增表时在这里追加，并在 {@link com.immortaladdon.orderguard.report.OrderReport}
 * 里补上默认模式。</p>
 */
public final class Tables {
    private static final Map<String, ManagedTable> REGISTRY = new LinkedHashMap<>();

    static {
        register(new ProfessionTable());
        register(new TalentTable());
        register(new TagTable());
        register(new DebuffTable());
    }

    private Tables() {
    }

    private static void register(ManagedTable table) {
        REGISTRY.put(table.id(), table);
    }

    public static List<ManagedTable> all() {
        return List.copyOf(REGISTRY.values());
    }

    public static ManagedTable byId(String id) {
        return REGISTRY.get(id);
    }

    public static List<String> ids() {
        return List.copyOf(REGISTRY.keySet());
    }
}
