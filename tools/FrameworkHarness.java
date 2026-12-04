import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.table.*;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import java.util.*;

/** 编排器使用可控的表替身；测试实际 OrderGuard、LayoutPlanner 和载荷编解码。 */
public final class FrameworkHarness {
    private static int checks;
    public static void main(String[] args) {
        FakeTable profession = table("profession", "A", "B", "C");
        FakeTable talent = table("talent", "a", "b");
        OrderGuard.normalize("boot", true);
        String original = OrderGuard.fingerprint();
        var published = OrderGuard.result("profession");
        published.status = "CORRUPTED"; published.notes.add("external mutation");
        check(!OrderGuard.result("profession").status.equals("CORRUPTED")
                && !OrderGuard.result("profession").notes.contains("external mutation"), "single result query cannot change published state");
        OrderGuard.results().get(0).after = List.of("external");
        check(OrderGuard.result("profession").after.equals(List.of("A", "B", "C")), "result list query also isolates mutable values");
        profession.corruptOrdinal();
        check(OrderGuard.drifted(), "same keys with altered ordinal detected");
        OrderGuard.normalize("boot", true);
        check(!OrderGuard.drifted(), "normalization repairs ordinal drift");
        profession.reverse();
        check(OrderGuard.drifted(), "drift detected");
        OrderGuard.normalize("command", false);
        check(original.equals(OrderGuard.fingerprint()) && OrderGuard.drifted(), "report preserves baseline");
        OrderGuard.normalize("boot", true);
        // 下面验证显式解锁模式下的任意主机顺序；锁定模式另有拒绝测试。
        OrderGuardMod.config.lockCoreSegment = false;
        LayoutPayload good = payload(Map.of("profession", List.of("A", "C", "B"), "talent", List.of("b", "a")));
        OrderGuard.AdoptOutcome outcome = OrderGuard.adoptFromHost(good);
        check(outcome.aligned && !outcome.failed, "same members align absolute indices");
        check(OrderGuard.result("profession").after.equals(List.of("A", "C", "B")), "results refreshed");
        check(OrderGuard.payload().fingerprint.equals(OrderGuard.fingerprint()), "atomic payload");
        int sealedWrites=profession.writes;
        String sealedFingerprint=OrderGuard.fingerprint();
        OrderGuard.sealServerLayout();
        long restoreTicket=OrderGuard.generation();
        check(!OrderGuard.canRestoreLocal(restoreTicket),"active world blocks pending local restore");
        try { OrderGuard.normalize("command",true); throw new AssertionError("active world allowed reorder"); }
        catch(OrderGuard.LayoutLockedException expected) { checks++; }
        check(!OrderGuard.degraded() && profession.writes==sealedWrites && OrderGuard.fingerprint().equals(sealedFingerprint),
                "refused runtime reorder does not poison layout");
        outcome=OrderGuard.adoptFromHost(good);
        check(outcome.aligned && profession.writes==sealedWrites,"integrated shared layout adopts without rewriting tables");
        outcome=OrderGuard.adoptFromHost(payload(Map.of("profession",List.of("A","B","C"),"talent",List.of("a","b"))));
        check(outcome.failed && !OrderGuard.degraded() && profession.writes==sealedWrites,"different layout cannot mutate active integrated world");
        OrderGuard.releaseServerLayout();
        check(OrderGuard.canRestoreLocal(restoreTicket),"same generation can restore after server fully stops");
        OrderGuard.normalize("boot", true);
        check(!OrderGuard.canRestoreLocal(restoreTicket),"old restore ticket cannot overwrite a new layout generation");
        int writes = profession.writes;
        LayoutPayload missing = payload(Map.of("profession", List.of("A", "C", "B"), "talent", List.of("a", "MISSING", "b")));
        outcome = OrderGuard.adoptFromHost(missing);
        check(outcome.failed && !outcome.aligned && profession.writes == writes, "all tables checked before write");
        check(outcome.missingOnClient.contains("talent:MISSING"), "missing identities reported");
        check(!outcome.message().contains("已按主机顺序"), "failure message is honest");
        rejects(() -> payload(Map.of("profession", List.of("A", "A"))), "duplicate keys rejected");
        LinkedHashMap<String,List<String>> mutable = new LinkedHashMap<>();
        ArrayList<String> keys = new ArrayList<>(List.of("A", "B")); mutable.put("profession", keys);
        LayoutPayload copy = LayoutPayload.of(mutable, "test", Fingerprint.hash(mutable));
        keys.clear(); mutable.clear();
        check(copy.table("profession").equals(List.of("A", "B")), "payload deeply copied");
        rejects(() -> copy.tables.clear(), "payload map immutable");
        rejects(() -> LayoutPayload.of(new LinkedHashMap<>(copy.tables), "test", "og1-fake"), "digest mismatch rejected");
        byte[] bytes = copy.toBytes();
        check(LayoutPayload.fromBytes(bytes).tables.equals(copy.tables), "real codec roundtrip");
        rejects(() -> LayoutPayload.fromBytes(Arrays.copyOf(bytes, bytes.length - 1)), "truncated packet rejected");
        rejects(() -> LayoutPayload.fromBytes(Arrays.copyOf(bytes, bytes.length + 1)), "trailing byte rejected");
        malformed(-1, 0); malformed(9, 0); malformed(1, -1); malformed(1, 8193);
        outcome = OrderGuard.adoptFromHost(payload(Map.of("profession", List.of("A", "B", "C"))));
        check(outcome.failed, "different table modes rejected");
        OrderGuardMod.config.strictFullMatch = true;
        outcome = OrderGuard.adoptFromHost(payload(Map.of("profession", List.of("A", "B"), "talent", List.of("a", "b"))));
        check(outcome.failed && profession.writes == writes, "strict extras rejected before mutation");
        OrderGuardMod.config.strictFullMatch = false;
        outcome = OrderGuard.adoptFromHost(payload(Map.of("profession", List.of("A", "B"), "talent", List.of("a", "b"))));
        check(!outcome.failed && !outcome.aligned && profession.keys().equals(List.of("A", "B", "C")), "permitted extras occupy tail");
        talent.failRead = true;
        OrderGuard.normalize("boot", true);
        check(OrderGuard.degraded() && OrderGuard.payload() == null, "failed host cannot advertise healthy layout");
        OrderGuard.normalize("command", false);
        check(OrderGuard.degraded(), "audit cannot clear degraded state");
        talent.failRead = false;
        OrderGuard.normalize("boot", true);
        talent.failWrite = true;
        outcome = OrderGuard.adoptFromHost(good);
        check(outcome.failed && !outcome.aligned && OrderGuard.degraded(), "write failure never reports alignment");
        check(profession.keys().equals(List.of("A", "B", "C")), "successful earlier table rolled back");
        talent.failWrite = false;
        OrderGuard.normalize("boot", true);
        talent.failWrite = true;
        profession.corruptRollback = true;
        outcome = OrderGuard.adoptFromHost(good);
        check(outcome.failed && !OrderGuard.result("profession").contentIntact, "rollback re-reads actual content");
        profession.corruptRollback = false;
        profession.entries.set(0, new Entry("A", "A", profession.entries.get(0).element, 0, 0, profession.entries.get(0).metadata));
        OrderGuard.preparationFailed("testPrepare", new IllegalStateException("injected preparation failure"));
        check(OrderGuard.degraded() && OrderGuard.payload() == null && OrderGuard.frozen().isEmpty(), "preparation failure invalidates old layout");
        OrderGuard.normalize("command", false);
        check(OrderGuard.degraded(), "audit preserves preparation failure");
        OrderGuard.clearAdopt();
        check(OrderGuard.lastAdopt() == null, "connection result cleared");
        talent.failWrite = false;
        profession.entries.add(profession.entries.get(0));
        writes = profession.writes;
        OrderGuard.normalize("boot", true);
        check(OrderGuard.degraded() && profession.writes == writes, "canonical duplicates rejected before write");
        Tables.TEST.clear();
        profession = table("profession", "A", "B", "C");
        talent = table("talent", "a", "b", "c");
        OrderGuardMod.config.lockCoreSegment = true;
        OrderGuard.normalize("clean", true);
        talent.holes = 1;
        check(OrderGuard.drifted() && OrderGuard.payload() == null, "talent hole blocks stale payload even with same keys");
        talent.holes = 0;
        Entry displaced = talent.entries.get(1);
        talent.entries.set(1, new Entry(displaced.key, displaced.tieBreak, displaced.element, 2, 2, displaced.metadata));
        check(OrderGuard.drifted(), "talent index drift without key change detected");
        OrderGuard.normalize("repair", true);
        check(!OrderGuard.drifted() && OrderGuard.payload() != null, "repaired talent indices can sync");
        talent.entries.remove(1);
        talent.holes = 1;
        writes = profession.writes;
        int talentWrites = talent.writes;
        OrderGuard.normalize("missingCore", true);
        check(OrderGuard.degraded() && OrderGuard.payload() == null, "missing core cannot advertise layout");
        check(profession.writes == writes && talent.writes == talentWrites, "missing core preflight prevents all table writes");
        check(talent.entries.get(1).index == 2, "missing core does not compact later core index");
        talent.entries.clear();
        OrderGuard.normalize("emptyCore", true);
        check(OrderGuard.degraded() && profession.writes == writes, "empty core table fails before any writes");
        talent = table("talent", "a", "b", "c");
        OrderGuard.normalize("clean", true);
        writes = profession.writes;
        outcome = OrderGuard.adoptFromHost(payload(Map.of("profession", List.of("A", "C", "B"), "talent", List.of("a", "b", "c"))));
        check(outcome.failed && profession.writes == writes, "host cannot move locked core segment");
        talent.entries.remove(1);
        outcome = OrderGuard.adoptFromHost(payload(Map.of("profession", List.of("A", "B", "C"), "talent", List.of("a", "c"))));
        check(outcome.failed && profession.writes == writes, "host with same missing core rejected before writes");
        OrderGuardMod.config.lockCoreSegment = false;
        OrderGuard.normalize("explicitUnlock", true);
        check(!OrderGuard.degraded(), "explicit unlocked mode retains partial-table behavior");
        System.out.println("FRAMEWORK PASS (" + checks + " checks)");
    }
    private static FakeTable table(String id, String... keys) {
        FakeTable table = new FakeTable(id, List.of(keys)); Tables.TEST.put(id, table); return table;
    }
    private static LayoutPayload payload(Map<String,List<String>> values) {
        LinkedHashMap<String,List<String>> ordered = new LinkedHashMap<>();
        for (String id : List.of("profession", "talent", "tags")) if (values.containsKey(id)) ordered.put(id, values.get(id));
        return LayoutPayload.of(ordered, "test", Fingerprint.hash(ordered));
    }
    private static void malformed(int count, int size) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(1); buf.writeUtf("test"); buf.writeUtf("og1-invalid"); buf.writeVarInt(count);
            if (count == 1) { buf.writeUtf("profession"); buf.writeVarInt(size); }
            rejects(() -> LayoutPayload.decode(buf), "invalid count " + count + "/" + size);
        } finally { buf.release(); }
    }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (RuntimeException expected) { check(true, name); return; }
        check(false, name);
    }
    private static void check(boolean ok, String name) {
        checks++; if (!ok) throw new AssertionError(name);
    }
    private static final class FakeTable implements ManagedTable {
        final String id; final List<String> baseline; List<Entry> entries = new ArrayList<>();
        int writes, holes; boolean failRead, failWrite, corruptRollback;
        FakeTable(String id, List<String> keys) {
            this.id = id; this.baseline = keys;
            for (int i = 0; i < keys.size(); i++) entries.add(new Entry(keys.get(i), keys.get(i), new Object(), i, i));
        }
        public String id() { return id; }
        public boolean rewritable() { return true; }
        public List<String> baseline() { return baseline; }
        public String describe() { return id; }
        public Snapshot snapshot(boolean caches, List<String> notes) {
            if (failRead) throw new IllegalStateException("injected read failure");
            return new Snapshot(entries, entries.size() + holes, List.of(), List.of());
        }
        public void apply(Snapshot snap, List<Entry> ordered, List<String> notes) {
            writes++; if (failWrite) throw new IllegalStateException("injected write failure");
            entries = new ArrayList<>(); holes = 0;
            for (int i = 0; i < ordered.size(); i++) {
                Entry entry = ordered.get(i);
                entries.add(new Entry(entry.key, entry.tieBreak, entry.element, i, i, entry.metadata));
            }
            if (corruptRollback && keys().equals(baseline)) {
                Entry first = entries.get(0);
                entries.set(0, new Entry(first.key, first.tieBreak + "-corrupted", first.element, 0, 0, first.metadata));
            }
        }
        List<String> keys() { return new Snapshot(entries, entries.size(), List.of(), List.of()).keys(); }
        void reverse() { Collections.reverse(entries); }
        void corruptOrdinal() {
            Entry first = entries.get(0);
            entries.set(0, new Entry(first.key, first.tieBreak, first.element, 0, 7, first.metadata));
        }
    }
}
