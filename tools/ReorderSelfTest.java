import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Fingerprint;
import com.immortaladdon.orderguard.layout.LayoutPlanner;
import com.immortaladdon.orderguard.layout.Plan;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.layout.SwitchCache;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 序衡纯逻辑自检（不需要启动游戏）。
 *
 * <p>只依赖 layout 包里的 6 个纯类：Entry / Snapshot / SwitchCache / Plan /
 * LayoutPlanner / Fingerprint。验证三件事：</p>
 * <ol>
 *   <li>排序规则对不对（基线段锁定、扩展段按键、pins、重复与空洞）；</li>
 *   <li>同一集合换一种输入顺序，输出是否逐字节一致（可复现性的核心）；</li>
 *   <li>switch 映射置换与扩容的数学是否正确。</li>
 * </ol>
 *
 * 运行：见工程 README 的「自检」一节。
 */
public final class ReorderSelfTest {
    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        testCoreLockedMixedSorted();
        testLoadOrderIndependence();
        testHolesAndDuplicates();
        testPins();
        testFollowHostExtra();
        testFollowHostMissing();
        testFollowHostIdentical();
        testPermutation();
        testPermutationGrow();
        testFingerprint();
        testContentSignature();

        System.out.println();
        System.out.println(failures == 0
                ? "ALL PASS (" + checks + " checks)"
                : failures + " / " + checks + " FAILED");
        if (failures > 0) {
            System.exit(1);
        }
    }

    // ---------------------------------------------------------------- 排序规则

    private static void testCoreLockedMixedSorted() {
        // 基线：CORE_A/CORE_B/CORE_C；扩展段故意乱序塞进来
        Snapshot snapshot = snapshot(
                entry("CORE_A", 0), entry("zeta", 1), entry("CORE_B", 2),
                entry("alpha", 3), entry("CORE_C", 4), entry("mike", 5));
        Plan plan = LayoutPlanner.plan(snapshot, List.of("CORE_A", "CORE_B", "CORE_C"), List.of(), true);
        expect("基线段顺序固定 + 扩展段按键排序",
                List.of("CORE_A", "CORE_B", "CORE_C", "alpha", "mike", "zeta"), plan.keys);
    }

    private static void testLoadOrderIndependence() {
        List<String> baseline = List.of("CORE_A", "CORE_B");
        Snapshot first = snapshot(
                entry("CORE_A", 0), entry("CORE_B", 1),
                entry("taiji", 2), entry("stellar_axis", 3), entry("terra", 4));
        Snapshot second = snapshot(
                entry("CORE_B", 0), entry("terra", 1),
                entry("CORE_A", 2), entry("taiji", 3), entry("stellar_axis", 4));

        List<String> a = LayoutPlanner.plan(first, baseline, List.of(), true).keys;
        List<String> b = LayoutPlanner.plan(second, baseline, List.of(), true).keys;
        expect("两种加载顺序得到同一规范顺序", a, b);

        LinkedHashMap<String, List<String>> t1 = new LinkedHashMap<>();
        t1.put("profession", a);
        LinkedHashMap<String, List<String>> t2 = new LinkedHashMap<>();
        t2.put("profession", b);
        expect("两种加载顺序得到同一指纹",
                List.of(Fingerprint.hash(t1)), List.of(Fingerprint.hash(t2)));
    }

    private static void testHolesAndDuplicates() {
        // rawSize=8 但只有 5 个真元素 → 3 个 null 空洞；dup 出现两次
        Snapshot snapshot = new Snapshot(
                List.of(entry("a", 0), entryDup("dup", "b", 1), entryDup("dup", "a", 2),
                        entry("b", 3), entry("c", 4)),
                8, List.of(), List.of());
        Plan plan = LayoutPlanner.plan(snapshot, List.of("a"), List.of(), true);
        expect("空洞不影响排序结果", List.of("a", "b", "c", "dup", "dup"), plan.keys);
        expect("重复键被记录", List.of("dup x2"), plan.duplicates);
        expectTrue("空洞数量可计算", snapshot.holes() == 3);
        expectTrue("元素不增不减", plan.ordered.size() == snapshot.entries.size());
    }

    private static void testPins() {
        Snapshot snapshot = snapshot(
                entry("CORE_A", 0), entry("aaa", 1), entry("zzz", 2), entry("mmm", 3));
        Plan plan = LayoutPlanner.plan(snapshot, List.of("CORE_A"), List.of("zzz", "mmm"), true);
        expect("pins 指定的元素按列出顺序排在最前",
                List.of("CORE_A", "zzz", "mmm", "aaa"), plan.keys);

        Plan ignoredCorePin = LayoutPlanner.plan(snapshot, List.of("CORE_A"), List.of("CORE_A"), true);
        expectTrue("pins 指向基线段时被忽略",
                ignoredCorePin.notes.stream().anyMatch(note -> note.contains("属于基线段")));
    }

    // ---------------------------------------------------- 联机跟随主机（客机对齐）

    private static void testFollowHostExtra() {
        // 客机多装了 MIKE：共同元素必须逐位跟主机，多出来的排表尾
        Snapshot client = snapshot(
                entry("CORE_A", 0), entry("MIKE", 1), entry("ALPHA", 2), entry("ZULU", 3));
        List<String> host = List.of("CORE_A", "ZULU", "ALPHA");
        Plan plan = LayoutPlanner.planAgainstRemote(client, host, List.of());
        expect("客机多装 DLC：共同元素跟主机、独有元素排表尾",
                List.of("CORE_A", "ZULU", "ALPHA", "MIKE"), plan.keys);
        expectTrue("主机的共同元素位置与客机一致",
                plan.keys.subList(0, 3).equals(host));
    }

    private static void testFollowHostMissing() {
        // 缺失中间元素会压缩序号；必须拒绝，而不能把相对顺序误当绝对位置一致。
        Snapshot client = snapshot(entry("CORE_A", 0), entry("ALPHA", 1), entry("ZULU", 2));
        List<String> host = List.of("CORE_A", "MIKE", "ZULU", "ALPHA");
        boolean rejected = false;
        try {
            LayoutPlanner.planAgainstRemote(client, host, List.of());
        } catch (IllegalStateException failure) {
            rejected = failure.getMessage().contains("MIKE");
        }
        expectTrue("客机少装 DLC：拒绝生成会错位的计划", rejected);
        expect("拒绝后输入保持原样", List.of("CORE_A", "ALPHA", "ZULU"), client.keys());
    }

    private static void testFollowHostIdentical() {
        Snapshot client = snapshot(
                entry("CORE_A", 0), entry("AAA", 1), entry("BBB", 2), entry("CCC", 3));
        List<String> host = List.of("CORE_A", "CCC", "AAA", "BBB");   // 主机自有一套顺序
        Plan plan = LayoutPlanner.planAgainstRemote(client, host, List.of());
        expect("主机顺序优先于本地字典序", host, plan.keys);
    }

    // ------------------------------------------------------------ switch 置换

    private static void testPermutation() {
        // 旧序 0..3，目标序 [3,1,0,2]：把 case 编号搬到新下标
        Object e0 = new Object();
        Object e1 = new Object();
        Object e2 = new Object();
        Object e3 = new Object();
        List<Entry> entries = List.of(
                new Entry("e0", "", e0, 0, 0),
                new Entry("e1", "", e1, 1, 1),
                new Entry("e2", "", e2, 2, 2),
                new Entry("e3", "", e3, 3, 3));
        Snapshot snapshot = new Snapshot(entries, 4,
                List.of(new SwitchCache(ReorderSelfTest.class, "map", new int[]{11, 22, 33, 44})),
                List.of());

        IdentityHashMap<Object, Integer> target = new IdentityHashMap<>();
        target.put(e3, 0);
        target.put(e1, 1);
        target.put(e0, 2);
        target.put(e2, 3);

        int[] next = snapshot.caches.get(0).permute(snapshot, target, 4);
        expectInts("switch 映射按新序号搬运 case 值", new int[]{44, 22, 11, 33}, next);
    }

    private static void testPermutationGrow() {
        // 旧表只覆盖 3 个 ordinal，新表有 5 个 → 必须扩容，新增项为 0（default）
        Object e0 = new Object();
        Object e1 = new Object();
        Object e2 = new Object();
        Object e3 = new Object();
        Object e4 = new Object();
        List<Entry> entries = List.of(
                new Entry("e0", "", e0, 0, 0),
                new Entry("e1", "", e1, 1, 1),
                new Entry("e2", "", e2, 2, 2),
                new Entry("e3", "", e3, 3, 3),
                new Entry("e4", "", e4, 4, 4));
        Snapshot snapshot = new Snapshot(entries, 5,
                List.of(new SwitchCache(ReorderSelfTest.class, "map", new int[]{7, 8, 9})),
                List.of());

        IdentityHashMap<Object, Integer> target = new IdentityHashMap<>();
        for (int i = 0; i < entries.size(); i++) {
            target.put(entries.get(i).element, i);
        }
        int[] next = snapshot.caches.get(0).permute(snapshot, target, 5);
        expectInts("switch 映射扩容后新增项为 0", new int[]{7, 8, 9, 0, 0}, next);
    }

    // -------------------------------------------------------------- 指纹

    private static void testFingerprint() {
        LinkedHashMap<String, List<String>> a = new LinkedHashMap<>();
        a.put("profession", List.of("NONE", "SOLDIER", "TAIJI"));
        a.put("talent", List.of("war", "overload"));
        LinkedHashMap<String, List<String>> b = new LinkedHashMap<>();
        b.put("profession", List.of("NONE", "SOLDIER", "TAIJI"));
        b.put("talent", List.of("overload", "war"));

        String hash = Fingerprint.hash(a);
        expect("同布局同指纹", List.of(hash), List.of(Fingerprint.hash(a)));
        expectTrue("顺序变化指纹必须变化", !hash.equals(Fingerprint.hash(b)));
        expectTrue("指纹格式 og1-xxxxxxxx", hash.matches("og1-[0-9a-f]{16}"));
        expect("指纹标签含各表条数", List.of("og1[P3/T2]-" + hash.substring(4)),
                List.of(Fingerprint.label(a, hash)));
    }

    // ------------------------------------------------------ 内容签名（只改顺序的证明）

    private static void testContentSignature() {
        Entry x = new Entry("X", "title|icon|0", new Object(), 0, 0);
        Entry y = new Entry("Y", "title2|icon2|1", new Object(), 1, 1);
        Entry x2 = new Entry("X", "title|icon|0", new Object(), 1, 1);
        Entry y2 = new Entry("Y", "title2|icon2|1", new Object(), 0, 0);

        expect("同内容不同顺序 → 同一内容签名",
                List.of(Fingerprint.contentHash(List.of(x, y))),
                List.of(Fingerprint.contentHash(List.of(y2, x2))));

        Entry changed = new Entry("X", "title|icon|999", new Object(), 0, 0);
        expectTrue("内容变一个字符 → 签名必须变",
                !Fingerprint.contentHash(List.of(x, y)).equals(Fingerprint.contentHash(List.of(changed, y))));
    }

    // -------------------------------------------------------------- 工具方法

    private static Entry entry(String key, int index) {
        return new Entry(key, key, new Object(), index, index);
    }

    private static Entry entryDup(String key, String tieBreak, int index) {
        return new Entry(key, tieBreak, new Object(), index, index);
    }

    private static Snapshot snapshot(Entry... entries) {
        List<Entry> list = new ArrayList<>();
        for (Entry entry : entries) {
            list.add(entry);
        }
        return new Snapshot(list, list.size(), List.of(), List.of());
    }

    private static void expect(String name, List<String> expected, List<String> actual) {
        checks++;
        if (expected.equals(actual)) {
            System.out.println("  OK   " + name);
        } else {
            failures++;
            System.out.println("  FAIL " + name + "\n         期望 " + expected + "\n         实际 " + actual);
        }
    }

    private static void expectInts(String name, int[] expected, int[] actual) {
        checks++;
        if (java.util.Arrays.equals(expected, actual)) {
            System.out.println("  OK   " + name);
        } else {
            failures++;
            System.out.println("  FAIL " + name + "\n         期望 " + java.util.Arrays.toString(expected)
                    + "\n         实际 " + java.util.Arrays.toString(actual));
        }
    }

    private static void expectTrue(String name, boolean condition) {
        checks++;
        if (condition) {
            System.out.println("  OK   " + name);
        } else {
            failures++;
            System.out.println("  FAIL " + name);
        }
    }
}
