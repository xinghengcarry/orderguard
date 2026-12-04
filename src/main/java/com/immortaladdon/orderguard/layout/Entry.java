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
    /** 本轮快照的纯排序/展示值；原对象仅留给表适配、校验和写回。 */
    public final SortMetadata metadata;

    public enum Kind { OTHER, PROFESSION, TALENT }
    public record SortMetadata(Kind kind, String title, String theme, boolean team, int rarity) {
        public SortMetadata {
            kind = kind == null ? Kind.OTHER : kind;
            title = title == null ? "" : title;
            theme = theme == null ? "" : theme;
        }
        public static SortMetadata other() { return new SortMetadata(Kind.OTHER, "", "", false, 0); }
        public static SortMetadata profession(String title) { return new SortMetadata(Kind.PROFESSION, title, "", false, 0); }
        public static SortMetadata talent(String title, String theme, boolean team, int rarity) {
            return new SortMetadata(Kind.TALENT, title, theme, team, rarity);
        }
    }

    public Entry(String key, String tieBreak, Object element, int index, int ordinal) {
        this(key, tieBreak, element, index, ordinal, SortMetadata.other());
    }

    public Entry(String key, String tieBreak, Object element, int index, int ordinal, SortMetadata metadata) {
        this.key = key == null ? "" : key;
        this.tieBreak = tieBreak == null ? "" : tieBreak;
        this.element = element;
        this.index = index;
        this.ordinal = ordinal;
        this.metadata = metadata == null ? SortMetadata.other() : metadata;
    }

    public String title() { return metadata.title().isBlank() ? key : metadata.title(); }

    @Override
    public String toString() {
        return key + "@" + ordinal;
    }
}
