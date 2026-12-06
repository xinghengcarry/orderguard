package com.immortaladdon.orderguard;

import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.report.LayoutIssue;
import com.immortaladdon.orderguard.report.LateInjections;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.runtime.OperationOutcome;
import java.util.*;

/** A single immutable publication for all layout consumers. No live table references. */
public final class LayoutState {
    public enum Status { PREPARING, READY, FAILED, DRIFTED, AUDIT_ONLY }
    public record Token(long operationId, long layoutGeneration) { }
    public record CoreProfile(String id, String version, String source, String error,
                              Map<String, String> classSha256) {
        public CoreProfile { classSha256 = Collections.unmodifiableMap(new LinkedHashMap<>(classSha256)); }
        static CoreProfile pending() { return new CoreProfile("unknown", "unknown", "unknown", null, Map.of()); }
    }

    private final long layoutGeneration, stateRevision, operationId;
    private final String phase, fingerprint, label, incident;
    private final Status status;
    private final boolean serverActive;
    private final CoreProfile coreProfile;
    private final Map<String, List<String>> frozen;
    private final Map<String, OperationOutcome.TableSummary> tables;
    private final LayoutIssue issue;
    private final LayoutIssue lastRecoveredIssue;
    private final long watchdogRecoveries;
    private final OrderGuard.AdoptOutcome lastAdopt;
    private final OperationOutcome outcome;
    private final List<LateInjections.Record> lateInjections;

    private LayoutState(Builder builder) {
        layoutGeneration = builder.layoutGeneration; stateRevision = builder.stateRevision;
        operationId = builder.operationId; phase = builder.phase; fingerprint = builder.fingerprint;
        label = builder.label; incident = builder.incident; status = builder.status;
        serverActive = builder.serverActive; coreProfile = builder.coreProfile;
        Map<String, List<String>> frozenCopy = new LinkedHashMap<>();
        builder.frozen.forEach((id, keys) -> frozenCopy.put(id, List.copyOf(keys)));
        frozen = Collections.unmodifiableMap(frozenCopy);
        tables = Collections.unmodifiableMap(new LinkedHashMap<>(builder.tables));
        issue = builder.issue; lastAdopt = builder.lastAdopt; outcome = builder.outcome;
        lastRecoveredIssue = builder.lastRecoveredIssue; watchdogRecoveries = builder.watchdogRecoveries;
        lateInjections = List.copyOf(builder.lateInjections);
    }

    static LayoutState initial() { return new Builder().build(); }
    Builder next(String nextPhase, long nextOperation) {
        Builder builder = new Builder(this);
        builder.phase = nextPhase; builder.operationId = nextOperation; builder.stateRevision++;
        return builder;
    }
    public long layoutGeneration() { return layoutGeneration; }
    public long stateRevision() { return stateRevision; }
    public long operationId() { return operationId; }
    public Token token() { return new Token(operationId, layoutGeneration); }
    public String phase() { return phase; }
    public Status status() { return status; }
    public boolean degraded() { return status == Status.FAILED; }
    public boolean drifted() { return status == Status.DRIFTED; }
    public boolean serverActive() { return serverActive; }
    public String fingerprint() { return fingerprint; }
    public String label() { return label; }
    public String incident() { return incident; }
    public CoreProfile coreProfile() { return coreProfile; }
    public Map<String, List<String>> frozen() { return frozen; }
    public Map<String, OperationOutcome.TableSummary> tables() { return tables; }
    public LayoutIssue issue() { return issue; }
    public LayoutIssue lastRecoveredIssue() { return lastRecoveredIssue; }
    public long watchdogRecoveries() { return watchdogRecoveries; }
    public OrderGuard.AdoptOutcome lastAdopt() { return lastAdopt; }
    public OperationOutcome outcome() { return outcome; }
    public List<LateInjections.Record> lateInjections() { return lateInjections; }

    /** Mutable legacy result objects are recreated, never retained by this publication. */
    public List<TableResult> results() { return tables.values().stream().map(OperationOutcome.TableSummary::mutable).toList(); }
    public TableResult result(String table) {
        var value = tables.get(table); return value == null ? null : value.mutable();
    }
    public Map<String, TableResult> resultMap() {
        Map<String, TableResult> copy = new LinkedHashMap<>();
        tables.forEach((id, value) -> copy.put(id, value.mutable()));
        return Collections.unmodifiableMap(copy);
    }
    public LayoutPayload payload() {
        return status != Status.READY || frozen.isEmpty() ? null : LayoutPayload.of(new LinkedHashMap<>(frozen), label, fingerprint);
    }
    public Map<String, Object> health() {
        Map<String, Object> health = new LinkedHashMap<>();
        health.put("state", status.name());
        health.put("generation", layoutGeneration); // existing report alias
        health.put("layoutGeneration", layoutGeneration);
        health.put("stateRevision", stateRevision);
        health.put("operationId", operationId);
        health.put("phase", phase); health.put("serverActive", serverActive);
        health.put("frozenFingerprint", fingerprint); health.put("frozenTables", frozen);
        health.put("auditFailures", tables.values().stream().filter(table -> "FAILED".equals(table.status()))
                .map(table -> Map.of("table", table.table(), "failureCode", table.failureCode().name(),
                        "stage", table.failureStage(), "error", table.error() == null ? "" : table.error())).toList());
        if (issue != null) health.put("issue", issue.details());
        if (lastRecoveredIssue != null) health.put("lastRecoveredIssue", lastRecoveredIssue.details());
        health.put("watchdogRecoveries", watchdogRecoveries);
        if (!incident.isBlank()) health.put("lastIncident", incident);
        if (outcome != null) health.put("operation", outcome);
        return Collections.unmodifiableMap(health);
    }

    /** Method-local mutation workspace, discarded after one atomic state publication. */
    static final class Builder {
        long layoutGeneration, stateRevision, operationId;
        String phase = "boot", fingerprint = "og1-pending", label = "og1[启动中]", incident = "";
        Status status = Status.PREPARING;
        boolean serverActive;
        CoreProfile coreProfile = CoreProfile.pending();
        Map<String, List<String>> frozen = Map.of();
        Map<String, OperationOutcome.TableSummary> tables = Map.of();
        LayoutIssue issue;
        LayoutIssue lastRecoveredIssue;
        long watchdogRecoveries;
        OrderGuard.AdoptOutcome lastAdopt;
        OperationOutcome outcome;
        List<LateInjections.Record> lateInjections = List.of();
        Builder() { }
        Builder(LayoutState source) {
            layoutGeneration = source.layoutGeneration; stateRevision = source.stateRevision;
            operationId = source.operationId; phase = source.phase; fingerprint = source.fingerprint;
            label = source.label; incident = source.incident; status = source.status;
            serverActive = source.serverActive; coreProfile = source.coreProfile; frozen = source.frozen;
            tables = source.tables; issue = source.issue; lastAdopt = source.lastAdopt;
            lastRecoveredIssue = source.lastRecoveredIssue; watchdogRecoveries = source.watchdogRecoveries;
            outcome = source.outcome; lateInjections = source.lateInjections;
        }
        LayoutState build() { return new LayoutState(this); }
    }
}
