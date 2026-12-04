package com.immortaldlc.machina;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.mixin.FrameworkCallbackMixin;
import com.immortaldlc.api.DlcManaListener;
import com.immortaldlc.core.DlcEvents;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.injection.callback.*;

/** 当前框架事件接口和真实衡序 handler；玩家仅作身份替身，不启动游戏注册表或世界。 */
public final class MachinaEventHarness {
    private static int checks;
    private static final Map<String,Integer> masks = new HashMap<>();
    public enum Category { TALENT, EVENT, WEAPON }
    public static final class Backend {
        public static String body() {
            List<String> rows = new ArrayList<>();
            masks.forEach((owner,mask) -> {
                if (mask == 7) rows.add("P:" + owner);
                else for (ContentCategory category : ContentCategory.values())
                    if (category != ContentCategory.ALL && (mask & (1 << (category.ordinal()-1))) != 0)
                        rows.add("C:" + owner + ":" + category);
            });
            return String.join("\n",rows);
        }
        public static boolean toggle(net.minecraft.server.MinecraftServer server,String owner) { return true; }
        public static boolean toggle(net.minecraft.server.MinecraftServer server,String owner,Category category) { return true; }
    }
    public static void main(String[] args) throws Throwable {
        ContentTestBackend.Snapshot backendSnapshot = ContentTestBackend.capture();
        boolean originalEnabled = OrderGuardMod.config().enabled;
        Map<String, Integer> originalMasks = new HashMap<>(masks);
        try {
            OrderGuardMod.config().enabled = true;
            masks.clear();
            ContentTestBackend.install(new DcrAccess.Bridge(Backend.class));
            MachinaEngineerEventsFixture engineer = new MachinaEngineerEventsFixture();
            MachinaPioneerEventsFixture pioneer = new MachinaPioneerEventsFixture();
            PioneerWillEventsFixture talent = new PioneerWillEventsFixture();
            Object e = accessor(engineer), p = accessor(pioneer), t = accessor(talent);
            check(e != engineer && p != pioneer && t != talent,"actual accessor handler wraps recognized listeners");
            check(accessor(engineer) == e,"repeat accessor retains cached wrapper");
            check(e instanceof DlcEvents.NodeStart && e instanceof DlcManaListener,"wrapper preserves actual framework interfaces");
            check(accessor(new Object()) != null,"unowned callback stays accessible");
            Object unknown = new Object();
            check(accessor(unknown) == unknown,"unknown callback identity unchanged");
            ServerPlayer player = new ServerPlayer();

            for (String owner : List.of("SENIOR_ENGINEER","MECHANICAL_PIONEER")) for (int mask=0; mask<8; mask++) {
                masks.clear(); masks.put(owner,mask); ContentTestBackend.invalidate();
                int en=engineer.nodes, pn=pioneer.nodes, em=engineer.mana, pm=pioneer.mana, tn=talent.nodes;
                ((DlcEvents.NodeStart)e).onNodeStart(player);
                ((DlcEvents.NodeStart)p).onNodeStart(player);
                ((DlcEvents.NodeStart)t).onNodeStart(player);
                ((DlcManaListener)e).onManaSpent(player,19);
                ((DlcManaListener)p).onManaSpent(player,23);
                boolean engineerOff=owner.equals("SENIOR_ENGINEER") && (mask&2)!=0;
                boolean pioneerOff=owner.equals("MECHANICAL_PIONEER") && (mask&2)!=0;
                boolean talentOff=owner.equals("MECHANICAL_PIONEER") && (mask&3)!=0;
                check(engineer.nodes==en+(engineerOff?0:1),"engineer node mask "+owner+"/"+mask);
                check(pioneer.nodes==pn+(pioneerOff?0:1),"pioneer node mask "+owner+"/"+mask);
                check(engineer.mana==em+(engineerOff?0:19),"engineer mana preserves amount "+owner+"/"+mask);
                check(pioneer.mana==pm+(pioneerOff?0:23),"pioneer mana independent "+owner+"/"+mask);
                check(talent.nodes==tn+(talentOff?0:1),"talent source node mask "+owner+"/"+mask);
                check(engineer.lastPlayer==player && pioneer.lastPlayer==player,"event arguments preserved");

                CallbackInfo card=new CallbackInfo("node",true);
                invoke("PioneerPoolMixin","orderguard$card",card);
                check(card.isCancelled()==(owner.equals("MECHANICAL_PIONEER") && (mask&6)!=0),
                        "pending recompile guarded by pioneer weapon/event only "+owner+"/"+mask);
                CallbackInfoReturnable<Boolean> team=new CallbackInfoReturnable<>("team",true,true);
                CallbackInfoReturnable<Integer> level=new CallbackInfoReturnable<>("level",true,2);
                invoke("MachinaTeamTalentMixin","orderguard$team",team);
                invoke("MachinaTeamTalentMixin","orderguard$level",level);
                boolean teamOff=owner.equals("SENIOR_ENGINEER") && (mask&3)!=0;
                check(team.isCancelled()==teamOff && team.getReturnValueZ()==!teamOff,"team talent mask "+owner+"/"+mask);
                check(level.isCancelled()==teamOff && level.getReturnValueI()==(teamOff?0:2),"team level mask "+owner+"/"+mask);
            }
            masks.clear(); masks.put("SENIOR_ENGINEER",7); masks.put("MECHANICAL_PIONEER",7); ContentTestBackend.invalidate();
            int en=engineer.nodes, pn=pioneer.nodes;
            ((DlcEvents.NodeStart)e).onNodeStart(null); ((DlcEvents.NodeStart)p).onNodeStart(null);
            check(engineer.nodes==en && pioneer.nodes==pn,"both disabled");
            masks.clear(); ContentTestBackend.invalidate();
            ((DlcEvents.NodeStart)e).onNodeStart(null); ((DlcEvents.NodeStart)p).onNodeStart(null);
            check(engineer.nodes==en+1 && pioneer.nodes==pn+1,"same registered wrappers recover after re-enable");
            masks.put("SENIOR_ENGINEER",7); masks.put("MECHANICAL_PIONEER",7); ContentTestBackend.invalidate();
            OrderGuardMod.config().enabled=false;
            ((DlcManaListener)e).onManaSpent(null,5);
            CallbackInfo card=new CallbackInfo("node",true);
            invoke("PioneerPoolMixin","orderguard$card",card);
            CallbackInfoReturnable<Integer> level=new CallbackInfoReturnable<>("level",true,2);
            invoke("MachinaTeamTalentMixin","orderguard$level",level);
            check(engineer.lastAmount==5 && !card.isCancelled() && !level.isCancelled(),"manager disabled passes through all new gates");
            OrderGuardMod.config().enabled=true; masks.clear(); ContentTestBackend.invalidate();
        } finally {
            try {
                masks.clear();
                masks.putAll(originalMasks);
            } finally {
                OrderGuardMod.config().enabled = originalEnabled;
                ContentTestBackend.restore(backendSnapshot);
            }
        }
        System.out.println("MACHINA EVENT PASS ("+checks+" checks; installed NodeStart and ManaSpent interfaces)");
    }
    private static Object accessor(Object listener) throws Throwable {
        CallbackInfoReturnable<Object> result = new CallbackInfoReturnable<>("listener",true,listener);
        Method method=FrameworkCallbackMixin.class.getDeclaredMethod("orderguard$callback",CallbackInfoReturnable.class);
        method.setAccessible(true);
        try { method.invoke(new FrameworkCallbackMixin(){},result); }
        catch (InvocationTargetException failure) { throw failure.getCause(); }
        return result.getReturnValue();
    }
    private static void invoke(String cls,String name,Object result)throws Throwable {
        for(Method method:Class.forName("com.immortaladdon.orderguard.mixin."+cls).getDeclaredMethods()) if(method.getName().equals(name)) {
            method.setAccessible(true);
            try { method.invoke(null,result); return; } catch(InvocationTargetException failure) { throw failure.getCause(); }
        }
        throw new NoSuchMethodException(name);
    }
    private static void check(boolean ok,String label) { checks++; if(!ok)throw new AssertionError(label); }
}
class MachinaEngineerEventsFixture implements DlcEvents.NodeStart,DlcManaListener {
    int nodes,mana,lastAmount; ServerPlayer lastPlayer;
    public void onNodeStart(ServerPlayer player) { nodes++; lastPlayer=player; }
    public void onManaSpent(ServerPlayer player,int amount) { mana+=amount; lastAmount=amount; lastPlayer=player; }
}
class MachinaPioneerEventsFixture implements DlcEvents.NodeStart,DlcManaListener {
    int nodes,mana; ServerPlayer lastPlayer;
    public void onNodeStart(ServerPlayer player) { nodes++; lastPlayer=player; }
    public void onManaSpent(ServerPlayer player,int amount) { mana+=amount; lastPlayer=player; }
}
class PioneerWillEventsFixture implements DlcEvents.NodeStart {
    int nodes;
    public void onNodeStart(ServerPlayer player) { nodes++; }
}
