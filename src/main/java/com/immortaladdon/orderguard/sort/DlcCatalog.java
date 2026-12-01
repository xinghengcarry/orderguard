package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.tearhpi.immortal.profession.Profession;
import com.tearhpi.immortal.profession.Talent;
import java.util.*;

/** 以实际表中的职业引用和天赋 theme 关联，避免猜测物品命名空间或扫描初始化第三方类。 */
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
            Profession profession = (Profession) entry.element;
            if (professions.putIfAbsent(entry.key, List.of(entry.key)) != null) throw new IllegalStateException("职业身份重复：" + entry.key);
            titles.put(entry.key, profession.title);
            talents.put(entry.key, new ArrayList<>());
        }
        for (Entry entry : snapshots.get("talent").entries) {
            if (coreTalents.contains(entry.key)) continue;
            Talent talent = (Talent) entry.element;
            String theme = talent.theme() == null ? "" : talent.theme().name();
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
