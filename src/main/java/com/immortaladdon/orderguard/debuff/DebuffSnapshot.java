package com.immortaladdon.orderguard.debuff;

import com.tearhpi.immortal.effect.DebuffType;
import com.tearhpi.immortal.effect.HudMarks;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

/** Immutable local translation. All cooperative enum publishers use DebuffType.class. */
public final class DebuffSnapshot {
    public final DebuffContract contract;
    private final DebuffType[] local, wire;
    private final IdentityHashMap<DebuffType,Integer> indices = new IdentityHashMap<>();
    private final List<String> marks;
    private DebuffSnapshot(DebuffType[] values) {
        local = values.clone();
        List<DebuffContract.Entry> entries = new ArrayList<>();
        Map<String,DebuffType> byId = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (int i=0;i<values.length;i++) {
            DebuffType type = values[i];
            if (type == null) throw new IllegalStateException("Debuff null entry at index=" + i);
            if (!names.add(type.name())) throw new IllegalStateException("Debuff duplicate name at index=" + i + " name=" + type.name());
            if (type.ordinal() != i) throw new IllegalStateException("Debuff ordinal/index damaged at " + i
                    + " name=" + type.name() + " actualOrdinal=" + type.ordinal() + " expectedOrdinal=" + i);
            var key = ForgeRegistries.MOB_EFFECTS.getKey(type.effect());
            if (key == null) throw new IllegalStateException("Unregistered debuff: " + type.name());
            entries.add(new DebuffContract.Entry(key.toString(), type.isLeveled(), type.isPowerful(), type.maxLevel()));
            if (byId.put(key.toString(),type) != null) throw new IllegalStateException("Duplicate debuff effect: " + key);
        }
        contract = new DebuffContract(entries);
        wire = new DebuffType[values.length];
        for (int i=0;i<wire.length;i++) { wire[i]=byId.get(contract.entries().get(i).id()); indices.put(wire[i], i); }
        if (HudMarks.count() > 32) throw new IllegalStateException("HudMarks exceeds its separate 32 bit contract");
        List<String> markIds = new ArrayList<>();
        for (int i=0;i<HudMarks.count();i++) markIds.add(Objects.requireNonNull(ForgeRegistries.MOB_EFFECTS.getKey(HudMarks.effect(i))).toString());
        marks = List.copyOf(markIds);
    }
    public static DebuffSnapshot capture() { synchronized (DebuffType.class) { return new DebuffSnapshot(DebuffType.values()); } }
    public int size() { return wire.length; }
    public DebuffType type(int index) { return wire[index]; }
    public int index(DebuffType type) { return indices.getOrDefault(type,-1); }
    public List<String> marks() { return marks; }
    public void assertCurrent() {
        DebuffType[] now=DebuffType.values();
        if (now.length!=local.length) throw new IllegalStateException("Debuff registry changed after sealing");
        for (int i=0;i<now.length;i++) {
            DebuffType type=now[i];
            if (type!=local[i] || type.ordinal()!=i) throw new IllegalStateException("Debuff registry changed at " + i);
            var e=contract.entries().get(indices.get(type));
            if (!e.id().equals(String.valueOf(ForgeRegistries.MOB_EFFECTS.getKey(type.effect())))
                    || e.leveled()!=type.isLeveled() || e.powerful()!=type.isPowerful() || e.maxLevel()!=type.maxLevel())
                throw new IllegalStateException("Debuff semantics changed: " + e.id());
        }
        if (HudMarks.count()!=marks.size()) throw new IllegalStateException("HudMarks changed after sealing");
        for(int i=0;i<marks.size();i++) if(!marks.get(i).equals(String.valueOf(ForgeRegistries.MOB_EFFECTS.getKey(HudMarks.effect(i)))))
            throw new IllegalStateException("HudMarks identity changed");
    }
}
