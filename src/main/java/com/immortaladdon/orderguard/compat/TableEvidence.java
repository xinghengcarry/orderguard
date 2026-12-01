package com.immortaladdon.orderguard.compat;

import com.immortaladdon.orderguard.layout.*;
import java.util.*;

/** 只读快照，普通规范排序的 moved 数量不是冲突。 */
public record TableEvidence(String table, List<String> duplicateKeys, List<String> missingCore,
                            List<String> orphanKeys, List<String> ordinalCollisions, int holes) {
    public static TableEvidence inspect(String id, Snapshot snapshot, List<String> baseline) {
        Map<String, Integer> keys = new TreeMap<>();
        Map<Integer, Set<String>> ordinals = new TreeMap<>();
        List<String> orphans = new ArrayList<>();
        for (Entry entry : snapshot.entries) {
            keys.merge(entry.key, 1, Integer::sum);
            if (entry.index < 0) orphans.add(entry.key);
            if (id.equals("profession") || id.equals("debuff")) {
                int ordinal = entry.element instanceof Enum<?> value ? value.ordinal() : entry.ordinal;
                if (ordinal >= 0) ordinals.computeIfAbsent(ordinal, ignored -> new TreeSet<>()).add(entry.key);
            }
        }
        List<String> duplicates = keys.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).toList();
        List<String> missing = baseline.stream().filter(key -> !keys.containsKey(key)).toList();
        List<String> collisions = ordinals.entrySet().stream().filter(e -> e.getValue().size() > 1)
                .map(e -> e.getKey() + ": " + String.join(" / ", e.getValue())).toList();
        int present = (int) snapshot.entries.stream().filter(entry -> entry.index >= 0).count();
        return new TableEvidence(id, duplicates, missing, orphans.stream().distinct().sorted().toList(), collisions, Math.max(0, snapshot.rawSize - present));
    }
    public List<CompatFinding> findings(TableEvidence after, java.util.function.Function<String, List<String>> sources) {
        List<CompatFinding> out = new ArrayList<>();
        for (String key : duplicateKeys) out.add(new CompatFinding("DUPLICATE_ID:" + table + ":" + key, CompatFinding.Level.ERROR,
                table + " 身份重复：" + key, "同一身份出现多个对象，职业／天赋数字无法唯一解析。关联来源为静态引用候选。",
                sources.apply(key), after != null && !after.duplicateKeys.contains(key)));
        for (String key : missingCore) out.add(new CompatFinding("MISSING_CORE:" + table + ":" + key, CompatFinding.Level.ERROR,
                "本体内容缺失：" + key, table + " 表缺少当前基线中的内容，可能是注入覆盖或本体版本变化。", List.of(),
                after != null && !after.missingCore.contains(key)));
        for (String key : orphanKeys) out.add(new CompatFinding("ORPHAN:" + table + ":" + key, CompatFinding.Level.WARNING,
                "职业被挤出列表：" + key, "实际对象引用存在，但未进入职业列表；符合并行注入覆盖的表现。关联来源为静态引用候选。",
                sources.apply(key), after != null && !after.orphanKeys.contains(key)));
        for (String collision : ordinalCollisions) out.add(new CompatFinding("ORDINAL:" + table + ":" + collision, CompatFinding.Level.ERROR,
                "数字序号冲突：" + table, collision + "。不同身份共用了同一个数字序号。", List.of(),
                after != null && after.ordinalCollisions.stream().noneMatch(other -> sameOrdinal(other, collision))));
        if (holes > 0) out.add(new CompatFinding("HOLES:" + table, CompatFinding.Level.WARNING, "内容列表存在空洞：" + table,
                "修复前发现 " + holes + " 个空位，可能造成按数字读取异常。", List.of(), after != null && after.holes == 0));
        return out;
    }

    /**
     * 这条冲突修没修好，只看冒号前的序号。
     *
     * <p>用整表 {@code isEmpty()} 会把「A 修好了、B 还在」的 A 也标成未修复；反过来，
     * 同一序号换了一对参与者仍是同一个冲突，不能因为字符串不等就当成已修复。</p>
     */
    private static boolean sameOrdinal(String left, String right) {
        int cut = left.indexOf(':');
        int otherCut = right.indexOf(':');
        return cut > 0 && cut == otherCut && left.regionMatches(0, right, 0, cut);
    }
}
