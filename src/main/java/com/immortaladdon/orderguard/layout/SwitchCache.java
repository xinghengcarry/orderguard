package com.immortaladdon.orderguard.layout;

import java.util.Map;

/**
 * 一张「按 ordinal 下标」的 switch 映射表快照。
 *
 * <p>javac 给 {@code switch (enumValue)} 生成的 {@code $SwitchMap$...$枚举名} 数组，
 * 值 = case 编号，下标 = ordinal。枚举一重排，这张表就全错位：
 * 轻则跑错分支，重则 {@code ArrayIndexOutOfBoundsException}（数组长度只到旧最大 ordinal）。
 * 所以在改 ordinal 之前必须先拍快照，改完再按「旧 ordinal → 新 ordinal」整体置换。</p>
 */
public final class SwitchCache {
    /** 持有该数组的类（通常是 javac 生成的合成类，如 {@code Profession$1}）。 */
    public final Class<?> holder;
    public final String fieldName;
    /** 快照内容（构建时的旧下标语义）。 */
    public final int[] values;
    /** 活动数组身份；旧式测试快照可不提供。 */
    public final Object arrayIdentity;

    public SwitchCache(Class<?> holder, String fieldName, int[] values) {
        this(holder, fieldName, values, null);
    }

    public SwitchCache(Class<?> holder, String fieldName, int[] values, Object arrayIdentity) {
        this.holder = holder;
        this.fieldName = fieldName;
        this.values = values == null ? new int[0] : values.clone();
        this.arrayIdentity = arrayIdentity;
    }

    public String describe() {
        return holder == null ? fieldName : holder.getName() + "." + fieldName;
    }

    /**
     * 按「旧 ordinal → 新 ordinal」重排并扩容。
     *
     * <p>纯函数，便于脱离游戏单测。规则：</p>
     * <ul>
     *   <li>长度取 {@code max(旧长度, 新表大小)} —— 只扩不缩，避免 switch 越界；</li>
     *   <li>{@code next[新序号] = 旧表[旧序号]}，即把 case 编号搬到新位置；</li>
     *   <li>旧表没覆盖到的新常量保持 0（javac 的 default 分支约定）。</li>
     * </ul>
     */
    public int[] permute(Snapshot snapshot, Map<Object, Integer> newOrdinal, int newSize) {
        int length = Math.max(values.length, newSize);
        int[] next = new int[length];
        for (Entry entry : snapshot.entries) {
            Integer target = newOrdinal.get(entry.element);
            if (target == null || target < 0 || target >= length) {
                continue;
            }
            next[target] = entry.ordinal >= 0 && entry.ordinal < values.length
                    ? values[entry.ordinal] : 0;
        }
        return next;
    }
}

