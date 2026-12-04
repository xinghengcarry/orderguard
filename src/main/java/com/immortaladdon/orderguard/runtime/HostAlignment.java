package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.sort.LayoutOrdering;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** 主机布局的全表预检、执行和逆序恢复；不依赖网络编解码或全局注册表，由调用者串行执行。 */
public final class HostAlignment {
    private HostAlignment() { }

    public record Result(Map<String, TableResult> tables, Map<String, List<String>> applied,
                         List<String> missing, List<String> extra, List<String> notes,
                         boolean failed, boolean preflightFailed, OperationOutcome outcome) {
        public Result {
            Map<String, TableResult> copies = new LinkedHashMap<>();
            tables.forEach((id, result) -> copies.put(id, result.copy()));
            tables = Collections.unmodifiableMap(copies);
            Map<String, List<String>> sequences = new LinkedHashMap<>();
            applied.forEach((id, keys) -> sequences.put(id, List.copyOf(keys)));
            applied = Collections.unmodifiableMap(sequences);
            missing = List.copyOf(missing); extra = List.copyOf(extra); notes = List.copyOf(notes);
        }
        @Override public Map<String, TableResult> tables() {
            Map<String, TableResult> copies = new LinkedHashMap<>();
            tables.forEach((id, result) -> copies.put(id, result.copy()));
            return Collections.unmodifiableMap(copies);
        }
    }

    public static Result run(List<ManagedTable> tables, OrderGuardConfig config, Map<String, List<String>> remoteTables) {
        return run(tables, config, remoteTables, 0, 0);
    }

    public static Result run(List<ManagedTable> tables, OrderGuardConfig config, Map<String, List<String>> remoteTables,
                             long inputLayoutGeneration, long operationId) {
        for (int attempt = 1; ; attempt++) {
            try { return runOnce(tables, config, remoteTables, attempt, inputLayoutGeneration, operationId); }
            catch (SnapshotChecks.Changed retry) { /* 写入前重新做远端身份与全表预检。 */ }
        }
    }

    private static Result runOnce(List<ManagedTable> tables, OrderGuardConfig config,
                                  Map<String, List<String>> remoteTables, int attempt,
                                  long inputLayoutGeneration, long operationId) {
        Map<String, TableResult> results = new LinkedHashMap<>();
        Map<String, Snapshot> snapshots = new LinkedHashMap<>();
        Map<String, List<String>> baselines = new LinkedHashMap<>();
        Map<String, Plan> plans = new LinkedHashMap<>();
        Map<String, List<String>> applied = new LinkedHashMap<>();
        Set<String> expected = new LinkedHashSet<>(), missing = new LinkedHashSet<>(), extra = new LinkedHashSet<>();
        List<String> notes = new ArrayList<>();
        if (attempt > 1) notes.add("预检期间表发生变化，已重新规划（第 " + attempt + " 轮）");
        List<ManagedTable> candidates = new ArrayList<>();
        boolean failed = false;

        for (ManagedTable table : tables) {
            boolean managed = table.rewritable() && "canonical".equals(config.modeOf(table.id()));
            if (managed) { expected.add(table.id()); candidates.add(table); }
            if (!managed && (config.dlcOrder.isEmpty() || !List.of("profession", "talent").contains(table.id()))) continue;
            String captureStage = "baseline";
            try {
                baselines.put(table.id(), table.baseline());
                captureStage = "capture";
                snapshots.put(table.id(), table.snapshot(managed, notes));
            }
            catch (Throwable failure) {
                failed = true; notes.add(table.id() + "：" + TableOperations.describe(failure));
                preflightFailure(results, table.id(), config.modeOf(table.id()), snapshots.get(table.id()),
                        failure, "baseline".equals(captureStage) ? FailureCode.BASELINE_READ_FAILED : FailureCode.READ_FAILED, captureStage);
            }
        }
        LayoutOrdering.Rules rules = null;
        try { rules = LayoutOrdering.resolve(config.sortOptions(), snapshots, baselines); }
        catch (Throwable failure) {
            failed = true; notes.add("排序规则：" + TableOperations.describe(failure));
            preflightFailure(results, "dlcOrder", "canonical", null, failure, FailureCode.PLAN_REJECTED, "rules");
        }

        for (ManagedTable table : candidates) {
            String id = table.id();
            List<String> remote = remoteTables.get(id);
            if (remote == null) {
                failed = true; notes.add(id + "：主机与本端表模式不同");
                preflightFailure(results, id, config.modeOf(id), snapshots.get(id),
                        new IllegalStateException("主机与本端表模式不同"), FailureCode.HOST_PREFLIGHT_FAILED, "identity");
                continue;
            }
            Snapshot before = snapshots.get(id);
            if (before == null || rules == null) continue;
            try {
                if (rules.lockCore()) {
                    List<String> core = baselines.get(id);
                    LayoutPlanner.plan(before, core, List.of(), true);
                    if (core != null && (remote.size() < core.size() || !remote.subList(0, core.size()).equals(core)))
                        throw new IllegalStateException("主机布局不满足核心基线固定序号");
                }
                Set<String> local = new LinkedHashSet<>(before.keys()), remoteKeys = new HashSet<>(remote);
                for (String key : remote) if (!local.contains(key)) missing.add(id + ":" + key);
                for (String key : local) if (!remoteKeys.contains(key)) extra.add(id + ":" + key);
                Plan plan = LayoutPlanner.planAgainstRemote(before, remote, rules.pinsOf(id));
                table.validateOrder(plan.ordered);
                plans.put(id, plan);
            } catch (Throwable failure) {
                failed = true; notes.add(id + "：" + TableOperations.describe(failure));
                FailureCode code = new HashSet<>(before.keys()).size() != before.keys().size()
                        || new HashSet<>(remote).size() != remote.size() ? FailureCode.DUPLICATE_KEY : FailureCode.HOST_PREFLIGHT_FAILED;
                preflightFailure(results, id, config.modeOf(id), before, failure, code, "identity");
            }
        }
        if (!expected.equals(remoteTables.keySet())) {
            failed = true; notes.add("双端参与同步的表集合不同");
            preflightFailure(results, "layout", "canonical", null, new IllegalStateException("双端参与同步的表集合不同"),
                    FailureCode.HOST_PREFLIGHT_FAILED, "identity");
        }
        if (config.strictFullMatch && !extra.isEmpty()) {
            failed = true; notes.add("strictFullMatch=true，本端存在主机没有的元素");
            preflightFailure(results, "layout", "canonical", null, new IllegalStateException("strictFullMatch=true，本端存在主机没有的元素"),
                    FailureCode.HOST_PREFLIGHT_FAILED, "identity");
        }
        if (failed) return result(results, applied, missing, extra, notes, true, true, inputLayoutGeneration, operationId);

        for (ManagedTable table : tables) {
            if (!snapshots.containsKey(table.id())) continue;
            try { SnapshotChecks.verify(table, snapshots.get(table.id()), expected.contains(table.id())); }
            catch (SnapshotChecks.Changed changed) {
                if (attempt < SnapshotChecks.MAX_ATTEMPTS) throw changed;
                failed = true; notes.add(TableOperations.describe(changed));
                preflightFailure(results, table.id(), config.modeOf(table.id()), snapshots.get(table.id()), changed,
                        FailureCode.SNAPSHOT_CHANGED, "preflight");
            } catch (Throwable failure) {
                failed = true; notes.add(table.id() + "：" + TableOperations.describe(failure));
                preflightFailure(results, table.id(), config.modeOf(table.id()), snapshots.get(table.id()), failure,
                        FailureCode.READ_FAILED, "preflight");
            }
        }
        if (failed) return result(results, applied, missing, extra, notes, true, true, inputLayoutGeneration, operationId);

        TableTransaction transaction = new TableTransaction();
        for (ManagedTable table : candidates) {
            Snapshot before = snapshots.get(table.id());
            TableResult result = new TableResult(table.id(), config.modeOf(table.id()));
            result.rewritable = table.rewritable();
            result.before = List.copyOf(before.keys()); result.after = result.before;
            result.rawSize = before.rawSize; result.holes = before.holes();
            result.contentBefore = Fingerprint.contentHash(before.entries);
            results.put(table.id(), result);
            try {
                Plan plan = plans.get(table.id());
                TableOperations.planned(result, plan);
                transaction.apply(table, before, plan, result);
                applied.put(table.id(), result.after);
            } catch (Throwable failure) {
                failed = true;
                TableOperations.failed(table, result, failure, FailureCode.TABLE_WRITE_FAILED, "write");
                notes.add(table.id() + "：" + result.error);
                break;
            }
        }
        if (failed) {
            transaction.rollback(notes);
            applied.clear();
        }
        return result(results, applied, missing, extra, notes, failed, false, inputLayoutGeneration, operationId);
    }

    private static Result result(Map<String, TableResult> results, Map<String, List<String>> applied,
                                 Set<String> missing, Set<String> extra, List<String> notes, boolean failed, boolean preflightFailed,
                                 long inputLayoutGeneration, long operationId) {
        return new Result(results, applied, List.copyOf(missing), List.copyOf(extra), notes, failed, preflightFailed,
                OperationOutcome.from(inputLayoutGeneration, operationId, results, failed, preflightFailed, FailureCode.HOST_PREFLIGHT_FAILED));
    }

    /** Diagnostics use only the captured round, without another live-table read. */
    private static void preflightFailure(Map<String, TableResult> results, String id, String mode, Snapshot before,
                                         Throwable failure, FailureCode code, String stage) {
        TableResult result = new TableResult(id, mode);
        result.status = "FAILED"; result.failureCode = FailureCode.of(failure, code); result.failureStage = stage;
        result.error = TableOperations.describe(failure);
        if (before != null) {
            result.before = result.after = List.copyOf(before.keys()); result.rawSize = before.rawSize;
            result.holes = before.holes(); result.contentBefore = result.contentAfter = Fingerprint.contentHash(before.entries);
        }
        results.putIfAbsent(id, result);
    }
}
