import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** Operation identity/failure evidence without Forge lifecycle or global tables. */
public final class RuntimeOutcomeHarness {
    private static int checks;
    public static void main(String[] args) {
        var config = OrderGuardConfig.defaults(); config.writeReport = false;
        var table = new FakeTable("sample");
        var success = Normalization.run(List.of(table), config, true, 12, 91);
        check(success.outcome().inputLayoutGeneration() == 12 && success.outcome().operationId() == 91, "caller identity retained");
        check(success.outcome().status() == OperationOutcome.Status.SUCCESS && success.outcome().publishable(), "complete batch publishable");
        var snapshot = success.outcome().tables().get("sample");
        success.tables().get("sample").after = List.of("foreign");
        check(snapshot.after().equals(List.of("CORE", "a", "b")), "outcome isolated from legacy mutable query");
        check(success.tables().get("sample").after.equals(snapshot.after()), "service result isolates repeated legacy reads");
        rejects(() -> success.outcome().tables().clear(), "outcome table map immutable");
        rejects(() -> snapshot.after().clear(), "outcome sequences immutable");
        var returned = snapshot.mutable(); returned.notes.add("foreign");
        check(!snapshot.notes().contains("foreign"), "mutable legacy copy cannot alter snapshot");

        for (String message : List.of("anything", "恢复失败 字样但并非回滚", "English SNAPSHOT_CHANGED text")) {
            var first = new FakeTable("first"); var second = new FakeTable("second");
            second.captureError = message;
            var failed = Normalization.run(List.of(first, second), config, true, 12, 92);
            check(failed.failed() && first.writes == 0 && second.writes == 0, "read failure blocks whole batch");
            check(failed.outcome().code() == FailureCode.READ_FAILED && failed.outcome().status() == OperationOutcome.Status.PREFLIGHT_FAILED,
                    "read category independent of display words");
            check(!failed.outcome().publishable() && failed.frozen().isEmpty(), "read failure cannot publish layout");
        }

        var baseline = new FakeTable("baseline"); baseline.baselineError = true;
        var read = Normalization.run(List.of(baseline), config, true, 12, 93);
        check(read.outcome().code() == FailureCode.BASELINE_READ_FAILED, "baseline failure explicitly distinguished");
        var duplicate = new FakeTable("duplicate"); duplicate.add("a");
        var ambiguous = Normalization.run(List.of(duplicate), config, true, 12, 94);
        check(ambiguous.outcome().code() == FailureCode.DUPLICATE_KEY && duplicate.writes == 0, "identity ambiguity rejects before write");
        var unstable = new FakeTable("unstable"); unstable.unstable = true;
        var changed = Normalization.run(List.of(unstable), config, true, 12, 941);
        check(changed.outcome().code() == FailureCode.SNAPSHOT_CHANGED && unstable.writes == 0,
                "expired snapshot gets typed code without any write");
        check(changed.outcome().status() == OperationOutcome.Status.PREFLIGHT_FAILED, "snapshot exhaustion is preflight failure");

        var hostTable = new FakeTable("host");
        var rejected = HostAlignment.run(List.of(hostTable), config, Map.of("host", List.of("CORE", "missing")), 12, 95);
        check(rejected.preflightFailed() && hostTable.writes == 0, "host missing identity does not write");
        check(rejected.outcome().code() == FailureCode.HOST_PREFLIGHT_FAILED && !rejected.outcome().publishable(), "host rejection reports typed outcome");
        check(rejected.outcome().tables().get("host").before().equals(List.of("CORE", "b", "a")), "host evidence uses same captured round");

        var writer = new FakeTable("writer"); writer.writeError = true;
        var failedWrite = Normalization.run(List.of(writer), config, true, 12, 96);
        check(failedWrite.outcome().code() == FailureCode.TABLE_WRITE_FAILED && failedWrite.outcome().status() == OperationOutcome.Status.WRITE_FAILED,
                "write exception distinguishes attempt from preflight");
        check(!failedWrite.outcome().publishable(), "write failure cannot publish even after restoration");
        var invalid = new FakeTable("invalid"); invalid.invalidWrite = true;
        var invalidWrite = Normalization.run(List.of(invalid), config, true, 12, 961);
        check(invalidWrite.outcome().code() == FailureCode.TABLE_VALIDATION_FAILED,
                "write succeeded but failed sequence validation has distinct code");
        var unreadable = new FakeTable("unreadable"); unreadable.postWriteReadError = true;
        var unreadableWrite = Normalization.run(List.of(unreadable), config, true, 12, 962);
        check(unreadableWrite.outcome().code() == FailureCode.READ_FAILED,
                "post-write read failure does not pretend the write itself threw");
        writer = new FakeTable("writer"); writer.writeError = true; writer.rollbackError = true;
        var failedUndo = Normalization.run(List.of(writer), config, true, 12, 97);
        check(failedUndo.outcome().code() == FailureCode.ROLLBACK_CONFLICT && failedUndo.outcome().status() == OperationOutcome.Status.ROLLBACK_FAILED,
                "failed undo overrides original write category");
        check(FailureCode.ROLLBACK_CONFLICT.legacyCode().equals("ROLLBACK_FAILED"), "legacy diagnostic aliases preserved");
        System.out.println("RUNTIME OUTCOME PASS (" + checks + " checks)");
    }
    private static void check(boolean value, String name) { checks++; if (!value) throw new AssertionError(name); }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (UnsupportedOperationException expected) { check(true, name); return; }
        throw new AssertionError(name);
    }
    private static final class FakeTable implements ManagedTable {
        final String id; List<Entry> entries = new ArrayList<>(); int writes, reads;
        String captureError; boolean baselineError, writeError, rollbackError, unstable, invalidWrite, postWriteReadError;
        FakeTable(String id) { this.id = id; add("CORE"); add("b"); add("a"); }
        void add(String key) { entries.add(new Entry(key, key, new Object(), entries.size(), entries.size())); }
        public String id() { return id; }
        public String describe() { return id; }
        public boolean rewritable() { return true; }
        public List<String> baseline() { if (baselineError) throw new IllegalStateException("arbitrary baseline message"); return List.of("CORE"); }
        public Snapshot snapshot(boolean caches, List<String> notes) {
            reads++;
            if (captureError != null) throw new IllegalStateException(captureError);
            if (postWriteReadError && writes == 1 && !caches) {
                postWriteReadError = false; throw new IllegalStateException("arbitrary post-write read message");
            }
            if (unstable) {
                Entry old = entries.get(1);
                entries.set(1, new Entry(old.key, "revision-" + reads, old.element, old.index, old.ordinal, old.metadata));
            }
            return new Snapshot(entries, entries.size(), List.of(), List.of());
        }
        public void apply(Snapshot before, List<Entry> ordered, List<String> notes) {
            writes++;
            if (writeError) { writeError = false; throw new IllegalStateException("arbitrary write message"); }
            if (rollbackError) throw new IllegalStateException("arbitrary undo message");
            if (invalidWrite) { invalidWrite = false; return; }
            entries = new ArrayList<>();
            for (int i = 0; i < ordered.size(); i++) {
                Entry old = ordered.get(i); entries.add(new Entry(old.key, old.tieBreak, old.element, i, i, old.metadata));
            }
        }
    }
}
