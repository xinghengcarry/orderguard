package com.immortaladdon.orderguard.debuff;

import com.tearhpi.immortal.effect.DebuffType;
import com.tearhpi.immortal.effect.HudMarks;
import net.minecraft.resources.ResourceLocation;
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
    private record Missing(String id, boolean registered) {
        static Missing inspect(String id) {
            var key=new ResourceLocation(id);
            var effects=ForgeRegistries.MOB_EFFECTS;
            var effect=effects.containsKey(key)?effects.getValue(key):null;
            return new Missing(id,effect!=null&&key.equals(effects.getKey(effect)));
        }
        String reason(){return id+(registered?" 已注册，核心异常表未收录":" 本端未注册该效果");}
    }
    static final class MissingEffects extends IllegalStateException {
        private final List<DebuffContract.Entry> entries;
        private final boolean allRegistered;
        final String details;
        MissingEffects(List<Missing> missing,DebuffSnapshot localSnapshot) {
            super(String.join("；",missing.stream().limit(3).map(Missing::reason).toList())+"。共缺 "+missing.size()
                    +" 项。请核对"+(missing.stream().allMatch(Missing::registered)?"异常扩展注册日志":"双方实际加载的 DLC 和版本")+"，详见 logs/latest.log");
            allRegistered=missing.stream().allMatch(Missing::registered);
            entries=localSnapshot.localEntries;
            details=missing+" local="+localSnapshot.describe();
        }
        boolean mayRecover(DebuffSnapshot baseline) {
            if(!allRegistered||baseline==null)return false;
            if(entries.size()!=baseline.localEntries.size())return true;
            for(int slot=0;slot<entries.size();slot++)if(!entries.get(slot).id().equals(baseline.localEntries.get(slot).id()))return true;
            return false;
        }
    }
    String describe(){
        var text=new StringJoiner(", ");
        for(int slot=0;slot<local.length;slot++)text.add(slot+":"+local[slot].name()+"="+localEntries.get(slot).id());
        return text.toString();
    }
    private DebuffSnapshot(DebuffType[] values) { this(values,null,null); }
    private DebuffSnapshot(DebuffType[] values, DebuffContract remote, List<String> remoteMarks) {
        local = values.clone();
        List<DebuffContract.Entry> entries = new ArrayList<>();
        Map<String,DebuffType> byId = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (int i=0;i<values.length;i++) {
            DebuffType type = values[i];
            if (type == null) throw new IllegalStateException("核心异常表存在空项，位置=" + i);
            if (!names.add(type.name())) throw new IllegalStateException("核心异常枚举名重复："+type.name()+"，位置="+i);
            if (type.ordinal() != i) throw new IllegalStateException("核心异常序号损坏："+type.name()+"，序号="+type.ordinal()+"，应为="+i);
            var key = ForgeRegistries.MOB_EFFECTS.getKey(type.effect());
            if (key == null) throw new IllegalStateException("核心异常未绑定到已注册效果：" + type.name()+"，位置="+i);
            entries.add(new DebuffContract.Entry(key.toString(), type.isLeveled(), type.isPowerful(), type.maxLevel()));
            var prior=byId.put(key.toString(),type);
            if (prior != null) throw new IllegalStateException("核心异常效果 ID 重复："+key+"（"+prior.name()+" / "+type.name()+"）");
        }
        localEntries=List.copyOf(entries);
        contract = remote == null ? new DebuffContract(entries) : remote;
        wire = new DebuffType[contract.entries().size()];
        List<Missing> missing=null;
        for (int i=0;i<wire.length;i++) {
            String id=contract.entries().get(i).id();
            wire[i]=byId.get(id);
            if(wire[i]==null){
                if(missing==null)missing=new ArrayList<>();
                missing.add(Missing.inspect(id));
            }else{
                indices.put(wire[i], i);stableIndices.put(id,i);
            }
        }
        if (HudMarks.count() > 32) throw new IllegalStateException("本端 HUD 标记超过 32 项");
        List<String> markIds = new ArrayList<>();
        for (int i=0;i<HudMarks.count();i++) {
            var key=ForgeRegistries.MOB_EFFECTS.getKey(HudMarks.effect(i));
            if(key==null)throw new IllegalStateException("本端 HUD 标记未注册，位置="+i);
            markIds.add(key.toString());
        }
        localMarks=List.copyOf(markIds);
        marks = List.copyOf(remoteMarks == null ? markIds : remoteMarks);
        if(new HashSet<>(marks).size()!=marks.size())throw new IllegalStateException("HUD 标记 ID 重复");
        for(String id:marks)if(!markIds.contains(id))throw new IllegalStateException("本端缺少必需的 HUD 标记："+id);
        if(missing!=null)throw new MissingEffects(missing,this);
    }
    public static DebuffSnapshot capture() { synchronized (DebuffType.class) { return new DebuffSnapshot(DebuffType.values()); } }
    public static DebuffSnapshot bind(DebuffContract remote,List<String> marks) { synchronized(DebuffType.class) { return new DebuffSnapshot(DebuffType.values(),remote,marks); } }
    public int markCount() { return marks.size(); }
    public net.minecraft.world.effect.MobEffect markEffect(int index) { return ForgeRegistries.MOB_EFFECTS.getValue(new net.minecraft.resources.ResourceLocation(marks.get(index))); }
    public int localMarkIndex(int wireIndex) { var effect=markEffect(wireIndex);for(int i=0;i<HudMarks.count();i++)if(HudMarks.effect(i)==effect)return i;return -1; }
    public int size() { return wire.length; }
    public DebuffType type(int index) { return wire[index]; }
    int stableIndex(String id) { return stableIndices.getOrDefault(id,-1); }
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
