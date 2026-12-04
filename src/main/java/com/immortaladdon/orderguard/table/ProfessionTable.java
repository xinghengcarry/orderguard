package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.layout.SwitchCache;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.Profession;
import com.tearhpi.immortal.profession.Talent;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * 职业枚举表。
 *
 * <p>这是最要命的一张表：{@code Profession.ordinal()} 会直接写进玩家 NBT、
 * 走网络包（{@code Profession.byId(int)} 反向解析）、并做 {@code switch} 分支依据。
 * 双端 ordinal 只要错一位，玩家就会「变成另一个职业」，甚至
 * {@code ArrayIndexOutOfBoundsException}。</p>
 *
 * <p>重排要做四件事，缺一不可：</p>
 * <ol>
 *   <li>改每个常量的 {@code ordinal}；</li>
 *   <li>整体替换 {@code $VALUES}（同时把 DLC 注入留下的 null 空洞压掉）；</li>
 *   <li>清 {@code Class} 的枚举缓存（{@code valueOf} 才认新顺序）；</li>
 *   <li>置换所有 {@code $SwitchMap$...$Profession}，并重建 {@code EnumSet} 位掩码。</li>
 * </ol>
 */
public final class ProfessionTable implements ManagedTable {

    @Override
    public String id() {
        return "profession";
    }

    @Override
    public boolean rewritable() {
        return true;
    }

    @Override
    public Object monitor() { return Profession.class; }

    @Override
    public boolean needsWrite(Snapshot before, List<Entry> ordered) {
        if (!before.matchesOrder(ordered)) return true;
        Profession[] constants = Profession.class.getEnumConstants();
        if (constants == null || constants.length != ordered.size()) return true;
        for (int i = 0; i < constants.length; i++)
            if (constants[i] != ordered.get(i).element || Profession.byId(i) != constants[i]
                    || Enum.valueOf(Profession.class, constants[i].name()) != constants[i]) return true;
        Object disabled = Reflect.getStatic(Profession.class, "DISABLED");
        Object universe = Reflect.getReferenceField(disabled, "universe");
        if (!(universe instanceof Object[] array) || !RawState.same(array, constants)) return true;
        for (SwitchCache cache : before.caches) if (cache.values.length < constants.length) return true;
        return false;
    }

    @Override
    public Undo checkpoint(Snapshot before) {
        Profession[] original = values();
        if (original == null || original != before.containerIdentity)
            throw new IllegalStateException("Profession.$VALUES 在建立撤销点前变化");
        Profession[] saved = original.clone();
        IdentityHashMap<Profession, Integer> ordinals = new IdentityHashMap<>();
        before.entries.forEach(entry -> ordinals.put((Profession) entry.element, ((Profession) entry.element).ordinal()));
        Object disabled = Reflect.getStatic(Profession.class, "DISABLED");
        Long disabledMask = Reflect.getLongField(disabled, "elements");
        long[] jumbo = Reflect.getLongArrayField(disabled, "elements");
        long[] disabledWords = jumbo == null ? null : jumbo.clone();
        Object enumConstants = Reflect.getReferenceField(Profession.class, "enumConstants");
        Object enumDirectory = Reflect.getReferenceField(Profession.class, "enumConstantDirectory");
        return notes -> {
            if (values() != original) RawState.requireUnchanged(RawState.same(saved, original));
            RawState.requireUnchanged(java.util.Objects.equals(disabledMask, Reflect.getLongField(disabled, "elements"))
                    && java.util.Arrays.equals(disabledWords, Reflect.getLongArrayField(disabled, "elements")));
            for (SwitchCache cache : before.caches) {
                Object current = Reflect.peekStatic(Reflect.field(cache.holder, cache.fieldName));
                if (current != cache.arrayIdentity && cache.arrayIdentity instanceof int[] array)
                    RawState.requireUnchanged(java.util.Arrays.equals(array, cache.values));
            }
            for (var entry : ordinals.entrySet())
                if (!Reflect.setOrdinal(entry.getKey(), entry.getValue()))
                    throw new IllegalStateException("原 ordinal 恢复失败：" + entry.getKey().name());
            System.arraycopy(saved, 0, original, 0, saved.length);
            if (values() != original && !Reflect.putStatic(Profession.class, "$VALUES", original))
                throw new IllegalStateException("原 $VALUES 恢复失败");
            for (SwitchCache cache : before.caches) {
                int[] target = cache.arrayIdentity instanceof int[] array ? array : cache.values.clone();
                System.arraycopy(cache.values, 0, target, 0, cache.values.length);
                if (!Reflect.putStatic(cache.holder, cache.fieldName, target))
                    throw new IllegalStateException("原 switch 映射恢复失败：" + cache.describe());
            }
            if (!Reflect.putStatic(Profession.class, "DISABLED", disabled)
                    || !Reflect.putReferenceField(Profession.class, "enumConstants", enumConstants)
                    || !Reflect.putReferenceField(Profession.class, "enumConstantDirectory", enumDirectory))
                throw new IllegalStateException("原枚举缓存或 EnumSet 恢复失败");
        };
    }

    @Override
    public List<String> baseline() {
        return Baseline.of("profession");
    }

    @Override
    public Snapshot snapshot(boolean includeCaches, List<String> notes) {
        Profession[] raw = values();
        if (raw == null) {
            throw new IllegalStateException("Profession.$VALUES 不可读（核心结构已变）");
        }
        List<Entry> entries = new ArrayList<>(raw.length);
        for (int i = 0; i < raw.length; i++) {
            Profession profession = raw[i];
            if (profession == null) {
                continue;   // DLC 注入会留下 null 空洞，归一后会被压掉
            }
            entries.add(new Entry(
                    profession.name(),
                    profession.title + "|" + profession.icon + "|" + profession.color,
                    profession, i, profession.ordinal(), Entry.SortMetadata.profession(profession.title)));
        }

        // 0.2.4 新增：补回「已声明但不在 $VALUES 里」的常量。
        //
        // 这是注入期 ordinal 冲突的典型后果：多个 DLC 在并行加载线程上各自算「第一个空位」，
        // 都看中了同一个序号（实测 18:07 那次：RADIANT 和 DUELIST 都拿 11，TAIJI 和
        // SWORD_GLADIATOR 都拿 12），后写的把先写的从 $VALUES 里挤出去。
        // 被挤出的常量在类里仍然存在（valueOf 能拿到），但 values() 里没有它 ——
        // 这个职业就这么"消失"了，序衡只看 $VALUES 时完全看不见。
        // 所以每次快照都对账一遍：静态枚举常量字段 vs $VALUES 成员，缺的补回。
        List<Profession> orphans = orphans(raw);
        for (Profession orphan : orphans) {
            entries.add(new Entry(orphan.name(),
                    orphan.title + "|" + orphan.icon + "|" + orphan.color,
                    orphan, -1, -1, Entry.SortMetadata.profession(orphan.title)));
        }
        if (!orphans.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (Profession orphan : orphans) {
                if (names.length() > 0) {
                    names.append(", ");
                }
                names.append(orphan.name());
            }
            notes.add("发现 " + orphans.size() + " 个已声明但不在 $VALUES 的常量"
                    + "（注入期 ordinal 冲突的牺牲品），已补回：" + names);
        }

        if (entries.isEmpty()) {
            throw new IllegalStateException("Profession 表为空");
        }

        List<SwitchCache> caches = List.of();
        if (includeCaches) {
            caches = SwitchMaps.collect(Profession.class, notes);
        }
        return new Snapshot(entries, raw.length, caches, disabledMembers(), raw);
    }

    /**
     * 已声明为枚举常量、但没有出现在 {@code $VALUES} 里的职业。
     *
     * <p>只认 {@code isEnumConstant() == true} 的字段，不会把 {@code $VALUES}
     * 这类静态数组误当成常量。返回时这些常量会作为普通条目参与排序，apply 写回
     * {@code $VALUES} 时自然获得一个槽位。</p>
     */
    private static List<Profession> orphans(Profession[] values) {
        IdentityHashMap<Profession, Boolean> present = new IdentityHashMap<>();
        for (Profession profession : values) {
            if (profession != null) {
                present.put(profession, Boolean.TRUE);
            }
        }
        List<Profession> out = new ArrayList<>(0);
        for (java.lang.reflect.Field field : Profession.class.getDeclaredFields()) {
            if (!field.isEnumConstant() || field.getType() != Profession.class) {
                continue;
            }
            Object value = Reflect.getStatic(Profession.class, field.getName());
            if (value instanceof Profession profession && !present.containsKey(profession)) {
                out.add(profession);
                present.put(profession, Boolean.TRUE);
            }
        }
        // 第三方注入常量没有核心静态字段（例如 DUELIST），天赋仍持有真实职业引用。
        // 快照只读取已有 Talent.ALL，不加载或运行第三方注册器。
        Object all = Reflect.getStatic(Talent.class, "ALL");
        if (all instanceof java.util.Collection<?> talents) for (Object value : talents.toArray()) {
            if (!(value instanceof Talent talent) || talent.theme() == null) continue;
            Profession profession = talent.theme();
            if (present.put(profession, Boolean.TRUE) == null) out.add(profession);
        }
        // 按名字排一下，保证补回顺序与加载顺序无关
        out.sort(java.util.Comparator.comparing(Profession::name));
        return out;
    }

    @Override
    public void validateOrder(List<Entry> ordered) {
        // 核心 byId(0) 固定返回 NONE，与 lockCoreSegment 无关。
        if (ordered.isEmpty() || ordered.get(0).element != Profession.NONE)
            throw new IllegalStateException("职业 NONE 必须保留在 0 号位，核心 byId(0) 固定返回 NONE");
    }

    @Override
    public void apply(Snapshot snapshot, List<Entry> ordered, List<String> notes) {
        validateOrder(ordered);
        Profession[] next = new Profession[ordered.size()];
        IdentityHashMap<Object, Integer> newOrdinal = new IdentityHashMap<>(ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            next[i] = (Profession) ordered.get(i).element;
            newOrdinal.put(next[i], i);
        }

        // 1. ordinal
        int moved = 0;
        for (int i = 0; i < next.length; i++) {
            if (next[i].ordinal() != i) {
                moved++;
            }
            if (!Reflect.setOrdinal(next[i], i)) {
                throw new IllegalStateException("ordinal 写入失败：" + next[i].name() + "；" + Reflect.lastError());
            }
        }

        // 2. $VALUES：整表替换，空洞一并消除
        Profession[] current = values();
        if (current != null && current.length == next.length) {
            // 保留已被调用方/JIT 缓存的数组引用；同成员集合的联机重排无需更换容器。
            System.arraycopy(next, 0, current, 0, next.length);
        } else if (!Reflect.putStatic(Profession.class, "$VALUES", next)) {
            throw new IllegalStateException("Profession.$VALUES 写回失败");
        }

        // 3. 枚举缓存
        Reflect.clearEnumCaches(Profession.class);

        // 4. switch 映射 + EnumSet
        int patched = SwitchMaps.write(snapshot, newOrdinal, next.length, notes);
        if (patched > 0) {
            notes.add("已置换 " + patched + " 张 switch 映射表");
        }
        rebuildDisabled(snapshot, next);
        for (int i = 0; i < next.length; i++) {
            if (next[i].ordinal() != i || Profession.byId(i) != next[i]
                    || Enum.valueOf(Profession.class, next[i].name()) != next[i]) {
                throw new IllegalStateException("职业 ordinal/byId/valueOf 校验失败：" + next[i].name());
            }
        }

        if (moved > 0) {
            notes.add("ordinal 变动的常量 " + moved + " 个");
        }
    }

    @Override
    public String describe() {
        return "Profession 枚举（$VALUES / ordinal / switch 映射 / EnumSet）";
    }

    private static Profession[] values() {
        Object raw = Reflect.getStatic(Profession.class, "$VALUES");
        return raw instanceof Profession[] array ? array : null;
    }

    /**
     * {@code Profession.DISABLED} 是 EnumSet，内部按 ordinal 存位，重排后必须重建。
     *
     * <p><b>这里绝对不能直接遍历它</b>：{@code EnumSet} 在类加载时就按当时的常量数
     * 建好了内部 {@code universe} 数组（核心 11 个职业）。DCR 的职业开关后来把某个
     * DLC 职业（序号 15）加进集合，遍历到那一位就会
     * {@code Index 15 out of bounds for length 11}。
     * 所以只读它的位掩码 {@code elements}，再用 {@code $VALUES} 按 ordinal 反查身份。</p>
     */
    private static List<String> disabledMembers() {
        List<String> out = new ArrayList<>();
        Object raw = Reflect.getStatic(Profession.class, "DISABLED");
        if (!(raw instanceof EnumSet<?> set)) {
            return out;
        }
        Profession[] values = values();
        if (values == null) {
            return out;
        }
        Long mask = Reflect.getLongField(set, "elements");
        if (mask != null) {
            for (Profession profession : values) {
                if (profession == null) {
                    continue;
                }
                int ordinal = profession.ordinal();
                if (ordinal >= 0 && ordinal < 64 && (mask & (1L << ordinal)) != 0L) {
                    out.add(profession.name());
                }
            }
            return out;
        }
        long[] jumbo = Reflect.getLongArrayField(set, "elements");
        if (jumbo != null) {
            for (Profession profession : values) {
                if (profession == null) {
                    continue;
                }
                int ordinal = profession.ordinal();
                int word = ordinal >>> 6;
                int bit = ordinal & 63;
                if (word >= 0 && word < jumbo.length && (jumbo[word] & (1L << bit)) != 0L) {
                    out.add(profession.name());
                }
            }
        }
        return out;
    }

    /**
     * 从成员身份新建 DISABLED；新 universe 与 Regular/Jumbo 实现必须与新枚举表一致。
     */
    private static void rebuildDisabled(Snapshot snapshot, Profession[] values) {
        // 新建集合同时刷新 universe 和 Regular/Jumbo 实现；只写位图会让迭代继续越界。
        EnumSet<Profession> target = EnumSet.noneOf(Profession.class);
        java.util.Set<String> want = new java.util.HashSet<>(snapshot.enumSetMembers);
        for (Profession profession : values) {
            if (want.contains(profession.name())) {
                target.add(profession);
            }
        }
        if (!Reflect.putStatic(Profession.class, "DISABLED", target)) {
            throw new IllegalStateException("Profession.DISABLED 重建失败");
        }
    }
}
