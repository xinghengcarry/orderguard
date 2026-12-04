package com.immortaladdon.orderguard.report;

import java.util.ArrayList;
import java.util.List;
import com.immortaladdon.orderguard.runtime.FailureCode;

/** 单张表的归一结果（同时用于日志与报告）。 */
public final class TableResult {
    public final String table;
    public final String mode;

    /** OK 已重排并校验 / UNCHANGED 本来就是规范顺序 / AUDIT 只报告 / FAILED / SKIPPED / OFF。 */
    public String status = "SKIPPED";
    public boolean rewritable;

    public List<String> before = List.of();
    public List<String> after = List.of();
    /** 位置发生变化的元素数量。 */
    public int moved;
    /** 归一前的 null 空洞数量（DLC 注入遗留）。 */
    public int holes;
    public int rawSize;
    public List<String> duplicates = List.of();
    /** 重排前 / 后的「元素内容签名」（与顺序无关）。两者不等 = 动了内容，属于致命错误。 */
    public String contentBefore = "";
    public String contentAfter = "";
    public boolean contentIntact = true;
    public final List<String> notes = new ArrayList<>();
    public String error;
    public FailureCode failureCode = FailureCode.NONE;
    public String failureStage = "";

    public TableResult(String table, String mode) {
        this.table = table;
        this.mode = mode;
    }

    public boolean ok() {
        return "OK".equals(status) || "UNCHANGED".equals(status) || "AUDIT".equals(status);
    }

    /** 对外查询提供独立副本，界面和命令不能改写已发布的内部诊断状态。 */
    public TableResult copy() {
        TableResult copy = new TableResult(table, mode);
        copy.status = status; copy.rewritable = rewritable;
        copy.before = List.copyOf(before); copy.after = List.copyOf(after);
        copy.moved = moved; copy.holes = holes; copy.rawSize = rawSize;
        copy.duplicates = List.copyOf(duplicates);
        copy.contentBefore = contentBefore; copy.contentAfter = contentAfter;
        copy.contentIntact = contentIntact; copy.error = error;
        copy.failureCode = failureCode; copy.failureStage = failureStage;
        copy.notes.addAll(notes);
        return copy;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(table).append(' ').append(after.size()).append(" 条");
        if (holes > 0) {
            sb.append("，消除空洞 ").append(holes);
        }
        if (moved > 0) {
            sb.append("，移动 ").append(moved);
        }
        if (!duplicates.isEmpty()) {
            sb.append("，重复 ").append(duplicates.size());
        }
        if (!contentIntact) {
            sb.append("，内容签名变化! ");
        }
        sb.append(" [").append(status).append(']');
        return sb.toString();
    }
}
