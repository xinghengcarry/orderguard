package com.immortaladdon.orderguard.layout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 规范顺序的唯一实现。
 *
 * <h2>排序依据</h2>
 * <ol>
 *   <li><b>基线段（CORE）</b>：身份键出现在内置基线名单里的元素，<b>按基线顺序</b>排在最前，不参与排序。
 *       核心自带的 11 个职业 / 152 条天赋 / 13 个词条必须钉死，否则玩家存档里按 ordinal 存的职业会错位。</li>
 *   <li><b>扩展段（EXT）</b>：其余元素（DLC 注入 + 核心升版新增），按
 *       「pins 名次 → 身份键小写 → 身份键原样」三段比较，<b>纯字符串序，与加载顺序无关</b>。</li>
 * </ol>
 *
 * <h2>为什么不用加载顺序</h2>
 * 加载顺序由 mod 发现顺序、文件系统枚举顺序、并行加载线程调度共同决定，
 * 同一台机器换一次启动都可能不同，跨机器更不可能一致 —— 它正是本模组要消除的变量。
 *
 * <h2>为什么比较要分大小写两段</h2>
 * 只用 {@code toLowerCase} 会让 {@code AB} 与 {@code ab} 相等，排序结果依赖稳定排序的输入顺序，
 * 也就是又绕回加载顺序。第二段用原样字符串比较，保证全序且跨端一致。
 */
public final class LayoutPlanner {
    private LayoutPlanner() {
    }

    public static Plan plan(Snapshot snapshot, List<String> baseline, List<String> pins, boolean lockCore) {
        List<String> notes = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();

        // 按 key 分组，保留首次出现顺序（只用于诊断，不参与最终排序）
        LinkedHashMap<String, List<Entry>> groups = new LinkedHashMap<>();
        for (Entry entry : snapshot.entries) {
            groups.computeIfAbsent(entry.key, key -> new ArrayList<>(1)).add(entry);
        }
        for (Map.Entry<String, List<Entry>> group : groups.entrySet()) {
            if (group.getValue().size() > 1) {
                duplicates.add(group.getKey() + " x" + group.getValue().size());
            }
        }

        // 1. 基线段必须完整；压缩缺失元素会改变后续核心元素的持久化序号。
        List<String> coreKeys = new ArrayList<>();
        if (lockCore && baseline != null && !baseline.isEmpty()) {
            List<String> missing = baseline.stream().filter(key -> !groups.containsKey(key)).toList();
            if (!missing.isEmpty()) {
                throw new IllegalStateException("核心基线元素缺失，拒绝重排：" + missing);
            }
            for (String key : baseline) {
                if (groups.containsKey(key) && !coreKeys.contains(key)) {
                    coreKeys.add(key);
                }
            }
        } else if (!lockCore) {
            notes.add("lockCoreSegment=false：基线段也参与身份键排序（会改动核心常量序号，谨慎使用）");
        }
        if (baseline == null || baseline.isEmpty()) {
            notes.add("基线名单为空，全部元素按身份键排序");
        }

        // 2. 扩展段：先剔除基线段，再按确定性比较器排序
        LinkedHashSet<String> coreSet = new LinkedHashSet<>(coreKeys);
        List<String> extensionKeys = new ArrayList<>();
        for (String key : groups.keySet()) {
            if (!coreSet.contains(key)) {
                extensionKeys.add(key);
            }
        }
        extensionKeys.sort(comparator(pins));

        // 3. pills 指向基线段时忽略（基线段顺序不允许被 pins 拉走）
        if (pins != null) {
            for (String pin : pins) {
                if (coreSet.contains(pin)) {
                    notes.add("pins 里的 " + pin + " 属于基线段，已忽略（lockCoreSegment=true）");
                } else if (!groups.containsKey(pin)) {
                    notes.add("pins 里的 " + pin + " 不在当前表内，已跳过");
                }
            }
        }

        int unknown = 0;
        if (baseline != null && !baseline.isEmpty()) {
            for (String key : extensionKeys) {
                if (!baseline.contains(key)) {
                    unknown++;
                }
            }
        }
        if (unknown > 0) {
            notes.add(unknown + " 条元素不在基线名单内（DLC 注入或核心升版新增），按身份键排序归入扩展段");
        }

        // 4. 展开成元素序列；同 key 冲突用 tieBreak 兜底，仍是确定性顺序
        List<Entry> ordered = new ArrayList<>(snapshot.entries.size());
        for (String key : coreKeys) {
            ordered.addAll(sortedGroup(groups.get(key)));
        }
        for (String key : extensionKeys) {
            ordered.addAll(sortedGroup(groups.get(key)));
        }

        // 兜底：任何没被归类的元素（理论上不会发生）追加到末尾，避免元素丢失
        if (ordered.size() != snapshot.entries.size()) {
            LinkedHashSet<Entry> placed = new LinkedHashSet<>(ordered);
            for (Entry entry : snapshot.entries) {
                if (!placed.contains(entry)) {
                    ordered.add(entry);
                }
            }
            notes.add("存在未归类元素，已追加到表尾并记录");
        }

        return new Plan(ordered, coreKeys, extensionKeys, duplicates, notes);
    }

    private static List<Entry> sortedGroup(List<Entry> group) {
        if (group == null) {
            return List.of();
        }
        if (group.size() == 1) {
            return group;
        }
        List<Entry> copy = new ArrayList<>(group);
        copy.sort(Comparator.comparing((Entry entry) -> entry.tieBreak)
                .thenComparingInt(entry -> entry.index));
        return copy;
    }

    /** pins 名次 → 小写身份键 → 原样身份键。 */
    private static Comparator<String> comparator(List<String> pins) {
        Map<String, Integer> pinIndex = new HashMap<>();
        if (pins != null) {
            for (int i = 0; i < pins.size(); i++) {
                pinIndex.putIfAbsent(pins.get(i), i);
            }
        }
        return Comparator
                .comparingInt((String key) -> pinIndex.getOrDefault(key, Integer.MAX_VALUE))
                .thenComparing(LayoutPlanner::fold)
                .thenComparing(Comparator.naturalOrder());
    }

    /** 与语言环境无关的折叠：只用 Locale.ROOT，避免土耳其语 i 之类的坑。 */
    public static String fold(String key) {
        return key == null ? "" : key.toLowerCase(Locale.ROOT);
    }

    /**
     * 「跟随主机」的排序：主机下发的顺序优先，本地独有的元素追加到表尾。
     *
     * <p>用途是联机进服那一刻：客机的排序规则可能与主机不同（装的 DLC 不完全一样），
     * 此时不能再按本地规则算，否则两端序号还是会分叉。规则改成：</p>
     * <ol>
     *   <li>按主机给的序列逐条取本地元素 —— 共同元素的位置与主机逐位一致；</li>
     *   <li>本地多出来的元素（主机没装这个 DLC）排到表尾，按键排序保证自身确定性。</li>
     * </ol>
     *
     * <p>这样「共同元素的序号」一定相同，多出来的只占主机用不到的尾部区间，
     * 主机也不会给客机发越界序号。</p>
     */
    public static Plan planAgainstRemote(Snapshot snapshot, List<String> remoteOrder, List<String> pins) {
        List<String> notes = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();

        LinkedHashMap<String, List<Entry>> groups = new LinkedHashMap<>();
        for (Entry entry : snapshot.entries) {
            groups.computeIfAbsent(entry.key, key -> new ArrayList<>(1)).add(entry);
        }
        for (Map.Entry<String, List<Entry>> group : groups.entrySet()) {
            if (group.getValue().size() > 1) {
                duplicates.add(group.getKey() + " x" + group.getValue().size());
            }
        }
        if (!duplicates.isEmpty()) {
            throw new IllegalStateException("本地身份键重复，无法唯一对齐：" + duplicates);
        }
        if (remoteOrder == null || remoteOrder.isEmpty()) {
            throw new IllegalStateException("主机布局为空");
        }
        LinkedHashSet<String> uniqueRemote = new LinkedHashSet<>(remoteOrder);
        if (uniqueRemote.size() != remoteOrder.size()) {
            throw new IllegalStateException("主机身份键重复，无法唯一对齐");
        }
        for (String key : remoteOrder) {
            if (!groups.containsKey(key)) {
                throw new IllegalStateException("本端缺少主机元素 " + key + "，无法保持绝对序号");
            }
        }

        List<String> hostKeys = new ArrayList<>();
        LinkedHashSet<String> used = new LinkedHashSet<>();
        if (remoteOrder != null) {
            for (String key : remoteOrder) {
                if (groups.containsKey(key) && used.add(key)) {
                    hostKeys.add(key);
                }
            }
        }

        List<String> localOnly = new ArrayList<>();
        for (String key : groups.keySet()) {
            if (!used.contains(key)) {
                localOnly.add(key);
            }
        }
        localOnly.sort(comparator(pins));

        List<String> missing = new ArrayList<>();
        if (remoteOrder != null) {
            for (String key : remoteOrder) {
                if (!groups.containsKey(key)) {
                    missing.add(key);
                }
            }
        }
        if (!missing.isEmpty()) {
            notes.add("主机有 " + missing.size() + " 条元素本地没有（本端缺少对应 DLC）：" + preview(missing));
        }
        if (!localOnly.isEmpty()) {
            notes.add("本地独有 " + localOnly.size() + " 条元素（主机没装），已追加到表尾：" + preview(localOnly));
        }

        List<Entry> ordered = new ArrayList<>(snapshot.entries.size());
        for (String key : hostKeys) {
            ordered.addAll(sortedGroup(groups.get(key)));
        }
        for (String key : localOnly) {
            ordered.addAll(sortedGroup(groups.get(key)));
        }
        return new Plan(ordered, hostKeys, localOnly, duplicates, notes);
    }

    private static String preview(List<String> keys) {
        if (keys.size() <= 6) {
            return String.join(", ", keys);
        }
        return String.join(", ", keys.subList(0, 6)) + " …(共 " + keys.size() + ")";
    }
}
