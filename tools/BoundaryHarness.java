import com.google.gson.GsonBuilder;
import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.sort.DlcOrdering;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import net.minecraftforge.fml.loading.FMLPaths;
import java.nio.file.*;
import java.util.*;

/** 发布回归：真实核心表中的延迟增删、audit 语义及主机回滚，全部输出到隔离目录。 */
public final class BoundaryHarness {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        String scenario = args[0];
        Path output = Path.of(args[1]);
        FMLPaths.loadAbsolutePaths(output.getParent().resolve("isolated-game"));
        SwitchMaps.setScanDlc(false);
        List<Talent> live = (List<Talent>) Reflect.getStatic(Talent.class, "ALL");
        List<String> original = live.stream().map(Talent::id).toList();
        var field = Tables.class.getDeclaredField("REGISTRY"); field.setAccessible(true);
        Map<String, ManagedTable> registry = (Map<String, ManagedTable>) field.get(null);
        registry.remove("debuff");
        OrderGuardConfig config = OrderGuardConfig.defaults(); config.writeReport = false;
        List<Integer> observedSizes = new ArrayList<>();
        switch (scenario) {
            case "deferred-add", "deferred-remove" -> {
                Talent extension = new Talent("review_late", "Review late", Profession.SOLDIER, 3, false, false, 0, Set.of(), "");
                if (scenario.equals("deferred-remove")) live.add(extension);
                ManagedTable tags = registry.get("tags");
                registry.put("tags", new ManagedTable() {
                    boolean triggered;
                    public String id() { return tags.id(); }
                    public boolean rewritable() { return tags.rewritable(); }
                    public String describe() { return tags.describe(); }
                    public List<String> baseline() { return tags.baseline(); }
                    public Snapshot snapshot(boolean caches, List<String> notes) {
                        Snapshot value = tags.snapshot(caches, notes);
                        if (!triggered) {
                            triggered = true;
                            if (scenario.equals("deferred-add")) live.add(extension); else live.remove(extension);
                            observedSizes.add(live.size());
                        }
                        return value;
                    }
                    public void apply(Snapshot before, List<Entry> ordered, List<String> notes) throws Exception { tags.apply(before, ordered, notes); }
                });
            }
            case "audit-profession-unlocked" -> {
                live.add(new Talent("z_review", "Z", Profession.SOLDIER, 3, false, false, 0, Set.of(), ""));
                live.add(new Talent("a_review", "A", Profession.SOLDIER, 3, false, false, 0, Set.of(), ""));
                config.lockCoreSegment = false; config.semanticTalentOrder = false;
                config.tableModes.put("profession", "audit");
            }
            case "off-profession-menu" -> {
                config.dlcOrder = List.of("_OTHER_TALENTS"); config.tableModes.put("profession", "off");
                live.add(new Talent("z_review", "Z", Profession.SOLDIER, 3, false, false, 0, Set.of(), ""));
                live.add(new Talent("a_review", "A", Profession.SOLDIER, 3, false, false, 0, Set.of(), ""));
            }
            case "host-rollback" -> {
                config.lockCoreSegment = false; config.pins.put("profession", List.of("NONE"));
                var disabled = (EnumSet<Profession>) Reflect.getStatic(Profession.class, "DISABLED");
                disabled.clear(); disabled.add(Profession.SOLDIER); disabled.add(Profession.GUARDIAN);
            }
            default -> throw new IllegalArgumentException(scenario);
        }
        List<String> professionsBefore = new ProfessionTable().snapshot(false, new ArrayList<>()).keys();
        List<String> talentsBefore = live.stream().map(Talent::id).toList();
        Reflect.putStatic(OrderGuardMod.class, "config", config);
        try { DlcOrdering.class.getMethod("prepare", OrderGuardConfig.class).invoke(null, config); }
        catch (NoSuchMethodException expected) { }
        OrderGuard.normalize("boundary-review", true);
        Map<String, Object> host = new LinkedHashMap<>();
        if (scenario.equals("host-rollback")) {
            var before = OrderGuard.frozen();
            Map<String, List<String>> beforeDisabled = Map.of("members", ((EnumSet<Profession>) Reflect.getStatic(Profession.class, "DISABLED")).stream().map(Enum::name).sorted().toList());
            String previousFingerprint = OrderGuard.fingerprint();
            ManagedTable tags = registry.get("tags");
            registry.put("tags", new ManagedTable() {
                boolean failed;
                public String id() { return tags.id(); }
                public boolean rewritable() { return tags.rewritable(); }
                public String describe() { return tags.describe(); }
                public List<String> baseline() { return tags.baseline(); }
                public Snapshot snapshot(boolean caches, List<String> notes) { return tags.snapshot(caches, notes); }
                public void apply(Snapshot snap, List<Entry> ordered, List<String> notes) throws Exception {
                    if (!failed) { failed=true; throw new IllegalStateException("review injected write failure"); }
                    tags.apply(snap,ordered,notes);
                }
            });
            LinkedHashMap<String,List<String>> remote = new LinkedHashMap<>();
            for (var entry : before.entrySet()) {
                List<String> values = new ArrayList<>(entry.getValue());
                Collections.reverse(values.subList(entry.getKey().equals("profession") ? 1 : 0,values.size()));
                remote.put(entry.getKey(),values);
            }
            var outcome = OrderGuard.adoptFromHost(LayoutPayload.of(remote,"review",Fingerprint.hash(remote)));
            host.put("failed",outcome.failed);
            host.put("originalFingerprintRetained", previousFingerprint.equals(OrderGuard.fingerprint()));
            host.put("allActualTablesRestored", Tables.all().stream().allMatch(t -> t.snapshot(false,new ArrayList<>()).keys().equals(before.get(t.id()))));
            host.put("enumSetRestored", beforeDisabled.get("members").equals(((EnumSet<Profession>) Reflect.getStatic(Profession.class, "DISABLED")).stream().map(Enum::name).sorted().toList()));
            var exposed = OrderGuard.result("profession"); exposed.status="EXTERNAL"; exposed.notes.add("external mutation");
            host.put("diagnosticIsolated", !OrderGuard.result("profession").status.equals("EXTERNAL") && !OrderGuard.result("profession").notes.contains("external mutation"));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (!host.isEmpty()) result.put("host",host);
        result.put("scenario", scenario);
        result.put("coreCount", original.size()); result.put("triggeredTalentSizes", observedSizes);
        result.put("beforeCount", talentsBefore.size()); result.put("afterCount", live.size());
        result.put("latePresent", live.stream().anyMatch(t -> t.id().equals("review_late")));
        result.put("talentChanged", !talentsBefore.equals(live.stream().map(Talent::id).toList()));
        result.put("professionChanged", !professionsBefore.equals(new ProfessionTable().snapshot(false, new ArrayList<>()).keys()));
        result.put("degraded", OrderGuard.degraded()); result.put("payloadAvailable", OrderGuard.payload() != null);
        result.put("fingerprint", OrderGuard.fingerprint()); result.put("frozen", OrderGuard.frozen());
        Map<String, Object> statuses = new LinkedHashMap<>();
        for (var table : OrderGuard.results()) {
            Map<String, Object> status = new LinkedHashMap<>();
            status.put("status", table.status); status.put("error", table.error); status.put("contentIntact", table.contentIntact);
            statuses.put(table.table, status);
        }
        result.put("tables", statuses);
        if (scenario.equals("deferred-add")) {
            require(live.size() == original.size() + 1 && live.stream().anyMatch(t -> t.id().equals("review_late")), "late addition retained");
            require(!OrderGuard.degraded() && OrderGuard.payload() != null, "addition replanned successfully");
        } else if (scenario.equals("deferred-remove")) {
            require(live.size() == original.size() && live.stream().noneMatch(t -> t.id().equals("review_late")), "late removal retained");
            require(!OrderGuard.degraded() && OrderGuard.payload() != null, "removal replanned successfully");
        } else if (scenario.equals("audit-profession-unlocked")) {
            require(!OrderGuard.degraded() && OrderGuard.payload() != null, "audit does not block canonical tables");
            require(OrderGuard.result("profession").status.equals("AUDIT") && !((Boolean) result.get("professionChanged")), "actual profession stays untouched");
            require((Boolean) result.get("talentChanged"), "canonical talents still sorted");
        } else if (scenario.equals("off-profession-menu")) {
            require(!OrderGuard.degraded() && OrderGuard.result("profession").status.equals("OFF"), "off profession remains supported with menu");
        } else if (scenario.equals("host-rollback")) {
            for (String key : List.of("failed", "originalFingerprintRetained", "allActualTablesRestored", "enumSetRestored", "diagnosticIsolated"))
                require((Boolean) host.get(key), key);
            require(OrderGuard.degraded() && OrderGuard.payload() == null, "failed adoption blocks publication");
        }
        System.out.println("BOUNDARY PASS (" + scenario + ")");
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(result));
        System.out.println("REVIEW RESULT " + new GsonBuilder().create().toJson(result));
    }
    private static void require(boolean value, String name) { if (!value) throw new AssertionError(name); }
}
