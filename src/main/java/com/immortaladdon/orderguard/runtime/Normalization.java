package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.sort.LayoutOrdering;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** 一轮本地归一：取快照 → 规划全部表 → 写入并校验。依赖与串行执行边界由调用者提供。 */
public final class Normalization {
    private Normalization() { }

    public record Result(Map<String, TableResult> tables, Map<String, List<String>> frozen, boolean failed,
                         OperationOutcome outcome) {
        public Result {
            Map<String, TableResult> copies = new LinkedHashMap<>();
            tables.forEach((id, result) -> copies.put(id, result.copy()));
            tables = Collections.unmodifiableMap(copies);
            Map<String, List<String>> sequences = new LinkedHashMap<>();
            frozen.forEach((id, keys) -> sequences.put(id, List.copyOf(keys)));
            frozen = Collections.unmodifiableMap(sequences);
        }
        @Override public Map<String, TableResult> tables() {
            Map<String, TableResult> copies = new LinkedHashMap<>();
            tables.forEach((id, result) -> copies.put(id, result.copy()));
            return Collections.unmodifiableMap(copies);
        }
    }

    public static Result run(List<ManagedTable> tables, OrderGuardConfig config, boolean write) {
        return run(tables, config, write, 0, 0);
    }

    public static Result run(List<ManagedTable> tables, OrderGuardConfig config, boolean write,
                             long inputLayoutGeneration, long operationId) {
        for (int attempt = 1; ; attempt++) {
            try { return runOnce(tables, config, write, attempt, inputLayoutGeneration, operationId); }
            catch (SnapshotChecks.Changed retry) { /* 仅在尚未写入时重取整轮快照。 */ }
        }
    }

    private static Result runOnce(List<ManagedTable> tables, OrderGuardConfig config, boolean write, int attempt,
                                   long inputLayoutGeneration, long operationId) {
        Map<String, TableResult> results = new LinkedHashMap<>();
        Map<String, Snapshot> snapshots = new LinkedHashMap<>();
        Map<String, List<String>> baselines = new LinkedHashMap<>();
        Map<String, Plan> plans = new LinkedHashMap<>();
        boolean menu = config.enabled && config.reorder && !config.dlcOrder.isEmpty();
        for (ManagedTable table : tables) {
            String id = table.id();
            TableResult result = new TableResult(id, config.modeOf(id));
            result.rewritable = table.rewritable();
            if (attempt > 1) result.notes.add("预检期间表发生变化，已重新规划（第 " + attempt + " 轮）");
            results.put(id, result);
            if (!config.enabled || "off".equals(result.mode)) {
                result.status = "OFF";
                result.before = result.after = TableOperations.safeKeys(table);
                if (!config.enabled) result.notes.add("enabled=false，本模组未干预任何表");
                if (!menu || !List.of("profession", "talent").contains(id)) continue;
            }
            String captureStage = "baseline";
            try {
                baselines.put(id, table.baseline());
                captureStage = "capture";
                snapshots.put(id, TableOperations.capture(table, result, write && enforced(table, config)));
            } catch (Throwable failure) {
                TableOperations.failed(table, result, failure, "baseline".equals(captureStage)
                        ? FailureCode.BASELINE_READ_FAILED : FailureCode.READ_FAILED, captureStage);
            }
        }

        LayoutOrdering.Rules rules;
        try { rules = LayoutOrdering.resolve(config.sortOptions(), snapshots, baselines); }
        catch (Throwable failure) {
            TableResult result = new TableResult("dlcOrder", "canonical");
            result.status = "FAILED"; result.error = TableOperations.describe(failure);
            result.failureCode = FailureCode.of(failure, FailureCode.PLAN_REJECTED); result.failureStage = "rules";
            results.put(result.table, result);
            return finish(tables, config, results, true, inputLayoutGeneration, operationId);
        }
        for (ManagedTable table : tables) {
            TableResult result = results.get(table.id());
            if ("OFF".equals(result.status) || "FAILED".equals(result.status)) continue;
            try {
                Snapshot before = snapshots.get(table.id());
                Plan plan = rules.plan(table.id(), before, baselines.get(table.id()));
                TableOperations.planned(result, plan);
                table.validateOrder(write && enforced(table, config) ? plan.ordered : before.entries);
                plans.put(table.id(), plan);
                result.status = before.entries.isEmpty() ? "SKIPPED" : "AUDIT";
                if (before.entries.isEmpty()) result.notes.add("表为空，跳过");
                if (write && config.reorder && "canonical".equals(result.mode) && !table.rewritable())
                    result.notes.add("该表不支持重排，canonical 已降级为 audit");
            } catch (Throwable failure) { TableOperations.failed(table, result, failure, FailureCode.PLAN_REJECTED, "plan"); }
        }
        if (write && !failed(results) && tables.stream().anyMatch(table -> enforced(table, config))) {
            for (ManagedTable table : tables) {
                if (!snapshots.containsKey(table.id())) continue;
                try { SnapshotChecks.verify(table, snapshots.get(table.id()), enforced(table, config)); }
                catch (SnapshotChecks.Changed changed) {
                    if (attempt < SnapshotChecks.MAX_ATTEMPTS) throw changed;
                    TableOperations.failed(table, results.get(table.id()), changed, FailureCode.SNAPSHOT_CHANGED, "preflight");
                } catch (Throwable failure) { TableOperations.failed(table, results.get(table.id()), failure, FailureCode.READ_FAILED, "preflight"); }
            }
        }
        boolean preflightFailed = failed(results);
        if (write && failed(results)) {
            results.values().forEach(result -> result.notes.add("预检失败，本轮所有表均未写入"));
        } else if (write) {
            TableTransaction transaction = new TableTransaction();
            for (ManagedTable table : tables) {
                TableResult result = results.get(table.id());
                if (!enforced(table, config) || !"AUDIT".equals(result.status)) continue;
                try {
                    // 全表复核后仍可能被其他表的回调改变；紧邻实际写入再检查。
                    transaction.apply(table, snapshots.get(table.id()), plans.get(table.id()), result);
                } catch (Throwable failure) {
                    TableOperations.failed(table, result, failure, FailureCode.TABLE_WRITE_FAILED, "write");
                    break;
                }
            }
            if (failed(results)) transaction.rollback(new ArrayList<>());
        }
        return finish(tables, config, results, preflightFailed, inputLayoutGeneration, operationId);
    }

    private static boolean enforced(ManagedTable table, OrderGuardConfig config) {
        return config.enabled && config.reorder && "canonical".equals(config.modeOf(table.id())) && table.rewritable();
    }

    private static boolean failed(Map<String, TableResult> results) {
        return results.values().stream().anyMatch(result -> "FAILED".equals(result.status));
    }

    private static Result finish(List<ManagedTable> tables, OrderGuardConfig config, Map<String, TableResult> results,
                                  boolean preflightFailed, long inputLayoutGeneration, long operationId) {
        Map<String, List<String>> frozen = new LinkedHashMap<>();
        if (failed(results)) return new Result(results, frozen, true,
                OperationOutcome.from(inputLayoutGeneration, operationId, results, true, preflightFailed, FailureCode.NORMALIZATION_FAILED));
        for (ManagedTable table : tables)
            if (enforced(table, config)) frozen.put(table.id(), List.copyOf(results.get(table.id()).after));
        return new Result(results, frozen, false,
                OperationOutcome.from(inputLayoutGeneration, operationId, results, false, false, FailureCode.NONE));
    }
}
