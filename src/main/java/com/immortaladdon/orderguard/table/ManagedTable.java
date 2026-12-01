package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import java.util.List;

/**
 * 一张可被序衡管理的表。
 *
 * <p>实现者负责快照、表自身的结构约束和写回，排序规则统一在
 * {@link com.immortaladdon.orderguard.layout.LayoutPlanner}。</p>
 */
public interface ManagedTable {

    /** 表标识：profession / talent / tags / debuff。 */
    String id();

    /**
     * 是否允许重排。
     *
     * <p>false 表示只审计不写回 —— 给「派生缓存无法安全重建」的表用（当前是 DebuffType）。</p>
     */
    boolean rewritable();

    /**
     * @param includeCaches 是否连按 ordinal 索引的派生缓存（switch 映射表 / EnumSet）一起快照。
     *                      归一前取证必须为 true，写回后校验用 false。
     * @param notes         诊断信息出口
     */
    Snapshot snapshot(boolean includeCaches, List<String> notes);

    /** 核心自带的身份键名单（顺序即基线顺序）。 */
    List<String> baseline();

    /** 在任何表写入前校验本表的结构约束；只读，不得改写快照或活动表。 */
    default void validateOrder(List<Entry> ordered) { }

    /** 按 ordered 写回。元素集合必须与快照一致，只改顺序。 */
    void apply(Snapshot snapshot, List<Entry> ordered, List<String> notes) throws Exception;

    /** 与受管表的其他协作写入者使用同一宿主 monitor。 */
    default Object monitor() { return this; }

    /** 真实表可在核对派生状态后跳过完全无效的写入。 */
    default boolean needsWrite(Snapshot before, List<Entry> ordered) { return true; }

    @FunctionalInterface
    interface Undo { void restore(List<String> notes) throws Exception; }

    /** 在写入锁内建立撤销点；真实表覆盖以保存原始容器、空洞和缓存引用。 */
    default Undo checkpoint(Snapshot before) {
        return notes -> apply(before, before.entries, notes);
    }

    /** 命令里显示用的一句话。 */
    String describe();
}
