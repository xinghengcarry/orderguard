import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.*;
import java.util.*;

/** Real coordinator/state with controllable tables: failures and readers are independent. */
public final class LayoutStateHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Tables.TEST.clear();
        FakeTable profession = table("profession", "NONE", "A", "B");
        FakeTable talent = table("talent", "a", "b");
        OrderGuardMod.config.lockCoreSegment = true;
        OrderGuardMod.config.writeReport = false;
        LayoutState initial = OrderGuard.state();
        OrderGuard.normalize("commonSetup", false);
        LayoutState observed = OrderGuard.state();
        check(observed.layoutGeneration() == initial.layoutGeneration(), "read-only startup does not invent a layout generation");
        check(observed.stateRevision() > initial.stateRevision() && observed.status() == LayoutState.Status.PREPARING,
                "observation advances revision while preserving PREPARING");
        OrderGuard.normalize("loadComplete", true);
        LayoutState ready = OrderGuard.state();
        check(ready.status() == LayoutState.Status.READY && ready.layoutGeneration() == initial.layoutGeneration() + 1, "one full layout publication advances generation");
        check(ready.payload().fingerprint.equals(ready.fingerprint()) && ready.payload().tables.equals(ready.frozen()), "payload and view use one revision");
        check(ready.health().get("layoutGeneration").equals(ready.layoutGeneration())
                && ready.health().get("stateRevision").equals(ready.stateRevision()), "health carries matching publication identity");
        rejects(() -> ready.frozen().clear(), "frozen map immutable");
        rejects(() -> ready.frozen().get("talent").clear(), "frozen nested identities immutable");
        rejects(() -> ready.tables().clear(), "diagnostic map immutable");
        rejects(() -> ready.tables().get("talent").notes().add("external"), "nested diagnostic lists immutable");
        rejects(() -> ready.outcome().tables().clear(), "operation result immutable");
        ready.result("talent").notes.add("legacy mutation");
        check(!ready.result("talent").notes.contains("legacy mutation"), "legacy copy cannot mutate retained publication");
        var payload = payload(Map.of("profession", List.of("NONE", "A", "B"), "talent", List.of("a", "MISSING", "b")));
        int writes = profession.writes + talent.writes;
        var rejected = OrderGuard.adoptFromHost(payload);
        LayoutState preflight = OrderGuard.state();
        check(rejected.failed && profession.writes + talent.writes == writes, "host preflight failure does not mutate any table");
        check(preflight.layoutGeneration() == ready.layoutGeneration() && preflight.stateRevision() > ready.stateRevision(), "failed operation changes revision only");
        check(preflight.status() == LayoutState.Status.READY && preflight.payload() != null, "untouched prior healthy layout remains publishable");
        check(preflight.outcome().status() == OperationOutcome.Status.PREFLIGHT_FAILED && !preflight.outcome().publishable(), "operation failure distinct from previous layout health");
        var stale = OrderGuard.beginOperation("first-login");
        var current = OrderGuard.beginOperation("second-login");
        check(!OrderGuard.matches(stale) && OrderGuard.matches(current), "new session invalidates old token with same layout generation");
        LayoutState beforeStale = OrderGuard.state();
        var good = LayoutPayload.of(new LinkedHashMap<>(ready.frozen()), ready.label(), ready.fingerprint());
        check(OrderGuard.adoptFromHost(good, stale).failed && OrderGuard.state() == beforeStale, "stale callback cannot publish diagnostics or write tables");
        check(OrderGuard.canRestoreLocal(current), "matching operation and generation can restore before world starts");
        OrderGuard.sealServerLayout();
        check(!OrderGuard.canRestoreLocal(current), "sealed world blocks delayed restore");
        try { OrderGuard.normalize("command", true); throw new AssertionError("world accepted reorder"); }
        catch (OrderGuard.LayoutLockedException expected) { checks++; }
        check(OrderGuard.state().layoutGeneration() == ready.layoutGeneration(), "refused write leaves layout generation unchanged");
        OrderGuard.releaseServerLayout();
        talent.swap();
        check(OrderGuard.drifted(), "watchdog sees real table reorder");
        LayoutState drift = OrderGuard.state();
        check(drift.status() == LayoutState.Status.DRIFTED && drift.layoutGeneration() == ready.layoutGeneration(), "drift advances diagnostics without accepting new layout");
        check(drift.frozen().equals(ready.frozen()) && drift.payload() == null, "drift preserves frozen evidence and suppresses payload");
        check(drift.issue().failureCode().equals(FailureCode.DRIFT_REORDER.name()), "drift typed code independent of display text");
        OrderGuard.normalize("report", false);
        check(OrderGuard.state().status() == LayoutState.Status.DRIFTED && OrderGuard.state().frozen().equals(ready.frozen()), "audit cannot bless drift as a new baseline");
        OrderGuard.normalize("repair-before-world", true);
        check(OrderGuard.state().status() == LayoutState.Status.READY, "explicit pre-world normalization repairs drift");
        long beforeFailureGeneration = OrderGuard.generation();
        talent.failRead = true;
        OrderGuard.normalize("read-failure", true);
        LayoutState failed = OrderGuard.state();
        check(failed.layoutGeneration() == beforeFailureGeneration && failed.degraded() && failed.payload() == null, "read failure does not publish a generation or payload");
        check(failed.outcome().code() == FailureCode.READ_FAILED && failed.issue().failureCode().equals("READ_FAILED"), "read failure carries typed code into state");
        check(ready.status() == LayoutState.Status.READY && ready.payload() != null && ready.tables().get("talent").status().equals("UNCHANGED"), "retained old snapshot remains immutable across failures");
        talent.failRead = false;
        OrderGuard.normalize("repair", true);
        OrderGuardMod.config.lockCoreSegment = false;
        talent.failWrite = true;
        var changed = payload(Map.of("profession", List.of("NONE", "B", "A"), "talent", List.of("b", "a")));
        long lastGeneration = OrderGuard.generation();
        check(OrderGuard.adoptFromHost(changed).failed && OrderGuard.degraded(), "later-table write failure marks layout unavailable");
        check(OrderGuard.generation() == lastGeneration && OrderGuard.payload() == null, "uncertain partial operation cannot publish previous payload");
        check(profession.keys().equals(List.of("NONE", "A", "B")), "earlier table restored in reverse rollback");
        check(OrderGuard.state().outcome().status() != OperationOutcome.Status.SUCCESS, "failed commit retained as explicit operation result");
        LayoutState retainedFailure = OrderGuard.state();
        talent.swap();
        check(OrderGuard.drifted() && OrderGuard.drifted(), "watchdog continues to report failed scene mismatch");
        check(OrderGuard.state() == retainedFailure, "repeated watchdog preserves failure identity and first incident without new revisions");
        System.out.println("LAYOUT STATE PASS (" + checks + " checks)");
    }
    private static LayoutPayload payload(Map<String,List<String>> data) {
        LinkedHashMap<String,List<String>> ordered = new LinkedHashMap<>();
        for (String id : List.of("profession", "talent", "tags")) if (data.containsKey(id)) ordered.put(id, data.get(id));
        return LayoutPayload.of(ordered, "test", Fingerprint.hash(ordered));
    }
    private static FakeTable table(String id, String... keys) { var table = new FakeTable(id, List.of(keys)); Tables.TEST.put(id, table); return table; }
    private static void rejects(Runnable action, String name) {
        try { action.run(); throw new AssertionError(name); }
        catch (UnsupportedOperationException expected) { checks++; }
    }
    private static void check(boolean value, String name) { checks++; if (!value) throw new AssertionError(name); }
    private static final class FakeTable implements ManagedTable {
        final String id; final List<String> baseline; List<Entry> entries = new ArrayList<>(); int writes;
        boolean failRead, failWrite;
        FakeTable(String id, List<String> baseline) {
            this.id = id; this.baseline = baseline;
            for (int i = 0; i < baseline.size(); i++) entries.add(new Entry(baseline.get(i), baseline.get(i), new Object(), i, i));
        }
        public String id() { return id; } public boolean rewritable() { return true; }
        public List<String> baseline() { return baseline; } public String describe() { return id; }
        public Snapshot snapshot(boolean caches, List<String> notes) {
            if (failRead) throw new IllegalStateException("display wording deliberately has no classifying terms");
            return new Snapshot(entries, entries.size(), List.of(), List.of());
        }
        public void apply(Snapshot before, List<Entry> ordered, List<String> notes) {
            writes++; if (failWrite) throw new IllegalStateException("later-table injected failure");
            List<Entry> next = new ArrayList<>();
            for (int i = 0; i < ordered.size(); i++) { Entry entry = ordered.get(i); next.add(new Entry(entry.key, entry.tieBreak, entry.element, i, i, entry.metadata)); }
            entries = next;
        }
        void swap() {
            Collections.reverse(entries);
            List<Entry> next = new ArrayList<>();
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                next.add(new Entry(entry.key, entry.tieBreak, entry.element, i, i, entry.metadata));
            }
            entries = next;
        }
        List<String> keys() { return snapshot(false, new ArrayList<>()).keys(); }
    }
}
