package com.immortaladdon.orderguard.compat;

import java.util.List;

/**
 * 一次兼容扫描的不可变发布结果。
 *
 * <p>{@code ready} 表示扫描结果已经发布，{@code complete} 表示纳入范围的扫描都完成；两者分开，
 * 这样启动阶段可以区分“尚未结束”和“部分检查失败”。发现项按是否需要提示、是否仅待人工复核统计，
 * 已修复项仍保留在结果中供报告追溯。</p>
 */
public record CompatResult(boolean ready, boolean enabled, boolean complete, String generatedAt,
                           List<String> extensions, List<CompatFinding> findings) {
    public CompatResult { extensions = List.copyOf(extensions); findings = List.copyOf(findings); }
    /** Derived publication status; no second mutable scan state. */
    public enum Status { PENDING, DISABLED, COMPLETE, PARTIAL, FAILED }
    public Status status() {
        if (!enabled) return Status.DISABLED;
        if (!ready) return Status.PENDING;
        if (complete) return Status.COMPLETE;
        return findings.stream().anyMatch(f -> f.code().equals("MONITOR_FAILED") || f.code().equals("REPORT_WRITE"))
                ? Status.FAILED : Status.PARTIAL;
    }
    public static CompatResult pending() { return new CompatResult(false, true, false, "", List.of(), List.of()); }
    public long unresolved() { return findings.stream().filter(f -> f.needsNotice() && !f.repaired()).count(); }
    public long repaired() { return findings.stream().filter(f -> f.needsNotice() && f.repaired()).count(); }
    public long pendingReview() { return findings.stream().filter(f -> f.needsReview() && !f.repaired()).count(); }
    public boolean needsNotice() { return enabled && ready && findings.stream().anyMatch(CompatFinding::needsNotice); }
    public String summary() {
        if (!enabled) return "兼容监测已关闭";
        if (!ready) return "启动兼容监测尚未完成";
        String scope = complete ? "" : "部分 DLC 检测未完成；";
        if (unresolved() > 0) return scope + "发现 " + unresolved() + " 项问题／风险，已修复 " + repaired() + " 项";
        if (repaired() > 0) return scope + "发现并修复 " + repaired() + " 项启动冲突";
        if (!complete) return "部分 DLC 检测未完成，请查看报告";
        return "DLC 检测范围内未发现冲突";
    }
}
