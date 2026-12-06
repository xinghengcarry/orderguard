import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.nio.file.*;
import java.util.*;

/** 服务直接接受测试表；不替换全局注册表，不加载 Forge 生命周期。 */
public final class ArchitectureHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        OrderGuardConfig config = OrderGuardConfig.defaults(); config.writeReport = false;
        FakeTable first = new FakeTable("first", "CORE", "z", "a");
        FakeTable second = new FakeTable("second", "CORE", "y", "b");
        List<ManagedTable> tables = List.of(first, second);
        var result = Normalization.run(tables, config, true);
        check(!result.failed() && first.keys().equals(List.of("CORE", "a", "z")), "local service works with explicit dependencies");
        check(first.reads <= 6 && second.reads <= 6 && first.cacheReads <= 4 && second.cacheReads <= 4,
                "guarded rollback receipt plus one cache-free final attestation remain bounded: reads="
                        + first.reads + "/" + second.reads + ", caches=" + first.cacheReads + "/" + second.cacheReads);
        check(new ArrayList<>(result.frozen().keySet()).equals(List.of("first", "second")), "fingerprint table order remains insertion order");
        var frozen = result.frozen();
        rejects(() -> frozen.clear(), "batch layout map immutable");
        rejects(() -> frozen.get("first").clear(), "batch layout sequences immutable");

        int writes = first.writes; first.reads = second.reads = 0;
        result = Normalization.run(tables, config, false);
        check(first.writes == writes && first.reads == 1 && second.reads == 1, "audit reads once and never writes");
        check(result.tables().values().stream().allMatch(t -> t.status.equals("AUDIT")), "audit statuses preserved");
        second.failCapture = true;
        result = Normalization.run(tables, config, true);
        check(result.failed() && first.writes == writes, "later capture failure blocks every write");
        second.failCapture = false;
        second.failBaseline = true;
        result = Normalization.run(tables, config, true);
        check(result.failed() && first.writes == writes, "baseline failure is reported and blocks every write");
        config.tableModes.put("second", "off"); second.failCapture = true;
        result = Normalization.run(tables, config, true);
        check(!result.failed() && !result.frozen().containsKey("second"), "off table failure excluded from enforcement");
        second.failCapture = second.failBaseline = false; config.tableModes.clear();
        config.reorder = false;
        writes = first.writes;
        result = Normalization.run(tables, config, true);
        check(!result.failed() && first.writes == writes && result.frozen().isEmpty(), "global audit switch prevents writes and freezes");

        config.reorder = true;
        List<String> trace = new ArrayList<>(); first.trace = second.trace = trace;
        Map<String, List<String>> remote = new LinkedHashMap<>();
        remote.put("first", List.of("CORE", "z", "a")); remote.put("second", List.of("CORE", "y", "b"));
        second.failBaseline = true;
        var rejected = HostAlignment.run(tables, config, remote);
        check(rejected.failed() && rejected.preflightFailed() && trace.isEmpty(), "host baseline failure prevents all writes");
        second.failBaseline = false;
        var aligned = HostAlignment.run(tables, config, remote);
        check(!aligned.failed() && aligned.applied().equals(remote), "host service accepts explicit layout without network state");
        Normalization.run(tables, config, true);
        trace.clear(); second.failNextWrite = true;
        aligned = HostAlignment.run(tables, config, remote);
        check(aligned.failed() && !aligned.preflightFailed() && aligned.applied().isEmpty(), "failed host operation publishes no partial layout");
        check(trace.equals(List.of("first", "second", "second", "first")), "rollback visits every attempted table in reverse order");
        check(first.keys().equals(List.of("CORE", "a", "z")) && second.keys().equals(List.of("CORE", "b", "y")), "rollback restores original content and order");

        Path root = Path.of("src/main/java/com/immortaladdon/orderguard");
        for (String packageName : List.of("runtime", "sort")) {
            try (var files = Files.list(root.resolve(packageName))) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    check(!source.contains("import com.immortaladdon.orderguard.OrderGuard;")
                            && !source.contains("import com.immortaladdon.orderguard.OrderGuardMod;"), "services do not depend on global facade: " + file.getFileName());
                }
            }
        }
        System.out.println("ARCHITECTURE PASS (" + checks + " checks)");
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (UnsupportedOperationException expected) { check(true, name); return; }
        throw new AssertionError(name);
    }
    private static final class FakeTable implements ManagedTable {
        final String id; List<Entry> entries = new ArrayList<>();
        int reads, cacheReads, writes; boolean failCapture, failBaseline, failNextWrite;
        List<String> trace = new ArrayList<>();
        FakeTable(String id, String... keys) {
            this.id = id;
            for (int i = 0; i < keys.length; i++) entries.add(new Entry(keys[i], keys[i], new Object(), i, i));
        }
        public String id() { return id; }
        public String describe() { return id; }
        public boolean rewritable() { return true; }
        public List<String> baseline() {
            if (failBaseline) throw new IllegalStateException("baseline failure");
            return List.of("CORE");
        }
        public Snapshot snapshot(boolean caches, List<String> notes) {
            reads++; if (caches) cacheReads++;
            if (failCapture) throw new IllegalStateException("capture failure");
            return new Snapshot(entries, entries.size(), List.of(), List.of());
        }
        public void apply(Snapshot before, List<Entry> ordered, List<String> notes) {
            writes++; trace.add(id);
            if (failNextWrite) { failNextWrite = false; throw new IllegalStateException("write failure"); }
            entries = new ArrayList<>();
            for (int i = 0; i < ordered.size(); i++) {
                Entry old = ordered.get(i); entries.add(new Entry(old.key, old.tieBreak, old.element, i, i, old.metadata));
            }
        }
        List<String> keys() { return entries.stream().map(e -> e.key).toList(); }
    }
}
