import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.client.presentation.SortMenuLayout;
import com.immortaladdon.orderguard.layout.*;
import java.util.*;

public final class DlcOrderSelfTest {
    private static int checks;
    public static void main(String[] args) {
        DlcGroup alpha = new DlcGroup("ALPHA", "甲", List.of("ALPHA"), List.of("a2", "a1"));
        DlcGroup beta = new DlcGroup("BETA", "乙", List.of("BETA"), List.of("b2", "b1"));
        List<DlcGroup> groups = List.of(beta, alpha);
        List<DlcGroup> sorted = DlcOrder.ordered(groups, List.of());
        check(sorted.equals(List.of(alpha, beta)), "default independent of discovery order");
        sorted = DlcOrder.ordered(groups, List.of("BETA", "MISSING"));
        check(sorted.equals(groups), "preferred order and missing DLC handling");
        check(DlcOrder.pins(sorted, "profession").equals(List.of("BETA", "ALPHA")), "profession order expanded");
        check(DlcOrder.pins(sorted, "talent").equals(List.of("b1", "b2", "a1", "a2")), "talents follow DLC with stable intra-group order");
        check(DlcOrder.move(groups, 0, 1).equals(List.of(alpha, beta)), "move swaps exactly one pair");
        check(DlcOrder.move(groups, 0, -1).equals(groups), "first cannot move above boundary");
        check(DlcOrder.move(groups, 1, 1).equals(groups), "last cannot move below boundary");
        check(groups.equals(List.of(beta, alpha)), "editing does not mutate original");
        check(DlcOrder.savedIds(groups, List.of("ALPHA", "UNINSTALLED")).equals(List.of("BETA", "ALPHA", "UNINSTALLED")), "uninstalled settings retained");
        rejects(() -> DlcOrder.ordered(List.of(alpha, alpha), List.of()), "duplicate groups rejected");
        rejects(() -> DlcOrder.ordered(List.of(alpha, new DlcGroup("OTHER", "", List.of("ALPHA"), List.of())), List.of()), "duplicate profession ownership rejected");
        rejects(() -> DlcOrder.ordered(List.of(alpha, new DlcGroup("OTHER", "", List.of(), List.of("a1"))), List.of()), "duplicate talent ownership rejected");
        List<Entry> entries = List.of(entry("CORE", 0), entry("ALPHA", 1), entry("BETA", 2));
        Plan plan = LayoutPlanner.plan(new Snapshot(entries, 3, List.of(), List.of()), List.of("CORE"), DlcOrder.pins(sorted, "profession"), true);
        check(plan.keys.equals(List.of("CORE", "BETA", "ALPHA")), "actual indices change while core stays fixed");
        check(Fingerprint.contentHash(entries).equals(Fingerprint.contentHash(plan.ordered)), "ordering preserves contents");
        for (int[] dimensions : new int[][]{{320,240},{427,240},{854,480},{1280,720}}) {
            SortMenuLayout layout = SortMenuLayout.of(dimensions[0], dimensions[1]);
            check(layout.x() >= 0 && layout.x() + layout.width() <= dimensions[0], "panel fits width");
            check(layout.rowY(layout.rows()-1) + 32 <= layout.footerTop()-26, "rows do not overlap navigation");
            check(layout.footerTop()+20 < dimensions[1]-29, "footer and status do not overlap");
            check(layout.pageCount(100) * layout.rows() >= 100, "all DLCs reachable by paging");
        }
        System.out.println("DLC ORDER PASS ("+checks+" checks)");
    }
    private static Entry entry(String key,int index) { return new Entry(key,key,new Object(),index,index); }
    private static void check(boolean ok,String name) { checks++; if(!ok) throw new AssertionError(name); }
    private static void rejects(Runnable action,String name) {
        try { action.run(); } catch(IllegalArgumentException expected) { check(true,name); return; } check(false,name);
    }
}
