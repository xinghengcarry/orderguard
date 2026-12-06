package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.report.TableResult;
import java.util.*;

/** One completed operation's immutable diagnostics; does not own mutable tables. */
public record OperationOutcome(long inputLayoutGeneration, long operationId, Status status,
                               FailureCode code, boolean publishable,
                               Map<String, TableSummary> tables) {
    public enum Status { SUCCESS, PARTIAL_SUCCESS, RECOVERED, PREFLIGHT_FAILED, WRITE_FAILED, ROLLBACK_FAILED }
    public OperationOutcome {
        Objects.requireNonNull(status); Objects.requireNonNull(code);
        tables = Collections.unmodifiableMap(new LinkedHashMap<>(tables));
    }

    public static OperationOutcome from(long generation, long operationId, Map<String, TableResult> results,
                                        boolean failed, boolean preflightFailed, FailureCode fallback) {
        Map<String, TableSummary> summaries = new LinkedHashMap<>();
        results.forEach((id, result) -> summaries.put(id, TableSummary.of(result)));
        // Independent audit failures must not hide a subsequent mutation or rollback failure.
        TableResult primary = results.values().stream().filter(r -> "FAILED".equals(r.status))
                .max(Comparator.comparingInt(r -> r.failureCode == FailureCode.ROLLBACK_CONFLICT ? 3
                        : "write".equals(r.failureStage) || "postflight".equals(r.failureStage) ? 2 : 1)).orElse(null);
        FailureCode code = primary != null && primary.failureCode != FailureCode.NONE ? primary.failureCode
                : failed ? fallback : FailureCode.NONE;
        boolean mutationFailed = primary != null && ("write".equals(primary.failureStage) || "postflight".equals(primary.failureStage));
        Status status = !failed ? code == FailureCode.NONE ? Status.SUCCESS : Status.PARTIAL_SUCCESS : code == FailureCode.ROLLBACK_CONFLICT
                ? Status.ROLLBACK_FAILED : preflightFailed && !mutationFailed ? Status.PREFLIGHT_FAILED : Status.WRITE_FAILED;
        return new OperationOutcome(generation, operationId, status, code, !failed, summaries);
    }

    /** Deep value snapshot, including the original error message as evidence only. */
    public record TableSummary(String table, String mode, String status, boolean rewritable,
                               List<String> before, List<String> after, int moved, int holes, int rawSize,
                               List<String> duplicates, String contentBefore, String contentAfter,
                               boolean contentIntact, List<String> notes, String error,
                               FailureCode failureCode, String failureStage) {
        public TableSummary {
            before = List.copyOf(before); after = List.copyOf(after);
            duplicates = List.copyOf(duplicates); notes = List.copyOf(notes);
            Objects.requireNonNull(failureCode); Objects.requireNonNull(failureStage);
        }
        public static TableSummary of(TableResult result) {
            return new TableSummary(result.table, result.mode, result.status, result.rewritable,
                    result.before, result.after, result.moved, result.holes, result.rawSize,
                    result.duplicates, result.contentBefore, result.contentAfter, result.contentIntact,
                    result.notes, result.error, result.failureCode, result.failureStage);
        }
        public TableResult mutable() {
            TableResult result = new TableResult(table, mode);
            result.status = status; result.rewritable = rewritable;
            result.before = before; result.after = after; result.moved = moved;
            result.holes = holes; result.rawSize = rawSize; result.duplicates = duplicates;
            result.contentBefore = contentBefore; result.contentAfter = contentAfter;
            result.contentIntact = contentIntact; result.notes.addAll(notes); result.error = error;
            result.failureCode = failureCode; result.failureStage = failureStage;
            return result;
        }
    }
}
