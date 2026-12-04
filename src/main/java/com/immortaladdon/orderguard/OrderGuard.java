package com.immortaladdon.orderguard;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Fingerprint;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.report.LateInjections;
import com.immortaladdon.orderguard.report.LayoutIssue;
import com.immortaladdon.orderguard.report.OrderReport;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.runtime.FailureCode;
import com.immortaladdon.orderguard.runtime.HostAlignment;
import com.immortaladdon.orderguard.runtime.Normalization;
import com.immortaladdon.orderguard.runtime.OperationOutcome;
import com.immortaladdon.orderguard.runtime.TableOperations;
import com.immortaladdon.orderguard.sort.DlcCatalog;
import com.immortaladdon.orderguard.sort.DlcGroup;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.table.ManagedTable;
import com.immortaladdon.orderguard.table.Tables;
import java.util.*;

/**
 * Cross-table mutation coordinator. Forge lifecycle and enqueued network work
 * enter this monitor; a table monitor alone is not a batch transaction lock.
 * A completed operation publishes one immutable LayoutState for every reader.
 * Report I/O remains within this boundary so an old report cannot overtake a new one.
 */
public final class OrderGuard {
    private static volatile LayoutState published = LayoutState.initial();
    private OrderGuard() { }

    public static final class LayoutLockedException extends IllegalStateException {
        public LayoutLockedException() { super("世界已经开始加载，布局只能在下次启动前修改"); }
    }

    public static LayoutState state() { return published; }
    /** Validate the real tables first; callers then consume this single revision. */
    public static synchronized LayoutState checkedState() { drifted(); return published; }
    public static synchronized void sealServerLayout() {
        var next = published.next(published.phase(), published.operationId());
        next.serverActive = true; published = next.build();
    }
    public static synchronized void releaseServerLayout() {
        var next = published.next(published.phase(), published.operationId());
        next.serverActive = false; published = next.build();
    }
    public static boolean serverActive() { return published.serverActive(); }
    public static LayoutIssue issue() { return published.issue(); }
    public static long generation() { return published.layoutGeneration(); }
    public static synchronized boolean canRestoreLocal(long generation) {
        return !published.serverActive() && published.layoutGeneration() == generation;
    }
    public static synchronized boolean matches(LayoutState.Token token) {
        return token != null && published.operationId() == token.operationId()
                && published.layoutGeneration() == token.layoutGeneration();
    }
    public static synchronized boolean canRestoreLocal(LayoutState.Token token) {
        return !published.serverActive() && matches(token);
    }
    /** Only asynchronous/session work reserves a token; synchronous mutations need no extra guard. */
    public static synchronized LayoutState.Token beginOperation(String phase) {
        published = published.next(phase, published.operationId() + 1).build();
        return published.token();
    }

    private static LayoutState.CoreProfile coreProfile() {
        return new LayoutState.CoreProfile(Baseline.profileId(), Baseline.coreVersion(), Baseline.source(),
                Baseline.error(), Baseline.signatures());
    }
    private static Map<String, OperationOutcome.TableSummary> summaries(Map<String, TableResult> results) {
        Map<String, OperationOutcome.TableSummary> values = new LinkedHashMap<>();
        results.forEach((id, result) -> values.put(id, OperationOutcome.TableSummary.of(result)));
        return values;
    }
    private static LayoutIssue issue(FailureCode code, String phase, String table, String message,
                                     List<String> frozen, List<String> observed) {
        return new LayoutIssue(code.legacyCode(), phase, table, message, frozen, observed, code.name());
    }
    private static void attachIssue(LayoutState.Builder next, LayoutIssue finding) {
        if (next.issue != null) return;
        next.issue = finding;
        if (OrderGuardMod.config().writeReport) next.incident = OrderReport.incidentReference(next.operationId);
    }
    private static void publish(LayoutState.Builder next, boolean report, boolean adopt) {
        LayoutState previous = published;
        next.lateInjections = LateInjections.accumulated();
        published = next.build();
        if (!report) return;
        if (published.issue() != null && !published.incident().isBlank()
                && !published.incident().equals(previous.incident()))
            OrderReport.writeIncident(published, OrderGuardMod.config());
        if (adopt) OrderReport.writeAdopt(published, OrderGuardMod.config());
        else OrderReport.write(published, OrderGuardMod.config());
    }

    /** A preparation failure cannot advertise the previous successful layout as current. */
    public static synchronized void preparationFailed(String phase, Throwable failure) {
        var before = published;
        var next = before.next(phase, before.operationId() + 1);
        next.coreProfile = coreProfile();
        FailureCode code = Baseline.error() == null ? FailureCode.PREPARATION_FAILED : Baseline.failureCode();
        TableResult result = new TableResult(Baseline.error() == null ? "dlcOrder" : "coreProfile", "canonical");
        result.status = "FAILED"; result.error = TableOperations.describe(failure);
        result.failureCode = code; result.failureStage = "preparation";
        next.tables = summaries(Map.of(result.table, result)); next.frozen = Map.of();
        next.status = LayoutState.Status.FAILED; next.lastAdopt = null;
        next.fingerprint = "og1-unavailable"; next.label = "og1[排序准备失败]";
        next.outcome = OperationOutcome.from(before.layoutGeneration(), next.operationId,
                Map.of(result.table, result), true, true, code);
        next.issue = null; next.incident = "";
        attachIssue(next, issue(code, phase, result.table, result.error, List.of(), List.of()));
        LateInjections.reset();
        publish(next, OrderGuardMod.config().writeReport, false);
        OrderGuardMod.LOG.error("[序衡] {} 排序准备失败，停止布局同步：{}", phase, result.error);
    }

    public static synchronized void normalize(String phase, boolean write) {
        if (write && published.serverActive()) throw new LayoutLockedException();
        try { Baseline.retryTransientRead(); Baseline.load(); }
        catch (RuntimeException failure) {
            if (write) preparationFailed(phase, failure);
            else {
                var next = published.next(phase, published.operationId() + 1);
                next.coreProfile = coreProfile();
                TableResult result = new TableResult("coreProfile", "audit");
                result.status = "FAILED"; result.error = TableOperations.describe(failure);
                result.failureCode = Baseline.failureCode(); result.failureStage = "baseline";
                next.tables = summaries(Map.of(result.table, result));
                next.outcome = OperationOutcome.from(published.layoutGeneration(), next.operationId,
                        Map.of(result.table, result), true, true, result.failureCode);
                // An unreadable authoritative baseline leaves the current layout unverified.
                next.status = LayoutState.Status.FAILED;
                attachIssue(next, issue(result.failureCode, phase, result.table, result.error, List.of(), List.of()));
                publish(next, OrderGuardMod.config().writeReport, false);
            }
            return;
        }
        var before = published;
        long operation = before.operationId() + 1;
        OrderGuardConfig config = OrderGuardMod.config();
        Normalization.Result run = Normalization.run(Tables.all(), config, write, before.layoutGeneration(), operation);
        var next = before.next(phase, operation);
        next.coreProfile = coreProfile(); next.tables = summaries(run.tables()); next.outcome = run.outcome();
        if (write) {
            next.frozen = run.frozen(); next.lastAdopt = null;
            next.status = run.failed() ? LayoutState.Status.FAILED : run.frozen().isEmpty()
                    ? LayoutState.Status.AUDIT_ONLY : LayoutState.Status.READY;
            next.fingerprint = run.failed() ? "og1-unavailable" : Fingerprint.hash(new LinkedHashMap<>(run.frozen()));
            next.label = run.failed() ? "og1[归一失败]" : Fingerprint.label(new LinkedHashMap<>(run.frozen()), next.fingerprint);
            if (!run.failed()) {
                next.issue = null; next.incident = "";
                if (!run.frozen().isEmpty()) next.layoutGeneration++;
            } else {
                TableResult failed = run.tables().values().stream().filter(value -> "FAILED".equals(value.status)).findFirst().orElseThrow();
                attachIssue(next, issue(run.outcome().code(), phase, failed.table,
                        failed.error == null ? "表无法安全准备" : failed.error, failed.before, failed.after));
            }
        } else if (run.failed() && before.status() != LayoutState.Status.PREPARING) {
            // Audits never replace the frozen baseline. A failed read cannot attest that it is healthy.
            next.status = LayoutState.Status.FAILED;
            TableResult failed = run.tables().values().stream().filter(value -> "FAILED".equals(value.status)).findFirst().orElseThrow();
            attachIssue(next, issue(run.outcome().code(), phase, failed.table,
                    failed.error == null ? "只读校验失败" : failed.error, failed.before, failed.after));
        }
        if (write || "commonSetup".equals(phase)) LateInjections.inspect(phase, run.tables());
        publish(next, config.writeReport, false);
        OrderGuardMod.LOG.info("[序衡] {} 阶段{}：{}", phase,
                write ? run.failed() ? "归一失败" : "归一完成" : "审计完成", next.label);
        for (TableResult result : run.tables().values()) {
            OrderGuardMod.LOG.info("[序衡]   {}", result.summary());
            for (String note : result.notes) OrderGuardMod.LOG.info("[序衡]     · {}", note);
            if (result.error != null) OrderGuardMod.LOG.error("[序衡]     ! {}", result.error);
        }
    }

    /** Watchdog diagnoses actual tables; it never repairs them or replaces a frozen baseline. */
    public static synchronized boolean drifted() {
        var before = published;
        if (before.frozen().isEmpty()) return false;
        if (before.drifted()) return true;
        for (ManagedTable table : Tables.all()) {
            List<String> frozen = before.frozen().get(table.id());
            if (frozen == null) continue;
            List<String> observed;
            boolean structureChanged = false;
            String error = null;
            try {
                Snapshot snapshot = table.snapshot(false, new ArrayList<>());
                observed = snapshot.keys(); structureChanged = !TableOperations.contiguous(table.id(), snapshot);
            } catch (Throwable failure) {
                observed = List.of(); structureChanged = true; error = TableOperations.describe(failure);
            }
            if (structureChanged || !observed.equals(frozen)) {
                // A failed operation already owns the retained incident and suppresses
                // payloads. A watchdog read must not replace that failure or create a
                // new operation on every tick while inspecting the same failed scene.
                if (before.degraded()) return true;
                FailureCode code = error != null ? FailureCode.READ_FAILED : structureChanged ? FailureCode.DRIFT_STRUCTURE
                        : observed.size() > frozen.size() && observed.subList(0, frozen.size()).equals(frozen)
                        ? FailureCode.DRIFT_APPEND : FailureCode.DRIFT_REORDER;
                var next = before.next("watchdog", before.operationId() + 1);
                next.status = before.degraded() ? LayoutState.Status.FAILED : LayoutState.Status.DRIFTED;
                next.outcome = new OperationOutcome(before.layoutGeneration(), next.operationId,
                        OperationOutcome.Status.PREFLIGHT_FAILED, code, false, before.tables());
                attachIssue(next, issue(code, before.phase(), table.id(), error == null
                        ? "冻结 " + frozen.size() + " 条，当前 " + observed.size() + " 条；布局未被自动重排" : error,
                        frozen, observed));
                publish(next, OrderGuardMod.config().writeReport, false);
                OrderGuardMod.LOG.warn("[序衡] 运行期检测到 {} 顺序被改动（冻结 {} 条 / 当前 {} 条）", table.id(), frozen.size(), observed.size());
                return true;
            }
        }
        return false;
    }

    public static Map<String, Object> health() { return published.health(); }
    public static synchronized String loginRejection() {
        if (!published.degraded()) drifted();
        LayoutState view = published;
        if (view.degraded() || view.drifted()) return "服务端「序衡」布局不可用："
                + (view.issue() == null ? "NORMALIZATION_FAILED" : view.issue().summary())
                + "\n请服主查看 logs/orderguard-report.json" + (view.incident().isBlank() ? "。" : " 与 " + view.incident() + "。");
        if (view.status() == LayoutState.Status.PREPARING) return "服务端「序衡」仍在准备布局（PREPARING），请稍后重试。";
        return null;
    }
    public static String fingerprint() { return published.fingerprint(); }
    public static String label() { return published.label(); }
    public static String lastPass() { return published.phase(); }
    public static boolean degraded() { return published.degraded(); }
    public static List<TableResult> results() { return published.results(); }
    public static TableResult result(String table) { return published.result(table); }
    public static LinkedHashMap<String, List<String>> frozen() { return new LinkedHashMap<>(published.frozen()); }
    public static synchronized LayoutPayload payload() { return checkedState().payload(); }
    public static synchronized void clearAdopt() {
        var next = published.next(published.phase(), published.operationId() + 1);
        next.lastAdopt = null; published = next.build();
    }
    public static synchronized Map<String, Snapshot> sortSnapshots() {
        Map<String, Snapshot> result = new LinkedHashMap<>();
        for (String id : List.of("profession", "talent")) result.put(id, Tables.byId(id).snapshot(false, new ArrayList<>()));
        return Collections.unmodifiableMap(result);
    }
    public static synchronized List<DlcGroup> catalog() {
        return DlcCatalog.from(sortSnapshots(), Baseline.of("profession"), Baseline.of("talent"));
    }
    public static synchronized List<String> dump(String table) {
        ManagedTable managed = Tables.byId(table);
        if (managed == null) return List.of();
        List<String> result = new ArrayList<>();
        try {
            List<Entry> entries = managed.snapshot(false, new ArrayList<>()).entries;
            for (int i = 0; i < entries.size(); i++) result.add(String.format("%3d  %s", i, entries.get(i).key));
        } catch (Throwable failure) { return List.of("读取失败：" + failure.getMessage()); }
        return result;
    }

    public static synchronized AdoptOutcome adoptFromHost(LayoutPayload payload, LayoutState.Token token) {
        if (!matches(token)) return new AdoptOutcome(false, false, payload, published.label(), published.fingerprint(),
                List.of(), List.of(), List.of("过期连接的布局处理已取消（STALE_OPERATION）"), true);
        return adopt(payload, token.operationId());
    }
    public static synchronized AdoptOutcome adoptFromHost(LayoutPayload payload) {
        return adopt(payload, published.operationId() + 1);
    }
    private static AdoptOutcome adopt(LayoutPayload payload, long operation) {
        OrderGuardConfig config = OrderGuardMod.config();
        var before = published;
        var next = before.next("hostAdopt", operation);
        if (!config.enabled || !config.reorder || !config.adoptHostLayout || payload.tables.isEmpty()) {
            AdoptOutcome outcome = AdoptOutcome.skipped(payload, payload.tables.isEmpty()
                    ? "主机没有下发布局（对端未装序衡或版本过旧）" : "adoptHostLayout=false 或序衡已禁用，未对齐主机布局");
            next.lastAdopt = outcome; publish(next, config.writeReport, true); return outcome;
        }
        if (before.serverActive()) {
            boolean same = !before.degraded() && !drifted() && published.fingerprint().equals(payload.fingerprint)
                    && published.frozen().equals(payload.tables);
            before = published; next = before.next("hostAdopt", operation);
            AdoptOutcome outcome = new AdoptOutcome(same, false, payload, before.label(), before.fingerprint(), List.of(), List.of(),
                    List.of(same ? "集成服共享已验证布局，无需再次写表" : "活动世界不能采用不同的主机布局"), !same);
            next.lastAdopt = outcome; publish(next, config.writeReport, true); return outcome;
        }
        try { Baseline.load(); }
        catch (RuntimeException failure) {
            preparationFailed("hostAdopt", failure);
            var failed = published.next("hostAdopt", published.operationId());
            AdoptOutcome outcome = new AdoptOutcome(false, false, payload, failed.label, failed.fingerprint,
                    List.of(), List.of(), List.of(failure.getMessage() == null ? failure.toString() : failure.getMessage()), true);
            failed.lastAdopt = outcome; publish(failed, config.writeReport, true); return outcome;
        }
        HostAlignment.Result run = HostAlignment.run(Tables.all(), config, payload.tables, before.layoutGeneration(), operation);
        next.coreProfile = coreProfile(); next.outcome = run.outcome();
        if (run.preflightFailed()) {
            // No write occurred: retain the healthy prior layout, record only this failed operation.
            AdoptOutcome outcome = new AdoptOutcome(false, false, payload, before.label(), before.fingerprint(),
                    run.missing(), run.extra(), run.notes(), true);
            next.lastAdopt = outcome; publish(next, config.writeReport, true); return outcome;
        }
        Map<String, OperationOutcome.TableSummary> tables = new LinkedHashMap<>(before.tables());
        tables.putAll(summaries(run.tables())); next.tables = tables;
        if (!run.failed()) {
            LinkedHashMap<String, List<String>> frozen = new LinkedHashMap<>(before.frozen());
            frozen.putAll(run.applied()); next.frozen = frozen;
            next.fingerprint = Fingerprint.hash(frozen); next.label = Fingerprint.label(frozen, next.fingerprint);
            next.status = frozen.isEmpty() ? LayoutState.Status.AUDIT_ONLY : LayoutState.Status.READY;
            next.issue = null; next.incident = "";
            if (!frozen.isEmpty()) next.layoutGeneration++;
        } else {
            // Retain last known frozen identity only as evidence; FAILED suppresses all payload publication.
            next.status = LayoutState.Status.FAILED;
            TableResult failed = run.tables().values().stream().filter(value -> "FAILED".equals(value.status)).findFirst().orElse(null);
            attachIssue(next, issue(run.outcome().code(), "hostAdopt", failed == null ? "" : failed.table,
                    failed == null ? String.join("；", run.notes()) : failed.error,
                    failed == null ? List.of() : failed.before, failed == null ? List.of() : failed.after));
        }
        boolean aligned = !run.failed() && next.fingerprint.equals(payload.fingerprint);
        AdoptOutcome outcome = new AdoptOutcome(aligned, false, payload, next.label, next.fingerprint,
                run.missing(), run.extra(), run.notes(), run.failed());
        next.lastAdopt = outcome; LateInjections.reset(); publish(next, config.writeReport, true);
        OrderGuardMod.LOG.info("[序衡] 主机布局处理结果：本端 {} ← 主机 {}", next.label, payload.label);
        if (run.failed()) OrderGuardMod.LOG.error("[序衡] 布局写入未完成，必须中止本次连接：{}", run.notes());
        return outcome;
    }
    public static AdoptOutcome lastAdopt() { return published.lastAdopt(); }

    /** 客机对齐结果。 */
    public static final class AdoptOutcome {
        public final boolean aligned;
        public final boolean skipped;
        public final boolean failed;
        public final String hostLabel;
        public final String hostFingerprint;
        public final String localLabel;
        public final String localFingerprint;
        public final List<String> missingOnClient;
        public final List<String> extraOnClient;
        public final List<String> notes;

        AdoptOutcome(boolean aligned, boolean skipped, LayoutPayload payload,
                     String localLabel, String localFingerprint,
                     List<String> missingOnClient, List<String> extraOnClient, List<String> notes) {
            this(aligned, skipped, payload, localLabel, localFingerprint, missingOnClient, extraOnClient, notes, false);
        }

        AdoptOutcome(boolean aligned, boolean skipped, LayoutPayload payload,
                     String localLabel, String localFingerprint,
                     List<String> missingOnClient, List<String> extraOnClient, List<String> notes, boolean failed) {
            this.aligned = aligned;
            this.skipped = skipped;
            this.failed = failed;
            this.hostLabel = payload == null ? "" : payload.label;
            this.hostFingerprint = payload == null ? "" : payload.fingerprint;
            this.localLabel = localLabel;
            this.localFingerprint = localFingerprint;
            this.missingOnClient = List.copyOf(missingOnClient);
            this.extraOnClient = List.copyOf(extraOnClient);
            this.notes = List.copyOf(notes);
        }

        static AdoptOutcome skipped(LayoutPayload payload, String reason) {
            List<String> notes = new ArrayList<>();
            notes.add(reason);
            return new AdoptOutcome(false, true, payload, OrderGuard.label(), OrderGuard.fingerprint(),
                    List.of(), List.of(), notes);
        }

        public String message() {
            if (failed) {
                return "主机布局对齐失败：" + String.join("；", notes);
            }
            if (skipped) {
                return "未对齐主机布局：" + String.join("；", notes);
            }
            if (aligned) {
                return "已与主机布局完全一致（" + localLabel + "）";
            }
            StringBuilder sb = new StringBuilder("已按主机顺序对齐共同元素");
            if (!missingOnClient.isEmpty()) {
                sb.append("；本端缺少 ").append(missingOnClient.size()).append(" 条");
            }
            if (!extraOnClient.isEmpty()) {
                sb.append("；本端多出 ").append(extraOnClient.size()).append(" 条（已排到表尾）");
            }
            return sb.toString();
        }
    }

}
