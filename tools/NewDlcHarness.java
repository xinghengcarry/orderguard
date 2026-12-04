import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 真实职业／天赋表、真实门禁 handler 和可控回调验证；不启动 Forge 游戏。 */
public final class NewDlcHarness {
    private static int checks;
    public interface Hooks {
        void onTick();
        float onEntityHeal(Object entity, float amount);
        void onRunEnd();
    }
    public static final class Listener implements Hooks {
        int ticks, heals, cleanups;
        public void onTick() { ticks++; }
        public float onEntityHeal(Object entity,float amount) { heals++; return amount*2; }
        public void onRunEnd() { cleanups++; }
    }
    public record Spec(Profession handle) { }
    public enum FutureCategory { TALENT, FUTURE }
    public static void main(String[] args) throws Throwable {
        for(String owner:List.of("INVENTOR","DUELIST","REDEEMER","CRITICAL_WALKER","SENIOR_ENGINEER","MECHANICAL_PIONEER")) {
            check(ContentOwners.supported(owner,ContentCategory.EVENT), owner+" event adapter");
            check(ContentOwners.supported(owner,ContentCategory.TALENT), owner+" talent adapter");
        }
        for(String owner:List.of("DUELIST","REDEEMER","CRITICAL_WALKER"))check(ContentOwners.noWeapons(owner)&&!ContentOwners.supported(owner,ContentCategory.WEAPON),owner+" no nonexistent weapon switch");
        check("SENIOR_ENGINEER".equals(ContentOwners.professionOf("immortal_dlc","machina_calc_core")),"shared namespace engineer gear");
        check("SENIOR_ENGINEER".equals(ContentOwners.professionOf("immortal_dlc","ultimate_reactor")),"reactor exact ownership");
        check("MECHANICAL_PIONEER".equals(ContentOwners.professionOf("immortal_dlc","pioneer_part_power")),"shared namespace pioneer module");
        check(ContentOwners.professionOf("immortal_dlc","timeline_menu")==null,"unrelated framework content untouched");
        var split=ContentPools.filter(List.of("machina_calc_core","pioneer_part_power","base"),ContentState.parse("C:MECHANICAL_PIONEER:WEAPON"),path->ContentOwners.professionOf("immortal_dlc",path),ContentCategory.WEAPON);
        check(split.equals(List.of("machina_calc_core","base")),"one mechanical profession off preserves sibling gear");
        AtomicReference<ContentState> state=new AtomicReference<>(ContentState.parse(""));
        Listener engineer=new Listener(),pioneer=new Listener(),critical=new Listener();
        Hooks e=(Hooks)ContentCallbacks.wrap(engineer,"com.immortaldlc.machina.MachinaCore$$Lambda$1",state::get);
        Hooks p=(Hooks)ContentCallbacks.wrap(pioneer,"com.immortaldlc.machina.MachinaPioneer$$Lambda$2",state::get);
        Hooks c=(Hooks)ContentCallbacks.wrap(critical,"com.mydlc.CriticalProfession$$Lambda$3",state::get);
        e.onTick();p.onTick();c.onTick();
        check(engineer.ticks==1&&pioneer.ticks==1&&critical.ticks==1,"all delegates execute while enabled");
        state.set(ContentState.parse("C:MECHANICAL_PIONEER:EVENT"));e.onTick();p.onTick();c.onTick();
        check(engineer.ticks==2&&pioneer.ticks==1&&critical.ticks==2,"same-pack callbacks remain independent");
        check(p.onEntityHeal(null,12.5f)==12.5f&&pioneer.heals==0,"disabled callback preserves core heal amount");
        p.onRunEnd();check(pioneer.cleanups==1,"run-end cleanup executes while disabled");
        state.set(ContentState.parse("C:SENIOR_ENGINEER:WEAPON"));e.onTick();
        check(engineer.ticks==3,"weapon-only switch preserves profession events");
        state.set(ContentState.parse("C:CRITICAL_WALKER:TALENT"));
        Hooks t=(Hooks)ContentCallbacks.wrap(critical,"com.mydlc.EchoTalent$$Lambda$4",state::get);
        t.onTick();c.onTick();check(critical.ticks==3,"talent-only gate preserves critical profession callback");
        state.set(ContentState.parse(""));t.onTick();check(critical.ticks==4,"existing wrapper re-enables without registering again");
        check(ContentCallbacks.wrap(engineer,"unrelated.Callback",state::get)==engineer,"unknown callbacks unchanged");
        check(p.equals(p)&&!p.equals(e)&&p.toString().contains("MachinaPioneer"),"wrapper object identity remains usable");
        check(e.onEntityHeal(null,3f)==6f&&engineer.heals==1,"enabled callback retains result");

        Profession.values(); // Unsafe 注入替身需要先完成真实枚举的静态初始化。
        var inject=ProfessionHarness.class.getDeclaredMethod("inject",Class.class,String.class);inject.setAccessible(true);
        inject.invoke(null,Profession.class,"DUELIST");
        Profession duelist=Arrays.stream(Profession.values()).filter(value->value.name().equals("DUELIST")).findFirst().orElseThrow();
        @SuppressWarnings("unchecked") List<Talent> live=(List<Talent>)Reflect.getStatic(Talent.class,"ALL");
        Talent talent=new Talent("duelist_adapter_check","Adapter",duelist,1,false,false,0,Set.of(),"");live.add(talent);
        Profession[] damaged=Profession.values();damaged[duelist.ordinal()]=null;
        check(Reflect.putStatic(Profession.class,"$VALUES",damaged),"orphan damage setup");Reflect.clearEnumCaches(Profession.class);
        var table=new ProfessionTable();List<String> notes=new ArrayList<>();Snapshot before=table.snapshot(true,notes);
        check(before.keys().contains("DUELIST"),"orphan without a declared enum field found through theme");
        check(before.entries.stream().filter(entry->entry.element==duelist).count()==1,"multiple references never duplicate orphan");
        Plan plan=LayoutPlanner.plan(before,Baseline.of("profession"),List.of(),true);table.apply(before,plan.ordered,notes);
        check(Profession.byId(duelist.ordinal())==duelist&&Profession.valueOf("DUELIST")==duelist,"restored orphan roundtrip");
        check(Fingerprint.contentHash(before.entries).equals(Fingerprint.contentHash(table.snapshot(false,new ArrayList<>()).entries)),"recovery preserves all identities");
        check(OrderGuard.catalog().stream().anyMatch(group->group.id().equals("DUELIST")&&group.talents().contains(talent.id())),"recovered DLC appears in menu and owns its talents");

        ContentTestBackend.Snapshot backendSnapshot = ContentTestBackend.capture();
        boolean originalEnabled = OrderGuardMod.config().enabled;
        Map<String, Integer> originalMasks = new HashMap<>(ContentHarness.FakeDcr.masks);
        try {
            OrderGuardMod.config().enabled = true;
            ContentHarness.FakeDcr.masks.clear();
            ContentTestBackend.install(new DcrAccess.Bridge(ContentHarness.FakeDcr.class));
            ContentHarness.FakeDcr.masks.put("DUELIST",1);ContentTestBackend.invalidate();
            check(!ContentGate.talent(talent),"authoritative talent gate blocks custom-pool acquisition");
            CallbackInfoReturnable<Boolean> grant=new CallbackInfoReturnable<>("test",true,true);
            invoke("TalentGrantMixin","orderguard$grant",null,talent,grant);
            check(grant.isCancelled()&&!grant.getReturnValueZ(),"actual grant handler rejects before target writes");
            ContentHarness.FakeDcr.masks.put("DUELIST",2);ContentTestBackend.invalidate();
            check(ContentGate.talent(talent)&&!ContentGate.professionSpec(new Spec(duelist),ContentCategory.EVENT),"event category independent from talent acquisition");
            CallbackInfoReturnable<Boolean> cast=new CallbackInfoReturnable<>("test",true,true);
            invoke("FrameworkSkillMixin","orderguard$cast",null,new Spec(duelist),cast);
            check(cast.isCancelled()&&!cast.getReturnValueZ(),"actual framework skill handler rejects disabled target");
            ContentHarness.FakeDcr.masks.put("DUELIST",7);ContentTestBackend.invalidate();
            CallbackInfoReturnable<Boolean> promote=new CallbackInfoReturnable<>("test",true,true);
            invoke("FrameworkContentMixin","orderguard$grant",null,new Spec(duelist),promote);
            check(promote.isCancelled()&&!promote.getReturnValueZ(),"actual framework special profession grant blocked");
            OrderGuardMod.config().enabled=false;
            check(ContentGate.talent(talent)&&ContentGate.professionSpec(new Spec(duelist),ContentCategory.EVENT),"total orderguard disable bypasses added gates");
            @SuppressWarnings("unchecked") List<Talent> originalPool=(List<Talent>)invokeResult("TalentContentMixin","orderguard$availableTalents");
            check(originalPool.contains(talent),"disabled manager leaves the upstream talent pool untouched");
            List<Object> opaquePool=List.of(new Object());
            for(String[] handler:List.of(new String[]{"WeaponContentMixin","orderguard$filter"},new String[]{"EquipmentContentMixin","orderguard$equipment"},new String[]{"ExplorationContentMixin","orderguard$filter"})) {
                Method method=Class.forName("com.immortaladdon.orderguard.mixin."+handler[0]).getDeclaredMethod(handler[1],List.class);method.setAccessible(true);
                check(method.invoke(null,opaquePool)==opaquePool,"disabled manager does not rebuild or resolve pool ownership: "+handler[0]);
            }
            OrderGuardMod.config().enabled=true;ContentHarness.FakeDcr.masks.clear();ContentTestBackend.invalidate();
            check(ContentGate.talent(talent)&&ContentGate.professionSpec(new Spec(duelist),ContentCategory.EVENT),"gates recover after world state cleared");
            @SuppressWarnings("unchecked") List<Talent> enabledPool=(List<Talent>)invokeResult("TalentContentMixin","orderguard$availableTalents");
            check(enabledPool.contains(talent),"all-enabled talent pool is preserved");
            ContentHarness.FakeDcr.masks.put("DUELIST",1);ContentTestBackend.invalidate();
            @SuppressWarnings("unchecked") List<Talent> rawPool=(List<Talent>)invokeResult("TalentContentMixin","orderguard$availableTalents");
            check(!rawPool.contains(talent)&&rawPool.stream().noneMatch(value->value.theme()==duelist),"explicit talent disable filters the source before pool post-processing");
            CallbackInfoReturnable<Boolean> unknown=new CallbackInfoReturnable<>("test",true,true);
            invoke("DcrStateMixin","orderguard$category","DUELIST",FutureCategory.FUTURE,unknown);
            check(!unknown.isCancelled()&&unknown.getReturnValueZ(),"unknown DLC category preserves its own result");
            CallbackInfoReturnable<Boolean> matching=new CallbackInfoReturnable<>("test",true,true);
            invoke("DcrStateMixin","orderguard$category","DUELIST",FutureCategory.TALENT,matching);
            check(!matching.isCancelled()&&matching.getReturnValueZ(),"matching DCR state does not cancel later hooks");
            CallbackInfoReturnable<Boolean> stale=new CallbackInfoReturnable<>("test",true,false);
            invoke("DcrStateMixin","orderguard$category","DUELIST",FutureCategory.TALENT,stale);
            check(stale.isCancelled()&&stale.getReturnValueZ(),"stale DCR copy still adopts leader state");
            ContentHarness.FakeDcr.masks.clear();ContentTestBackend.invalidate();
        } finally {
            try {
                ContentHarness.FakeDcr.masks.clear();
                ContentHarness.FakeDcr.masks.putAll(originalMasks);
            } finally {
                OrderGuardMod.config().enabled = originalEnabled;
                ContentTestBackend.restore(backendSnapshot);
            }
        }
        System.out.println("NEW DLC PASS ("+checks+" checks)");
    }
    private static void invoke(String cls,String method,Object... args)throws Throwable {
        for(Method candidate:Class.forName("com.immortaladdon.orderguard.mixin."+cls).getDeclaredMethods())if(candidate.getName().equals(method)) {
            candidate.setAccessible(true);try { candidate.invoke(null,args);return; }catch(InvocationTargetException failure){throw failure.getCause();}
        }
        throw new NoSuchMethodException(method);
    }
    private static Object invokeResult(String cls,String method,Object... args)throws Throwable {
        for(Method candidate:Class.forName("com.immortaladdon.orderguard.mixin."+cls).getDeclaredMethods())if(candidate.getName().equals(method)) {
            candidate.setAccessible(true);try { return candidate.invoke(null,args); }catch(InvocationTargetException failure){throw failure.getCause();}
        }
        throw new NoSuchMethodException(method);
    }
    private static void check(boolean ok,String label){checks++;if(!ok)throw new AssertionError(label);}
}
