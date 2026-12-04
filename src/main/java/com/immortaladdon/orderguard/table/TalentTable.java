package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.Talent;
import java.util.ArrayList;
import java.util.List;

/**
 * 天赋表（{@code Talent.ALL}，私有 {@code ArrayList}）。
 *
 * <p>这张表的「序号」不是 ordinal，而是列表下标：{@code Talent.index()} 与
 * {@code Talent.byIndex(int)}。卡片候选（{@code offers}）走网络时传的就是下标，
 * 两端列表顺序不同 → 客户端按同一个数字取到另一条天赋。</p>
 *
 * <p>写回是原地 {@code clear + addAll}，不替换 {@code Talent.ALL} 的引用：
 * 别处可能已经持有 {@code Talent.all()} 的视图或列表引用。</p>
 */
public final class TalentTable implements ManagedTable {

    @Override
    public String id() {
        return "talent";
    }

    @Override
    public boolean rewritable() {
        return true;
    }

    @Override
    public Object monitor() { return Talent.class; }

    @Override
    public boolean needsWrite(Snapshot before, List<Entry> ordered) { return !before.matchesOrder(ordered); }

    @Override
    public Undo checkpoint(Snapshot before) {
        List<Talent> original = live();
        if (original == null || original != before.containerIdentity)
            throw new IllegalStateException("Talent.ALL 容器在建立撤销点前变化");
        Object[] saved = original.toArray();
        return notes -> {
            List<Talent> current = live();
            if (current != original) RawState.requireUnchanged(RawState.same(saved, original.toArray()));
            if (!RawState.same(saved, original.toArray())) {
                synchronized (original) {
                    original.clear();
                    for (Object value : saved) original.add((Talent) value);
                }
            }
            if (current != original && !Reflect.putStatic(Talent.class, "ALL", original))
                throw new IllegalStateException("Talent.ALL 原始容器恢复失败");
        };
    }

    @Override
    public List<String> baseline() {
        return Baseline.of("talent");
    }

    @Override
    public Snapshot snapshot(boolean includeCaches, List<String> notes) {
        List<Talent> live = live();
        if (live == null) {
            throw new IllegalStateException("Talent.ALL 不可读（核心结构已变）");
        }
        Object[] captured;
        synchronized (live) { captured = live.toArray(); }
        List<Entry> entries = new ArrayList<>(captured.length);
        for (int i = 0; i < captured.length; i++) {
            Talent talent = (Talent) captured[i];
            if (talent == null) {
                notes.add("Talent.ALL 第 " + i + " 项为 null，已跳过");
                continue;
            }
            // record 的 toString 含全部字段，是最稳的冲突兜底串（跨端一致且不依赖加载顺序）
            entries.add(new Entry(talent.id(), String.valueOf(talent), talent, i, i,
                    Entry.SortMetadata.talent(talent.title(), talent.theme() == null ? "" : talent.theme().name(),
                            talent.team(), talent.rarity())));
        }
        return new Snapshot(entries, captured.length, List.of(), List.of(), live);
    }

    @Override
    @SuppressWarnings("unchecked")
    public void apply(Snapshot snapshot, List<Entry> ordered, List<String> notes) {
        Object field = Reflect.getStatic(Talent.class, "ALL");
        if (!(field instanceof List<?> raw)) {
            throw new IllegalStateException("Talent.ALL 类型异常");
        }
        List<Talent> live = (List<Talent>) raw;
        List<Talent> target = new ArrayList<>(ordered.size());
        for (Entry entry : ordered) {
            target.add((Talent) entry.element);
        }
        try {
            synchronized (live) {
                live.clear();
                live.addAll(target);
            }
        } catch (UnsupportedOperationException immutable) {
            if (!Reflect.putStatic(Talent.class, "ALL", new ArrayList<>(target))) {
                throw new IllegalStateException("Talent.ALL 不可变且替换失败");
            }
            notes.add("Talent.ALL 为不可变列表，已整体替换为可变副本");
        }
    }

    @Override
    public String describe() {
        return "Talent 列表（Talent.ALL 顺序 / Talent.index()）";
    }

    @SuppressWarnings("unchecked")
    private static List<Talent> live() {
        Object raw = Reflect.getStatic(Talent.class, "ALL");
        return raw instanceof List<?> list ? (List<Talent>) list : null;
    }
}
