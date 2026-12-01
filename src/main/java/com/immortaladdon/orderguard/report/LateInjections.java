package com.immortaladdon.orderguard.report;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 迟到注入检测：同一进程内，后一次归一比前一次<b>多出元素</b>，就说明有 DLC 在
 * {@code commonSetup} 之后才往核心枚举里塞常量。
 *
 * <h2>为什么这值得单独报一条 ERROR</h2>
 * Forge 的物品/方块/实体注册表在 {@code FMLLoadCompleteEvent} 之前就已经冻结，
 * 一个 DLC 若在 commonSetup 之后才注入，几乎必然意味着它<b>构造期某一步抛异常或提前 return，
 * 注册没走完</b>（典型写法：把 {@code DeferredRegister.register} 放在会抛异常的自检之后）。
 * 这类「半加载」在本机完全看不出来 —— 职业能选、天赋能抽，只是少了物品 ——
 * 一联机就是 {@code Failed to synchronize registry data} 被踢。
 *
 * <p>更误导的是 FML 的版本表：DLC 借用本体的命名空间（例如把天赋展示物品注册成
 * {@code immortal:talent_xxx}）时，它会把这笔账算到本体头上，界面显示成
 * 「Immortal 1.0.0 vs 1.0.0」—— 版本相同，看着像误报。</p>
 *
 * <h2>边界</h2>
 * 只做诊断：不参与排序、不改表、不影响指纹，也不阻断进服。
 * 客机跟随主机重排（adopt）会整体替换元素集合，必须 {@link #reset()}，否则一律误报。
 */
public final class LateInjections {

    /** 一条迟到注入记录：某张表在某个归一阶段之后突然多出了元素。 */
    public static final class Record {
        public final String table;
        /** 发现问题的阶段（loadComplete / serverStart / clientDisconnect）。 */
        public final String pass;
        /** 上一次见到这张表的阶段（commonSetup 之后才注入，就记 commonSetup）。 */
        public final String previousPass;
        public final int before;
        public final int after;
        public final List<String> added;
        /**
         * 是否属于「必须报 ERROR」的表。
         *
         * <p>只有 {@code profession} 算：职业是封闭枚举，DLC 的标准做法就是在构造期追加，
         * 晚到基本等于构造期提前 return。而 {@code talent} / {@code tags} 在 DLC 里普遍是
         * 懒注入（`Talent.all()` 触发），本机实测一次性补 50 条天赋、6 个词条，属正常行为 ——
         * 拿它报 ERROR 只会变成狼来了。</p>
         */
        public final boolean strict;

        Record(String table, String pass, String previousPass, int before, int after,
               List<String> added, boolean strict) {
            this.table = table;
            this.pass = pass;
            this.previousPass = previousPass;
            this.before = before;
            this.after = after;
            this.added = List.copyOf(added);
            this.strict = strict;
        }

        public String message() {
            return table + " 在 " + previousPass + " 之后新增 " + added.size()
                    + " 条（" + before + " → " + after + "）：" + preview(added);
        }
    }

    /** 上一次归一看到的元素集合（按表）。 */
    private static final Map<String, Set<String>> LAST = new LinkedHashMap<>();
    private static final Map<String, String> LAST_PASS = new LinkedHashMap<>();
    /** 进程内累计：报告每次 pass 都会覆盖写，落盘时要能保留最早那次证据。 */
    private static final List<Record> ACCUMULATED = new ArrayList<>();
    /**
     * 晚到即异常的薄。只放职业：它是封闭枚举、构造期注入是标准做法。
     * 天赋/词条是懒注入常态，晚到只记录不告警。
     */
    private static final Set<String> STRICT = Set.of("profession");

    private LateInjections() {
    }

    /** 主备切换、客机对齐、排序准备失败时清空 —— 那些路径会整体换掉元素集合。 */
    public static synchronized void reset() {
        LAST.clear();
        LAST_PASS.clear();
        ACCUMULATED.clear();
    }

    /** 进程内累计的迟到注入（报告与命令用）。 */
    public static synchronized List<Record> accumulated() {
        return List.copyOf(ACCUMULATED);
    }

    /**
     * 与上一次归一比对，检出迟到注入并落日志。
     *
     * @return 本次新检出的记录（可能为空）
     */
    public static synchronized List<Record> inspect(String pass, Map<String, TableResult> results) {
        List<Record> found = new ArrayList<>();
        List<String> shrunk = new ArrayList<>();

        for (TableResult result : results.values()) {
            List<String> current = result.after;
            if (current == null || current.isEmpty() || "OFF".equals(result.status)
                    || "SKIPPED".equals(result.status)) {
                continue;
            }
            Set<String> previous = LAST.get(result.table);
            if (previous != null) {
                List<String> added = new ArrayList<>();
                for (String key : current) {
                    if (!previous.contains(key)) {
                        added.add(key);
                    }
                }
                if (!added.isEmpty()) {
                    found.add(new Record(result.table, pass,
                            LAST_PASS.getOrDefault(result.table, "上一阶段"),
                            previous.size(), current.size(), added, STRICT.contains(result.table)));
                } else if (current.size() < previous.size()) {
                    shrunk.add(result.table + " -" + (previous.size() - current.size()));
                }
            }
            LAST.put(result.table, new LinkedHashSet<>(current));
            LAST_PASS.put(result.table, pass);
        }

        ACCUMULATED.addAll(found);
        report(found, shrunk);
        return found;
    }

    private static void report(List<Record> found, List<String> shrunk) {
        boolean strict = false;
        for (Record record : found) {
            if (record.strict) {
                strict = true;
                OrderGuardMod.LOG.error("[序衡] 迟到注入：{}", record.message());
            } else {
                OrderGuardMod.LOG.info("[序衡] 懒注入记录：{}（该表在 DLC 里普遍懒注入，仅记录）", record.message());
            }
        }
        if (strict) {
            OrderGuardMod.LOG.error("[序衡]   职业枚举的标准注入点是 mod 构造期，晚到通常意味着该 DLC 构造期提前 return，"
                    + "物品/方块注册多半也一起漏了，联机会被「注册表不一致」踢出。"
                    + "纯枚举扩展、无自带物品的 DLC 可忽略本条（详见 {}）", OrderReport.reportPath());
        }
        if (!shrunk.isEmpty()) {
            OrderGuardMod.LOG.warn("[序衡] 元素减少：{}（内容开关或对端 DLC 缺失，非迟到注入）",
                    String.join("，", shrunk));
        }
    }

    private static String preview(List<String> keys) {
        if (keys.size() <= 6) {
            return String.join(", ", keys);
        }
        return String.join(", ", keys.subList(0, 6)) + " …(共 " + keys.size() + ")";
    }
}
