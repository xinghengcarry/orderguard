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
    public static CompoundTag read(SynchedEntityData data,EntityDataAccessor<CompoundTag> key){return data.get(key);}
    public static void sync(Mob mob, EntityDataAccessor<CompoundTag> key) {
        if(mob.level().isClientSide)return;
        synchronized(DebuffType.class) {
            var state=DebuffSafety.server(); // Guard immediately before reading effects, even with no players online.
            if(mob.getServer()!=state.owner())throw new IllegalStateException("HUD server generation mismatch");
            DebuffSnapshot snapshot=state.snapshot();
            long[] bits=new long[snapshot.contract.words()];int[] levels=new int[snapshot.size()];
            int mask=0, marks=0;
            for(int i=0;i<levels.length;i++) {
                DebuffType type=snapshot.type(i);var effect=mob.getEffect(type.effect());
                if(effect==null)continue;
                long level=(long)effect.getAmplifier()+1;
                if(level<1||level>Integer.MAX_VALUE)throw new IllegalStateException("HUD amplifier outside signed level budget");
                levels[i]=(int)level;bits[i>>>6]|=1L<<(i&63);
                if(type.ordinal()<32)mask|=1<<type.ordinal();
            }
            for(int i=0;i<HudMarks.count();i++)if(mob.hasEffect(HudMarks.effect(i)))marks|=1<<i;
            CompoundTag next=new CompoundTag();
            next.putString("OGDictionary",snapshot.contract.digest());next.putUUID("OGGeneration",state.generation());
            next.putLongArray("OGBits",bits);next.putIntArray("OGLevels",levels);
            next.putInt("Mask",mask);next.putInt("Marks",marks);
            // The int projection is only for old diagnostic consumers. New getters translate by identity.
            for(int i=0;i<levels.length;i++)if(levels[i]>0&&snapshot.type(i).ordinal()<32)next.putInt("L"+snapshot.type(i).ordinal(),levels[i]);
            int enemy=mob.getPersistentData().getInt("ImmortalEnemyId");
            next.putBoolean("EarthFirmament",enemy==29);
            next.putBoolean("ExpandedEarthFirmament",enemy==29&&MutationChallenges.earthAura(mob));
            next.putBoolean("LightGuard",enemy==18);next.putBoolean("LightBearer",enemy==22);
            next.putBoolean("RegisteredEnemy",EnemyRegistry.of(mob)!=null);next.putBoolean("SiegeNorth",GateSiegeUnits.tagged(mob));
            snapshot.assertCurrent(); // Detect non-cooperative publication during this sample; never publish partial data.
            if(!next.equals(mob.getEntityData().get(key)))mob.getEntityData().set(key,next);
        }
    }
    public record View(DebuffSnapshot snapshot, int[] levels) {}
    public static View view(Mob mob) {
        try {return checkedView(mob);}
        catch(RuntimeException error){
            if(!mob.level().isClientSide)throw error;
            var session=DebuffNetwork.client();
            DebuffNetwork.failClient(error);
            if(session==null)throw error;
            return new View(session.snapshot(),new int[session.snapshot().size()]);
        }
    }
    private static View checkedView(Mob mob) {
        CompoundTag tag=((HudAccess)mob).orderguard$hudData();
        var session=mob.level().isClientSide?DebuffNetwork.client():null;
        var server=mob.level().isClientSide?null:DebuffSafety.server();
        DebuffSnapshot snapshot=session!=null?session.snapshot():server!=null?server.snapshot():null;
        if(snapshot==null)throw new IllegalStateException("HUD dictionary not installed before entity data");
        snapshot.assertCurrent();
        if(tag.isEmpty())return new View(snapshot,new int[snapshot.size()]); // New tracked entity, before initial entity-data packet.
        var generation=session!=null?session.generation():server.generation();
        if(!snapshot.contract.digest().equals(tag.getString("OGDictionary"))||!tag.hasUUID("OGGeneration")||!generation.equals(tag.getUUID("OGGeneration")))
            throw new IllegalStateException("HUD packet dictionary/generation mismatch");
        if(!(tag.get("OGBits") instanceof LongArrayTag b)||b.size()!=snapshot.contract.words()
                ||!(tag.get("OGLevels") instanceof IntArrayTag l)||l.size()!=snapshot.size())throw new IllegalStateException("HUD packet budget mismatch");
        long[] bits=tag.getLongArray("OGBits");int[] levels=tag.getIntArray("OGLevels");snapshot.contract.validate(bits,levels);
        return new View(snapshot,levels);
    }
    public static int level(Mob mob,DebuffType type) { var view=view(mob);int i=view.snapshot().index(type);return i<0?0:view.levels()[i]; }
    public static boolean has(Mob mob,DebuffType type) {return level(mob,type)>0;}
    public static int mask(Mob mob) {var view=view(mob);int mask=0;for(int i=0;i<view.levels().length;i++)if(view.levels()[i]>0&&view.snapshot().type(i).ordinal()<32)mask|=1<<view.snapshot().type(i).ordinal();return mask;}
}
