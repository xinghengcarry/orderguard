package com.immortaladdon.orderguard.validation.hud;

import com.google.gson.GsonBuilder;
import com.immortaladdon.orderguard.debuff.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.effect.*;
import com.tearhpi.immortal.entity.mob._ImmortalMob;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.*;
import net.minecraftforge.registries.*;
import sun.misc.Unsafe;

/** Developer-only. Installs real Forge effect fixtures and appends enum values in the two leased runtimes. */
@Mod("orderguard_hud_probe")
public final class HudRuntimeProbe {
    static final DeferredRegister<MobEffect> EFFECTS=DeferredRegister.create(ForgeRegistries.MOB_EFFECTS,"orderguard_hud_probe");
    static final List<RegistryObject<MobEffect>> effects=new ArrayList<>();
    static int checks;
    static boolean clientDone;
    public HudRuntimeProbe()throws Exception {
        var root=FMLPaths.GAMEDIR.get().toRealPath();
        if(!root.getFileName().toString().matches("validation-orderguard-0.3.22-(client|dedicated)")||!Boolean.getBoolean("ogprobe.enabled"))throw new IllegalStateException("Probe may only run in leased existing snapshots");
        for(int i=0;i<230;i++)effects.add(EFFECTS.register(String.format(Locale.ROOT,"fixture_%03d",i),()->new MobEffect(MobEffectCategory.HARMFUL,0x823456){}));
        var bus=FMLJavaModLoadingContext.get().getModEventBus();EFFECTS.register(bus);bus.addListener(this::loaded);
        MinecraftForge.EVENT_BUS.register(this);
        if(Boolean.getBoolean("ogprobe.lanHost"))MinecraftForge.EVENT_BUS.register(new HudLanProbe());
    }
    void loaded(FMLLoadCompleteEvent event){event.enqueueWork(()->{
        try {append();write("loaded",Map.of("count",DebuffType.values().length,"reversed",Boolean.getBoolean("ogprobe.reverse")));}
        catch(Exception e){throw new IllegalStateException(e);}
    });}
    static void append()throws Exception {
        Field uf=Unsafe.class.getDeclaredField("theUnsafe");uf.setAccessible(true);Unsafe u=(Unsafe)uf.get(null);
        synchronized(DebuffType.class){
            var original=DebuffType.values();int count=Integer.getInteger("ogprobe.count",256);
            if(count<original.length||count>256)throw new IllegalArgumentException("Probe count");
            var all=Arrays.copyOf(original,count);
            List<Integer> ids=new ArrayList<>();for(int i=0;i<count-original.length;i++)ids.add(i);
            if(Boolean.getBoolean("ogprobe.reverse"))Collections.reverse(ids);
            for(int i=original.length;i<count;i++) {
                int id=ids.get(i-original.length);DebuffType type=(DebuffType)u.allocateInstance(DebuffType.class);
                u.putObject(type,u.objectFieldOffset(Enum.class.getDeclaredField("name")),"OG_FIXTURE_"+id);
                Reflect.setOrdinal(type,i);
                u.putObject(type,u.objectFieldOffset(DebuffType.class.getDeclaredField("effect")),effects.get(id));
                u.putBoolean(type,u.objectFieldOffset(DebuffType.class.getDeclaredField("leveled")),true);
                u.putBoolean(type,u.objectFieldOffset(DebuffType.class.getDeclaredField("powerful")),false);
                u.putInt(type,u.objectFieldOffset(DebuffType.class.getDeclaredField("maxLevel")),Integer.MAX_VALUE);
                all[i]=type;
            }
            Field values=Arrays.stream(DebuffType.class.getDeclaredFields()).filter(f->f.isSynthetic()&&f.getType()==DebuffType[].class).findFirst().orElseThrow();
            if(!Reflect.putStatic(DebuffType.class,values,all))throw new IllegalStateException("Probe publication failed");Reflect.clearEnumCaches(DebuffType.class);
            if(Boolean.getBoolean("ogprobe.corrupt"))Reflect.setOrdinal(all[all.length-1],0);
        }
    }
    @SubscribeEvent public void started(ServerStartedEvent event)throws Exception {
        try {
            var snapshot=DebuffSafety.server().snapshot();
            Zombie mob=new Zombie(event.getServer().m_129783_());
            runServer(mob,snapshot);
            write("server",Map.of("status","PASS","checks",checks,"count",snapshot.size(),"digest",snapshot.contract.digest()));
        } catch(Throwable error){write("server",Map.of("status","FAIL","error",error.toString()));}
    }
    static void runServer(Mob mob,DebuffSnapshot snapshot)throws Exception {
        Method sync=Arrays.stream(Mob.class.getDeclaredMethods()).filter(m->m.getName().endsWith("immortal$syncDebuffHudData")).findFirst().orElseThrow();sync.setAccessible(true);
        var api=(_ImmortalMob)mob;
        for(int ordinal:new int[]{0,1,20,31,32,63,64,127,128,255}) {
            if(ordinal>=DebuffType.values().length)continue;
            mob.m_21219_();
            DebuffType type=DebuffType.values()[ordinal];
            check(mob.m_7292_(new MobEffectInstance(type.effect(),200,ordinal+1)),"effect applied");
            sync.invoke(mob,new Object[]{null});
            check(api.immortal$hasSyncedDebuff(type),"presence "+ordinal);
            check(api.immortal$getSyncedDebuffLevel(type)==ordinal+2,"level "+ordinal);
            var tag=((HudAccess)mob).orderguard$hudData();
            check(tag.m_128465_("OGLevels").length==snapshot.size(),"dynamic level length");
            if(ordinal>=32)check((api.immortal$getSyncedDebuffMask()&(1<<(ordinal&31)))==0,"no modulo32 projection alias");
            int revision=api.immortal$getSyncedDebuffRevision();
            mob.m_21219_();sync.invoke(mob,new Object[]{null});
            check(api.immortal$getSyncedDebuffRevision()!=revision,"same tick removal revision");
            check(!api.immortal$hasSyncedDebuff(type),"cleared");
        }
        for(var type:DebuffType.values())mob.m_7292_(new MobEffectInstance(type.effect(),200,2));
        sync.invoke(mob,new Object[]{null});
        for(var type:DebuffType.values())check(api.immortal$getSyncedDebuffLevel(type)==3,"all effects distinct");
        for(int enemy:new int[]{29,18,22}) {
            ((net.minecraftforge.common.extensions.IForgeEntity)mob).getPersistentData().m_128405_("ImmortalEnemyId",enemy);sync.invoke(mob,new Object[]{null});
            check(((HudAccess)mob).orderguard$hudData().m_128471_(enemy==29?"EarthFirmament":enemy==18?"LightGuard":"LightBearer"),"aura retained "+enemy);
        }
        for(int i=0;i<HudMarks.count();i++)mob.m_7292_(new MobEffectInstance(HudMarks.effect(i),200,0));
        sync.invoke(mob,new Object[]{null});check(api.immortal$getSyncedMarkMask()==(1<<HudMarks.count())-1,"all separate marks");
    }
    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event)throws Exception {
        if(FMLEnvironment.dist!=Dist.CLIENT||event.phase!=TickEvent.Phase.END)return;
        ClientCheck.tick();
    }
    static final class ClientCheck {
        static int after;
        static void tick()throws Exception {
            var mc=net.minecraft.client.Minecraft.m_91087_();if(mc.f_91073_==null||mc.f_91074_==null)return;
            if(clientDone){
                if(++after==10&&"delayed".equals(System.getProperty("ogprobe.mode")))
                    net.minecraft.client.Screenshot.m_92295_(Path.of(System.getProperty("ogprobe.output")).toFile(),"debuff-sort.png",mc.m_91385_(),message->{});
                if(after==20)mc.m_91152_(null);
                return;
            }
            clientDone=true;
            try {
                var client=DebuffNetwork.client();check(client!=null,"dictionary installed before world entry");
                var snapshot=client.snapshot();
                Zombie mob=new Zombie(mc.f_91073_);
                @SuppressWarnings("unchecked") var key=(EntityDataAccessor<CompoundTag>)Reflect.getStatic(Mob.class,"IMMORTAL_DEBUFF_HUD");
                check(key!=null,"actual synchronized HUD field");
                CompoundTag tag=new CompoundTag();tag.m_128359_("OGDictionary",snapshot.contract.digest());tag.m_128362_("OGGeneration",client.generation());
                long[] bits=new long[snapshot.contract.words()];int[] levels=new int[snapshot.size()];
                for(int i=0;i<levels.length;i++){bits[i>>>6]|=1L<<(i&63);levels[i]=i+1;}
                tag.m_128388_("OGBits",bits);tag.m_128385_("OGLevels",levels);tag.m_128405_("Marks",(1<<HudMarks.count())-1);
                mob.m_20088_().m_135381_(key,tag);
                for(int i=0;i<levels.length;i++)check(((_ImmortalMob)mob).immortal$getSyncedDebuffLevel(snapshot.type(i))==i+1,"client identity level");
                Class<?> cache=Class.forName("com.tearhpi.immortal.event.mob_name.ExtraMobNameTag$HudCache");
                var ctor=cache.getDeclaredConstructor();ctor.setAccessible(true);Object value=ctor.newInstance();
                // Reproduce the stale 28-slot instance from the audit, then exercise the transformed refresh.
                Reflect.putReferenceField(value,"active",new int[28]);Reflect.putReferenceField(value,"levels",new int[28]);
                Reflect.putReferenceField(value,"levelText",new String[28]);Reflect.putReferenceField(value,"levelWidth",new int[28]);
                Method refresh=cache.getDeclaredMethod("refreshDebuffs",Mob.class,_ImmortalMob.class,net.minecraft.client.gui.Font.class);refresh.setAccessible(true);
                refresh.invoke(value,mob,(_ImmortalMob)mob,mc.f_91062_);
                Field count=cache.getDeclaredField("activeCount");count.setAccessible(true);
                check(count.getInt(value)==snapshot.size()-1+HudMarks.count(),"all icons and marks, frozen excluded");
                int[] active=(int[])Reflect.getReferenceField(value,"active");
                check(active.length==snapshot.size()+HudMarks.count(),"old cache resized");
                CompoundTag empty=tag.m_6426_();empty.m_128388_("OGBits",new long[bits.length]);empty.m_128385_("OGLevels",new int[levels.length]);empty.m_128405_("Marks",0);
                mob.m_20088_().m_135381_(key,empty);refresh.invoke(value,mob,(_ImmortalMob)mob,mc.f_91062_);
                check(count.getInt(value)==0,"same tick cleared full cache");
                write("client",Map.of("status","PASS","checks",checks,"count",snapshot.size(),"digest",snapshot.contract.digest()));
                if("delayed".equals(System.getProperty("ogprobe.mode")))mc.m_91152_(new com.immortaladdon.orderguard.client.DebuffSortScreen(null));
            }catch(Throwable error){write("client",Map.of("status","FAIL","error",error.toString()));throw new IllegalStateException(error);}
        }
    }
    static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
    static void write(String stage,Map<String,?> data)throws Exception {
        Path output=Path.of(System.getProperty("ogprobe.output"));Files.createDirectories(output);
        Files.writeString(output.resolve(stage+".json"),new GsonBuilder().setPrettyPrinting().create().toJson(data));
    }
}
