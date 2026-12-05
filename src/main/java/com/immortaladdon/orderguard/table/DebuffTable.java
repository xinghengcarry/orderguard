package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.DebuffType;
import java.util.ArrayList;
import java.util.List;

/**
 * 异常状态枚举表（{@code DebuffType}）—— <b>只审计，不重排</b>。
 *
 * <p>为什么不重排：{@code MobMixin} 在类初始化时就把
 * {@code IMMORTAL_DEBUFF_TYPES = DebuffType.values()} 与
 * {@code IMMORTAL_DEBUFF_LEVEL_KEYS[ordinal]} 建成了定长数组，
 * {@code ExtraMobNameTag} 还有 {@code DEBUFFS} / {@code DEBUFF_TEXTURES}。
 * Mob 类在本模组拿到控制权之前就已经加载并初始化，这些数组已经按旧 ordinal 定型；
 * 此时改 ordinal 会得到「图标和等级对不上」的隐性错乱，而且
 * {@code Mask} 是走 {@code SynchedEntityData} 同步的位掩码 —— 错位后客户端显示的是别人的 debuff。</p>
 *
 * <p>所以这里只做两件事：把顺序与指纹写进报告、在双端不一致时给出明确告警，
 * 把「要不要重排 DebuffType」留给人来决策（真要做，需要一并重建上面那三张数组）。</p>
 */
public final class DebuffTable implements ManagedTable {

    @Override
    public String id() {
        return "debuff";
    }

    @Override
    public boolean rewritable() {
        return false;
    }

    @Override
    public List<String> baseline() {
        return Baseline.of("debuff");
    }

    @Override
    public Snapshot snapshot(boolean includeCaches, List<String> notes) {
        Object raw = Reflect.callValues(DebuffType.class);
        if (!(raw instanceof Object[] array)) {
            throw new IllegalStateException("DebuffType.values() 不可读");
        }
        List<Entry> entries = new ArrayList<>(array.length);
        for (int i = 0; i < array.length; i++) {
            if (array[i] instanceof DebuffType type) {
                entries.add(new Entry(type.name(), type.name(), type, i, type.ordinal()));
            }
        }
        if (includeCaches) {
            notes.add("枚举保持注册顺序；HUD 容量、稳定 ID 字典、独立握手与动态显示缓存由 debuff 安全子系统管理，不受本表排序开关控制");
        }
        return new Snapshot(entries, array.length, List.of(), List.of());
    }

    @Override
    public void apply(Snapshot snapshot, List<Entry> ordered, List<String> notes) {
        notes.add("DebuffType 为只审计表，未重排");
    }

    @Override
    public String describe() {
        return "DebuffType 枚举（只审计；HUD 使用独立稳定 ID 字典，显示排序不修改 ordinal）";
    }
}
