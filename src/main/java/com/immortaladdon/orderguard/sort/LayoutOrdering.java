package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.layout.*;
import java.util.*;

/** 预览和实际写入共用的完整布局规则。 */
public final class LayoutOrdering {
    private LayoutOrdering() { }

    /** 配置边界一次复制本轮所需值；排序逻辑不读取文件、Forge 或核心对象。 */
    public record Options(boolean enabled, boolean reorder, boolean semanticTalentOrder, boolean lockCoreSegment,
                          List<String> dlcOrder, Map<String, List<String>> pins) {
        public Options {
            dlcOrder = List.copyOf(dlcOrder);
            Map<String, List<String>> copy = new LinkedHashMap<>();
            pins.forEach((id, values) -> copy.put(id, List.copyOf(values)));
            pins = Collections.unmodifiableMap(copy);
        }
    }

    /** 本轮规则是配置和快照的派生值，不写回用户配置，也不再次读取活动表。 */
    public record Rules(boolean lockCore, Map<String, List<String>> pins) {
        public Rules {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            pins.forEach((id, values) -> copy.put(id, List.copyOf(values)));
            pins = Collections.unmodifiableMap(copy);
        }
        public List<String> pinsOf(String table) { return pins.getOrDefault(table, List.of()); }
        public Plan plan(String table, Snapshot snapshot, List<String> baseline) {
            return LayoutPlanner.plan(snapshot, baseline, pinsOf(table), lockCore);
        }
    }

    public static Rules resolve(Options config, Map<String, Snapshot> snapshots,
                                Map<String, List<String>> baselines) {
        Map<String, List<String>> pins = new LinkedHashMap<>(config.pins());
        boolean menu = !config.dlcOrder().isEmpty() && config.enabled() && config.reorder();
        List<String> semantic = config.semanticTalentOrder() && snapshots.containsKey("talent")
                ? semanticPins(snapshots.get("talent"), baselines.get("talent")) : List.of();
        if (menu) {
            List<DlcGroup> groups = DlcOrder.ordered(DlcCatalog.from(snapshots,
                    baselines.getOrDefault("profession", List.of()), baselines.getOrDefault("talent", List.of())), config.dlcOrder());
            pins.put("profession", DlcOrder.pins(groups, "profession"));
            List<String> talents = DlcOrder.pins(groups, "talent");
            if (config.semanticTalentOrder()) {
                Map<String, Integer> ranks = new HashMap<>();
                for (int i = 0; i < semantic.size(); i++) ranks.put(semantic.get(i), i);
                List<String> grouped = new ArrayList<>();
                for (DlcGroup group : groups) {
                    grouped.addAll(group.talents().stream().sorted(Comparator
                            .comparingInt((String key) -> ranks.getOrDefault(key, Integer.MAX_VALUE))
                            .thenComparing(Comparator.naturalOrder())).toList());
                }
                talents = List.copyOf(grouped);
            }
            pins.put("talent", talents);
        } else if (config.semanticTalentOrder() && config.dlcOrder().isEmpty()) {
            // 无菜单偏好时保留 0.3.5 起的全局语义顺序。
            pins.put("talent", semantic);
        }
        return new Rules(config.lockCoreSegment() || menu, pins);
    }

    public static List<String> semanticPins(Snapshot snapshot, List<String> baseline) {
        Set<String> core = new HashSet<>(baseline == null ? List.of() : baseline);
        return snapshot.entries.stream().filter(e -> !core.contains(e.key) && e.metadata.kind() == Entry.Kind.TALENT)
                .sorted(Comparator.comparingInt((Entry e) -> e.metadata.team() ? 0 : 1)
                        .thenComparingInt(e -> e.metadata.rarity()).thenComparing(e -> e.key))
                .map(e -> e.key).toList();
    }
}
