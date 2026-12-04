import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Fingerprint;
import com.immortaladdon.orderguard.layout.LayoutPlanner;
import com.immortaladdon.orderguard.layout.Plan;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.table.ManagedTable;
import com.immortaladdon.orderguard.table.ProfessionTable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import sun.misc.Unsafe;

/**
 * 真机近似自检：直接拿核心 jar 里的 {@code Profession} 枚举跑完整链路。
 *
 * <p>不需要启动 Minecraft，验证的是最容易写错、也最容易被单测漏掉的那部分：</p>
 * <ul>
 *   <li>{@code $VALUES} 的 Unsafe 读 / 整体替换；</li>
 *   <li>给枚举常量写 {@code ordinal}；</li>
 *   <li>按新序读回 {@code values()} 与 {@code byId(int)}；</li>
 *   <li>{@code $SwitchMap} 置换后长度是否覆盖全部 ordinal。</li>
 * </ul>
 *
 * <p>用法：{@code java -cp <核心jar>:<编译产物> ProfessionHarness A}，
 * 参数 A / B 表示两种不同的 DLC 注入顺序，两次输出的顺序必须完全一致。</p>
 */
@SuppressWarnings("removal")
public final class ProfessionHarness {
    private static String[] BASELINE;
    private static final Unsafe U = unsafe();

    public static void main(String[] args) throws Throwable {
        String order = args.length > 0 ? args[0] : "A";
        Class<?> type = Class.forName("com.tearhpi.immortal.profession.Profession");
        BASELINE = java.util.Arrays.stream(values(type)).map(value -> ((Enum<?>) value).name()).toArray(String[]::new);
        System.out.println("[" + order + "] 注入前 : " + names(type));

        List<String> injection = order.equals("A")
                ? List.of("ZULU_DLC", "ALPHA_DLC", "MIKE_DLC")
                : List.of("MIKE_DLC", "ZULU_DLC", "ALPHA_DLC");
        for (String name : injection) {
            inject(type, name);
        }
        if (order.equals("JUMBO")) {
            for (int i = 0; i < 60; i++) inject(type, String.format("EXTRA_%02d", i));
        }
        System.out.println("[" + order + "] 注入后 : " + names(type));

        ManagedTable table = new ProfessionTable();
        List<String> notes = new ArrayList<>();
        Snapshot snapshot = table.snapshot(true, notes);
        String contentBefore = Fingerprint.contentHash(snapshot.entries);
        Plan plan = LayoutPlanner.plan(snapshot, List.of(BASELINE), List.of(), true);
        table.apply(snapshot, plan.ordered, notes);
        Snapshot afterSnapshot = table.snapshot(false, new ArrayList<>());
        String contentAfter = Fingerprint.contentHash(afterSnapshot.entries);

        System.out.println("[" + order + "] 归一后 : " + names(type));
        System.out.println("[" + order + "] byId   : " + byIdTable(type));
        for (String note : notes) {
            if (note.startsWith("DLC switch 表扫描不可用：")) {
                System.out.println("SKIP optional Forge DLC switch-map discovery [" + order + "]: " + note);
            } else {
                System.out.println("[" + order + "]   · " + note);
            }
        }
        System.out.println("[" + order + "] 内容签名: " + contentBefore + " -> " + contentAfter
                + (contentBefore.equals(contentAfter) ? "  一致（只改了顺序）" : "  不一致!"));
        if (!contentBefore.equals(contentAfter)) throw new AssertionError("content changed");
        checkDisabledEnumSet(type, table);
        checkDisabledRebuild(type, table);
        checkSwitchMaps(type);
        checkRoundTrip(type);
        checkOrphanRestore(type, table);

        // 幂等：再归一一次不应产生任何移动
        Snapshot again = table.snapshot(false, new ArrayList<>());
        Plan second = LayoutPlanner.plan(again, List.of(BASELINE), List.of(), true);
        System.out.println("[" + order + "] 幂等   : " + (second.keys.equals(again.keys()) ? "是" : "否 " + second.keys));
        if (!second.keys.equals(again.keys())) throw new AssertionError("not idempotent");
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void checkDisabledRebuild(Class<?> type, ManagedTable table) throws Exception {
        java.util.EnumSet set = (java.util.EnumSet) com.immortaladdon.orderguard.util.Reflect.getStatic(type, "DISABLED");
        set.clear();
        Object[] current = values(type);
        int[] probes = current.length > 64 ? new int[]{12, 63, 64, 65, current.length - 1} : new int[]{12, 13};
        java.util.Set<String> expected = new java.util.HashSet<>();
        for (int slot : probes) { set.add(current[slot]); expected.add(((Enum) current[slot]).name()); }
        // 预热 values/byId/enabled，覆盖 JIT 缓存 static final 引用后再次重排的情况。
        var byId = type.getMethod("byId", int.class);
        var enabled = type.getMethod("enabled");
        for (int i = 0; i < 20000; i++) {
            Object member = byId.invoke(null, i % current.length);
            enabled.invoke(member);
        }
        Snapshot snapshot = table.snapshot(true, new ArrayList<>());
        List<Entry> target = new ArrayList<>(snapshot.entries.subList(0, BASELINE.length));
        List<Entry> extension = new ArrayList<>(snapshot.entries.subList(BASELINE.length, snapshot.entries.size()));
        java.util.Collections.reverse(extension);
        target.addAll(extension);
        table.apply(snapshot, target, new ArrayList<>());
        java.util.EnumSet rebuilt = (java.util.EnumSet) com.immortaladdon.orderguard.util.Reflect.getStatic(type, "DISABLED");
        java.util.Set<String> actual = new java.util.HashSet<>();
        for (Object member : rebuilt) actual.add(((Enum) member).name());
        if (!expected.equals(actual) || rebuilt.size() != expected.size()) throw new AssertionError("EnumSet members lost");
        for (Object member : values(type)) {
            boolean on = (boolean) enabled.invoke(member);
            if (on == expected.contains(((Enum) member).name())) throw new AssertionError("enabled uses stale DISABLED");
        }
        for (Object member : rebuilt.toArray()) {
            if (!rebuilt.contains(member)) throw new AssertionError("EnumSet inconsistent");
        }
        table.apply(table.snapshot(true, new ArrayList<>()), snapshot.entries, new ArrayList<>());
        System.out.println("[enumset] rebuild + iteration + cardinality PASS (" + rebuilt.getClass().getSimpleName() + ")");
    }

    private static void inject(Class<?> type, String name) throws Throwable {
        Object[] values = values(type);
        int ordinal = values.length;
        MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(type, MethodHandles.lookup());
        MethodHandle constructor = lookup.findConstructor(type, MethodType.methodType(
                void.class, String.class, int.class, String.class, String.class, int.class));
        Object created = constructor.invokeWithArguments(name, ordinal, "测试" + name, "icon", 0xFFFFFF);

        Field field = type.getDeclaredField("$VALUES");
        field.setAccessible(true);
        Object base = U.staticFieldBase(field);
        long offset = U.staticFieldOffset(field);
        Object[] old = (Object[]) U.getObjectVolatile(base, offset);
        Object[] next = java.util.Arrays.copyOf(old, ordinal + 1);
        next[ordinal] = created;
        U.putObjectVolatile(base, offset, next);
        clearEnumCaches(type);
        System.out.println("[" + name + "] 注入 -> ordinal " + ordinal);
    }

    /**
     * 回归用例：Profession.DISABLED 是 EnumSet，内部 universe 数组在类加载时按 11 个职业定型；
     * DCR 后来把序号 15 的 DLC 职业加进去后，直接遍历会 AIOOBE。
     */
    private static void checkDisabledEnumSet(Class<?> type, ManagedTable table) throws Throwable {
        Object disabled = com.immortaladdon.orderguard.util.Reflect.getStatic(type, "DISABLED");
        if (!(disabled instanceof java.util.EnumSet<?> set)) {
            System.out.println("[enumset] 没拿到 DISABLED，跳过");
            return;
        }
        Long before = com.immortaladdon.orderguard.util.Reflect.getLongField(set, "elements");
        if (before == null) {
            System.out.println("[enumset] 读不到位掩码，跳过");
            return;
        }
        // 模拟 DCR 禁用了一个「超过 universe 长度」的 DLC 职业（12 号 = 注入的第 3 个）
        int probe = 12;
        String expected = ((Enum<?>) values(type)[probe]).name();
        com.immortaladdon.orderguard.util.Reflect.putLongField(set, "elements", before | (1L << probe));
        try {
            for (Object ignored : set) {
                // 旧实现就是这么遍历的
            }
            System.out.println("[enumset] 直接遍历：没抛异常（universe 恰好够长）");
        } catch (Throwable failure) {
            System.out.println("[enumset] 直接遍历：" + failure);
        }
        Snapshot snapshot = table.snapshot(true, new ArrayList<>());
        boolean found = snapshot.enumSetMembers.contains(expected);
        System.out.println("[enumset] 序衡按位掩码读取 -> " + snapshot.enumSetMembers
                + (found ? "  正确（识别出 " + expected + "）" : "  错误：应识别出 " + expected));
        com.immortaladdon.orderguard.util.Reflect.putLongField(set, "elements", before);
    }

    /**
     * 回归用例（0.2.4）：模拟注入期 ordinal 冲突的现场 ——
     * 常量还声明在类里，但被别的 DLC 从 {@code $VALUES} 里挤了出去
     * （实机 18:07 会话里 DUELIST 就是这么丢的）。
     * 序衡的快照必须能把它认出来并补回。
     *
     * <p>用核心自带常量来模拟（它们有编译期声明的静态字段，和真实 DLC 一样）；
     * 反射注入的假常量没有字段，测不了这条路径。</p>
     */
    private static void checkOrphanRestore(Class<?> type, ManagedTable table) throws Throwable {
        Object[] current = values(type);
        int victimSlot = 10;                       // ELEMENTALIST：最后一个核心常量
        Object victim = current[victimSlot];
        String victimName = ((Enum<?>) victim).name();

        // 留一个 null 槽位，比直接缩短更接近真实冲突留下的形状。
        // 注意必须建 Profession[] 类型（Reflect.getStatic 里 instanceof 检查的是数组组件类型）。
        Object[] damaged = (Object[]) java.lang.reflect.Array.newInstance(type, current.length);
        System.arraycopy(current, 0, damaged, 0, current.length);
        damaged[victimSlot] = null;
        putValues(type, damaged);
        clearEnumCaches(type);

        List<String> notes = new ArrayList<>();
        Snapshot snapshot = table.snapshot(true, notes);
        boolean detected = notes.stream().anyMatch(note -> note.contains("已声明但不在 $VALUES"));
        System.out.println("[orphan] 挤出 " + victimName + " 后快照："
                + (detected ? "已识别" : "未识别!  notes=" + notes));

        Plan plan = LayoutPlanner.plan(snapshot, List.of(BASELINE), List.of(), true);
        table.apply(snapshot, plan.ordered, notes);

        Object[] restored = values(type);
        boolean back = restored.length == current.length && restored[victimSlot] == victim;
        System.out.println("[orphan] 归一后 values 长度 " + restored.length + " / 应为 " + current.length
                + " -> " + (back ? "已补回（" + victimName + " 回到第 " + victimSlot + " 位）" : "未补回!"));
        if (!detected || !back) {
            throw new IllegalStateException("孤儿常量恢复失败：detected=" + detected + " back=" + back);
        }
    }

    private static void putValues(Class<?> type, Object[] next) throws Exception {
        Field field = type.getDeclaredField("$VALUES");
        field.setAccessible(true);
        U.putObjectVolatile(U.staticFieldBase(field), U.staticFieldOffset(field), next);
    }

    private static void checkSwitchMaps(Class<?> type) throws Exception {
        int size = values(type).length;
        int checked = 0;
        for (String className : new String[]{
                "com.tearhpi.immortal.profession.Profession$1",
                "com.tearhpi.immortal.profession.ProfessionActive$1",
                "com.tearhpi.immortal.profession.ProfessionActiveScreen$1",
                "com.tearhpi.immortal.profession.ProfessionClient$1"}) {
            Class<?> holder;
            try {
                holder = Class.forName(className, true, type.getClassLoader());
            } catch (Throwable missing) {
                continue;
            }
            for (Field field : holder.getDeclaredFields()) {
                if (!field.getName().startsWith("$SwitchMap$") || field.getType() != int[].class) {
                    continue;
                }
                field.setAccessible(true);
                int[] map = (int[]) field.get(null);
                checked++;
                System.out.println("[switch] " + className + " 长度 " + map.length + " / 需要 " + size
                        + (map.length >= size ? "  OK" : "  越界风险!"));
                if (map.length < size) {
                    throw new IllegalStateException("switch 映射未扩容：" + className);
                }
                // 前 11 个核心常量的 case 编号必须还在原位（核心 switch 只覆盖它们）
                StringBuilder preview = new StringBuilder();
                for (int i = 0; i < Math.min(11, map.length); i++) {
                    preview.append(map[i]).append(i == 10 ? "" : ",");
                }
                System.out.println("[switch]   前 11 位: " + preview);
            }
        }
        if (checked == 0) {
            System.out.println("[switch] 未找到映射表（不一定是错：合成类可能不存在）");
        }
    }

    private static void checkRoundTrip(Class<?> type) throws Exception {
        var byId = type.getMethod("byId", int.class);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values(type).length; i++) {
            Object value = byId.invoke(null, i);
            if (value != values(type)[i] || ((Enum<?>) value).ordinal() != i) throw new AssertionError("byId mismatch");
            sb.append(i).append('=').append(((Enum<?>) value).name()).append(' ');
        }
        System.out.println("[byId] " + sb.toString().trim());

        var valueOf = Enum.class.getDeclaredMethod("valueOf", Class.class, String.class);
        valueOf.setAccessible(true);
        Object resolved = valueOf.invoke(null, type, "ALPHA_DLC");
        System.out.println("[valueOf] ALPHA_DLC -> ordinal " + ((Enum<?>) resolved).ordinal());
    }

    private static Object[] values(Class<?> type) throws Exception {
        Field field = type.getDeclaredField("$VALUES");
        field.setAccessible(true);
        Object base = U.staticFieldBase(field);
        long offset = U.staticFieldOffset(field);
        return (Object[]) U.getObjectVolatile(base, offset);
    }

    private static String names(Class<?> type) throws Exception {
        StringBuilder sb = new StringBuilder();
        Object[] values = values(type);
        for (int i = 0; i < values.length; i++) {
            sb.append(i).append('=').append(((Enum<?>) values[i]).name()).append(i == values.length - 1 ? "" : ", ");
        }
        return sb.toString();
    }

    private static String byIdTable(Class<?> type) throws Exception {
        Object[] values = values(type);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            sb.append(i).append('=').append(((Enum<?>) values[i]).name()).append(i == values.length - 1 ? "" : ",");
        }
        return sb.toString();
    }

    private static void clearEnumCaches(Class<?> type) {
        for (String name : new String[]{"enumConstants", "enumConstantDirectory"}) {
            try {
                Field field = Class.class.getDeclaredField(name);
                field.setAccessible(true);
                U.putObjectVolatile(type, U.objectFieldOffset(field), null);
            } catch (Throwable ignored) {
                // 忽略
            }
        }
    }

    private static Unsafe unsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (Throwable failure) {
            throw new IllegalStateException(failure);
        }
    }
}
