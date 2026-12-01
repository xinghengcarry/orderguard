package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.TalentRoller;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 词条表（{@code TalentRoller.TAGS}）。
 *
 * <p>它是 {@code List.of(...)} 常量：顺序决定天赋页的筛选栏顺序，
 * 也决定 {@code ProfessionMenu} 里 {@code action - 30} 的词条编号。
 * 双端顺序不同 → 点同一个筛选项命中另一个词条。</p>
 */
public final class TagTable implements ManagedTable {

    @Override
    public String id() {
        return "tags";
    }

    @Override
    public boolean rewritable() {
        return true;
    }

    @Override
    public Object monitor() { return TalentRoller.class; }

    @Override
    public boolean needsWrite(Snapshot before, List<Entry> ordered) { return !before.matchesOrder(ordered); }

    @Override
    public Undo checkpoint(Snapshot before) {
        Object original = Reflect.getStatic(TalentRoller.class, "TAGS");
        if (!(original instanceof List<?> list) || original != before.containerIdentity)
            throw new IllegalStateException("TAGS 容器在建立撤销点前变化");
        Object[] saved = list.toArray();
        return notes -> {
            RawState.requireUnchanged(RawState.same(saved, list.toArray()));
            if (!Reflect.putStatic(TalentRoller.class, "TAGS", original))
                throw new IllegalStateException("TAGS 原始容器恢复失败");
        };
    }

    @Override
    public List<String> baseline() {
        return Baseline.of("tags");
    }

    @Override
    public Snapshot snapshot(boolean includeCaches, List<String> notes) {
        Object raw = Reflect.getStatic(TalentRoller.class, "TAGS");
        if (!(raw instanceof List<?> list)) {
            throw new IllegalStateException("TalentRoller.TAGS 不可读（核心结构已变）");
        }
        List<Entry> entries = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            String tag = item == null ? "" : String.valueOf(item);
            entries.add(new Entry(tag, tag, tag, i, i));
        }
        return new Snapshot(entries, list.size(), List.of(), List.of(), list);
    }

    @Override
    public void apply(Snapshot snapshot, List<Entry> ordered, List<String> notes) {
        List<String> target = new ArrayList<>(ordered.size());
        for (Entry entry : ordered) {
            target.add(String.valueOf(entry.element));
        }
        List<String> next = Collections.unmodifiableList(target);
        if (!Reflect.putStatic(TalentRoller.class, "TAGS", next)) {
            throw new IllegalStateException("TalentRoller.TAGS 写回失败");
        }
    }

    @Override
    public String describe() {
        return "TalentRoller.TAGS 词条列表";
    }
}
