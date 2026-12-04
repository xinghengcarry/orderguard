import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** 受控单线程回调模拟延迟初始化和外部写表，覆盖内容、引用、索引与缓存变化。 */
public final class StabilityHarness {
    private static int checks;
    public static void main(String[] args) {
        for (String mutation : List.of("add", "remove", "replace", "content", "reorder", "index", "ordinal", "cache", "enumSet")) {
            Table first = new Table("first"), second = new Table("second");
            Object replacement = new Object();
            second.onRead = () -> { if (second.reads == 1) mutate(first, mutation, replacement); };
            var result = Normalization.run(List.of(first, second), config(), true);
            check(!result.failed() && first.writes == 1 && second.writes == 1, mutation + ": replan before any writes");
            check(result.tables().get("first").notes.stream().anyMatch(note -> note.contains("第 2 轮")), mutation + ": whole batch recaptured");
            if (mutation.equals("add")) check(first.keys().contains("late"), "late insertion survives");
            if (mutation.equals("remove")) check(!first.keys().contains("b"), "late removal stays removed");
            if (mutation.equals("replace")) check(first.entries.stream().anyMatch(e -> e.element == replacement), "same-key replacement reference survives");
            if (mutation.equals("content")) check(first.entries.stream().anyMatch(e -> e.tieBreak.equals("changed")), "changed content survives");
            if (mutation.equals("cache")) check(first.appliedCache == 99, "updated switch cache captured for write");
            if (mutation.equals("enumSet")) check(first.appliedMembers.equals(List.of("b")), "updated disabled members captured for write");
        }

        Table first = new Table("first"), second = new Table("second");
        Table unstable = first;
        second.onRead = () -> { unstable.cache++; };
        var result = Normalization.run(List.of(first, second), config(), true);
        check(result.failed() && first.writes == 0 && second.writes == 0, "continuous changes fail closed without writes");
        check(second.reads <= 7, "retry count bounded");

        first = new Table("first"); second = new Table("second");
        Table missing = first;
        second.onRead = () -> { if (missing.entries.size() == 3) missing.entries.remove(0); };
        result = Normalization.run(List.of(first, second), config(), true);
        check(result.failed() && first.writes == 0 && second.writes == 0, "recapture revalidates missing core");

        first = new Table("first"); second = new Table("second");
        Table changedAfterWrite = second;
        first.onWrite = () -> changedAfterWrite.add("late");
        result = Normalization.run(List.of(first, second), config(), true);
        check(result.failed() && first.keys().equals(List.of("CORE", "a", "b")) && second.writes == 0
                && second.keys().contains("late"), "immediate recheck preserves external change and restores earlier table");

        first = new Table("first"); second = new Table("second");
        Table hostLate = first;
        second.onRead = () -> { if (hostLate.entries.size() == 3) hostLate.add("late"); };
        var remote = remote();
        var host = HostAlignment.run(List.of(first, second), config(), remote);
        check(!host.failed() && first.keys().equals(List.of("CORE", "b", "a", "late")), "host retries and appends newly added local extra");
        check(host.extra().contains("first:late"), "host extra report uses fresh snapshot");

        first = new Table("first"); second = new Table("second");
        Table strictLate = first;
        second.onRead = () -> { if (strictLate.entries.size() == 3) strictLate.add("late"); };
        var strict = config(); strict.strictFullMatch = true;
        host = HostAlignment.run(List.of(first, second), strict, remote);
        check(host.failed() && host.preflightFailed() && first.writes == 0 && second.writes == 0, "host strict extras rechecked after recapture");

        first = new Table("first"); second = new Table("second");
        Table afterFirstWrite = second;
        first.onWrite = () -> afterFirstWrite.add("late");
        host = HostAlignment.run(List.of(first, second), config(), remote);
        check(host.failed() && !host.preflightFailed() && first.writes == 2 && second.writes == 0, "host only rolls back actually attempted tables");
        check(first.keys().equals(List.of("CORE", "a", "b")) && second.keys().contains("late"), "host rollback never overwrites changed unattempted table");

        first = new Table("first"); second = new Table("second"); first.requireCoreFirst = true;
        var audit = config(); audit.lockCoreSegment = false; audit.tableModes.put("first", "audit");
        // lowercase identity sorts before CORE when unlocked.
        first.add("aaa");
        result = Normalization.run(List.of(first, second), audit, true);
        check(!result.failed() && first.writes == 0 && second.writes == 1, "audit validates actual order rather than unused target");
        Collections.swap(first.entries, 0, 1);
        second.writes = 0;
        result = Normalization.run(List.of(first, second), audit, true);
        check(result.failed() && second.writes == 0, "audit still catches actual sentinel corruption");
        System.out.println("STABILITY PASS (" + checks + " checks)");
    }
    private static OrderGuardConfig config() { var c = OrderGuardConfig.defaults(); c.writeReport = false; return c; }
    private static Map<String,List<String>> remote() {
        Map<String,List<String>> values = new LinkedHashMap<>();
        values.put("first",List.of("CORE","b","a")); values.put("second",List.of("CORE","b","a")); return values;
    }
    private static void mutate(Table table, String mode, Object replacement) {
        Entry old = table.entries.get(2);
        switch (mode) {
            case "add" -> table.add("late");
            case "remove" -> table.entries.remove(2);
            case "replace" -> table.entries.set(2,new Entry(old.key,old.tieBreak,replacement,old.index,old.ordinal,old.metadata));
            case "content" -> table.entries.set(2,new Entry(old.key,"changed",old.element,old.index,old.ordinal,old.metadata));
            case "reorder" -> Collections.swap(table.entries,1,2);
            case "index" -> table.entries.set(2,new Entry(old.key,old.tieBreak,old.element,7,old.ordinal,old.metadata));
            case "ordinal" -> table.entries.set(2,new Entry(old.key,old.tieBreak,old.element,old.index,7,old.metadata));
            case "cache" -> table.cache=99;
            case "enumSet" -> table.members=List.of("b");
            default -> throw new AssertionError(mode);
        }
    }
    private static void check(boolean value,String name) { checks++; if (!value) throw new AssertionError(name); }
    private static final class Table implements ManagedTable {
        final String id;
        List<Entry> entries=new ArrayList<>();
        List<String> members=List.of(), appliedMembers=List.of();
        int reads,writes,cache=1,appliedCache;
        boolean requireCoreFirst;
        Runnable onRead=()->{},onWrite=()->{};
        Table(String id) { this.id=id; add("CORE"); add("a"); add("b"); }
        void add(String key) { entries.add(new Entry(key,key,new Object(),entries.size(),entries.size())); }
        List<String> keys() { return entries.stream().map(e->e.key).toList(); }
        public String id() { return id; }
        public String describe() { return id; }
        public boolean rewritable() { return true; }
        public List<String> baseline() { return List.of("CORE"); }
        public void validateOrder(List<Entry> ordered) {
            if (requireCoreFirst && !ordered.get(0).key.equals("CORE")) throw new IllegalStateException("CORE must remain first");
        }
        public Snapshot snapshot(boolean caches,List<String> notes) {
            reads++; onRead.run();
            return new Snapshot(entries,entries.size(),caches ? List.of(new SwitchCache(Table.class,"switch",new int[]{cache})) : List.of(),members);
        }
        public void apply(Snapshot before,List<Entry> ordered,List<String> notes) {
            writes++;
            appliedCache=before.caches.isEmpty() ? 0 : before.caches.get(0).values[0]; appliedMembers=before.enumSetMembers;
            entries=new ArrayList<>();
            for (Entry e:ordered) entries.add(new Entry(e.key,e.tieBreak,e.element,entries.size(),entries.size(),e.metadata));
            onWrite.run();
        }
    }
}
