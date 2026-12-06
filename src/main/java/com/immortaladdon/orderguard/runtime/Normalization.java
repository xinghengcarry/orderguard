package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.sort.LayoutOrdering;
import com.immortaladdon.orderguard.table.ManagedTable;
import com.immortaladdon.orderguard.table.Baseline;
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
        boolean career = tables.stream().anyMatch(table -> career(table.id()) && enforced(table, config));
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
                if (!(menu || career) || !career(id)) continue;
            }
            for (int read = 1; read <= SnapshotChecks.MAX_ATTEMPTS; read++) {
                String captureStage = "baseline";
                try {
                    if (read > 1) Baseline.retryTransientRead();
                    baselines.put(id, table.baseline());
                    captureStage = "capture";
                    snapshots.put(id, TableOperations.capture(table, result, write && enforced(table, config)));
                    break;
                } catch (Throwable failure) {
                    if (read < SnapshotChecks.MAX_ATTEMPTS)
                        result.notes.add("本表读取暂未完成，有限复核 " + read + "/" + SnapshotChecks.MAX_ATTEMPTS + "：" + TableOperations.describe(failure));
                    else TableOperations.failed(table, result, failure, "baseline".equals(captureStage)
                            ? FailureCode.BASELINE_READ_FAILED : FailureCode.READ_FAILED, captureStage);
                }
            }
        }

        LayoutOrdering.Rules independent = new LayoutOrdering.Rules(config.lockCoreSegment || menu, config.pins);
        LayoutOrdering.Rules rules = independent;
        try { rules = LayoutOrdering.resolve(config.sortOptions(), snapshots, baselines); }
        catch (Throwable failure) {
            TableResult result = new TableResult("dlcOrder", "canonical");
            result.status = "FAILED"; result.error = TableOperations.describe(failure);
            result.failureCode = FailureCode.of(failure, FailureCode.PLAN_REJECTED); result.failureStage = "rules";
            results.put(result.table, result);
            // Menu/semantic rules depend on the career pair, never on TAGS or Debuff.
        }
        for (ManagedTable table : tables) {
            TableResult result = results.get(table.id());
            if ("OFF".equals(result.status) || "FAILED".equals(result.status)) continue;
            try {
                Snapshot before = snapshots.get(table.id());
                Plan plan = (career(table.id()) ? rules : independent).plan(table.id(), before, baselines.get(table.id()));
                TableOperations.planned(result, plan);
                table.validateOrder(write && enforced(table, config) ? plan.ordered : before.entries);
                if (config.enabled && config.reorder && table.rewritable() && "audit".equals(result.mode)) {
                    if (!TableOperations.contiguous(table.id(), before))
                        throw new IllegalStateException("只读布局下标不连续，不能向主机协商实际身份");
                    List<String> core = baselines.get(table.id());
                    if ((career(table.id()) ? rules : independent).lockCore() && core != null
                            && (before.keys().size() < core.size() || !before.keys().subList(0, core.size()).equals(core)))
                        throw new IllegalStateException("只读布局不满足核心基线固定序号");
                }
                plans.put(table.id(), plan);
                result.status = before.entries.isEmpty() ? "SKIPPED" : "AUDIT";
                if (before.entries.isEmpty()) result.notes.add("表为空，跳过");
                if (write && config.reorder && "canonical".equals(result.mode) && !table.rewritable())
                    result.notes.add("该表不支持重排，canonical 已降级为 audit");
            } catch (Throwable failure) { TableOperations.failed(table, result, failure, FailureCode.PLAN_REJECTED, "plan"); }
        }
        if (write && tables.stream().anyMatch(table -> enforced(table, config))) {
            for (ManagedTable table : tables) {
                if (!snapshots.containsKey(table.id())) continue;
                if (!enforced(table, config) && !(career && career(table.id()))) continue;
                if ("FAILED".equals(results.get(table.id()).status)) continue;
                try { SnapshotChecks.verify(table, snapshots.get(table.id()), enforced(table, config)); }
                catch (SnapshotChecks.Changed changed) {
                    if (attempt < SnapshotChecks.MAX_ATTEMPTS) throw changed;
                    TableOperations.failed(table, results.get(table.id()), changed, FailureCode.SNAPSHOT_CHANGED, "preflight");
                } catch (Throwable failure) {
                    if (attempt < SnapshotChecks.MAX_ATTEMPTS) throw new SnapshotChecks.Changed(table.id());
                    TableOperations.failed(table, results.get(table.id()), failure, FailureCode.READ_FAILED, "preflight");
                }
            }
        }
        boolean preflightFailed = failed(results);
        if (write) for (String group : List.of("career", "tags", "other")) {
            List<ManagedTable> members = tables.stream().filter(table -> group(table.id()).equals(group)).toList();
            boolean blocked = members.stream().anyMatch(table -> "FAILED".equals(results.get(table.id()).status))
                    || "career".equals(group) && results.containsKey("dlcOrder");
            if (blocked) {
                members.forEach(table -> results.get(table.id()).notes.add("依赖组预检失败，该组未写入；其他独立组继续"));
                continue;
            }
            TableTransaction transaction = new TableTransaction();
            boolean writeFailed = false;
            for (ManagedTable table : members) {
                TableResult result = results.get(table.id());
                if (!enforced(table, config) || !"AUDIT".equals(result.status)) continue;
                try {
                    // 全表复核后仍可能被其他表的回调改变；紧邻实际写入再检查。
                    transaction.apply(table, snapshots.get(table.id()), plans.get(table.id()), result);
                } catch (Throwable failure) {
                    TableOperations.failed(table, result, failure, FailureCode.TABLE_WRITE_FAILED, "write");
                    writeFailed = true;
                    break;
                }
            }
            if (writeFailed) transaction.rollback(new ArrayList<>());
        }
        // Later callbacks may invalidate an earlier write or a read-only peer.
        // Attest actual identity after the complete batch, without learning a new layout.
        if (write) for (ManagedTable table : tables) {
            TableResult result = results.get(table.id());
            if (!config.enabled || !config.reorder || !table.rewritable() || "off".equals(result.mode)
                    || !List.of("OK", "UNCHANGED", "AUDIT", "SKIPPED").contains(result.status)) continue;
            try {
                verifyPublication(table, result, result.after);
            } catch (Throwable failure) {
                TableOperations.failed(table, result, failure, FailureCode.TABLE_VALIDATION_FAILED, "postflight");
            }
        }
        return finish(tables, config, results, preflightFailed, inputLayoutGeneration, operationId);
    }

    private static boolean enforced(ManagedTable table, OrderGuardConfig config) {
        return config.enabled && config.reorder && "canonical".equals(config.modeOf(table.id())) && table.rewritable();
    }

    /** Bounded final attestation; one transient read must not permanently suppress a valid layout. */
    static void verifyPublication(ManagedTable table, TableResult result, List<String> expected) throws Throwable {
        for (int read = 1; ; read++) try {
            Snapshot actual;
            try { actual = table.snapshot(false, result.notes); }
            catch (Throwable failure) {
                throw new FailureCode.Failure(FailureCode.READ_FAILED, "完成前读取失败：" + TableOperations.describe(failure));
            }
            table.validateOrder(actual.entries);
            if (!TableOperations.contiguous(table.id(), actual) || !actual.keys().equals(expected)
                    || !Fingerprint.contentHash(actual.entries).equals(result.contentBefore))
                throw new IllegalStateException("完成前复核发现实际身份、下标或内容已改变，未发布过期布局");
            return;
        } catch (Throwable failure) {
            if (read >= SnapshotChecks.MAX_ATTEMPTS) throw failure;
            result.notes.add("完成前实际布局有限复核 " + read + "/" + SnapshotChecks.MAX_ATTEMPTS + "：" + TableOperations.describe(failure));
        }
    }

    private static boolean career(String id) { return "profession".equals(id) || "talent".equals(id); }
    private static String group(String id) { return career(id) ? "career" : "tags".equals(id) ? "tags" : "other"; }

    private static boolean failed(Map<String, TableResult> results) {
        return results.values().stream().anyMatch(result -> "FAILED".equals(result.status));
    }

    private static Result finish(List<ManagedTable> tables, OrderGuardConfig config, Map<String, TableResult> results,
                                  boolean preflightFailed, long inputLayoutGeneration, long operationId) {
        Map<String, List<String>> frozen = new LinkedHashMap<>();
        boolean blocked = tables.stream().filter(table -> config.enabled && config.reorder && table.rewritable()
                && !"off".equals(config.modeOf(table.id()))).anyMatch(table ->
                "FAILED".equals(results.get(table.id()).status) || career(table.id()) &&
                        (results.containsKey("dlcOrder") || results.values().stream().anyMatch(result ->
                                career(result.table) && "FAILED".equals(result.status))));
        for (ManagedTable table : tables)
            if (enforced(table, config) && List.of("OK", "UNCHANGED", "SKIPPED").contains(results.get(table.id()).status)
                    || config.enabled && config.reorder && table.rewritable()
                    && "audit".equals(config.modeOf(table.id())) && List.of("AUDIT", "SKIPPED").contains(results.get(table.id()).status))
                frozen.put(table.id(), List.copyOf(results.get(table.id()).after));
        return new Result(results, frozen, blocked,
                OperationOutcome.from(inputLayoutGeneration, operationId, results, blocked, preflightFailed, FailureCode.NORMALIZATION_FAILED));
    }
}
