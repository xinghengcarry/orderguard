package com.immortaladdon.orderguard.debuff;

import com.tearhpi.immortal.effect.*;
import com.tearhpi.immortal.difficulty.MutationChallenges;
import com.tearhpi.immortal.enemy.EnemyRegistry;
import com.tearhpi.immortal.gateboss.GateSiegeUnits;
import net.minecraft.nbt.*;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.Mob;

/** Sole HUD producer. Vanilla entity-data packets own tracking, entity lifetime and dimension routing. */
public final class DebuffHud {
    private DebuffHud() {}
    private record Good(Object world,java.util.UUID generation,long revision,long heartbeat,View view,long sampled) {}
    private static final long HOLD_NANOS=5_000_000_000L;
    private static final java.util.Map<Mob,Good> good=java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    public static void reset(){good.clear();}
    /** Display conversion: negative amplifiers have no positive level; MAX_VALUE saturates. */
    public static int displayLevel(int amplifier){return (int)Math.max(0L,Math.min(Integer.MAX_VALUE,(long)amplifier+1L));}
    public static CompoundTag read(SynchedEntityData data,EntityDataAccessor<CompoundTag> key){return data.get(key);}
    public static void sync(Mob mob, EntityDataAccessor<CompoundTag> key) {
        if(mob.level().isClientSide)return;
        try { synchronized(DebuffType.class) {
            var state=DebuffSafety.server(); // Guard immediately before reading effects, even with no players online.
            if(mob.getServer()!=state.owner())throw new IllegalStateException("HUD server generation mismatch");
            DebuffSnapshot snapshot=state.snapshot();
            long[] bits=new long[snapshot.contract.words()];int[] levels=new int[snapshot.size()];
            int mask=0, marks=0;
            for(int i=0;i<levels.length;i++) {
                DebuffType type=snapshot.type(i);var effect=mob.getEffect(type.effect());
                if(effect==null)continue;
                int level=displayLevel(effect.getAmplifier());
                if(level==0)continue;
                levels[i]=level;bits[i>>>6]|=1L<<(i&63);
                if(type.ordinal()<32)mask|=1<<type.ordinal();
            }
            for(int i=0;i<snapshot.markCount();i++)if(mob.hasEffect(snapshot.markEffect(i)))marks|=1<<i;
            CompoundTag next=new CompoundTag();
            next.putString("OGDictionary",snapshot.contract.digest());next.putUUID("OGGeneration",state.generation());next.putLong("OGRevision",state.revision());
            // One heartbeat per second proves continued sampling even when effect levels do not change.
            next.putLong("OGHeartbeat",Integer.toUnsignedLong(state.owner().getTickCount())/20L);
            next.putLongArray("OGBits",bits);next.putIntArray("OGLevels",levels);
            next.putInt("Mask",mask);next.putInt("Marks",marks);
            // The int projection is only for old diagnostic consumers. New getters translate by identity.
            for(int i=0;i<levels.length;i++)if(levels[i]>0&&snapshot.type(i).ordinal()<32)next.putInt("L"+snapshot.type(i).ordinal(),levels[i]);
            int enemy=mob.getPersistentData().getInt("ImmortalEnemyId");
            next.putBoolean("EarthFirmament",enemy==29);
            next.putBoolean("ExpandedEarthFirmament",enemy==29&&MutationChallenges.earthAura(mob));
            next.putBoolean("LightGuard",enemy==18);next.putBoolean("LightBearer",enemy==22);
            next.putBoolean("RegisteredEnemy",EnemyRegistry.of(mob)!=null);next.putBoolean("SiegeNorth",GateSiegeUnits.tagged(mob));
            // Cooperative publishers share the DebuffType monitor; registry checks run once per server tick.
            if(!next.equals(mob.getEntityData().get(key)))mob.getEntityData().set(key,next);
        }}catch(RuntimeException error){DebuffNetwork.report("单实体 HUD 采样暂停，将在后续 tick 重试",error);}
    }
    public record View(DebuffSnapshot snapshot, int[] levels, int marks, boolean authoritative,String issue) {
        public View(DebuffSnapshot snapshot,int[] levels){this(snapshot,levels,0,true,"");}
        public View(DebuffSnapshot snapshot,int[] levels,int marks){this(snapshot,levels,marks,true,"");}
    }
    private static View localView(Mob mob,DebuffSnapshot snapshot,String issue) {
        int[] local=new int[snapshot.size()];
        for(int i=0;i<local.length;i++){var effect=mob.getEffect(snapshot.type(i).effect());if(effect!=null)local[i]=displayLevel(effect.getAmplifier());}
        int marks=0;for(int i=0;i<snapshot.markCount();i++)if(mob.hasEffect(snapshot.markEffect(i)))marks|=1<<i;
        return new View(snapshot,local,marks,false,issue);
    }
    public static View view(Mob mob) {
        var session=mob.level().isClientSide?DebuffNetwork.client():null;
        DebuffSnapshot snapshot;
        java.util.UUID generation;
        try {
            var state=mob.level().isClientSide?null:DebuffSafety.server();
            snapshot=session!=null?session.snapshot():state!=null?state.snapshot():null;
            generation=session!=null?session.generation():state!=null?state.generation():null;
            if(snapshot==null)throw new IllegalStateException("HUD dictionary not installed before entity data");
        }catch(RuntimeException unavailable){
            Good last=good.get(mob);
            if(last!=null&&last.world==mob.level()) {
                if(mob.level().isClientSide)DebuffNetwork.request(mob);
                if(System.nanoTime()-last.sampled<=HOLD_NANOS)return new View(last.view.snapshot,last.view.levels,last.view.marks,false,"字典恢复中，暂保留最近样本");
                return localView(mob,last.view.snapshot,"字典不能唯一恢复，仅显示本地已知效果");
            }
            // Before the first descriptor, locally registered identities still allow honest local-only display.
            // A truly ambiguous local registry is reported visibly by the renderer instead of interpreting slots.
            return localView(mob,DebuffSnapshot.capture(),"权威字典尚未安装，仅显示本地已知效果");
        }
        try {
            if(mob.level().isClientSide&&DebuffNetwork.clientIssue()!=null)throw new IllegalStateException(DebuffNetwork.clientIssue());
            CompoundTag tag=((HudAccess)mob).orderguard$hudData();
            if(tag.isEmpty()){if(mob.level().isClientSide)DebuffNetwork.request(mob);return localView(mob,snapshot,"等待实体首份同步");}
            long revision=session!=null?session.revision():DebuffSafety.server().revision();
            if(!snapshot.contract.digest().equals(tag.getString("OGDictionary"))||!tag.hasUUID("OGGeneration")
                    ||!generation.equals(tag.getUUID("OGGeneration"))||!tag.contains("OGRevision",Tag.TAG_LONG)||tag.getLong("OGRevision")!=revision
                    ||!tag.contains("OGHeartbeat",Tag.TAG_LONG)||tag.getLong("OGHeartbeat")<0)
                throw new IllegalStateException("HUD packet dictionary/generation/revision mismatch");
            if(!(tag.get("OGBits") instanceof LongArrayTag b)||b.size()!=snapshot.contract.words()
                    ||!(tag.get("OGLevels") instanceof IntArrayTag l)||l.size()!=snapshot.size())throw new IllegalStateException("HUD packet budget mismatch");
            long[] bits=tag.getLongArray("OGBits");int[] levels=tag.getIntArray("OGLevels");snapshot.contract.validate(bits,levels);
            int marks=tag.getInt("Marks");if(snapshot.markCount()<32&&(marks>>>snapshot.markCount())!=0)throw new IllegalStateException("HUD unused mark bits set");
            long heartbeat=tag.getLong("OGHeartbeat"),now=System.nanoTime();Good prior=good.get(mob);
            if(prior!=null&&prior.world==mob.level()&&generation.equals(prior.generation)&&prior.revision==revision&&heartbeat<prior.heartbeat)
                throw new IllegalStateException("HUD entity heartbeat moved backwards");
            long sampled=prior!=null&&prior.world==mob.level()&&generation.equals(prior.generation)&&prior.revision==revision
                    &&prior.heartbeat==heartbeat&&java.util.Arrays.equals(prior.view.levels,levels)&&prior.view.marks==marks?prior.sampled:now;
            if(now-sampled>HOLD_NANOS)throw new IllegalStateException("HUD entity sample heartbeat expired");
            View result=new View(snapshot,levels,marks);good.put(mob,new Good(mob.level(),generation,revision,heartbeat,result,sampled));return result;
        }catch(RuntimeException error){
            DebuffNetwork.failClient(error);
            if(mob.level().isClientSide)DebuffNetwork.request(mob);
            Good last=good.get(mob);
            if(last!=null&&last.world==mob.level()&&generation.equals(last.generation)&&System.nanoTime()-last.sampled<=HOLD_NANOS) {
                // Reproject the last valid entity state by stable ID when a dictionary grew/reordered.
                int[] levels=new int[snapshot.size()];
                for(int i=0;i<snapshot.size();i++)for(int j=0;j<last.view.snapshot.size();j++)
                    if(snapshot.contract.entries().get(i).id().equals(last.view.snapshot.contract.entries().get(j).id())){levels[i]=last.view.levels[j];break;}
                int marks=0;for(int i=0;i<snapshot.markCount();i++)for(int j=0;j<last.view.snapshot.markCount();j++)
                    if(snapshot.marks().get(i).equals(last.view.snapshot.marks().get(j))&&(last.view.marks&(1<<j))!=0)marks|=1<<i;
                return new View(snapshot,levels,marks,false,"实体同步恢复中，暂保留最近样本");
            }
            // A new entity has no prior sample: use actual local effects while requesting authoritative data.
            return localView(mob,snapshot,"同步数据不可用，仅显示本地已知效果");
        }
    }
    public static int level(Mob mob,DebuffType type) { var view=view(mob);int i=view.snapshot().index(type);return i<0?0:view.levels()[i]; }
    public static boolean has(Mob mob,DebuffType type) {return level(mob,type)>0;}
    public static int mask(Mob mob) {var view=view(mob);int mask=0;for(int i=0;i<view.levels().length;i++)if(view.levels()[i]>0&&view.snapshot().type(i).ordinal()<32)mask|=1<<view.snapshot().type(i).ordinal();return mask;}
}
