package com.immortaladdon.orderguard.content;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.MinecraftServer;
import com.tearhpi.immortal.profession.Profession;
import com.immortaladdon.orderguard.content.ContentArchitectureHarness.Backend;

/** Real production content classes with fault-injected ports; no Forge launch or filesystem world save. */
public final class ContentBoundaryHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        initialUnconfirmed(); recovery(); pendingRollback(); publicPersistence(); callbacks(); lateDisableCallback(); capabilities(); handles();
        System.out.println("CONTENT BOUNDARY PASS (" + checks + " checks; isolated ports, not Forge/disk persistence)");
    }
    private static MinecraftServer start(int mask) {
        Backend.reset(); Backend.masks.put("LEIYU", mask);
        ContentArchitectureHarness.leader = "stellaraxis";
        MinecraftServer server = new MinecraftServer(); Backend.persist(server);
        DcrAccess.serverStarting(server); DcrAccess.serverStarted(server);
        check(DcrAccess.state().mask("LEIYU") == mask, "initial authority state captured");
        return server;
    }
    /** Make the next observation due without sleeping and without clearing last-good data. */
    private static void due() throws Exception {
        Field field = DcrAccess.class.getDeclaredField("cached"); field.setAccessible(true);
        Object old = field.get(null); Class<?> type = old.getClass();
        var constructor = type.getDeclaredConstructors()[0]; constructor.setAccessible(true);
        var values = type.getRecordComponents(); Object[] next = new Object[values.length];
        for(int i=0;i<values.length;i++) { var method=values[i].getAccessor();method.setAccessible(true);next[i]=method.invoke(old); }
        next[next.length-1] = 0L; field.set(null, constructor.newInstance(next));
        Field retry = DcrAccess.class.getDeclaredField("nextStateRetry"); retry.setAccessible(true); retry.setLong(null, 0L);
    }
    private static void initialUnconfirmed() throws Exception {
        Backend.reset();Backend.nullBody=true;ContentArchitectureHarness.leader="stellaraxis";
        MinecraftServer server=new MinecraftServer();DcrAccess.serverStarting(server);DcrAccess.serverStarted(server);
        check(DcrAccess.state().disabled("LEIYU",ContentCategory.ALL),"initial authority read failure never opens a persisted world");
        check(!DcrAccess.queries(server).read().available(),"initial unconfirmed world management unavailable");
        check(ContentManagementCapabilities.validateDisabled(DcrAccess.state()).containsKey("*"),"unconfirmed startup explicitly blocks entering unknown world state");
        Backend.nullBody=false;Backend.masks.put("LEIYU",1);
        due();server.sameThread=false;
        check(DcrAccess.state().mask("LEIYU")==1,"read-only network observation recovers cold read without server-thread write or process restart");
        server.sameThread=true;
        check(DcrAccess.queries(server).read().state().mask("LEIYU")==1,"explicit server-thread refresh agrees with recovered cold authority");
        DcrAccess.serverStopped(server);
    }
    private static void recovery() throws Exception {
        MinecraftServer server=start(7);due();Backend.failReadAt=Backend.reads+1;
        check(DcrAccess.state().mask("LEIYU")==7, "read exception preserves whole disable without propagating");
        check(DcrAccess.diagnostic().status().equals("DEGRADED"),"degraded status observable");
        check(DcrAccess.queries(server).read().available(),"explicit query retries and recovers read fault");
        due();Backend.nullBody=true;
        check(DcrAccess.state().mask("LEIYU")==7,"null authority never becomes all-enabled");
        check(!DcrAccess.queries(server).read().available(),"null authority management refuses writes");
        Backend.nullBody=false;check(DcrAccess.queries(server).read().state().mask("LEIYU")==7,"null fault recovers");
        due();Backend.unknownBody=true;
        check(DcrAccess.state().mask("LEIYU")==7,"unknown authority protocol preserves prior disable");
        Backend.unknownBody=false;check(DcrAccess.queries(server).read().available(),"protocol fault recovers");
        ContentArchitectureHarness.leader="none";
        var unavailable=DcrAccess.queries(server).read();
        check(!unavailable.available() && unavailable.state().mask("LEIYU")==7,"leader outage query returns last-good unavailable");
        check(DcrAccess.state().mask("LEIYU")==7,"leader outage gameplay keeps disabled state");
        ContentArchitectureHarness.leader="leiyu";
        check(DcrAccess.queries(server).read().available(),"new leader recovery preserves valid world");
        DcrAccess.serverStopped(server); Backend.reset();
        server = new MinecraftServer();DcrAccess.serverStarting(server);DcrAccess.serverStarted(server);
        check(DcrAccess.state().mask("LEIYU")==0,"last-good never crosses world boundary");
        DcrAccess.serverStopped(server);
    }
    private static void pendingRollback() throws Exception {
        MinecraftServer server=start(7);
        Backend.skipPersist=true;Backend.failRestore=true;
        boolean failed=false;try{DcrAccess.set(server,"LEIYU",ContentCategory.ALL,true);}catch(IllegalStateException expected){failed=true;}
        check(failed && Backend.masks.get("LEIYU")==0,"injected failed persist plus failed rollback leaves readable unconfirmed body");
        due();check(DcrAccess.state().mask("LEIYU")==7,"readable unconfirmed enable cannot replace last-good disable");
        var view=DcrAccess.queries(server).read();
        check(!view.available() && view.state().mask("LEIYU")==7,"pending rollback query refuses editing and retains actual intended disable");
        Backend.skipPersist=false;Backend.failRestore=false;
        server.sameThread=false;due();
        check(DcrAccess.state().mask("LEIYU")==7 && Backend.masks.get("LEIYU")==0,"network observation preserves disable and never rolls back outside server thread");
        server.sameThread=true;
        view=DcrAccess.queries(server).read();
        check(view.available() && view.state().mask("LEIYU")==7 && Backend.masks.get("LEIYU")==7,"later recovery restores backend and confirms pending-save body");
        DcrAccess.set(server,"LEIYU",ContentCategory.ALL,true);
        check(DcrAccess.state().mask("LEIYU")==0,"new explicit enable succeeds only after recovered transaction");
        DcrAccess.serverStopped(server);
    }
    private static void publicPersistence() throws Exception {
        DcrAccess.Bridge bridge=new DcrAccess.Bridge(PublicBackend.class);
        MinecraftServer server=new MinecraftServer();PublicBackend.reset(server);
        bridge.set(server,"LEIYU",ContentCategory.ALL,false);
        check(ContentState.parse(bridge.body()).mask("LEIYU")==7,"public persistence works with no legacy SavedData/cache/key");
        int writes=PublicBackend.writes;bridge.set(server,"LEIYU",ContentCategory.ALL,false);
        check(PublicBackend.writes==writes,"public snapshot path remains idempotent");
        PublicBackend.wrongWorld=true;boolean rejected=false;
        try{bridge.set(server,"LEIYU",ContentCategory.ALL,true);}catch(IllegalStateException expected){rejected=true;}
        check(rejected && PublicBackend.writes==writes,"public snapshot cannot confirm another world");
        PublicBackend.wrongWorld=false;PublicBackend.skipSchedule=true;rejected=false;
        try{bridge.set(server,"LEIYU",ContentCategory.ALL,true);}catch(IllegalStateException expected){rejected=true;}
        check(rejected && PublicBackend.mask==7,"unconfirmed public save scheduling rejected and rolled back");
    }
    public static final class PublicBackend {
        public enum Category{TALENT,EVENT,WEAPON}
        static int mask,writes;static boolean wrongWorld,skipSchedule;static MinecraftServer world;
        static void reset(MinecraftServer server){mask=writes=0;wrongWorld=skipSchedule=false;world=server;}
        public static String body(){StringBuilder b=new StringBuilder();for(Category c:Category.values())if((mask&(1<<c.ordinal()))!=0)b.append("C:LEIYU:").append(c).append('\n');return b.toString();}
        public static void toggle(MinecraftServer server,String profession){mask=mask==7?0:7;writes++;}
        public static void toggle(MinecraftServer server,String profession,Category category){mask^=1<<category.ordinal();writes++;}
        public static DcrPersistenceSnapshot persistenceSnapshot(MinecraftServer server){return new DcrPersistenceSnapshot(wrongWorld?new MinecraftServer():world,body(),!skipSchedule);}
    }
    public interface Listener {void onTick();boolean onDamagePre();float onEntityHeal(Object entity,float amount);void onRunEnd();}
    public static final class Callback implements Listener {
        int events;public void onTick(){events++;}public boolean onDamagePre(){events++;return false;}
        public float onEntityHeal(Object entity,float amount){events++;return amount+2;}public void onRunEnd(){events++;}
    }
    private static void callbacks() {
        Callback original=new Callback();ContentState[] state={ContentState.parse("C:FANREN_CULTIVATOR:EVENT")};
        Listener wrapped=(Listener)ContentCallbacks.wrap(original,"com.immortaldlc.fanren.Events",()->state[0]);
        wrapped.onTick();check(original.events==0,"disabled callback does not execute effect");
        check(wrapped.onDamagePre(),"disabled callback preserves ordinary damage");
        check(wrapped.onEntityHeal(null,4)==4,"disabled callback preserves original healing");
        wrapped.onRunEnd();check(original.events==1,"cleanup remains available while disabled");
        state[0]=ContentState.parse("");wrapped.onTick();check(original.events==2,"same wrapper re-enables on authority change");
        Object noInterface=new Object();
        check(ContentCallbacks.wrap(noInterface,"com.immortaldlc.fanren.Bad",()->state[0])==noInterface,"unsupported callback shape does not crash registration");
        check(ContentRuntimeCapabilities.disabledReason("FANREN_CULTIVATOR").isPresent(),"missing callback capability discovered for management");
        state[0]=ContentState.parse("P:FANREN_CULTIVATOR");boolean blocked=false;
        try{ContentCallbacks.wrap(noInterface,"com.immortaldlc.fanren.Bad",()->state[0]);}catch(IllegalStateException expected){blocked=expected.getMessage().contains("未适配回调");}
        check(blocked,"already-disabled unwrappable callback explicitly blocked instead of returned active");
    }
    private static void lateDisableCallback() {
        var listener=new com.immortaldlc.fanren.RawCallback();
        MinecraftServer server=start(0);
        check(ContentCallbacks.wrap(listener)==listener,"raw callback remains available while world enables content");
        check(ContentCallbacks.guard(listener)==listener,"concrete callback guard preserves original enabled return identity");
        ContentCallbacks.wrap(listener); // A second enabled accessor must not permanently cache the raw listener.
        Backend.masks.put("FANREN_CULTIVATOR",7);DcrAccess.queries(server).read();
        boolean denied=false;try{((com.immortaldlc.fanren.RawCallback)ContentCallbacks.wrap(listener)).onTick();}catch(IllegalStateException expected){denied=true;}
        check(denied && listener.events==0,"same raw callback cannot execute after authority disables its owner");
        check(ContentCallbacks.guard(listener)==listener,"disabled concrete accessor preserves raw identity without throwing");
        ContentCallbacks.SkippedDispatch signal=null;
        try{ContentCallbacks.dispatchGuard(listener,"onTick");listener.onTick();}catch(ContentCallbacks.SkippedDispatch expected){signal=expected;}
        check(signal!=null && listener.events==0,"actual dispatcher skips disabled callback before effect");
        check(signal.getStackTrace().length==0 && signal.getSuppressed().length==0,"skip signal carries no stack trace or suppressed failure state");
        ContentCallbacks.dispatchGuard(listener,"onRunEnd");listener.onRunEnd();
        check(listener.events==0 && listener.cleanups==1,"disabled raw callback cleanup executes without tick effect");
        boolean ordinaryHandled=false;
        try{ContentCallbacks.dispatchGuard(new Object(),"onTick");throw new IllegalStateException("actual listener fault");}
        catch(ContentCallbacks.SkippedDispatch unexpected){throw new AssertionError("ordinary error mistaken for skip");}
        catch(IllegalStateException expected){ordinaryHandled=true;}
        check(ordinaryHandled,"skip type never consumes ordinary callback errors");
        DcrAccess.serverStopped(server);server=start(0);
        check(ContentCallbacks.wrap(listener)==listener,"same raw callback works again in a different enabled world");
        Backend.masks.put("FANREN_CULTIVATOR",7);DcrAccess.queries(server).read();
        denied=false;try{ContentCallbacks.wrap(listener);}catch(IllegalStateException expected){denied=true;}
        check(denied,"previous-world enabled raw callback never bypasses next-world disable");
        Backend.masks.clear();DcrAccess.queries(server).read();
        ContentCallbacks.dispatchGuard(ContentCallbacks.guard(listener),"onTick");listener.onTick();
        check(listener.events==1,"guarded raw callback resumes after explicit authority enable");
        check(ContentCallbacks.guard(new Object())!=null && ContentCallbacks.guard(null)==null,"guard keeps unrelated and null callbacks unchanged");
        ContentCallbacks.dispatchGuard(null,"onTick");
        DcrAccess.serverStopped(server);
    }
    private static void capabilities() {
        ContentStatePort.View view=new ContentStatePort.View("",ContentState.parse(""),true,"RESOLVED","fixture",1,1);
        AtomicInteger writes=new AtomicInteger();
        var service=new ContentChangeService(()->view,(p,c,e)->{writes.incrementAndGet();return view;},outcome->{},p->Optional.of("missing adapter"));
        var outcome=service.change(new ContentChangeService.Actor(true,true,Set.of("LEIYU")),new ContentChangeService.Request("LEIYU",ContentCategory.ALL,false));
        check(!outcome.success() && writes.get()==0,"missing capability rejected before any content mutation");
        ContentStatePort.View[] authority={new ContentStatePort.View("P:LEIYU",ContentState.parse("P:LEIYU"),true,"RESOLVED","fixture",1,1)};
        var recovery=new ContentChangeService(()->authority[0],(p,c,e)->{
            writes.incrementAndGet();authority[0]=new ContentStatePort.View("",ContentState.parse(""),true,"RESOLVED","fixture",1,1);return authority[0];
        },ignored->{},p->Optional.of("missing adapter"));
        var admin=new ContentChangeService.Actor(true,true,Set.of("LEIYU"));
        outcome=recovery.change(admin,new ContentChangeService.Request("LEIYU",ContentCategory.TALENT,true));
        check(!outcome.success() && writes.get()==0,"partial enable cannot leave unadapted disabled categories active");
        outcome=recovery.change(admin,new ContentChangeService.Request("LEIYU",ContentCategory.ALL,true));
        check(outcome.success() && outcome.changed() && authority[0].state().mask("LEIYU")==0 && writes.get()==1,"whole enable restores unsupported adapter world through confirmed command port");
        authority[0]=new ContentStatePort.View("C:LEIYU:TALENT",ContentState.parse("C:LEIYU:TALENT"),true,"RESOLVED","fixture",1,1);
        outcome=recovery.change(admin,new ContentChangeService.Request("LEIYU",ContentCategory.TALENT,true));
        check(outcome.success() && writes.get()==2,"last disabled category can be enabled despite missing adapter");
        check(!ContentManagementCapabilities.validateDisabled(ContentState.parse("P:FANREN_CULTIVATOR")).isEmpty(),"persisted disable plus missing callback identifies unsafe world");
        check(ContentManagementCapabilities.validateDisabled(ContentState.parse("C:LEIYU:TALENT\nC:FANREN_CULTIVATOR:TALENT")).isEmpty(),"event-only fault leaves both talent controls usable");
        check(ContentManagementCapabilities.validateDisabled(ContentState.parse("C:FANREN_CULTIVATOR:EVENT")).containsKey("FANREN_CULTIVATOR"),"failed event cannot be promised disabled");
        var fanren=new ContentChangeService.Actor(true,true,Set.of("FANREN_CULTIVATOR"));
        var scoped=new ContentChangeService(()->view,(owner,category,enabled)->{
            if(category!=ContentCategory.TALENT)throw new AssertionError("unavailable category written");
            String body="C:FANREN_CULTIVATOR:TALENT";
            return new ContentStatePort.View(body,ContentState.parse(body),true,"RESOLVED","fixture",1,1);
        },ignored->{},ContentManagementCapabilities::disabledForMask);
        check(scoped.change(fanren,new ContentChangeService.Request("FANREN_CULTIVATOR",ContentCategory.TALENT,false)).success(),"unrelated category may be disabled");
        check(!scoped.change(fanren,new ContentChangeService.Request("FANREN_CULTIVATOR",ContentCategory.EVENT,false)).success(),"unsupported event rejected before mutation");
        check(ContentManagementCapabilities.validateDisabled(ContentState.parse("")).isEmpty(),"enabled content not blocked by unrelated unsupported adapter");
    }
    public static final class GoodSpec {public Profession handle(){return Profession.LEIYU;}}
    public static final class BadSpec {public String handle(){return "LEIYU";}}
    public static final class ThrowSpec {public Profession handle(){throw new IllegalStateException("fixture");}}
    private static void handles() {
        MinecraftServer server=start(7);
        check(!ContentGate.professionSpec(new GoodSpec(),ContentCategory.EVENT),"known handle obeys persisted event disable");
        check(!ContentGate.professionSpec(new ThrowSpec(),ContentCategory.EVENT),"throwing handle conservatively denies affected action");
        check(ContentRuntimeCapabilities.disabledReason("LEIYU").isEmpty(),"single handle fault does not disable unrelated management");
        check(!ContentRuntimeCapabilities.unsupportedAdapters().containsKey("*"),"no global issue from a single invocation");
        check(!ContentGate.professionSpec(new BadSpec(),ContentCategory.EVENT),"unknown handle cannot reopen disabled content or throw");
        check(ContentRuntimeCapabilities.disabledReason("LEIYU").isPresent(),"missing method remains a global fault");
        check(!ContentManagementCapabilities.validateDisabled(ContentState.parse("C:LEIYU:TALENT")).isEmpty(),"global shape fault blocks all outstanding categories");
        DcrAccess.serverStopped(server);
    }
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
}
