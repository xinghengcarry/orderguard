import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import net.minecraftforge.fml.loading.FMLPaths;
import java.nio.file.*;
import java.util.*;

/** 红线回归：注册器不被扫描启动，事务失败不覆盖其他 DLC，真实表恢复引用和原始空洞。 */
public final class NonInterferenceHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        FMLPaths.loadAbsolutePaths(Path.of(args[1]).resolve(scenario));
        switch (scenario) {
            case "scan-no-init" -> scan();
            case "switch-lifecycle" -> switchLifecycle();
            case "local-rollback" -> localRollback();
            case "foreign-add", "foreign-replace", "foreign-container", "foreign-cache" -> foreign(scenario);
            case "raw-rollback" -> rawRollback();
            case "no-op" -> noOp();
            case "startup-observe" -> startupObserve();
            case "drift-report" -> driftReport();
            case "baseline-retry" -> baselineRetry();
            default -> throw new IllegalArgumentException(scenario);
        }
        System.out.println("NONINTERFERENCE PASS (" + scenario + ", " + checks + " checks)");
    }
    private static OrderGuardConfig config() { var c=OrderGuardConfig.defaults(); c.writeReport=false; return c; }
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }

    public static final class InitCounter { static int count; }
    public static final class ProbeHolder {
        public static final int[] $SwitchMap$com$tearhpi$immortal$profession$Profession;
        static { InitCounter.count++; $SwitchMap$com$tearhpi$immortal$profession$Profession = new int[Profession.values().length]; }
    }
    public static final class ProbeConsumer {
        static int read() { return ProbeHolder.$SwitchMap$com$tearhpi$immortal$profession$Profession.length; }
    }
    public static final class InitializingControl {
        static final java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1);
        static final java.util.concurrent.CountDownLatch finish=new java.util.concurrent.CountDownLatch(1);
    }
    public static final class InitializingHolder {
        public static final int[] mapping;
        static {
            mapping=new int[]{0};InitializingControl.entered.countDown();
            try{InitializingControl.finish.await();}catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
            mapping[0]=7;
        }
    }
    @SuppressWarnings("unchecked")
    private static void scan() throws Exception {
        var loader=SwitchMaps.class.getDeclaredMethod("load",String.class); loader.setAccessible(true);
        Class<?> holder=(Class<?>) loader.invoke(null,ProbeHolder.class.getName());
        check(InitCounter.count==0,"locating mapping owner never initializes it");
        var field=holder.getDeclaredField("$SwitchMap$com$tearhpi$immortal$profession$Profession");
        check(Reflect.peekStatic(field)==null && InitCounter.count==0,"probing absent array never starts DLC static initializer");
        var declared=SwitchMaps.class.getDeclaredMethod("declaresMapping",byte[].class,Class.class); declared.setAccessible(true);
        for(Class<?> type:List.of(ProbeHolder.class,ProbeConsumer.class)) try(var stream=type.getResourceAsStream("/"+type.getName().replace('.','/')+".class")) {
            boolean actual=(boolean)declared.invoke(null,stream.readAllBytes(),Profession.class);
            check(actual==(type==ProbeHolder.class),"consumer references are not mistaken for mapping declarations");
        }
        var cacheField=SwitchMaps.class.getDeclaredField("DLC_HOLDERS");cacheField.setAccessible(true);
        Map<Class<?>,Set<Class<?>>> cache=(Map<Class<?>,Set<Class<?>>>)cacheField.get(null);
        cache.put(Profession.class,Set.of(holder));SwitchMaps.setScanDlc(true);
        check(SwitchMaps.collect(Profession.class,new ArrayList<>()).stream().noneMatch(c->c.holder==holder)
                && InitCounter.count==0,"uninitialized mapping is left for its own normal lifecycle");
        Class.forName(holder.getName(),true,holder.getClassLoader());
        check(SwitchMaps.collect(Profession.class,new ArrayList<>()).stream().anyMatch(c->c.holder==holder)
                && InitCounter.count==1,"mapping initialized by DLC itself is managed without another initialization");
        InitializingControl.entered.getCount();
        Thread initializing=new Thread(()->{
            try{Class.forName(InitializingHolder.class.getName(),true,InitializingHolder.class.getClassLoader());}
            catch(ClassNotFoundException missing){throw new AssertionError(missing);}
        });initializing.setDaemon(true);initializing.start();
        try {
            check(InitializingControl.entered.await(5,java.util.concurrent.TimeUnit.SECONDS),"mapping initializer reached partial array");
            var partial=InitializingHolder.class.getDeclaredField("mapping");
            check(Reflect.peekStatic(partial)==null,"partially initialized array is never captured");
            InitializingControl.finish.countDown();initializing.join(5000);
            check(((int[])Reflect.peekStatic(partial))[0]==7,"fully initialized array becomes readable");
        } finally {InitializingControl.finish.countDown();initializing.join(5000);}
    }
    @SuppressWarnings("unchecked")
    private static void switchLifecycle() throws Exception {
        ProfessionTable table = new ProfessionTable();
        List<Entry> original = table.snapshot(false, new ArrayList<>()).entries;
        EarlyProfessionSwitch.read(Profession.SOLDIER);
        ClassLoader loader = NonInterferenceHarness.class.getClassLoader();
        Class<?> early = Class.forName("EarlyProfessionSwitch$1", false, loader);
        Class<?> late = Class.forName("LateProfessionSwitch$1", false, loader);
        String mapping = "$SwitchMap$com$tearhpi$immortal$profession$Profession";
        var lateField = late.getDeclaredField(mapping);
        check(Reflect.peekStatic(lateField) == null, "late consumer has not initialized its compiler mapping");
        var holders = SwitchMaps.class.getDeclaredField("DLC_HOLDERS"); holders.setAccessible(true);
        ((Map<Class<?>, Set<Class<?>>>) holders.get(null)).put(Profession.class, Set.of(early, late));
        SwitchMaps.setScanDlc(true);
        Snapshot before = table.snapshot(true, new ArrayList<>());
        check(before.caches.stream().anyMatch(cache -> cache.holder == early)
                && before.caches.stream().noneMatch(cache -> cache.holder == late)
                && Reflect.peekStatic(lateField) == null, "snapshot captures initialized switch without starting deferred consumer");
        List<Entry> reversed = new ArrayList<>(); reversed.add(original.get(0));
        List<Entry> tail = new ArrayList<>(original.subList(1, original.size()));
        Collections.reverse(tail); reversed.addAll(tail);
        table.apply(before, reversed, new ArrayList<>());
        checkSwitchBranches("initialized switch follows identity after ordinal permutation");
        Snapshot both = table.snapshot(true, new ArrayList<>());
        check(both.caches.stream().anyMatch(cache -> cache.holder == early)
                && both.caches.stream().anyMatch(cache -> cache.holder == late), "deferred consumer creates a valid mapping at final ordinals and joins later snapshots");
        table.apply(both, original, new ArrayList<>());
        checkSwitchBranches("both switch consumers retain their branches after a second permutation");
        Snapshot restored = table.snapshot(true, new ArrayList<>());
        check(!table.needsWrite(restored, restored.entries), "valid switches and enum caches qualify for the no-write path");
    }
    private static void checkSwitchBranches(String message) {
        Map<String, Integer> expected = Map.of("SOLDIER", 17, "GUARDIAN", 23, "ELEMENTALIST", 41);
        for (Profession profession : Profession.values()) {
            int value = expected.getOrDefault(profession.name(), 0);
            check(EarlyProfessionSwitch.read(profession) == value && LateProfessionSwitch.read(profession) == value
                    && Profession.byId(profession.ordinal()) == profession, message + ": " + profession.name());
        }
    }
    private static void localRollback() {
        Fake first=new Fake("first"), second=new Fake("second");
        var firstBefore=first.keys();var secondBefore=second.keys();
        second.onWrite=()->{throw new IllegalStateException("injected failure after partial write");};
        var result=Normalization.run(List.of(first,second),config(),true);
        check(result.failed() && result.frozen().isEmpty(),"failed batch publishes no layout");
        check(first.keys().equals(firstBefore) && second.keys().equals(secondBefore),"both earlier and partially written current table restored");
    }
    private static void foreign(String scenario) {
        Fake first=new Fake("first"), second=new Fake("second");
        Object replacement=new Object();
        if(scenario.equals("foreign-container")) {
            first.trackContainer=true;
            second.onRead=()->{if(second.reads==1)first.entries=new ArrayList<>(first.entries);};
            var result=Normalization.run(List.of(first,second),config(),true);
            check(!result.failed() && result.tables().get("first").notes.stream().anyMatch(n->n.contains("第 2 轮")),
                    "same-content container replacement forces fresh plan");
            return;
        }
        second.onWrite=()->{
            if(scenario.equals("foreign-add")) first.add("foreign");
            else if(scenario.equals("foreign-replace")) {
                Entry old=first.entries.get(1);first.entries.set(1,new Entry(old.key,old.tieBreak,replacement,old.index,old.ordinal,old.metadata));
            } else first.cache=73;
            throw new IllegalStateException("external writer interleaved with later failure");
        };
        var result=Normalization.run(List.of(first,second),config(),true);
        check(result.failed(),"foreign interleaving fails closed");
        if(scenario.equals("foreign-add"))check(first.keys().contains("foreign"),"rollback never deletes foreign additions");
        if(scenario.equals("foreign-replace"))check(first.entries.stream().anyMatch(e->e.element==replacement),"rollback never replaces foreign same-id instances");
        if(scenario.equals("foreign-cache"))check(first.cache==73,"rollback preserves foreign cache update");
        check(result.tables().get("first").notes.stream().anyMatch(n->n.contains("恢复失败")),"protected refusal recorded");
    }
    @SuppressWarnings("unchecked")
    private static void rawRollback() {
        SwitchMaps.setScanDlc(false);
        Profession[] values=(Profession[])Reflect.getStatic(Profession.class,"$VALUES");
        Profession[] withHole=new Profession[values.length+1];withHole[0]=values[0];System.arraycopy(values,1,withHole,2,values.length-1);
        Reflect.putStatic(Profession.class,"$VALUES",withHole);
        List<Talent> talents=(List<Talent>)Reflect.getStatic(Talent.class,"ALL");
        talents.add(null);
        talents.add(new Talent("z_guard","z",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        talents.add(new Talent("a_guard","a",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        Object[] saved=talents.toArray();
        Object disabled=Reflect.getStatic(Profession.class,"DISABLED");
        // A fault in the same career dependency group must roll both real tables back.
        // An unrelated fake table belongs to another group and no longer undoes career writes.
        ManagedTable talentTable=new TalentTable();
        ManagedTable fault=new ManagedTable() {
            public String id(){return talentTable.id();}
            public String describe(){return talentTable.describe();}
            public boolean rewritable(){return talentTable.rewritable();}
            public List<String> baseline(){return talentTable.baseline();}
            public Snapshot snapshot(boolean caches,List<String> notes){return talentTable.snapshot(caches,notes);}
            public void validateOrder(List<Entry> ordered){talentTable.validateOrder(ordered);}
            public Object monitor(){return talentTable.monitor();}
            public boolean needsWrite(Snapshot before,List<Entry> ordered){return talentTable.needsWrite(before,ordered);}
            public Undo checkpoint(Snapshot before){return talentTable.checkpoint(before);}
            public void apply(Snapshot before,List<Entry> ordered,List<String> notes) throws Exception {
                talentTable.apply(before,ordered,notes);
                throw new IllegalStateException("injected failure after actual career write");
            }
        };
        var result=Normalization.run(List.of(new ProfessionTable(),fault),config(),true);
        check(result.failed(),"real-core late write fault rejected");
        check(Reflect.getStatic(Profession.class,"$VALUES")==withHole && withHole[1]==null,"original enum array and hole restored");
        check(Reflect.getStatic(Talent.class,"ALL")==talents && same(saved,talents.toArray()),"original talent list, null and all instances restored");
        check(Reflect.getStatic(Profession.class,"DISABLED")==disabled,"original EnumSet object retained");
        check(result.tables().get("profession").status.equals("ROLLED_BACK")
                && result.tables().get("talent").status.equals("FAILED")
                && result.tables().get("talent").failureStage.equals("write")
                && result.tables().get("talent").notes.stream().noneMatch(note->note.contains("恢复失败")),
                "raw restoration verified while failing table retains original write failure");
    }
    @SuppressWarnings("unchecked")
    private static void noOp() {
        SwitchMaps.setScanDlc(false);
        List<Talent> talents=(List<Talent>)Reflect.getStatic(Talent.class,"ALL");
        talents.add(new Talent("z_guard","z",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        talents.add(new Talent("a_guard","a",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        var tables=List.<ManagedTable>of(new ProfessionTable(),new TalentTable(),new TagTable());
        var first=Normalization.run(tables,config(),true);check(!first.failed(),"first canonicalization succeeds");
        Object values=Reflect.getStatic(Profession.class,"$VALUES"),disabled=Reflect.getStatic(Profession.class,"DISABLED"),tags=Reflect.getStatic(TalentRoller.class,"TAGS");
        int modifications=modCount(talents);
        var second=Normalization.run(tables,config(),true);
        check(!second.failed() && second.tables().values().stream().allMatch(t->t.status.equals("UNCHANGED")),"repeat canonicalization verifies unchanged");
        check(modCount(talents)==modifications && Reflect.getStatic(Profession.class,"$VALUES")==values
                && Reflect.getStatic(Profession.class,"DISABLED")==disabled && Reflect.getStatic(TalentRoller.class,"TAGS")==tags,
                "repeat does not clear lists or replace valid arrays, EnumSet and tags");
    }
    private static boolean same(Object[] a,Object[] b) {if(a.length!=b.length)return false;for(int i=0;i<a.length;i++)if(a[i]!=b[i])return false;return true;}
    private static int modCount(List<?> list) {
        try {
            var access=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");access.setAccessible(true);
            var unsafe=(sun.misc.Unsafe)access.get(null);
            return unsafe.getInt(list,unsafe.objectFieldOffset(AbstractList.class.getDeclaredField("modCount")));
        } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
    }

    private static void settings(OrderGuardConfig config) throws Exception {
        var field=OrderGuardMod.class.getDeclaredField("config");field.setAccessible(true);field.set(null,config);
        SwitchMaps.setScanDlc(false);
        // 此离线夹具没有执行游戏效果注册；减益初始化须在真实 Forge 启动中单独验证。
        var registry=Tables.class.getDeclaredField("REGISTRY");registry.setAccessible(true);
        ((Map<?,?>)registry.get(null)).remove("debuff");
    }
    @SuppressWarnings("unchecked")
    private static void startupObserve() throws Exception {
        settings(config());
        List<Talent> talents=(List<Talent>)Reflect.getStatic(Talent.class,"ALL");
        talents.add(new Talent("z_observe","z",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        talents.add(new Talent("a_observe","a",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        int modifications=modCount(talents);
        Object[] original=talents.toArray();Object values=Reflect.getStatic(Profession.class,"$VALUES");
        check(Reflect.getStatic(Talent.class,"ALL")==talents,"observation starts with the injected container");
        Baseline.load();
        check(Reflect.getStatic(Talent.class,"ALL")==talents,"baseline identification retains the container");
        for(ManagedTable table:Tables.all()) {
            table.snapshot(false,new ArrayList<>());
            check(Reflect.getStatic(Talent.class,"ALL")==talents,"snapshot retains the container: "+table.id());
        }
        OrderGuard.normalize("commonSetup",false);
        check(Reflect.getStatic(Talent.class,"ALL")==talents,"observation retains the injected live container");
        check(modCount(talents)==modifications && same(original,talents.toArray()) && Reflect.getStatic(Profession.class,"$VALUES")==values,
                "commonSetup observes without rewriting tables used by other DLC registration");
        check(OrderGuard.frozen().isEmpty() && OrderGuard.health().get("state").equals("PREPARING"),"observation never advertises a prepared layout");
        OrderGuard.normalize("loadComplete",true);
        check(!OrderGuard.degraded() && OrderGuard.payload()!=null && modCount(talents)>modifications,"loadComplete performs final preparation");
    }
    @SuppressWarnings("unchecked")
    private static void driftReport() throws Exception {
        var config=config();config.writeReport=true;settings(config);
        OrderGuard.normalize("serverStart",true);OrderGuard.sealServerLayout();
        Path game=FMLPaths.GAMEDIR.get();
        byte[] previous=Files.readAllBytes(game.resolve("config/orderguard-last.json"));
        String frozen=OrderGuard.fingerprint();
        List<Talent> talents=(List<Talent>)Reflect.getStatic(Talent.class,"ALL");
        talents.add(new Talent("foreign_drift","Foreign drift",Profession.SOLDIER,3,false,false,0,Set.of(),""));
        String rejection=OrderGuard.loginRejection();
        check(rejection!=null && rejection.contains("DRIFT_APPEND"),"login reason distinguishes runtime append from preparation failure");
        var report=com.google.gson.JsonParser.parseString(Files.readString(game.resolve("logs/orderguard-report.json"))).getAsJsonObject();
        check(report.get("logicalSide").getAsString().equals("SERVER"),"integrated server incident records logical side");
        check(report.getAsJsonObject("health").getAsJsonObject("issue").getAsJsonArray("added").toString().contains("foreign_drift"),"report preserves exact added identity");
        check(!report.get("observedFingerprint").getAsString().equals(frozen),"observed and frozen hashes are distinct");
        Path incident=game.resolve((String)OrderGuard.health().get("lastIncident"));
        byte[] evidence=Files.readAllBytes(incident);
        OrderGuard.normalize("command",false);
        check(OrderGuard.drifted() && OrderGuard.fingerprint().equals(frozen) && OrderGuard.payload()==null,"read-only report cannot clear drift or replace baseline");
        check(Arrays.equals(evidence,Files.readAllBytes(incident)) && Arrays.equals(previous,Files.readAllBytes(game.resolve("config/orderguard-last.json"))),
                "audit preserves incident and last successful startup layout");
        OrderGuard.releaseServerLayout();OrderGuard.normalize("clientDisconnect",true);
        check(Arrays.equals(evidence,Files.readAllBytes(incident)),"disconnect normalization cannot overwrite first fault evidence");
        try(var files=Files.list(game.resolve("logs"))) {
            check(files.noneMatch(f->f.toString().endsWith(".tmp")),"atomic report leaves no temporary file");
        }
    }
    @SuppressWarnings("unchecked")
    private static void baselineRetry() throws Exception {
        Baseline.load();Object values=Reflect.getStatic(Profession.class,"$VALUES");
        List<String> talent=Baseline.of("talent");
        Map<String,List<String>> selected=(Map<String,List<String>>)baselineState("selected");
        Map<String,String> errors=(Map<String,String>)baselineState("errors");
        Set<String> transientFailures=(Set<String>)baselineState("transientFailures");
        Map<String,Integer> attempts=(Map<String,Integer>)baselineState("attempts");
        selected.remove("profession");errors.put("profession","native structure failure");
        transientFailures.remove("profession");attempts.put("profession",1);
        Baseline.retryTransientRead();rejectBaseline("non-I/O native structure failure stays rejected");
        check(Baseline.of("talent")==talent,"unrelated cached table remains available after profession failure");
        errors.put("profession","temporary I/O failure");transientFailures.add("profession");attempts.put("profession",1);
        rejectBaseline("diagnostic reads never retry by themselves");
        check(attempts.get("profession")==1,"diagnostic reads do not consume another native read attempt");
        Baseline.retryTransientRead();Baseline.load();
        check(Baseline.error()==null && Baseline.signatures().size()==4 && attempts.get("profession")==2,
                "stage retry rereads the affected raw native table and preserves all diagnostic signatures");
        check(Baseline.of("talent")==talent,"profession retry never rereads an unrelated cached native table");
        selected.remove("profession");errors.put("profession","temporary I/O failure");
        transientFailures.add("profession");attempts.put("profession",3);
        Baseline.retryTransientRead();rejectBaseline("per-table retry budget remains bounded");
        check(attempts.get("profession")==3,"exhausted retry budget does not read again");
        check(Reflect.getStatic(Profession.class,"$VALUES")==values,"baseline retry does not mutate game tables");
    }
    private static Object baselineState(String name) throws Exception {
        var field=Baseline.class.getDeclaredField(name);field.setAccessible(true);return field.get(null);
    }
    private static void rejectBaseline(String message) {
        try{Baseline.load();throw new AssertionError(message);}catch(IllegalStateException expected){checks++;}
    }
    private static final class Fake implements ManagedTable {
        final String id;List<Entry> entries=new ArrayList<>();int reads,writes,cache=1;boolean trackContainer;
        Runnable onRead=()->{},onWrite=()->{};
        Fake(String id){this.id=id;add("CORE");add("z");add("a");}
        void add(String key){entries.add(new Entry(key,key,new Object(),entries.size(),entries.size()));}
        List<String> keys(){return entries.stream().map(e->e.key).toList();}
        public String id(){return id;}public String describe(){return id;}public boolean rewritable(){return true;}
        public List<String> baseline(){return List.of("CORE");}
        public Snapshot snapshot(boolean caches,List<String> notes){reads++;onRead.run();return new Snapshot(entries,entries.size(),
                caches?List.of(new SwitchCache(Fake.class,"cache",new int[]{cache})):List.of(),List.of(),trackContainer?entries:null);}
        public void apply(Snapshot before,List<Entry> ordered,List<String> notes){
            writes++;entries=new ArrayList<>();for(Entry e:ordered)entries.add(new Entry(e.key,e.tieBreak,e.element,entries.size(),entries.size(),e.metadata));
            Runnable action=onWrite;onWrite=()->{};action.run();
        }
    }
}

final class EarlyProfessionSwitch {
    static int read(Profession profession) {
        return switch (profession) {
            case SOLDIER -> 17;
            case GUARDIAN -> 23;
            case ELEMENTALIST -> 41;
            default -> 0;
        };
    }
}

final class LateProfessionSwitch {
    static int read(Profession profession) {
        return switch (profession) {
            case SOLDIER -> 17;
            case GUARDIAN -> 23;
            case ELEMENTALIST -> 41;
            default -> 0;
        };
    }
}
