package com.immortaladdon.orderguard.layout;

import java.util.ArrayList;
import java.util.List;

/**
 * 一张被管理的表在某一时刻的快照。
 *
 * <p>快照必须在写回之前取：switch 映射表、EnumSet 成员这些「按 ordinal 存的派生数据」
 * 一旦在写回之后再读，读到的就是新下标语义，置换会算错。</p>
 */
public final class Snapshot {
    public final List<Entry> entries;
    /** 原始容器长度（$VALUES.length 或列表 size），大于 entries.size() 说明有空洞。 */
    public final int rawSize;
    public final List<SwitchCache> caches;
    /** 枚举内部 EnumSet（Profession.DISABLED）的成员身份键。 */
    public final List<String> enumSetMembers;
    /** 容器身份参与写前和回滚复核，防止把同内容的新容器当作旧表。 */
    public final Object containerIdentity;

    public Snapshot(List<Entry> entries, int rawSize, List<SwitchCache> caches, List<String> enumSetMembers) {
        this(entries, rawSize, caches, enumSetMembers, null);
    }

    public Snapshot(List<Entry> entries, int rawSize, List<SwitchCache> caches, List<String> enumSetMembers,
                    Object containerIdentity) {
        this.entries = entries == null ? List.of() : List.copyOf(entries);
        this.rawSize = rawSize;
        this.caches = caches == null ? List.of() : List.copyOf(caches);
        this.enumSetMembers = enumSetMembers == null ? List.of() : List.copyOf(enumSetMembers);
        this.containerIdentity = containerIdentity;
    }

    /** 空快照（表不可用时的占位）。 */
    public static Snapshot empty() {
        return new Snapshot(List.of(), 0, new ArrayList<>(), List.of());
    }

    public int holes() {
        return Math.max(0, rawSize - entries.size());
    }

    public List<String> keys() {
        List<String> out = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            out.add(entry.key);
        }
        return out;
    }

    public Entry find(String key) {
        for (Entry entry : entries) {
            if (entry.key.equals(key)) {
                return entry;
            }
        }
        return null;
    }

    /** 已经是目标顺序且原始下标完整；派生缓存由表实现另行核对。 */
    public boolean matchesOrder(List<Entry> ordered) {
        if (rawSize != entries.size() || entries.size() != ordered.size()) return false;
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            if (entry.element != ordered.get(i).element || !entry.key.equals(ordered.get(i).key)
                    || entry.index != i || entry.ordinal != i
                    || entry.element instanceof Enum<?> value && value.ordinal() != i) return false;
        }
        return true;
    }
}
