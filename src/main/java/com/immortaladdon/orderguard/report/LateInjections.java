package com.immortaladdon.orderguard.report;

import com.immortaladdon.orderguard.OrderGuardMod;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 比较同一进程内两次观察到的表内容，保留新增元素的阶段和校验结果。
 * 加载完成前已通过校验的新增属于正常收录；时点本身不能证明物品注册、构造器或联机有故障。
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
        /** 兼容报告字段：本次观察需要复核，不表示已确认注册或联机故障。 */
        public final boolean strict;
        /** 本次表校验是否成功；失败结果不得宣称新增内容已安全收录。 */
        public final boolean collected;

        Record(String table, String pass, String previousPass, int before, int after,
               List<String> added, boolean strict, boolean collected) {
            this.table = table;
            this.pass = pass;
            this.previousPass = previousPass;
            this.before = before;
            this.after = after;
            this.added = List.copyOf(added);
            this.strict = strict;
            this.collected = collected;
        }

        public String message() {
            return table + " 在 " + previousPass + " 之后新增 " + added.size()
                    + " 条（" + before + " → " + after + "）：" + preview(added)
                    + (collected ? "；本次表校验通过，新增内容已收录" : "；本次表校验未通过，请查看该表诊断");
        }
    }

    /** 上一次归一看到的元素集合（按表）。 */
    private static final Map<String, Set<String>> LAST = new LinkedHashMap<>();
    private static final Map<String, String> LAST_PASS = new LinkedHashMap<>();
    /** 进程内累计：报告每次 pass 都会覆盖写，落盘时要能保留最早那次证据。 */
    private static final List<Record> ACCUMULATED = new ArrayList<>();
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
                    boolean collected = result.ok() && result.contentIntact && result.duplicates.isEmpty();
                    boolean review = !collected || !("commonSetup".equals(pass) || "loadComplete".equals(pass));
                    found.add(new Record(result.table, pass,
                            LAST_PASS.getOrDefault(result.table, "上一阶段"),
                            previous.size(), current.size(), added, review, collected));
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
        for (Record record : found) {
            if (record.strict) {
                OrderGuardMod.LOG.warn("[序衡] 表内容新增观察（{}）：{}", record.pass, record.message());
            } else {
                OrderGuardMod.LOG.info("[序衡] 加载阶段新增内容（{}）：{}", record.pass, record.message());
            }
        }
        if (!shrunk.isEmpty()) {
            OrderGuardMod.LOG.warn("[序衡] 表内容减少观察：{}（原因需结合该表诊断核对）",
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
