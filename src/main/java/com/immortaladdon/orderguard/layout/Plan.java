package com.immortaladdon.orderguard.layout;

import java.util.List;

/** 规范顺序的计算结果。 */
public final class Plan {
    /** 目标顺序（元素与快照一一对应，不增不减）。 */
    public final List<Entry> ordered;
    public final List<String> keys;
    /** 基线段身份键（按基线顺序；锁定核心时这段不参与排序）。 */
    public final List<String> coreKeys;
    public final List<String> extensionKeys;
    public final List<String> duplicates;
    public final List<String> notes;

    public Plan(List<Entry> ordered, List<String> coreKeys, List<String> extensionKeys,
                List<String> duplicates, List<String> notes) {
        this.ordered = List.copyOf(ordered);
        this.keys = ordered.stream().map(entry -> entry.key).toList();
        this.coreKeys = List.copyOf(coreKeys);
        this.extensionKeys = List.copyOf(extensionKeys);
        this.duplicates = List.copyOf(duplicates);
        this.notes = List.copyOf(notes);
    }
}
