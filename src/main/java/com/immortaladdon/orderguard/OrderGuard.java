package com.immortaladdon.orderguard;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.layout.Fingerprint;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.report.LateInjections;
import com.immortaladdon.orderguard.report.OrderReport;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.report.LayoutIssue;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.table.ManagedTable;
import com.immortaladdon.orderguard.table.Tables;
import com.immortaladdon.orderguard.runtime.Normalization;
import com.immortaladdon.orderguard.runtime.HostAlignment;
import com.immortaladdon.orderguard.runtime.TableOperations;
import com.immortaladdon.orderguard.sort.DlcCatalog;
import com.immortaladdon.orderguard.sort.DlcGroup;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 同步门面：维护冻结布局、发布报告并为命令、网络和界面提供一致的读取边界。
 * 表规划/写入由 Normalization 和 HostAlignment 执行，不在门面中维护第二套规则。
 *
 * <p>幂等：对已经规范顺序的表再跑一次是空操作（moved=0），所以可以在
 * commonSetup / loadComplete / serverAboutToStart 各跑一次。</p>
 */
public final class OrderGuard {
    private static final LinkedHashMap<String, TableResult> RESULTS = new LinkedHashMap<>();
    private static final LinkedHashMap<String, List<String>> FROZEN = new LinkedHashMap<>();
    private static volatile String fingerprint = "og1-pending";
    private static volatile String label = "og1[启动中]";
    private static volatile String lastPass = "boot";
    private static volatile boolean degraded;
    private static volatile boolean driftNotified;
    private static volatile AdoptOutcome lastAdopt;
    private static volatile LayoutIssue issue;
    private static volatile String incident = "";
    private static volatile boolean serverActive;
    private static long generation;

    public static final class LayoutLockedException extends IllegalStateException {
        public LayoutLockedException() { super("世界已经开始加载，布局只能在下次启动前修改"); }
    }

    public static synchronized void sealServerLayout() { serverActive = true; }
    public static synchronized void releaseServerLayout() { serverActive = false; }
    public static boolean serverActive() { return serverActive; }
    public static synchronized LayoutIssue issue() { return issue; }
    public static synchronized long generation() { return generation; }
    public static synchronized boolean canRestoreLocal(long expectedGeneration) {
        return !serverActive && generation == expectedGeneration;
    }

    private OrderGuard() {
    }

    /** 启动排序准备失败时清除旧布局，不能继续下发上一阶段的成功结果。 */
    public static synchronized void preparationFailed(String passName, Throwable failure) {
        TableResult result = new TableResult(Baseline.error() == null ? "dlcOrder" : "coreProfile", "canonical");
        result.status = "FAILED";
        result.error = TableOperations.describe(failure);
        RESULTS.clear();
        RESULTS.put(result.table, result);
        FROZEN.clear();
        LateInjections.reset();
        degraded = true;
        driftNotified = false;
        lastAdopt = null;
        lastPass = passName;
        fingerprint = "og1-unavailable";
        label = "og1[排序准备失败]";
        recordIssue(new LayoutIssue(Baseline.error() == null ? "PREPARATION_FAILED"
                : Baseline.error().contains("不支持的核心") ? "CORE_UNSUPPORTED" : "CORE_READ_FAILED",
                passName, result.table, result.error, List.of(), List.of()));
        OrderGuardMod.LOG.error("[序衡] {} 排序准备失败，停止布局同步：{}", passName, result.error);
        if (OrderGuardMod.config().writeReport) {
            OrderReport.write(passName, RESULTS, label, fingerprint, OrderGuardMod.config());
        }
    }

    /**
     * 归一所有表。
     *
     * @param passName 阶段名（commonSetup / loadComplete / serverStart / command / watchdog）
     * @param write    是否允许写回
     */
    public static synchronized void normalize(String passName, boolean write) {
        if (write && serverActive) throw new LayoutLockedException();
        try { Baseline.retryTransientRead(); Baseline.load(); }
        catch (RuntimeException failure) {
            if (write) preparationFailed(passName, failure);
            else if (OrderGuardMod.config().writeReport) {
                TableResult audit=new TableResult("coreProfile","audit");audit.status="FAILED";
                audit.error=TableOperations.describe(failure);
                OrderReport.write(passName, java.util.Map.of(audit.table,audit), label, fingerprint, OrderGuardMod.config());
            }
            return;
        }
        OrderGuardConfig config = OrderGuardMod.config();
        Normalization.Result run = Normalization.run(Tables.all(), config, write);
        var nextResults = run.tables();
        var nextFrozen = run.frozen();
        boolean nextDegraded = run.failed();
        // /report 是审计：不能用当前漂移后的顺序替换冻结基准或清除失败状态。
        if (write) {
            lastPass = passName;
            RESULTS.clear();
            RESULTS.putAll(nextResults);
            FROZEN.clear();
            FROZEN.putAll(nextFrozen);
            degraded = nextDegraded;
            driftNotified = false;
            fingerprint = nextDegraded ? "og1-unavailable" : Fingerprint.hash(new LinkedHashMap<>(nextFrozen));
            label = nextDegraded ? "og1[归一失败]" : Fingerprint.label(new LinkedHashMap<>(nextFrozen), fingerprint);
            lastAdopt = null;
            if (!nextDegraded) { issue=null; generation++; }
            else {
                TableResult failed=nextResults.values().stream().filter(r->"FAILED".equals(r.status)).findFirst().orElseThrow();
                String error=failed.error == null ? "表无法安全准备" : failed.error;
                String code=error.contains("恢复失败") ? "ROLLBACK_FAILED" : !failed.duplicates.isEmpty() ? "DUPLICATE_KEY"
                        : error.contains("预检后发生变化") ? "SNAPSHOT_CHANGED" : "NORMALIZATION_FAILED";
                recordIssue(new LayoutIssue(code,passName,failed.table,error,failed.before,failed.after));
            }
        }

        OrderGuardMod.LOG.info("[序衡] {} 阶段{}：{}", passName,
                write ? nextDegraded ? "归一失败" : "归一完成" : "审计完成", label);
        for (TableResult result : nextResults.values()) {
            OrderGuardMod.LOG.info("[序衡]   {}", result.summary());
            for (String note : result.notes) {
                OrderGuardMod.LOG.info("[序衡]     · {}", note);
            }
            if (result.error != null) {
                OrderGuardMod.LOG.error("[序衡]     ! {}", result.error);
            }
        }
        // 迟到注入：只在与上一次归一的元素集合之间比较，不参与排序、不影响指纹。
        // 放在摘要之后报，免得被四张表的常规输出淹掉。
        if (write || "commonSetup".equals(passName)) {
            LateInjections.inspect(passName, nextResults);
        }
        if (nextDegraded) {
            OrderGuardMod.LOG.error("[序衡] 有表归一失败，本端布局可能与对端不一致（详见 {}）",
                    OrderReport.reportPath());
        }
        if (config.writeReport) {
            OrderReport.write(passName, nextResults, label, fingerprint, config);
        }
    }

    /**
     * 运行期漂移检测：只读不写。
     *
     * @return true 表示表在冻结之后被人改过
     */
    public static synchronized boolean drifted() {
        if (FROZEN.isEmpty()) {
            return false;
        }
        if (driftNotified) return true;
        for (ManagedTable table : Tables.all()) {
            List<String> frozen = FROZEN.get(table.id());
            if (frozen == null) {
                continue;
            }
            List<String> current;
            boolean structureChanged = false;
            String readError = null;
            try {
                Snapshot snapshot = table.snapshot(false, new ArrayList<>());
                current = snapshot.keys();
                structureChanged = !TableOperations.contiguous(table.id(), snapshot);
            } catch (Throwable failure) {
                current = List.of();
                structureChanged = true;
                readError = TableOperations.describe(failure);
            }
            if (structureChanged || !current.equals(frozen)) {
                if (!driftNotified) {
                    driftNotified = true;
                    OrderGuardMod.LOG.warn("[序衡] 运行期检测到 {} 顺序被改动（冻结 {} 条 / 当前 {} 条）",
                            table.id(), frozen.size(), current.size());
                    String code = readError != null ? "READ_FAILED" : structureChanged ? "DRIFT_STRUCTURE"
                            : current.size() > frozen.size() && current.subList(0,frozen.size()).equals(frozen)
                            ? "DRIFT_APPEND" : "DRIFT_REORDER";
                    recordIssue(new LayoutIssue(code,lastPass,table.id(),readError != null ? readError
                            : "冻结 " + frozen.size() + " 条，当前 " + current.size() + " 条；布局未被自动重排",frozen,current));
                }
                return true;
            }
        }
        return false;
    }

    private static void recordIssue(LayoutIssue finding) {
        if (issue != null) return;
        issue=finding;
        if (OrderGuardMod.config().writeReport)
            incident=OrderReport.writeIncident(RESULTS,label,fingerprint,OrderGuardMod.config());
    }

    public static synchronized java.util.Map<String,Object> health() {
        LinkedHashMap<String,Object> state=new LinkedHashMap<>();
        state.put("state",degraded ? "FAILED" : driftNotified ? "DRIFTED" : "og1-pending".equals(fingerprint)
                ? "PREPARING" : FROZEN.isEmpty() ? "AUDIT_ONLY" : "READY");
        state.put("generation",generation);state.put("phase",lastPass);state.put("serverActive",serverActive);
        state.put("frozenFingerprint",fingerprint);state.put("frozenTables",new LinkedHashMap<>(FROZEN));
        if(issue!=null)state.put("issue",issue.details());
        if(!incident.isBlank())state.put("lastIncident",incident);
        return java.util.Collections.unmodifiableMap(state);
    }

    /** 只读检查可在登录协商和最终进入世界两处调用，不在登录期补表或排序。 */
    public static synchronized String loginRejection() {
        if (!degraded) drifted();
        if (degraded || driftNotified) return "服务端「序衡」布局不可用："
                + (issue == null ? "NORMALIZATION_FAILED" : issue.summary())
                + "\n请服主查看 logs/orderguard-report.json"
                + (incident.isBlank() ? "。" : " 与 " + incident + "。");
        if ("og1-pending".equals(fingerprint)) return "服务端「序衡」仍在准备布局（PREPARING），请稍后重试。";
        return null;
    }

    public static String fingerprint() {
        return fingerprint;
    }

    public static String label() {
        return label;
    }

    public static String lastPass() {
        return lastPass;
    }

    public static boolean degraded() {
        return degraded;
    }

    public static synchronized List<TableResult> results() {
        return RESULTS.values().stream().map(TableResult::copy).toList();
    }

    public static synchronized TableResult result(String table) {
        TableResult result = RESULTS.get(table);
        return result == null ? null : result.copy();
    }

    public static synchronized LinkedHashMap<String, List<String>> frozen() {
        return new LinkedHashMap<>(FROZEN);
    }

    /** 布局、标签、指纹在同一把锁下抓取，登录缓存不会拼出不同轮次的数据。 */
    public static synchronized LayoutPayload payload() {
        if (degraded || FROZEN.isEmpty() || drifted()) {
            return null;
        }
        return LayoutPayload.of(new LinkedHashMap<>(FROZEN), label, fingerprint);
    }

    public static synchronized void clearAdopt() {
        lastAdopt = null;
    }

    /** 菜单需要两张表的同一轮快照；读取失败交给界面明确显示。 */
    public static synchronized java.util.Map<String, Snapshot> sortSnapshots() {
        LinkedHashMap<String, Snapshot> out = new LinkedHashMap<>();
        for (String id : List.of("profession", "talent")) {
            out.put(id, Tables.byId(id).snapshot(false, new ArrayList<>()));
        }
        return java.util.Collections.unmodifiableMap(out);
    }

    /** 读取边界集中在门面；目录分组本身只消费这一轮快照。 */
    public static synchronized List<DlcGroup> catalog() {
        return DlcCatalog.from(sortSnapshots(), Baseline.of("profession"), Baseline.of("talent"));
    }

    /** 命令 /dump 用：当前序号表。 */
    public static synchronized List<String> dump(String table) {
        ManagedTable managed = Tables.byId(table);
        if (managed == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        List<Entry> entries;
        try {
            entries = managed.snapshot(false, new ArrayList<>()).entries;
        } catch (Throwable failure) {
            return List.of("读取失败：" + failure.getMessage());
        }
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            out.add(String.format("%3d  %s", i, entry.key));
        }
        return out;
    }

    // ------------------------------------------------------------ 联机跟随主机

    /**
     * 客机进服时按主机下发的布局重排自己（需求 2 的核心）。
     *
     * <p>时机是 <b>登录阶段</b>（{@code NetworkEvent.LoginPayloadEvent}），早于任何世界数据进来，
     * 所以不需要担心「先收到一个错位序号再纠正」。规则见
     * {@link com.immortaladdon.orderguard.layout.LayoutPlanner#planAgainstRemote}：
     * 共同元素逐位跟主机走，本地独有元素追加到表尾。</p>
     *
     * <p>重排后冻结布局与指纹都换成对齐后的实际值，看门狗不会把这次改动当成「被外部篡改」。</p>
     */
    public static synchronized AdoptOutcome adoptFromHost(LayoutPayload payload) {
        OrderGuardConfig config = OrderGuardMod.config();
        if (!config.enabled || !config.reorder || !config.adoptHostLayout) {
            AdoptOutcome outcome = AdoptOutcome.skipped(payload, "adoptHostLayout=false 或序衡已禁用，未对齐主机布局");
            lastAdopt = outcome;
            OrderGuardMod.LOG.info("[序衡] {}（本端保持本地布局 {}）", outcome.message(), label);
            return outcome;
        }
        if (payload.tables.isEmpty()) {
            AdoptOutcome outcome = AdoptOutcome.skipped(payload, "主机没有下发布局（对端未装序衡或版本过旧）");
            lastAdopt = outcome;
            OrderGuardMod.LOG.warn("[序衡] {}", outcome.message());
            return outcome;
        }

        if (serverActive) {
            boolean same=!degraded && !drifted() && fingerprint.equals(payload.fingerprint) && FROZEN.equals(payload.tables);
            AdoptOutcome outcome=new AdoptOutcome(same,false,payload,label,fingerprint,List.of(),List.of(),
                    List.of(same ? "集成服共享已验证布局，无需再次写表" : "活动世界不能采用不同的主机布局"),!same);
            lastAdopt=outcome;
            if (config.writeReport) OrderReport.writeAdopt(RESULTS,label,fingerprint,config,outcome);
            return outcome;
        }

        try { Baseline.load(); }
        catch (RuntimeException failure) {
            preparationFailed("hostAdopt", failure);
            AdoptOutcome outcome = new AdoptOutcome(false, false, payload, label, fingerprint,
                    List.of(), List.of(), List.of(failure.getMessage()), true);
            lastAdopt = outcome;
            if (config.writeReport) OrderReport.writeAdopt(RESULTS, label, fingerprint, config, outcome);
            return outcome;
        }
        HostAlignment.Result run = HostAlignment.run(Tables.all(), config, payload.tables);
        var applied = run.applied();
        var results = run.tables();
        var missing = run.missing();
        var extra = run.extra();
        var notes = run.notes();
        boolean failed = run.failed();
        if (run.preflightFailed()) {
            AdoptOutcome outcome = new AdoptOutcome(false, false, payload, label, fingerprint,
                    missing, extra, notes, true);
            lastAdopt = outcome;
            OrderGuardMod.LOG.error("[序衡] 主机布局核验失败，未改写任何表：{}", outcome.message());
            if (config.writeReport) OrderReport.writeAdopt(RESULTS, label, fingerprint, config, outcome);
            return outcome;
        }
        if (!applied.isEmpty()) {
            FROZEN.putAll(applied);
            LinkedHashMap<String, List<String>> enforced = new LinkedHashMap<>(FROZEN);
            fingerprint = Fingerprint.hash(enforced);
            label = Fingerprint.label(enforced, fingerprint);
            driftNotified = false;
        }
        degraded = failed;
        RESULTS.putAll(results);
        if (!failed) { issue=null; generation++; }

        boolean aligned = !failed && fingerprint.equals(payload.fingerprint);
        AdoptOutcome outcome = new AdoptOutcome(aligned, false, payload, label, fingerprint,
                List.copyOf(missing), List.copyOf(extra), List.copyOf(notes), failed);
        lastAdopt = outcome;

        OrderGuardMod.LOG.info("[序衡] 主机布局处理结果：本端 {} ← 主机 {}", label, payload.label);
        for (TableResult result : results.values()) {
            OrderGuardMod.LOG.info("[序衡]   {}", result.summary());
        }
        if (!missing.isEmpty()) {
            OrderGuardMod.LOG.warn("[序衡] 主机有、本端没有的元素 {} 条：{}", missing.size(), preview(missing));
        }
        if (!extra.isEmpty()) {
            OrderGuardMod.LOG.warn("[序衡] 本端独有（主机没装）的元素 {} 条，已排到表尾：{}", extra.size(), preview(extra));
        }
        if (failed) {
            OrderGuardMod.LOG.error("[序衡] 布局写入未完成，必须中止本次连接：{}", notes);
        } else if (!aligned) {
            OrderGuardMod.LOG.warn("[序衡] 主机元素的绝对序号已对齐，本端额外元素位于表尾；物品注册表仍由 Forge 校验");
        }

        // 对齐会整体替换元素集合，本次归一基线作废；否则下一次归一必然报一堆假「迟到注入」。
        LateInjections.reset();
        if (config.writeReport) {
            OrderReport.writeAdopt(results, label, fingerprint, config, outcome);
        }
        return outcome;
    }

    private static String preview(List<String> keys) {
        if (keys.size() <= 6) {
            return String.join(", ", keys);
        }
        return String.join(", ", keys.stream().limit(6).toList()) + " …(共 " + keys.size() + ")";
    }

    public static AdoptOutcome lastAdopt() {
        return lastAdopt;
    }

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
            return new AdoptOutcome(false, true, payload, OrderGuard.label, OrderGuard.fingerprint(),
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
