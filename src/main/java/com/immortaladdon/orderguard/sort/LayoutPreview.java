package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.layout.*;
import java.util.*;
import java.util.function.BiConsumer;

/** 同一组快照和 Rules 的只读计划；展示结果不暴露核心对象或可变配置。 */
public record LayoutPreview(LayoutOrdering.Rules rules, List<DlcGroup> groups, Map<String, Table> tables) {
    public record Row(String key, String title, int before, int after, String owner) { }
    public record Table(String id, List<String> keys, List<Row> rows) {
        public Table { keys = List.copyOf(keys); rows = List.copyOf(rows); }
    }
    public LayoutPreview {
        groups = List.copyOf(groups);
        tables = Collections.unmodifiableMap(new LinkedHashMap<>(tables));
    }
    public Table table(String id) { return Objects.requireNonNull(tables.get(id), "缺少预览表：" + id); }

    /** 危险对象约束由 table adapter 验证；此查询不读活动表、不保存配置、不写入。 */
    public static LayoutPreview query(LayoutOrdering.Rules rules, Map<String, Snapshot> snapshots,
                                      Map<String, List<String>> baselines,
                                      BiConsumer<String, List<Entry>> validate) {
        List<DlcGroup> groups = DlcOrder.ordered(DlcCatalog.from(snapshots,
                baselines.getOrDefault("profession", List.of()), baselines.getOrDefault("talent", List.of())),
                rules.pinsOf("profession"));
        Map<String, String> owners = new HashMap<>();
        for (DlcGroup group : groups) for (String profession : group.professions()) owners.put(profession, group.id());
        Map<String, Table> tables = new LinkedHashMap<>();
        for (String table : List.of("profession", "talent")) {
            Snapshot snapshot = Objects.requireNonNull(snapshots.get(table), "缺少预览快照：" + table);
            List<String> baseline = Objects.requireNonNull(baselines.get(table), "缺少预览基线：" + table);
            Plan plan = rules.plan(table, snapshot, baseline);
            if (!plan.duplicates.isEmpty()) throw new IllegalStateException("存在重复身份：" + table);
            validate.accept(table, plan.ordered);
            Set<String> core = new HashSet<>(baseline);
            List<Row> rows = new ArrayList<>();
            for (int i = 0; i < plan.ordered.size(); i++) {
                Entry entry = plan.ordered.get(i);
                if (core.contains(entry.key)) continue;
                String owner = "talent".equals(table)
                        ? owners.getOrDefault(entry.metadata.theme(), "_OTHER_TALENTS") : entry.key;
                rows.add(new Row(entry.key, entry.title(), entry.index, i, owner));
            }
            tables.put(table, new Table(table, plan.keys, rows));
        }
        return new LayoutPreview(rules, groups, tables);
    }
}
