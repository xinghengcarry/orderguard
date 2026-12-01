package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.layout.LayoutPlanner;
import java.util.*;

/** 菜单、启动应用和服务端命令共享的纯排序规则。 */
public final class DlcOrder {
    private DlcOrder() { }
    public static List<DlcGroup> ordered(List<DlcGroup> groups, List<String> preferred) {
        Map<String, DlcGroup> byId = new LinkedHashMap<>();
        Set<String> professions = new HashSet<>(), talents = new HashSet<>();
        for (DlcGroup group : groups) {
            if (byId.putIfAbsent(group.id(), group) != null) throw new IllegalArgumentException("DLC 分组重复：" + group.id());
            for (String id : group.professions()) if (!professions.add(id)) throw new IllegalArgumentException("职业归属重复：" + id);
            for (String id : group.talents()) if (!talents.add(id)) throw new IllegalArgumentException("天赋归属重复：" + id);
        }
        List<DlcGroup> out = new ArrayList<>();
        for (String id : preferred) {
            DlcGroup group = byId.remove(id);
            if (group != null) out.add(group);
        }
        List<DlcGroup> rest = new ArrayList<>(byId.values());
        rest.sort(Comparator.comparing((DlcGroup group) -> LayoutPlanner.fold(group.id())).thenComparing(DlcGroup::id));
        out.addAll(rest);
        return List.copyOf(out);
    }
    public static List<String> pins(List<DlcGroup> groups, String table) {
        List<String> out = new ArrayList<>();
        Comparator<String> order = Comparator.comparing(LayoutPlanner::fold).thenComparing(Comparator.naturalOrder());
        for (DlcGroup group : groups) {
            List<String> keys = new ArrayList<>(switch (table) {
                case "profession" -> group.professions();
                case "talent" -> group.talents();
                default -> throw new IllegalArgumentException("不支持的排序表：" + table);
            });
            keys.sort(order);
            out.addAll(keys);
        }
        return List.copyOf(out);
    }
    public static List<DlcGroup> move(List<DlcGroup> groups, int index, int direction) {
        int target = index + direction;
        if (index < 0 || index >= groups.size() || target < 0 || target >= groups.size()) return List.copyOf(groups);
        List<DlcGroup> out = new ArrayList<>(groups);
        Collections.swap(out, index, target);
        return List.copyOf(out);
    }
    public static List<String> savedIds(List<DlcGroup> visible, List<String> previous) {
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        visible.forEach(group -> ids.add(group.id()));
        // 保留暂时未安装的分组偏好，重装后仍可复用。
        ids.addAll(previous);
        return List.copyOf(ids);
    }
}
