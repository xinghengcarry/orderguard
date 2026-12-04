package com.immortaladdon.orderguard.runtime;

/** Stable internal failure identity; public JSON aliases remain compatible. */
public enum FailureCode {
    NONE(""),
    CORE_PROFILE_UNSUPPORTED("CORE_UNSUPPORTED"),
    BASELINE_READ_FAILED("CORE_READ_FAILED"),
    READ_FAILED("READ_FAILED"),
    DUPLICATE_KEY("DUPLICATE_KEY"),
    PLAN_REJECTED("NORMALIZATION_FAILED"),
    SNAPSHOT_CHANGED("SNAPSHOT_CHANGED"),
    TABLE_WRITE_FAILED("NORMALIZATION_FAILED"),
    TABLE_VALIDATION_FAILED("NORMALIZATION_FAILED"),
    ROLLBACK_CONFLICT("ROLLBACK_FAILED"),
    NORMALIZATION_FAILED("NORMALIZATION_FAILED"),
    HOST_PREFLIGHT_FAILED("HOST_PREFLIGHT_FAILED"),
    PREPARATION_FAILED("PREPARATION_FAILED"),
    STALE_OPERATION("STALE_OPERATION"),
    LAYOUT_DRIFTED("DRIFT_REORDER"),
    DRIFT_APPEND("DRIFT_APPEND"),
    DRIFT_REORDER("DRIFT_REORDER"),
    DRIFT_STRUCTURE("DRIFT_STRUCTURE");

    private final String legacyCode;
    FailureCode(String legacyCode) { this.legacyCode = legacyCode; }
    public String legacyCode() { return legacyCode; }

    static FailureCode of(Throwable failure, FailureCode fallback) {
        if (failure instanceof Failure typed) return typed.code;
        if (failure instanceof SnapshotChecks.Changed) return SNAPSHOT_CHANGED;
        return fallback;
    }

    /** An explicitly classified failure, independent of display wording. */
    static final class Failure extends IllegalStateException {
        final FailureCode code;
        Failure(FailureCode code, String message) { super(message); this.code = code; }
        Failure(FailureCode code, String message, Throwable cause) { super(message, cause); this.code = code; }
    }
}
