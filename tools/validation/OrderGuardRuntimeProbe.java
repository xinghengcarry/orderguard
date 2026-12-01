package com.immortaladdon.orderguard.validation;

import com.google.gson.GsonBuilder;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.core.CoreProfiles;
import com.immortaladdon.orderguard.table.Baseline;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import java.lang.invoke.*;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/** Developer-only disposable-world probe. Never included in the OrderGuard release. */
@Mod("orderguard_validation")
public final class OrderGuardRuntimeProbe {
    private static final List<String> CHECKS = new ArrayList<>();
    private static boolean tested;
    public OrderGuardRuntimeProbe() throws Throwable {
        if (!Boolean.getBoolean("orderguard.validation")) throw new IllegalStateException("Validation probe requires an explicit disposable-world flag");
        if (Boolean.getBoolean("orderguard.validation.professions")) {
            synchronized (Profession.class) {
                var constructor = MethodHandles.privateLookupIn(Profession.class, MethodHandles.lookup()).findConstructor(Profession.class,
                        MethodType.methodType(void.class,String.class,int.class,String.class,String.class,int.class));
                Profession[] values = Profession.values();
                Profession[] extended = Arrays.copyOf(values,35);
                for (int i=values.length;i<extended.length;i++) extended[i]=(Profession)constructor.invokeWithArguments(
                        "VALIDATION_"+String.format(Locale.ROOT,"%02d",i-values.length),i,"Validation "+i,"icon",0xffffff);
                if (!Reflect.putStatic(Profession.class,"$VALUES",extended)) throw new IllegalStateException("Validation enum registration failed");
            }
        }
        MinecraftForge.EVENT_BUS.register(this);
    }
    @SubscribeEvent public void started(ServerStartedEvent event) throws Exception {
        for (String target : List.of("TalentRoller","TalentCardState","ProfessionService","ProfessionMenu"))
            Class.forName("com.tearhpi.immortal.profession."+target);
        Class.forName("com.tearhpi.immortal.game.room.reward.CombatRewardTemplate");
        Class.forName("com.tearhpi.immortal.unknownarea.exploration.ExplorationEffects");
        String expectedProfile=System.getProperty("orderguard.validation.profile","public13-hotfix1");
        check(Baseline.profileId().equals(expectedProfile),"actual Forge source selects "+expectedProfile);
        check(!OrderGuard.degraded() && !OrderGuard.drifted(),"world starts with healthy frozen tables");
        check(!OrderGuard.result("debuff").rewritable,"debuff remains audit-only");
        boolean locked=false;try { OrderGuard.normalize("validation-after-world-load",true); }
        catch (OrderGuard.LayoutLockedException expected) { locked=true; }
        check(locked,"runtime layout writes are rejected");
        write("validation-world-started.json",null);
    }
    @SubscribeEvent public void joined(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || tested) return;
        tested=true;
        CompoundTag data=ProfessionService.data(player), before=data.m_6426_();
        var inventory=player.m_150109_(); ItemStack oldSlot=inventory.f_35974_.get(8).m_41777_();
        AbstractContainerMenu oldMenu=player.f_36096_;
        Map<String,Object> backend=new LinkedHashMap<>(); Throwable failure=null;
        try {
            check(Profession.values().length>=31,"35 registered professions exercise the real menu conflict");
            for (int action : List.of(20,21,22,23,24)) {
                ItemStack card=rolled(player); int energy=ProfessionService.energy(player);
                check(((ProfessionMenu)player.f_36096_).m_6366_(player,action),"real card action succeeds: "+action);
                check(card.m_41619_(),"successful action consumes one card: "+action);
                if (action==24) check(ProfessionService.energy(player)==energy+1,"abandon grants exactly one energy");
                if (action==23) check(ProfessionService.data(player).m_128451_("SelectAll")==1,"select all consumes one use");
            }
            for (int tag : List.of(0,13)) {
                reset(player); ItemStack card=new ItemStack(ProfessionService.cardItem(1)); inventory.f_35974_.set(8,card);
                check(TalentCardState.initialize(player,card,1),"real directed card initializes");
                menu(player,card);
                check(((ProfessionMenu)player.f_36096_).m_6366_(player,30+tag),"real directed tag survives profession count: "+TalentRoller.TAGS.get(tag));
                check(TalentCardState.read(card).m_128461_("SelectedTag").equals(TalentRoller.TAGS.get(tag)),"selected tag identity is correct");
            }
            ItemStack card=rolled(player); data.m_128405_("Energy",0);
            Talent paid=Talent.all().stream().filter(t -> !t.team() && t.cost()>0).findFirst().orElse(null);
            if(paid==null) {
                check(Talent.byId("overload").cost()==0 && ((ProfessionMenu)player.f_36096_).m_6366_(player,20) && card.m_41619_(),
                        "zero-cost native talent can be claimed at zero energy");
            } else {
                ListTag paidOffer=new ListTag();for(int i=0;i<3;i++)paidOffer.add(StringTag.m_129297_(paid.id()));
                TalentCardState.read(card).m_128365_("Offers",paidOffer);
                check(!((ProfessionMenu)player.f_36096_).m_6366_(player,20) && !card.m_41619_(),"insufficient energy preserves the card");
            }
            for (String name : List.of("bridge","resolved","cached")) { Field field=DcrAccess.class.getDeclaredField(name);field.setAccessible(true);backend.put(name,field.get(null)); }
            setBackend("bridge",new DcrAccess.Bridge(ValidationSwitch.class));setBackend("resolved",true);
            card=rolled(player); int energy=ProfessionService.energy(player);
            DcrAccess.set(player.f_8924_,"SOLDIER",ContentCategory.TALENT,false);
            check(!TalentCardState.claimable(Talent.byId("overload"),data),"already rolled offer obeys disabled content");
            check(!((ProfessionMenu)player.f_36096_).m_6366_(player,20) && !card.m_41619_() && ProfessionService.energy(player)==energy,
                    "blocked offer consumes neither card nor energy");
            DcrAccess.set(player.f_8924_,"SOLDIER",ContentCategory.TALENT,true);
            check(((ProfessionMenu)player.f_36096_).m_6366_(player,20),"re-enabled offer can be claimed");
            check(card.m_41619_() && ProfessionService.has(player,Talent.byId("overload")),"re-enabled claim grants the intended stable ID");
        } catch(Throwable error) { failure=error;error.printStackTrace(); }
        finally {
            for (var entry : backend.entrySet()) try { setBackend(entry.getKey(),entry.getValue()); } catch(Exception error) { failure=error; }
            for (String key : new HashSet<>(data.m_128431_())) data.m_128473_(key); data.m_128391_(before);
            inventory.f_35974_.set(8,oldSlot);player.f_36096_=oldMenu;
            try { ProfessionService.sync(player);write("validation-card-results.json",failure); } catch(Exception error) { error.printStackTrace(); }
        }
    }
    private static void reset(ServerPlayer player) {
        CompoundTag data=ProfessionService.data(player);data.m_128405_("Profession",Profession.SOLDIER.ordinal());
        data.m_128405_("Energy",1000);data.m_128405_("SelectAll",2);
        data.m_128365_("Talents",new CompoundTag());data.m_128365_("TalentOrder",new ListTag());
    }
    private static ItemStack rolled(ServerPlayer player) {
        reset(player);ItemStack card=new ItemStack(ProfessionService.cardItem(0));player.m_150109_().f_35974_.set(8,card);
        CompoundTag state=new CompoundTag();state.m_128362_("Id",UUID.randomUUID());state.m_128405_("CardType",0);state.m_128379_("Rolled",true);
        ListTag offers=new ListTag();for(String id:List.of("overload","firepower","warlord")) offers.add(StringTag.m_129297_(id));
        state.m_128365_("Offers",offers);card.m_41784_().m_128365_(TalentCardState.KEY,state);menu(player,card);return card;
    }
    private static void menu(ServerPlayer player,ItemStack card) {
        CompoundTag view=new CompoundTag();view.m_128405_("Mode",3);view.m_128362_("CardId",TalentCardState.id(card));
        player.f_36096_=new ProfessionMenu(90,player.m_150109_(),view);
    }
    private static void setBackend(String name,Object value) throws Exception { Field field=DcrAccess.class.getDeclaredField(name);field.setAccessible(true);field.set(null,value); }
    public static final class ValidationSwitch {
        private static boolean disabled;
        public static String body() {return disabled?"C:SOLDIER:TALENT":"";}
        public static void toggle(MinecraftServer server,String profession) {disabled=!disabled;}
        public static void toggle(MinecraftServer server,String profession,ContentCategory category) {disabled=!disabled;}
    }
    private static void check(boolean ok,String name) { if(!ok)throw new AssertionError(name);CHECKS.add(name); }
    private static void write(String name,Throwable error) throws Exception {
        Map<String,Object> result=new LinkedHashMap<>();result.put("status",error==null?"PASS":"FAIL");result.put("checks",List.copyOf(CHECKS));
        result.put("coreProfile",Baseline.profileId());result.put("fingerprint",OrderGuard.fingerprint());result.put("professionCount",Profession.values().length);
        result.put("tables",OrderGuard.frozen());if(error!=null)result.put("error",error.toString());
        Files.writeString(FMLPaths.GAMEDIR.get().resolve(name),new GsonBuilder().setPrettyPrinting().create().toJson(result));
    }
    @Mod.EventBusSubscriber(modid="orderguard_validation",value=Dist.CLIENT)
    public static final class Client {
        private static int finishedTicks;
        private static int startupTicks;
        private static boolean opened;
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
            if(event.phase!=TickEvent.Phase.END) return;
            if(!opened && ++startupTicks==200) {
                opened=true;
                try {
                    var minecraft=net.minecraft.client.Minecraft.m_91087_();
                    if(minecraft.f_91074_==null) {
                        for(var method:minecraft.getClass().getMethods()) if(method.getParameterCount()==0
                                && method.getReturnType().getName().equals("net.minecraft.client.gui.screens.worldselection.WorldOpenFlows")) {
                            Object flow=method.invoke(minecraft);
                            for(var load:flow.getClass().getMethods()) if(load.getParameterCount()==2
                                    && load.getParameterTypes()[0].getName().equals("net.minecraft.client.gui.screens.Screen")
                                    && load.getParameterTypes()[1]==String.class) {
                                load.invoke(flow,minecraft.f_91080_,"orderguard-validation-world");break;
                            }
                            break;
                        }
                    }
                } catch(Throwable error) { error.printStackTrace(); }
            }
            if(event.phase==TickEvent.Phase.END && Files.isRegularFile(FMLPaths.GAMEDIR.get().resolve("validation-card-results.json")) && ++finishedTicks==100)
                net.minecraft.client.Minecraft.m_91087_().m_91395_();
        }
    }
}
