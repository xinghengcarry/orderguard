package com.immortaladdon.orderguard.table;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Snapshot;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.DebuffType;
import java.util.ArrayList;
import java.util.List;

/**
 * 异常状态枚举表（{@code DebuffType}）只审计，不参与通用枚举排序。
 * <p>0.4.2 的启动期 ordinal 修复由 DebuffSafety 单独执行：保留数组位置，
 * 在身份、原生段和已知缓存检查通过后对齐扩展 ordinal，并同步 Mob 与枚举缓存。
 * HUD 显示排序仍只改变显示顺序，联机字典使用稳定效果 ID。</p>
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
