import com.immortaladdon.orderguard.OrderGuardConfig;
import com.google.gson.JsonParser;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.LayoutOrdering;
import java.nio.file.*;
import java.util.*;

/** Real 0.4.5 parser/atomic I/O. All files and injected failures stay in the supplied test directory. */
public final class ConfigRecovery045Harness {
    private static int checks;
    private static Path directory;
    public static void main(String[] args) throws Exception {
        directory = Files.createTempDirectory(Path.of(args[0]), "run-");
        fields(); preferences(); migrations(); recovery(); saves(); concurrency();
        System.out.println("CONFIG RECOVERY 045 PASS (" + checks + " checks)");
        System.out.println("Cases: " + directory);
    }
    private static void fields() throws Exception {
        for (String invalid : List.of("null", "1", "\"true\"", "{}", "[]")) {
            Path file = write("boolean-" + checks, "{\"schemaVersion\":2,\"reorder\":" + invalid + ",\"enabled\":false,\"writeReport\":false}");
            var config = OrderGuardConfig.load(file);
            check(config.reorder && !config.enabled && !config.writeReport, "bad optional boolean cannot disable reorder or undo explicit false");
            check(has(config,"reorder"), "boolean diagnostic identifies field");
        }
        for (String invalid : List.of("null", "1", "true", "{}", "[]", "\"auidt\"")) {
            var config = OrderGuardConfig.read(write("table-" + checks, "{\"schemaVersion\":2,\"tables\":{\"profession\":\"off\",\"talent\":" + invalid + "}}"));
            check(config.modeOf("profession").equals("off") && config.modeOf("talent").equals("canonical"), "one invalid table mode retains canonical and explicit off");
        }
        var brokenTables = OrderGuardConfig.read(write("tables", "{\"schemaVersion\":2,\"tables\":false}"));
        check(brokenTables.reorder && brokenTables.modeOf("profession").equals("canonical") && brokenTables.modeOf("debuff").equals("audit"), "malformed tables object retains per-table defaults");
        for (String invalid : List.of("-1", "1.5", "2147483648", "1e99999", "\"12\"", "null", "true", "{}")) {
            var config = OrderGuardConfig.read(write("ticks-" + checks, "{\"schemaVersion\":2,\"watchdogTicks\":" + invalid + ",\"reorder\":false}"));
            check(config.watchdogTicks == 600 && !config.reorder, "bad watchdog interval is local; explicit false survives");
        }
        for (int ticks : List.of(0, 1, 600, Integer.MAX_VALUE)) {
            check(OrderGuardConfig.read(write("ticks-valid-" + ticks,"{\"schemaVersion\":2,\"watchdogTicks\":" + ticks + "}")).watchdogTicks == ticks, "watchdog exact boundary");
        }
        for (String schema : List.of("-1", "1.5", "\"1\"", "null", "true")) {
            Path file = write("schema-" + checks,"{\"schemaVersion\":" + schema + ",\"reorder\":true,\"writeReport\":false}");
            byte[] original=Files.readAllBytes(file);var config=OrderGuardConfig.load(file);
            check(config.readOnly() && config.reorder && !config.writeReport, "bad schema preserves readable fields without disabling reorder");
            check(Arrays.equals(original, Files.readAllBytes(file)), "bad schema source remains exact");
        }
    }
    private static void preferences() throws Exception {
        Path file=write("preferences", "{\"schemaVersion\":2,\"dlcOrder\":[\"B\",\"A\",\"B\",3,\"\"],\"pins\":{\"talent\":[\"first\",null,\"last\",\"first\"],\"tags\":true},\"debuffDisplayOrder\":[\"test:b\",\"test:a\",\"test:b\",false,\"broken\"],\"debuffGroupOrder\":[\"b\",\"a\",\"b\"]}");
        var config=OrderGuardConfig.load(file);
        check(config.reorder && config.dlcOrder.equals(List.of("B","A")), "DLC preferences stably deduplicate and skip malformed item");
        check(config.pinsOf("talent").equals(List.of("first","last")), "one malformed pin does not discard other pins");
        check(config.pinsOf("tags").isEmpty(), "malformed individual pin array falls back locally");
        check(config.debuffDisplayOrder.equals(List.of("test:b","test:a")) && config.debuffGroupOrder.equals(List.of("b","a")), "HUD preferences stably deduplicate");
        check(has(config,"pins.talent[1]") && has(config,"重复"), "bad items and duplicates have diagnostics");
        config.saveChecked(file);
        check(OrderGuardConfig.read(file).debuffDisplayOrder.equals(config.debuffDisplayOrder), "repaired preferences persist on explicit save");
        for (String pins : List.of("null","false","1","[]","\"text\"")) {
            var local=OrderGuardConfig.load(write("pins-"+checks,"{\"schemaVersion\":2,\"pins\":"+pins+"}"));
            check(local.reorder && has(local,"pins"), "malformed pins field leaves sorting operational");
        }
        var initial=OrderGuardConfig.defaults();initial.reorder=false;initial.debuffDisplaySort=false;initial.watchdogTicks=25;
        initial.tableModes.put("talent","off");initial.pins.put("talent",List.of("preserved"));initial.saveChecked(file);
        Files.writeString(file,"{\"schemaVersion\":2,\"reorder\":null,\"debuffDisplaySort\":1,\"tables\":{\"talent\":\"oops\"},\"watchdogTicks\":-1,\"pins\":{\"talent\":[null]}}");
        var next=OrderGuardConfig.load(file);
        check(!next.reorder && !next.debuffDisplaySort && next.modeOf("talent").equals("off") && next.watchdogTicks==25 && next.pinsOf("talent").equals(List.of("preserved")), "invalid fields recover same-path known values and disabled settings");
        next.dlcOrder=List.of();next.pins.put("talent",List.of());next.saveChecked(file);
        check(OrderGuardConfig.read(file).pinsOf("talent").isEmpty(), "explicit empty preference can clear known preference");
        check(OrderGuardConfig.load(write("independent","{\"schemaVersion\":2,\"reorder\":null}")).reorder, "no cross-instance recovery contamination");
    }
    private static void migrations() throws Exception {
        String old="{\"semanticTalentOrder\":false,\"dlcOrder\":[\"B\",\"A\"],\"tables\":{\"talent\":\"off\"},\"futurePlugin\":{\"array\":[1,2,3]}}";
        Path file=write("legacy",old);var read=OrderGuardConfig.read(file);
        check(Files.readString(file).equals(old) && !Files.exists(sibling(file,".schema0.bak")), "menu read creates no migration or backup");
        var config=OrderGuardConfig.load(file);
        check(Files.readString(sibling(file,".schema0.bak")).equals(old), "migration exact original backup");
        check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("schemaVersion").getAsInt()==2, "migration writes current schema");
        check(config.reorder && !config.semanticTalentOrder && config.dlcOrder.equals(List.of("B","A")) && config.modeOf("talent").equals("off"), "migration preserves enabled sorting and disabled individual policy");
        check(config.toJson().getAsJsonObject("futurePlugin").getAsJsonArray("array").size()==3, "unknown plugin data preserved");
        byte[] current=Files.readAllBytes(file);OrderGuardConfig.load(file);check(Arrays.equals(current,Files.readAllBytes(file)), "current schema load idempotent");
        Path blocked=write("migration-blocked",old);Files.createDirectory(sibling(blocked,".schema0.bak"));
        config=OrderGuardConfig.load(blocked);
        check(config.reorder && config.readOnly() && !config.semanticTalentOrder && Files.readString(blocked).equals(old), "backup failure leaves valid in-memory sorting active and original intact");
        assertRealPlan(config);
        protectedSave(config,blocked);protectedSave(config.copy(),blocked);
        Path denied=write("migration-denied",old);
        config=guardedLoad(denied,sibling(denied,".schema0.bak"));
        check(config.reorder && config.readOnly() && Files.readString(denied).equals(old), "backup permission failure does not disable sorting");
        Path writeDenied=write("migration-write-denied",old);
        config=guardedLoad(writeDenied,writeDenied);
        check(config.reorder && config.readOnly() && Files.readString(writeDenied).equals(old) && Files.readString(sibling(writeDenied,".schema0.bak")).equals(old), "atomic replacement failure keeps parsed settings and exact backup");
        assertRealPlan(config);
        Path future=write("future","{\"schemaVersion\":99,\"reorder\":true,\"enabled\":false,\"newMeaning\":[1,2]}");
        String futureText=Files.readString(future);config=OrderGuardConfig.load(future);
        check(config.reorder && !config.enabled && config.readOnly() && Files.readString(future).equals(futureText), "future schema preserves file and uses known explicit fields");
        protectedSave(config,future);check(config.copy().reorder && !config.copy().enabled,"future copy retains effective fields");
        check(config.toJson().get("schemaVersion").getAsInt()==99,"future JSON query preserves original schema");
        Files.writeString(future,"{broken future edit");
        var restoredFuture=OrderGuardConfig.load(future);
        check(!restoredFuture.enabled && restoredFuture.reorder && restoredFuture.readOnly(),"future-schema readable explicit false remains authoritative during later whole-file recovery");
    }
    private static void recovery() throws Exception {
        Path file=directory.resolve("recovery.json");var known=OrderGuardConfig.defaults();known.reorder=false;known.enabled=false;
        known.tableModes.put("talent","off");known.dlcOrder=List.of("B","A");known.saveChecked(file);
        check(Files.isRegularFile(sibling(file,".last-good")),"successful save writes independent last-good snapshot");
        for(String bad:List.of("{broken","[]","null","1")) {
            Files.writeString(file,bad);var config=OrderGuardConfig.load(file);
            check(!config.reorder && !config.enabled && config.modeOf("talent").equals("off") && config.dlcOrder.equals(known.dlcOrder),"bad whole JSON restores disabled settings and preferences");
            check(config.readOnly() && Files.readString(file).equals(bad),"bad JSON source retained without permanent disabled rewrite");protectedSave(config,file);
        }
        // Simulate process restart by clearing only this private process-local cache.
        var cache=OrderGuardConfig.class.getDeclaredField("LAST_GOOD");cache.setAccessible(true);((Map<?,?>)cache.get(null)).clear();
        var restored=OrderGuardConfig.load(file);
        check(!restored.enabled && !restored.reorder && restored.dlcOrder.equals(List.of("B","A")),"disk last-good recovery after process cache loss");
        Path noHistory=write("first-bad","{broken");var defaults=OrderGuardConfig.load(noHistory);
        check(defaults.reorder && defaults.enabled && defaults.readOnly() && Files.readString(noHistory).equals("{broken"),"no-history malformed JSON uses operational defaults and preserves source");
        assertRealPlan(defaults);
        Path utf=directory.resolve("invalid-utf.json");byte[] bytes={(byte)0xc3,'('};Files.write(utf,bytes);
        var utfConfig=OrderGuardConfig.load(utf);check(utfConfig.reorder && utfConfig.readOnly() && Arrays.equals(Files.readAllBytes(utf),bytes),"invalid UTF8 preserves bytes and does not disable sorting");
        Path snapshotDenied=write("snapshot-denied","{\"schemaVersion\":2,\"reorder\":true}");Files.createDirectory(sibling(snapshotDenied,".last-good"));
        var config=OrderGuardConfig.load(snapshotDenied);check(config.reorder && !config.readOnly() && has(config,"快照尚未保存"),"snapshot write failure only affects persistence diagnostic");
    }
    private static void saves() throws Exception {
        Path file=directory.resolve("save.json");var config=OrderGuardConfig.defaults();config.pins.put("tags",List.of("保持词条"));config.saveChecked(file);
        var copy=config.copy();copy.pins.put("tags",List.of("independent"));check(config.pinsOf("tags").equals(List.of("保持词条")),"copy does not mutate live preference");
        for(List<String> bad:List.of(List.of("x".repeat(129)),List.of("A","A"),java.util.stream.IntStream.range(0,513).mapToObj(i->"DLC_"+i).toList())) {
            var invalid=config.copy();invalid.dlcOrder=bad;String before=Files.readString(file);
            try {invalid.saveChecked(file);throw new AssertionError("invalid save accepted");}catch(IllegalArgumentException expected){check(Files.readString(file).equals(before),"invalid pending menu save cannot overwrite valid file");}
        }
        Path blocked=directory.resolve("new-blocked");Files.writeString(blocked,"parent is a regular file");
        var failed=OrderGuardConfig.load(blocked.resolve("new.json"));check(failed.reorder && !Files.exists(blocked.resolve("new.json")),"failed default save cannot turn sorting off");
        try(var stream=Files.walk(directory)){check(stream.noneMatch(p->p.getFileName().toString().endsWith(".tmp")),"all atomic writes clean temporary files");}
    }
    @SuppressWarnings("removal")
    private static void concurrency() throws Exception {
        Path file=write("migration-race","{\"semanticTalentOrder\":false}");String edit="{\"schemaVersion\":2,\"enabled\":false,\"reorder\":false}";
        boolean[] injected={false};SecurityManager previous=System.getSecurityManager();
        SecurityManager guard=new SecurityManager(){@Override public void checkPermission(java.security.Permission permission){}
            @Override public void checkWrite(String path){if(!injected[0] && Path.of(path).toAbsolutePath().normalize().equals(sibling(file,".schema0.bak").toAbsolutePath().normalize())){injected[0]=true;try{Files.writeString(file,edit);}catch(Exception e){throw new RuntimeException(e);}}}};
        OrderGuardConfig config;try{System.setSecurityManager(guard);config=OrderGuardConfig.load(file);}finally{System.setSecurityManager(previous);}
        check(Files.readString(file).equals(edit) && config.readOnly() && !config.reorder && !config.enabled,"external edit wins migration race and explicit disable is adopted immediately");
        check(!OrderGuardConfig.read(file).reorder,"next read adopts external editor explicit false");
    }
    @SuppressWarnings("removal")
    private static OrderGuardConfig guardedLoad(Path file,Path denied) {
        SecurityManager previous=System.getSecurityManager();SecurityManager guard=new SecurityManager(){@Override public void checkPermission(java.security.Permission permission){}
            @Override public void checkWrite(String path){if(Path.of(path).toAbsolutePath().normalize().equals(denied.toAbsolutePath().normalize()))throw new SecurityException("injected write failure");}};
        try{System.setSecurityManager(guard);return OrderGuardConfig.load(file);}finally{System.setSecurityManager(previous);}
    }
    private static void protectedSave(OrderGuardConfig config,Path file)throws Exception {byte[] bytes=Files.readAllBytes(file);try{config.saveChecked(file);throw new AssertionError("protected source saved");}catch(java.io.IOException expected){check(Arrays.equals(bytes,Files.readAllBytes(file)),"protected source survives save attempt");}}
    private static void assertRealPlan(OrderGuardConfig config) {
        var snapshot=new Snapshot(List.of(new Entry("CORE","",new Object(),0,0),new Entry("Z","",new Object(),1,1),new Entry("A","",new Object(),2,2)),3,List.of(),List.of());
        var options=config.sortOptions();var rules=LayoutOrdering.resolve(options,Map.of("tags",snapshot,"profession",Snapshot.empty(),"talent",Snapshot.empty()),Map.of("tags",List.of("CORE"),"profession",List.of(),"talent",List.of()));
        check(options.enabled() && options.reorder() && config.modeOf("tags").equals("canonical") && rules.plan("tags",snapshot,List.of("CORE")).keys.equals(List.of("CORE","A","Z")),"recovered config drives real canonical layout planner with locked core and sorted extension");
    }
    private static Path write(String name,String text)throws Exception {Path file=directory.resolve(name+".json");Files.writeString(file,text);return file;}
    private static Path sibling(Path file,String suffix){return file.resolveSibling(file.getFileName()+suffix);}
    private static boolean has(OrderGuardConfig config,String fragment){return config.diagnostics().stream().anyMatch(text->text.contains(fragment));}
    private static void check(boolean pass,String name){checks++;if(!pass)throw new AssertionError(name);}
}
