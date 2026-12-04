package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.ArrayList;
import java.util.List;

/** 本地归一与主机对齐共用的表写入、内容核验和错误诊断；不发布全局状态。 */
public final class TableOperations {
    private TableOperations() { }

    static Snapshot capture(ManagedTable table, TableResult result, boolean caches) {
        Snapshot snapshot = table.snapshot(caches, result.notes);
        result.before = List.copyOf(snapshot.keys());
        result.after = result.before;
        result.rawSize = snapshot.rawSize;
        result.holes = snapshot.holes();
        result.contentBefore = Fingerprint.contentHash(snapshot.entries);
        result.contentAfter = result.contentBefore;
        return snapshot;
    }

    static void planned(TableResult result, Plan plan) {
        result.duplicates = plan.duplicates;
        result.notes.addAll(plan.notes);
        if (!plan.duplicates.isEmpty())
            throw new FailureCode.Failure(FailureCode.DUPLICATE_KEY, "身份键重复，序号无法唯一解析：" + plan.duplicates);
    }

    static void apply(ManagedTable table, Snapshot before, Plan plan, TableResult result) throws Exception {
        table.apply(before, plan.ordered, result.notes);
        Snapshot after = readAfter(table, result);
        if (!result.contentIntact)
            throw new FailureCode.Failure(FailureCode.TABLE_VALIDATION_FAILED, "内容签名变化（" + result.contentBefore + " → " + result.contentAfter + "）");
        if (!result.after.equals(plan.keys))
            throw new FailureCode.Failure(FailureCode.TABLE_VALIDATION_FAILED, "写回后顺序与计划不一致：" + firstDiff(plan.keys, result.after));
        if (!contiguous(table.id(), after)) throw new FailureCode.Failure(FailureCode.TABLE_VALIDATION_FAILED, "写回后的实际下标不连续");
        result.status = result.moved == 0 && result.holes == 0 ? "UNCHANGED" : "OK";
    }

    static void restore(ManagedTable table, Snapshot before, TableResult result, List<String> notes) throws Exception {
        table.apply(before, before.entries, notes);
        readAfter(table, result);
        if (!result.after.equals(before.keys())) throw new IllegalStateException("恢复后的顺序不一致");
        if (!result.contentIntact) throw new IllegalStateException("恢复后的内容签名不一致");
        result.moved = 0;
        if (!"FAILED".equals(result.status)) result.status = "ROLLED_BACK";
    }

    static void restored(Snapshot before, Snapshot actual, TableResult result) {
        result.after = List.copyOf(actual.keys());
        result.contentAfter = Fingerprint.contentHash(actual.entries);
        result.contentIntact = result.contentBefore.equals(result.contentAfter);
        if (!SnapshotChecks.same(before, actual))
            throw new IllegalStateException("恢复后的原始容器、下标、实例或派生缓存与撤销点不同");
        result.moved = 0;
        if (!"FAILED".equals(result.status)) result.status = "ROLLED_BACK";
    }

    private static Snapshot readAfter(ManagedTable table, TableResult result) {
        Snapshot after;
        try { after = table.snapshot(false, result.notes); }
        catch (Throwable failure) {
            throw new FailureCode.Failure(FailureCode.READ_FAILED, "写入后读取失败：" + describe(failure), failure);
        }
        result.after = List.copyOf(after.keys());
        result.moved = countMoved(result.before, result.after);
        result.contentAfter = Fingerprint.contentHash(after.entries);
        result.contentIntact = result.contentBefore.equals(result.contentAfter);
        return after;
    }

    static void failed(ManagedTable table, TableResult result, Throwable failure) {
        failed(table, result, failure, FailureCode.NORMALIZATION_FAILED, "operation");
    }

    static void failed(ManagedTable table, TableResult result, Throwable failure, FailureCode fallback, String stage) {
        result.status = "FAILED";
        result.error = describe(failure);
        result.failureCode = FailureCode.of(failure, fallback);
        result.failureStage = stage;
        result.after = safeKeys(table);
    }

    public static List<String> safeKeys(ManagedTable table) {
        try { return List.copyOf(table.snapshot(false, new ArrayList<>()).keys()); }
        catch (Throwable ignored) { return List.of(); }
    }

    public static boolean contiguous(String table, Snapshot snapshot) {
        if (snapshot.rawSize != snapshot.entries.size()) return false;
        for (int i = 0; i < snapshot.entries.size(); i++) {
            Entry entry = snapshot.entries.get(i);
            if (entry.index != i || entry.element instanceof Enum<?> value && value.ordinal() != i
                    || "profession".equals(table) && entry.ordinal != i) return false;
        }
        return true;
    }

    public static String describe(Throwable failure) {
        String message = failure.getMessage(), where = "";
        StackTraceElement[] frames = failure.getStackTrace();
        if (frames.length > 0) {
            StackTraceElement frame = frames[0];
            String type = frame.getClassName();
            where = " @ " + type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethodName()
                    + "(" + frame.getFileName() + ":" + frame.getLineNumber() + ")";
        }
        return failure.getClass().getSimpleName() + (message == null ? "" : ": " + message) + where;
    }

    private static int countMoved(List<String> before, List<String> after) {
        int moved = Math.abs(before.size() - after.size());
        for (int i = 0; i < Math.min(before.size(), after.size()); i++)
            if (!before.get(i).equals(after.get(i))) moved++;
        return moved;
    }

    private static String firstDiff(List<String> expected, List<String> actual) {
        for (int i = 0; i < Math.min(expected.size(), actual.size()); i++)
            if (!expected.get(i).equals(actual.get(i))) return "下标 " + i + " 期望 " + expected.get(i) + " 实际 " + actual.get(i);
        return "长度不同（期望 " + expected.size() + " 实际 " + actual.size() + "）";
    }
}
