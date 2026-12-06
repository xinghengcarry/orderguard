package com.immortaladdon.orderguard.debuff;

import com.tearhpi.immortal.effect.DebuffType;
import com.tearhpi.immortal.effect.HudMarks;
import net.minecraftforge.registries.ForgeRegistries;
import java.util.*;

/** Immutable local translation. All cooperative enum publishers use DebuffType.class. */
public final class DebuffSnapshot {
    public final DebuffContract contract;
    private final DebuffType[] local, wire;
    private final Map<String,Integer> stableIndices=new HashMap<>();
    private final IdentityHashMap<DebuffType,Integer> indices = new IdentityHashMap<>();
    private final List<String> marks,localMarks;
    private final List<DebuffContract.Entry> localEntries;
    private DebuffSnapshot(DebuffType[] values) { this(values,null,null); }
    private DebuffSnapshot(DebuffType[] values, DebuffContract remote, List<String> remoteMarks) {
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
        localEntries=List.copyOf(entries);
        contract = remote == null ? new DebuffContract(entries) : remote;
        wire = new DebuffType[contract.entries().size()];
        for (int i=0;i<wire.length;i++) {
            wire[i]=byId.get(contract.entries().get(i).id());
            if(wire[i]==null)throw new IllegalStateException("Required server HUD effect missing locally: "+contract.entries().get(i).id());
            indices.put(wire[i], i);stableIndices.put(contract.entries().get(i).id(),i);
        }
        if (HudMarks.count() > 32) throw new IllegalStateException("HudMarks exceeds its separate 32 bit contract");
        List<String> markIds = new ArrayList<>();
        for (int i=0;i<HudMarks.count();i++) markIds.add(Objects.requireNonNull(ForgeRegistries.MOB_EFFECTS.getKey(HudMarks.effect(i))).toString());
        localMarks=List.copyOf(markIds);
        marks = List.copyOf(remoteMarks == null ? markIds : remoteMarks);
        if(new HashSet<>(marks).size()!=marks.size())throw new IllegalStateException("Duplicate HUD mark identity");
        for(String id:marks)if(!markIds.contains(id))throw new IllegalStateException("Required server HUD mark missing locally: "+id);
    }
    public static DebuffSnapshot capture() { synchronized (DebuffType.class) { return new DebuffSnapshot(DebuffType.values()); } }
    public static DebuffSnapshot bind(DebuffContract remote,List<String> marks) { synchronized(DebuffType.class) { return new DebuffSnapshot(DebuffType.values(),remote,marks); } }
    public int markCount() { return marks.size(); }
    public net.minecraft.world.effect.MobEffect markEffect(int index) { return ForgeRegistries.MOB_EFFECTS.getValue(new net.minecraft.resources.ResourceLocation(marks.get(index))); }
    public int localMarkIndex(int wireIndex) { var effect=markEffect(wireIndex);for(int i=0;i<HudMarks.count();i++)if(HudMarks.effect(i)==effect)return i;return -1; }
    public int size() { return wire.length; }
    public DebuffType type(int index) { return wire[index]; }
    public int index(DebuffType type) { Integer exact=indices.get(type);if(exact!=null)return exact;var id=ForgeRegistries.MOB_EFFECTS.getKey(type.effect());return id==null?-1:stableIndices.getOrDefault(id.toString(),-1); }
    public List<String> marks() { return marks; }
    public void assertCurrent() {
        DebuffType[] now=DebuffType.values();
        if (now.length!=local.length) throw new IllegalStateException("Debuff registry changed after sealing");
        for (int i=0;i<now.length;i++) {
            DebuffType type=now[i];
            if (type!=local[i] || type.ordinal()!=i) throw new IllegalStateException("Debuff registry changed at " + i);
            var e=localEntries.get(i);
            if (!e.id().equals(String.valueOf(ForgeRegistries.MOB_EFFECTS.getKey(type.effect())))
                    || e.leveled()!=type.isLeveled())
                throw new IllegalStateException("Debuff semantics changed: " + e.id());
        }
        if (HudMarks.count()!=localMarks.size()) throw new IllegalStateException("HudMarks changed after sealing");
        for(int i=0;i<localMarks.size();i++) if(!localMarks.get(i).equals(String.valueOf(ForgeRegistries.MOB_EFFECTS.getKey(HudMarks.effect(i)))))
            throw new IllegalStateException("HudMarks identity changed");
    }
}
