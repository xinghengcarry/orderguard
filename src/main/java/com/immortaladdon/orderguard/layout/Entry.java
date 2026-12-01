package com.immortaladdon.orderguard.layout;

/**
 * 表里的一条元素。
 *
 * <p>{@code key} 是排序依据（身份键），{@code tieBreak} 是同名冲突时的确定性兜底串。
 * 两者都必须是「与加载顺序无关」的纯数据，否则排序不可复现。</p>
 */
public final class Entry {
    /** 身份键：枚举常量名 / 天赋 id / 词条名。 */
    public final String key;
    /** 冲突兜底：同 key 时用它做第二排序键，仍然跨端一致。 */
    public final String tieBreak;
    /** 元素原始引用（枚举常量 / Talent / String）。 */
    public final Object element;
    /** 归一前的下标（$VALUES 下标或列表位置）。 */
    public final int index;
    /** 归一前的 ordinal；非枚举表等于 {@code index}。 */
    public final int ordinal;

    public Entry(String key, String tieBreak, Object element, int index, int ordinal) {
        this.key = key == null ? "" : key;
        this.tieBreak = tieBreak == null ? "" : tieBreak;
        this.element = element;
        this.index = index;
        this.ordinal = ordinal;
    }

    @Override
    public String toString() {
        return key + "@" + ordinal;
    }
}
