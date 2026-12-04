package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import java.util.*;

/** 以同轮快照的职业身份和天赋主题元数据关联，避免猜测物品命名空间或扫描初始化第三方类。 */
public final class DlcCatalog {
    private DlcCatalog() { }
    public static List<DlcGroup> from(Map<String, Snapshot> snapshots, List<String> professionBaseline,
                                      List<String> talentBaseline) {
        Objects.requireNonNull(snapshots.get("profession"), "缺少职业快照");
        Objects.requireNonNull(snapshots.get("talent"), "缺少天赋快照");
        Set<String> coreProfessions = new HashSet<>(professionBaseline);
        Set<String> coreTalents = new HashSet<>(talentBaseline);
        Map<String, String> titles = new LinkedHashMap<>();
        Map<String, List<String>> professions = new LinkedHashMap<>(), talents = new LinkedHashMap<>();
        for (Entry entry : snapshots.get("profession").entries) {
            if (coreProfessions.contains(entry.key)) continue;
            if (entry.metadata.kind() != Entry.Kind.PROFESSION)
                throw new IllegalStateException("职业排序元数据缺失：" + entry.key);
            if (professions.putIfAbsent(entry.key, List.of(entry.key)) != null) throw new IllegalStateException("职业身份重复：" + entry.key);
            titles.put(entry.key, entry.title());
            talents.put(entry.key, new ArrayList<>());
        }
        for (Entry entry : snapshots.get("talent").entries) {
            if (coreTalents.contains(entry.key)) continue;
            if (entry.metadata.kind() != Entry.Kind.TALENT)
                throw new IllegalStateException("天赋排序元数据缺失：" + entry.key);
            String theme = entry.metadata.theme();
            String owner = professions.containsKey(theme) ? theme : "_OTHER_TALENTS";
            if (!professions.containsKey(owner)) {
                professions.put(owner, List.of());
                talents.put(owner, new ArrayList<>());
                titles.put(owner, "其他扩展天赋");
            }
            talents.get(owner).add(entry.key);
        }
        List<DlcGroup> groups = new ArrayList<>();
        for (String id : professions.keySet()) groups.add(new DlcGroup(id, titles.get(id), professions.get(id), talents.get(id)));
        return DlcOrder.ordered(groups, List.of());
    }
}
