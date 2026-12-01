package com.immortaladdon.orderguard.content;

import java.util.*;
import java.util.function.Function;

/**
 * 对第三方生成的临时内容池按职业和类别做过滤，同时保留未受影响时的原列表。
 *
 * <p>全部元素被关闭时返回内部哨兵，调用方可以把“原本为空”和“过滤后为空”区分开，
 * 从而返回空奖励或阻止随机选择，而不会把已禁用内容重新放回池中。</p>
 */
public final class ContentPools {
    private static final List<?> FILTERED_EMPTY = Collections.unmodifiableList(new ArrayList<>());
    private ContentPools() { }
    /** 区分明确被关闭的池与原本就为空的核心或 DLC 池。 */
    public static boolean removedAll(List<?> pool) { return pool == FILTERED_EMPTY; }
    @SuppressWarnings("unchecked")
    public static <T> List<T> filter(List<T> pool, ContentState state, Function<T, String> owner, ContentCategory category) {
        if (pool == null || pool.isEmpty() || !state.anyDisabled(category)) return pool;
        List<T> kept = new ArrayList<>();
        for (T element : pool) if (!state.disabled(owner.apply(element), category)) kept.add(element);
        return kept.size() == pool.size() ? pool : kept.isEmpty() ? (List<T>) FILTERED_EMPTY : List.copyOf(kept);
    }
}
