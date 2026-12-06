import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.core.CoreNativeOrder;
import com.immortaladdon.orderguard.core.CoreProfiles;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Source coordinator + captured real core tables. No Forge lifecycle or game launch. */
public final class LayoutRecoveryHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--review".equals(args[0])) review();
        else if (args.length > 0) actual(Path.of(args[0]));
        else { isolation(); modes(); watchdog(); }
        System.out.println("LAYOUT RECOVERY PASS (" + checks + " checks; " + (args.length > 0 && "--review".equals(args[0])
                ? "handoff boundary review" : args.length > 0 ? "actual core snapshots" : "fault injection") + ")");
    }
    private static void review() {
        var debuff = fake("debuff", false); debuff.failBaseline = true;
        var profession = fake("profession", true); var talent = fake("talent", true); talent.failWriteOnce = true;
        var local = Normalization.run(List.of(debuff, profession, talent), config(), true);
        check(local.failed() && local.outcome().status() == OperationOutcome.Status.WRITE_FAILED,
                "independent audit preflight failure cannot disguise a later actual write failure: " + local.outcome());
        check(local.outcome().code() == FailureCode.TABLE_WRITE_FAILED, "primary failure identifies mutation rather than independent audit");

        for (String mode : List.of("canonical", "audit")) {
            var empty = new MemoryTable("tags", true, List.of(), List.of());
            var c = config(); c.tableModes.put("tags", mode);
            local = Normalization.run(List.of(empty), c, true);
            check(!local.failed() && local.frozen().containsKey("tags") && local.frozen().get("tags").isEmpty(),
                    "verified empty " + mode + " identity is included in published table set");
            check(!HostAlignment.run(List.of(empty), c, local.frozen()).failed() && empty.writes == 0,
                    "empty " + mode + " payload is accepted without writes");
        }

        profession = fake("profession", true); talent = fake("talent", true);
        var c = config(); c.lockCoreSegment = false; c.tableModes.put("talent", "audit");
        var readonly = talent; profession.afterWrite = readonly::swap;
        local = Normalization.run(List.of(profession, talent), c, true);
        check(local.failed() && !local.outcome().publishable() && "postflight".equals(local.tables().get("talent").failureStage),
                "canonical callback changing read-only peer suppresses stale actual layout publication");
        check(talent.writes == 0, "postflight never violates audit no-write policy");

        profession = fake("profession", true); talent = fake("talent", true);
        var transientPeer = talent; profession.afterWrite = () -> transientPeer.failReads = 1;
        local = Normalization.run(List.of(profession, talent), c, true);
        check(!local.failed() && local.frozen().size() == 2 && talent.writes == 0,
                "transient final read recovers finitely without suppressing valid audit publication");
        check(local.tables().get("talent").notes.stream().anyMatch(note -> note.contains("有限复核")),
                "final read recovery leaves diagnostic evidence");

        profession = fake("profession", true); talent = fake("talent", true); var tags = fake("tags", true);
        var earlier = profession; tags.afterWrite = earlier::swap;
        local = Normalization.run(List.of(profession, talent, tags), config(), true);
        check(local.failed() && !local.frozen().containsKey("profession"), "later independent group cannot invalidate earlier frozen identity unnoticed");

        profession = fake("profession", true); talent = fake("talent", true);
        c = config(); c.lockCoreSegment = false; c.tableModes.put("profession", "audit");
        readonly = profession; talent.afterWrite = readonly::swap;
        var remote = new LinkedHashMap<String,List<String>>();
        remote.put("profession", profession.keys()); remote.put("talent", List.of("CORE", "a", "z"));
        var host = HostAlignment.run(List.of(profession, talent), c, remote);
        check(host.failed() && !host.preflightFailed() && host.applied().isEmpty(), "host callback cannot publish stale audit identity");
        check(talent.keys().equals(List.of("CORE", "z", "a")) && profession.writes == 0, "host restores attempted canonical writes while preserving read-only evidence");

        var audit = fake("tags", true); c = config(); c.lockCoreSegment = false; c.tableModes.put("tags", "audit");
        local = Normalization.run(List.of(audit), c, true);
        check(!local.failed() && local.frozen().get("tags").equals(List.of("CORE", "z", "a")) && audit.writes == 0,
                "audit advertises verified actual identity rather than hypothetical canonical plan");
        c.reorder = false;
        local = Normalization.run(List.of(audit), c, true);
        check(!local.failed() && local.frozen().isEmpty() && audit.writes == 0, "explicit reorder=false remains no-write and no layout advertisement");

        reset(); profession = fake("profession", true); talent = fake("talent", true); debuff = fake("debuff", false); debuff.failRead = true;
        for (var table : List.of(profession, talent, debuff)) Tables.TEST.put(table.id(), table);
        OrderGuard.normalize("review-partial", true);
        talent.failReads = 1;
        check(!OrderGuard.drifted() && OrderGuard.state().outcome().status() == OperationOutcome.Status.RECOVERED,
                "watchdog restores verified frozen layout even with unrelated retained audit failure");
        check(OrderGuard.state().outcome().code() == FailureCode.READ_FAILED
                && !((List<?>)OrderGuard.health().get("auditFailures")).isEmpty(), "watchdog recovery retains independent audit diagnostics");

        reset(); debuff = fake("debuff", false); debuff.failBaseline = true; profession = fake("profession", true); profession.failWriteOnce = true;
        Tables.TEST.put("debuff", debuff); Tables.TEST.put("profession", profession);
        OrderGuard.normalize("review-primary-incident", true);
        check(OrderGuard.state().issue().table().equals("profession")
                && OrderGuard.state().issue().failureCode().equals("TABLE_WRITE_FAILED"), "coordinator incident code, table and message identify same primary failure");

        reset(); debuff = fake("debuff", false); debuff.failRead = true; profession = fake("profession", true);
        tags = fake("tags", true); var unreadableEarlier = profession;
        tags.afterWrite = () -> unreadableEarlier.failRead = true;
        for (var table : List.of(debuff, profession, tags)) Tables.TEST.put(table.id(), table);
        OrderGuard.normalize("review-primary-same-code", true);
        check(OrderGuard.state().issue().table().equals("profession")
                && OrderGuard.state().issue().failureCode().equals("READ_FAILED"), "same READ_FAILED code still selects post-write table rather than unrelated audit failure");
    }
    private static void isolation() {
        var profession = fake("profession", true); var talent = fake("talent", true);
        var tags = fake("tags", true); var debuff = fake("debuff", false);
        debuff.failBaseline = true;
        var run = Normalization.run(List.of(profession, talent, tags, debuff), config(), true);
        check(!run.failed() && run.frozen().size() == 3, "independent audit failure leaves all three sorting tables publishable");
        check(run.outcome().status() == OperationOutcome.Status.PARTIAL_SUCCESS && run.outcome().publishable(), "partial success is explicit and publishable");
        check(run.tables().get("debuff").status.equals("FAILED") && run.outcome().code() == FailureCode.BASELINE_READ_FAILED, "failed audit evidence and exact failure code remain");
        check(profession.writes == 1 && talent.writes == 1 && tags.writes == 1 && debuff.writes == 0, "all real sorting dependencies execute without touching audit");

        profession = fake("profession", true); talent = fake("talent", true); tags = fake("tags", true);
        talent.failRead = true;
        run = Normalization.run(List.of(profession, talent, tags), config(), true);
        check(run.failed() && !run.outcome().publishable(), "career dependency failure blocks complete layout publication");
        check(profession.writes == 0 && talent.writes == 0 && tags.writes == 1, "career preflight failure is joint but independent tags still sort");
        check(run.frozen().keySet().equals(Set.of("tags")), "successful independent evidence retained without pretending complete readiness");
        check(talent.reads <= 4, "persistent read retry count is finite");

        profession = fake("profession", true); talent = fake("talent", true); tags = fake("tags", true);
        talent.failWriteOnce = true;
        run = Normalization.run(List.of(profession, talent, tags), config(), true);
        check(run.failed() && profession.keys().equals(List.of("CORE", "z", "a")), "later career write failure restores earlier profession order");
        check(tags.keys().equals(List.of("CORE", "a", "z")), "career rollback does not cancel independent tags sorting");

        profession = fake("profession", true); talent = fake("talent", true); tags = fake("tags", true);
        tags.failWriteOnce = true;
        run = Normalization.run(List.of(profession, talent, tags), config(), true);
        check(run.failed() && !run.outcome().publishable(), "failed synchronized tags cannot report full ready");
        check(profession.keys().equals(List.of("CORE", "a", "z")) && talent.keys().equals(List.of("CORE", "a", "z")), "tags failure preserves successful career transaction");

        var transientRead = fake("tags", true); transientRead.failReads = 1;
        run = Normalization.run(List.of(transientRead), config(), true);
        check(!run.failed() && transientRead.keys().equals(List.of("CORE", "a", "z")), "single capture read failure recovers in bounded retry");
        check(run.tables().get("tags").notes.stream().anyMatch(note -> note.contains("有限复核")), "recovered read incident remains visible in table notes");
        var audit = fake("tags", true); audit.failRead = true; var c = config(); c.tableModes.put("tags", "audit");
        run = Normalization.run(List.of(audit), c, true);
        check(run.failed() && !run.outcome().publishable(), "unverified advertised audit table does not disappear into READY");
    }
    private static void modes() {
        var profession = fake("profession", true); var talent = fake("talent", true);
        var c = config(); c.tableModes.put("profession", "audit"); c.lockCoreSegment = false;
        var remote = new LinkedHashMap<String,List<String>>();
        remote.put("profession", profession.keys()); remote.put("talent", List.of("CORE", "a", "z"));
        var run = HostAlignment.run(List.of(profession, talent), c, remote);
        check(!run.failed() && profession.writes == 0 && talent.writes == 1, "audit client accepts verified identical host layout while canonical peer aligns");
        check(run.applied().get("profession").equals(remote.get("profession")), "read-only actual layout is represented in negotiated fingerprint");
        c.tableModes.put("profession", "canonical");
        run = HostAlignment.run(List.of(profession, talent), c, remote);
        check(!run.failed(), "canonical client accepts actual host audit order");
        c.tableModes.put("profession", "audit"); remote.put("profession", List.of("CORE", "a", "z"));
        int writes = profession.writes;
        run = HostAlignment.run(List.of(profession, talent), c, remote);
        check(run.failed() && run.preflightFailed() && profession.writes == writes, "different audit layout is rejected without violating no-write policy");
        remote.put("profession", List.of("CORE", "MISSING", "z"));
        run = HostAlignment.run(List.of(profession, talent), c, remote);
        check(run.failed() && run.missing().contains("profession:MISSING"), "mode accommodation never overlooks missing host identity");
        remote.remove("profession"); c.tableModes.put("profession", "canonical");
        check(HostAlignment.run(List.of(profession, talent), c, remote).failed(), "absent host actual identity table cannot be inferred from mode");
    }
    private static void watchdog() {
        reset();
        var profession = fake("profession", true); var talent = fake("talent", true); var tags = fake("tags", true);
        for (var table : List.of(profession, talent, tags)) Tables.TEST.put(table.id(), table);
        OrderGuard.normalize("recovery-test", true);
        var ready = OrderGuard.state(); long generation = ready.layoutGeneration();
        int writes = profession.writes + talent.writes + tags.writes;
        talent.failReads = 1;
        check(!OrderGuard.drifted(), "watchdog single read failure recovers within three observations");
        check(OrderGuard.state().outcome().status() == OperationOutcome.Status.RECOVERED && OrderGuard.state().watchdogRecoveries() == 1, "recovery is explicit rather than concealed success");
        check(OrderGuard.state().lastRecoveredIssue().failureCode().equals("READ_FAILED"), "read incident retained after active issue cleared");
        check(OrderGuard.state().layoutGeneration() == generation && OrderGuard.state().frozen().equals(ready.frozen()), "recovery preserves authoritative frozen generation");
        check(OrderGuard.state().payload() != null && OrderGuard.state().issue() == null, "recovered exact frozen layout becomes publishable");
        talent.swap();
        check(OrderGuard.drifted() && OrderGuard.state().payload() == null, "persistent real reorder remains blocked");
        var drift = OrderGuard.state(); OrderGuard.drifted();
        check(OrderGuard.state() == drift, "persistent drift does not create endless new operations or incidents");
        talent.swap(); tags.swap();
        check(OrderGuard.drifted(), "one repaired table does not hide drift in another frozen table");
        tags.swap();
        check(!OrderGuard.drifted() && OrderGuard.state().watchdogRecoveries() == 2, "later full exact restoration recovers instead of permanent lockout");
        check(OrderGuard.state().frozen().equals(ready.frozen()) && OrderGuard.state().layoutGeneration() == generation, "no new layout learned from transient drift");
        check(profession.writes + talent.writes + tags.writes == writes, "watchdog recovery never writes or reorders live tables");
        check(OrderGuard.state().health().containsKey("lastRecoveredIssue"), "health exposes retained recovered incident");
        var debuff = fake("debuff", false); debuff.failRead = true; Tables.TEST.put("debuff", debuff);
        OrderGuard.normalize("partial-audit", true);
        check(OrderGuard.state().status() == LayoutState.Status.READY && OrderGuard.state().outcome().status() == OperationOutcome.Status.PARTIAL_SUCCESS, "actual coordinator distinguishes usable sorting from failed audit");
        check(!((List<?>)OrderGuard.health().get("auditFailures")).isEmpty(), "READY health explicitly exposes independent audit failures");
    }
    private static void actual(Path core) throws Exception {
        reset();
        Map<String,byte[]> raw = new LinkedHashMap<>();
        try (var archive = new ZipFile(core.toFile())) {
            for (String entry : CoreProfiles.CLASSES) raw.put(entry, archive.getInputStream(archive.getEntry(entry)).readAllBytes());
        }
        Map<String,List<String>> nativeOrder = CoreNativeOrder.read(raw);
        for (String type : List.of("ProfessionTable", "TalentTable", "TagTable")) {
            var live = (ManagedTable)Class.forName("com.immortaladdon.orderguard.table." + type).getConstructor().newInstance();
            Snapshot captured = live.snapshot(false, new ArrayList<>());
            check(captured.keys().equals(nativeOrder.get(live.id())), "actual unmodified core snapshot equals raw native baseline: " + live.id());
            var table = new MemoryTable(live.id(), true, nativeOrder.get(live.id()), captured.entries);
            Tables.TEST.put(table.id(), table);
        }
        OrderGuard.normalize("actual-core-snapshots", true);
        check(OrderGuard.state().status() == LayoutState.Status.READY && OrderGuard.state().frozen().size() == 3, "actual core profession/talent/tags snapshots normalize and publish");
        var frozen = OrderGuard.frozen(); long generation = OrderGuard.generation();
        var talent = (MemoryTable)Tables.TEST.get("talent"); talent.failReads = 1;
        check(!OrderGuard.drifted() && OrderGuard.state().outcome().status() == OperationOutcome.Status.RECOVERED, "actual snapshot watchdog read failure recovers");
        var tags = (MemoryTable)Tables.TEST.get("tags"); tags.swap();
        check(OrderGuard.drifted(), "actual tags snapshot reorder is retained as drift");
        tags.swap();
        check(!OrderGuard.drifted() && OrderGuard.frozen().equals(frozen) && OrderGuard.generation() == generation, "actual full snapshot restoration recovers without learning baseline");
        check(Tables.TEST.values().stream().map(table -> (MemoryTable)table).allMatch(table -> table.writes == 0), "real core snapshot probe performs zero live or in-memory table writes");
        System.out.println("ACTUAL SNAPSHOT COUNTS " + frozen.entrySet().stream().map(entry -> entry.getKey() + "=" + entry.getValue().size()).toList());
    }
    private static void reset() {
        Tables.TEST.clear(); var c = OrderGuardMod.config;
        c.enabled = c.reorder = c.adoptHostLayout = c.lockCoreSegment = true;
        c.writeReport = c.strictFullMatch = c.semanticTalentOrder = false;
        c.dlcOrder = List.of(); c.pins.clear(); c.tableModes.clear();
    }
    private static OrderGuardConfig config() { var c = OrderGuardConfig.defaults(); c.writeReport = false; return c; }
    private static MemoryTable fake(String id, boolean rewritable) {
        List<Entry> entries = new ArrayList<>();
        for (String key : List.of("CORE", "z", "a")) entries.add(new Entry(key, key, new Object(), entries.size(), entries.size()));
        return new MemoryTable(id, rewritable, List.of("CORE"), entries);
    }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private static final class MemoryTable implements ManagedTable {
        final String id; final boolean rewritable; final List<String> baseline;
        List<Entry> entries; int writes, reads, failReads; boolean failRead, failBaseline, failWriteOnce;
        Runnable afterWrite;
        MemoryTable(String id, boolean rewritable, List<String> baseline, List<Entry> entries) {
            this.id = id; this.rewritable = rewritable; this.baseline = List.copyOf(baseline); this.entries = new ArrayList<>(entries);
        }
        public String id() { return id; } public String describe() { return id; } public boolean rewritable() { return rewritable; }
        public List<String> baseline() { if (failBaseline) throw new IllegalStateException("isolated native audit parse fault"); return baseline; }
        public Snapshot snapshot(boolean caches, List<String> notes) {
            reads++; if (failRead || failReads-- > 0) throw new IllegalStateException("injected read fault");
            return new Snapshot(entries, entries.size(), List.of(), List.of(), entries);
        }
        public boolean needsWrite(Snapshot before, List<Entry> ordered) { return !before.matchesOrder(ordered); }
        public Undo checkpoint(Snapshot before) {
            List<Entry> original = entries;
            return notes -> entries = original;
        }
        public void apply(Snapshot before, List<Entry> ordered, List<String> notes) {
            writes++; if (failWriteOnce) { failWriteOnce = false; throw new IllegalStateException("injected dependent table write fault"); }
            reorder(ordered);
            if (afterWrite != null) afterWrite.run();
        }
        void reorder(List<Entry> ordered) {
            var next = new ArrayList<Entry>();
            for (Entry entry : ordered) next.add(new Entry(entry.key, entry.tieBreak, entry.element, next.size(), next.size(), entry.metadata));
            entries = next;
        }
        void swap() { var next = new ArrayList<>(entries); Collections.reverse(next); reorder(next); }
        List<String> keys() { return entries.stream().map(entry -> entry.key).toList(); }
    }
}
