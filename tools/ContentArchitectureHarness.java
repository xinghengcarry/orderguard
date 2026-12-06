package com.immortaladdon.orderguard.content;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** Isolated lifecycle/signature/service/queued-callback faults; no game launch or world files. */
public final class ContentArchitectureHarness {
    public static String leader = "none";
    private static int checks;
    public static void main(String[] args) throws Exception {
        legacyFailures(); resolver(); lifecycle(); transitions(); services(); clientQueue();
        System.out.println("CONTENT ARCHITECTURE PASS (" + checks + " checks; controlled ABI fixtures, not Forge runtime)");
    }
    private static void legacyFailures() throws Exception {
        leader = "none";
        check(!LegacyDcrAccess.available(), "old resolver first absent");
        leader = "stellaraxis";
        check(!LegacyDcrAccess.available(), "old resolver remains permanently negative after leader becomes ready");
        var bridge = LegacyDcrAccess.class.getDeclaredField("bridge"); bridge.setAccessible(true);
        bridge.set(null, new LegacyDcrAccess.Bridge(Backend.class));
        Backend.reset(); Backend.masks.put("LEIYU", 1);
        ContentState old = LegacyDcrAccess.state();
        Class<?> cached = Class.forName("com.immortaladdon.orderguard.content.LegacyDcrAccess$Cached");
        var constructor = cached.getDeclaredConstructors()[0]; constructor.setAccessible(true);
        var field = LegacyDcrAccess.class.getDeclaredField("cached"); field.setAccessible(true);
        Backend.masks.clear();
        field.set(null, constructor.newInstance("C:LEIYU:TALENT\n", old, System.nanoTime()));
        check(LegacyDcrAccess.state().disabled("LEIYU", ContentCategory.TALENT), "old 50ms cache can retain prior world body without lifecycle key");
    }
    private static void resolver() throws Exception {
        for (String owner : List.of("stellaraxis", "taiji", "leiyu", "thunderwalker")) {
            Map<String,Class<?>> classes = new HashMap<>();
            DcrBackendResolver resolver = new DcrBackendResolver(name -> {
                Class<?> found = classes.get(name); if (found == null) throw new ClassNotFoundException(name); return found;
            });
            check(resolver.current().status() == DcrBackendResolver.Status.NOT_RESOLVED, owner + " starts unresolved");
            check(resolver.resolve().status() == DcrBackendResolver.Status.NOT_READY, owner + " absent is transient not ready");
            int scans = resolver.current().attempts();
            for (int i=0;i<100;i++) resolver.resolve();
            check(resolver.current().attempts() == scans, owner + " repeated gameplay access never polls reflection");
            classes.put("com.immortaladdon."+owner+".dcr.DcrBus", Leader.class);
            check(resolver.refresh("leader selected").status() == DcrBackendResolver.Status.NOT_READY, owner + " switch class temporarily absent");
            classes.put("com.immortaladdon."+owner+".dcr.DcrProfessionSwitch", Unsupported.class);
            check(resolver.refresh("signature missing").status() == DcrBackendResolver.Status.UNSUPPORTED, owner + " incompatible signature diagnosed");
            classes.put("com.immortaladdon."+owner+".dcr.DcrProfessionSwitch", UnsupportedCategory.class);
            check(resolver.refresh("category missing").status() == DcrBackendResolver.Status.UNSUPPORTED, owner + " unknown enum category denied");
            classes.put("com.immortaladdon."+owner+".dcr.DcrProfessionSwitch", Backend.class);
            var ready = resolver.refresh("backend ready");
            check(ready.available() && ready.owner().equals(owner), owner + " later usable without process restart");
            check(resolver.refresh("same backend").generation() == ready.generation(), owner + " stable backend generation");
            resolver.invalidate("world changed");
            check(resolver.current().status() == DcrBackendResolver.Status.NOT_RESOLVED && resolver.current().attempts() == 0, owner + " lifecycle resets bounded attempts");
        }
    }
    private static void lifecycle() {
        Backend.reset(); leader="none";
        MinecraftServer a = new MinecraftServer();
        DcrAccess.serverStarting(a);
        check(!DcrAccess.available(), "facade first absent");
        leader="stellaraxis";
        DcrAccess.serverStarted(a);
        check(DcrAccess.available() && DcrAccess.diagnostic().backend().equals("stellaraxis"), "server-ready refresh recovers first negative");
        Backend.masks.put("LEIYU",1);
        DcrAccess.queries(a).read(); // ServerStarted now eagerly captures the initial authority snapshot.
        check(DcrAccess.state().mask("LEIYU")==1, "world A cached state");
        int attempts=DcrAccess.diagnostic().attempts();
        for(int i=0;i<100;i++) DcrAccess.state();
        check(DcrAccess.diagnostic().attempts()==attempts, "gameplay cache reads do not retry resolver each tick");
        long world=DcrAccess.diagnostic().worldGeneration();
        DcrAccess.serverStopped(a); Backend.reset();
        MinecraftServer b = new MinecraftServer(); DcrAccess.serverStarting(b); DcrAccess.serverStarted(b);
        check(DcrAccess.diagnostic().worldGeneration()>world && DcrAccess.state().mask("LEIYU")==0, "new world never reuses prior cached body");
        leader="leiyu";
        var switched=DcrAccess.queries(b).read();
        check(switched.backendId().equals("leiyu"), "explicit management query observes changed leader");
        boolean stale=false; try { DcrAccess.set(a,"LEIYU",ContentCategory.TALENT,false); } catch(IllegalStateException expected){stale=true;}
        check(stale,"old server cannot write new world");
        b.sameThread=false; boolean wrong=false; try { DcrAccess.set(b,"LEIYU",ContentCategory.TALENT,false); } catch(IllegalStateException expected){wrong=true;}
        check(wrong,"adapter enforces server thread"); b.sameThread=true;
        DcrAccess.serverStopped(b);
        MinecraftServer loading=new MinecraftServer();DcrAccess.serverStarting(loading);
        boolean early=false;try{DcrAccess.set(loading,"LEIYU",ContentCategory.TALENT,false);}catch(IllegalStateException expected){early=true;}
        check(early,"write rejected before DCR world-ready lifecycle");DcrAccess.serverStopped(loading);
    }
    private static void transitions() throws Exception {
        DcrAccess.Bridge bridge=new DcrAccess.Bridge(Backend.class);
        Backend.reset();boolean missing=false;
        try{bridge.set(new MinecraftServer(),"LEIYU",ContentCategory.TALENT,false);}catch(IllegalStateException expected){missing=true;}
        check(missing && Backend.writes==0,"uncached authority refuses before any write or disk read");
        Backend.reset();MinecraftServer mismatch=new MinecraftServer();Backend.persist(mismatch);Backend.masks.put("LEIYU",1);
        boolean unconfirmed=false;try{bridge.set(mismatch,"LEIYU",ContentCategory.TALENT,false);}catch(IllegalStateException expected){unconfirmed=true;}
        check(unconfirmed && Backend.writes==0,"body-already-desired cannot hide mismatched cached save plan");
        for(int mask=0;mask<8;mask++) for(ContentCategory kind:ContentCategory.values()) for(boolean enabled:List.of(false,true)) {
            Backend.reset(); Backend.masks.put("LEIYU",mask); Backend.masks.put("OTHER",5);
            MinecraftServer server=new MinecraftServer(); Backend.persist(server);
            bridge.set(server,"THUNDER_WALKER",kind,enabled);
            int expected=ContentChangeService.desired(mask,kind,enabled);
            check(Backend.masks.get("LEIYU")==expected && Backend.masks.get("OTHER")==5,"explicit target + unrelated identities "+mask+kind+enabled);
            int writes=Backend.writes; server.storage.data.setDirty(false);
            bridge.set(server,"LEIYU",kind,enabled);
            check(Backend.writes==writes,"duplicate clean persisted target is no-op "+mask+kind+enabled);
        }
        for(boolean failAfter:List.of(false,true)) {
            Backend.reset();Backend.masks.put("LEIYU",1);MinecraftServer server=new MinecraftServer();Backend.persist(server);
            Backend.failAt=1;Backend.failAfter=failAfter;
            boolean failed=false;try{bridge.set(server,"LEIYU",ContentCategory.ALL,false);}catch(IllegalStateException expected){failed=true;}
            check(failed && Backend.masks.get("LEIYU")==1,"toggle failure compensated before/after mutation "+failAfter);
        }
        Backend.reset();Backend.masks.put("LEIYU",1);MinecraftServer server=new MinecraftServer();Backend.persist(server);Backend.skipPersist=true;
        boolean failed=false;try{bridge.set(server,"LEIYU",ContentCategory.WEAPON,false);}catch(IllegalStateException expected){failed=true;}
        check(failed && Backend.masks.get("LEIYU")==1,"silent persist failure detected and body compensated");
        Backend.reset();Backend.masks.put("LEIYU",1);Backend.persist(server);Backend.skipDirty=true;
        failed=false;try{bridge.set(server,"LEIYU",ContentCategory.WEAPON,false);}catch(IllegalStateException expected){failed=true;}
        check(failed && Backend.masks.get("LEIYU")==1,"unscheduled clean saved-data mutation rejected and compensated");
        Backend.reset();Backend.masks.put("LEIYU",1);Backend.persist(server);Backend.failReadAt=Backend.reads+2;
        failed=false;try{bridge.set(server,"LEIYU",ContentCategory.ALL,false);}catch(IllegalStateException expected){failed=true;}
        check(failed && Backend.masks.get("LEIYU")==1,"post-read failure compensated");
        Backend.reset();Backend.masks.put("LEIYU",1);Backend.persist(server);Backend.failReadAt=Backend.reads+2;Backend.failRestore=true;
        boolean suppressed=false;try{bridge.set(server,"LEIYU",ContentCategory.ALL,false);}catch(IllegalStateException expected){suppressed=expected.getSuppressed().length>0;}
        check(suppressed,"failed compensation stays visible on original error");
    }
    private static void services() {
        Backend.reset(); leader="stellaraxis";
        MinecraftServer server=new MinecraftServer();Backend.persist(server);DcrAccess.serverStarting(server);DcrAccess.serverStarted(server);
        List<ContentChangeService.Outcome> replies=new ArrayList<>();
        var change=new ContentChangeService(DcrAccess.queries(server),DcrAccess.commands(server),replies::add);
        var admin=new ContentChangeService.Actor(true,true,Set.of("LEIYU","mojian"));
        var deny=new ContentChangeService.Actor(true,false,Set.of("LEIYU"));
        var request=new ContentChangeService.Request("LEIYU",ContentCategory.TALENT,false);
        check(!change.change(deny,request).success() && Backend.writes==0,"permission denied before mutation");
        check(!change.change(admin,new ContentChangeService.Request("UNKNOWN",ContentCategory.ALL,false)).success(),"unknown loaded identity denied");
        check(!change.change(admin,new ContentChangeService.Request("mojian",ContentCategory.EVENT,false)).success(),"unverified mojian event remains denied");
        var result=change.change(admin,request);
        check(result.success() && result.broadcast() && result.view().state().mask("LEIYU")==1,"successful change publishes read-back final view");
        int writes=Backend.writes;check(!change.change(admin,request).changed() && Backend.writes==writes,"service duplicate target idempotent");
        Backend.failAt=Backend.writes+1;Backend.failAfter=true;
        result=change.change(admin,new ContentChangeService.Request("LEIYU",ContentCategory.WEAPON,false));
        check(!result.success() && result.broadcast() && result.view().state().mask("LEIYU")==1,"failure broadcasts actual compensated authority view");
        check(new ContentQueryService(DcrAccess.queries(server)).query(true,false,"").view().state().mask("LEIYU")==1,"readonly query sees same final DCR state");
        check(!new ContentQueryService(DcrAccess.queries(server)).query(false,true,"").editable(),"configured-off query not editable");
        DcrAccess.serverStopped(server);
    }
    private static void clientQueue() {
        Object oldConnection=new Object(),newConnection=new Object();ContentClientState.clear();
        long generation=ContentClientState.session();
        check(ContentClientState.adoptFrom(oldConnection,oldConnection,generation,"C:LEIYU:TALENT",true,true,""),"current connection adopts");
        check(ContentClientState.adoptFrom(oldConnection,oldConnection,generation,"C:LEIYU:WEAPON",true,true,""),"FIFO newer view adopts");
        check(ContentClientState.state.mask("LEIYU")==4,"FIFO reflects server execution order");
        ContentClientState.clear();
        check(!ContentClientState.adoptFrom(oldConnection,oldConnection,generation,"P:LEIYU",true,true,""),"old queued callback invalid after clear");
        check(!ContentClientState.adoptFrom(oldConnection,newConnection,ContentClientState.session(),"P:LEIYU",true,true,""),"old source connection invalid after reconnect");
        check(ContentClientState.adoptFrom(newConnection,newConnection,ContentClientState.session(),"",false,true,""),"new connection succeeds");
        check(!ContentClientState.loaded || ContentClientState.state.mask("LEIYU")==0,"new session cannot inherit old disabled body");
        String[] names={"ALL","TALENT","EVENT","WEAPON"};int[] masks={7,1,2,4};
        for(int i=0;i<names.length;i++)check(ContentCategory.values()[i].name().equals(names[i]) && ContentCategory.values()[i].mask==masks[i],"wire ordinal and mask "+i);
    }
    public static final class Leader { public static boolean isLeader(){return true;} }
    public static final class Unsupported { public static String body(){return "";} }
    public static final class UnsupportedCategory {
        public enum Category { TALENT, EVENT, UNKNOWN }
        public static String body(){return "";} public static void toggle(MinecraftServer s,String p){}
        public static void toggle(MinecraftServer s,String p,Category c){}
    }
    public static class Backend {
        public enum Category { TALENT,EVENT,WEAPON }
        static final Map<String,Integer> masks=new HashMap<>();static int writes,reads,failAt=-1,failReadAt=-1;static boolean failAfter,skipPersist,skipDirty,failRestore,nullBody,unknownBody;
        static void reset(){masks.clear();writes=reads=0;failAt=failReadAt=-1;failAfter=skipPersist=skipDirty=failRestore=nullBody=unknownBody=false;}
        public static String body(){if(nullBody)return null;if(unknownBody)return "C:LEIYU:UNKNOWN";if(++reads==failReadAt)throw new IllegalStateException("read fault");StringBuilder out=new StringBuilder();masks.forEach((p,m)->{for(Category c:Category.values())if((m&(1<<c.ordinal()))!=0)out.append("C:").append(p).append(':').append(c).append('\n');});return out.toString();}
        public static boolean toggle(MinecraftServer s,String p){writes++;fault(false);masks.put(p,masks.getOrDefault(p,0)==7?0:7);persist(s);fault(true);return masks.get(p)==7;}
        public static boolean toggle(MinecraftServer s,String p,Category c){if(failRestore)throw new IllegalStateException("rollback fault");writes++;fault(false);masks.put(p,masks.getOrDefault(p,0)^(1<<c.ordinal()));persist(s);fault(true);return(masks.get(p)&(1<<c.ordinal()))!=0;}
        static void fault(boolean after){if(writes==failAt && failAfter==after)throw new IllegalStateException("toggle fault");}
        static void persist(MinecraftServer server){if(server==null||skipPersist)return;server.storage.remember(new Backend.Data(new HashMap<>(masks)));if(!skipDirty)server.storage.data.setDirty();}
    public static final class Data extends SavedData {
        private final Map<String,Integer> values;Data(Map<String,Integer> values){this.values=values;}
        public CompoundTag save(CompoundTag tag){ListTag names=new ListTag(),categories=new ListTag();values.forEach((p,m)->{for(Backend.Category c:Backend.Category.values())if((m&(1<<c.ordinal()))!=0)categories.add(p+":"+c);});tag.put("Disabled",names);tag.put("Categories",categories);return tag;}
    }
    }
    private static void check(boolean condition,String message){checks++;if(!condition)throw new AssertionError(message);}
}
