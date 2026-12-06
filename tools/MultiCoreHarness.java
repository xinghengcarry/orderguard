import com.google.gson.*;
import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.core.CoreProfiles;
import com.immortaladdon.orderguard.layout.Fingerprint;
import com.immortaladdon.orderguard.net.LayoutPayload;
import com.immortaladdon.orderguard.report.OrderReport;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import net.minecraftforge.fml.loading.FMLPaths;
import java.nio.file.*;
import java.util.*;

/** 真实三张可写核心表 + 合成 DLC 条目。Debuff 的游戏注册表初始化不在离线测试范围。 */
public final class MultiCoreHarness {
    private static int checks;
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Throwable {
        String expected = args[0], scenario = args[1];
        Path output = Path.of(args[2]);
        FMLPaths.loadAbsolutePaths(output);
        Files.createDirectories(output.resolve("config"));
        OrderGuardConfig config = OrderGuardConfig.defaults();
        config.writeReport = true; config.scanDlcSwitchMaps = false;
        Reflect.putStatic(OrderGuardMod.class, "config", config);
        SwitchMaps.setScanDlc(false);
        var registryField = Tables.class.getDeclaredField("REGISTRY"); registryField.setAccessible(true);
        Map<String, ManagedTable> registry = (Map<String, ManagedTable>) registryField.get(null);
        check(!registry.get("debuff").rewritable(), "debuff remains audit-only");
        registry.remove("debuff");
        List<Talent> talents = (List<Talent>) Reflect.getStatic(Talent.class, "ALL");
        Map<String, List<String>> original = actual();
        if (scenario.equals("unknown") || scenario.equals("noforge")) {
            if (scenario.equals("noforge")) {
                var singleton = net.minecraftforge.fml.ModList.class.getDeclaredField("INSTANCE");
                singleton.setAccessible(true); singleton.set(null, null);
            }
            Files.writeString(OrderReport.lastPath(), "preserved previous successful layout");
            OrderGuard.normalize("serverStart", true);
            check(OrderGuard.degraded() && OrderGuard.payload() == null && OrderGuard.frozen().isEmpty(), "unknown core publishes no layout");
            check(original.equals(actual()), "unknown core writes no table");
            check(Files.readString(OrderReport.lastPath()).equals("preserved previous successful layout"), "failed recognition preserves last successful report");
            var report = JsonParser.parseString(Files.readString(OrderReport.reportPath())).getAsJsonObject();
            check(report.get("coreProfile").getAsString().equals("unknown") && report.has("coreProfileError"), "failure diagnostics written");
            if (scenario.equals("unknown")) check(report.getAsJsonObject("coreClassSha256").size() == 4, "unknown fingerprints retained");
            var remote = new LinkedHashMap<>(original);
            var adopted = OrderGuard.adoptFromHost(LayoutPayload.of(remote, "known-host", Fingerprint.hash(remote)));
            check(adopted.failed && original.equals(actual()) && OrderGuard.payload() == null, "unknown core rejects host without writes");
            report = JsonParser.parseString(Files.readString(OrderReport.reportPath())).getAsJsonObject();
            check(report.has("hostAdopt") && report.has("coreProfileError"), "host failure report survives recognition failure");
            finish(expected, scenario); return;
        }
        Baseline.load();
        check(Baseline.profileId().equals("native-registration"), "actual Forge source selects native registration order without hash admission");
        check(Baseline.signatures().size() == 4 && Baseline.error() == null, "complete raw signatures retained");
        for (String id : original.keySet()) check(original.get(id).equals(Baseline.of(id)), "original runtime table matches entire baseline: " + id);
        Map<String, String> hashes = new LinkedHashMap<>(Baseline.signatures());
        for (String key : CoreProfiles.CLASSES) {
            String saved = hashes.put(key, "0".repeat(64));
            try { CoreProfiles.select(hashes); throw new AssertionError("unknown class accepted: " + key); }
            catch (IllegalStateException expectedFailure) { checks++; }
            hashes.put(key, saved);
        }
        hashes.remove(CoreProfiles.CLASSES.get(0));
        try { CoreProfiles.select(hashes); throw new AssertionError("incomplete signatures accepted"); }
        catch (IllegalStateException expectedFailure) { checks++; }
        if (scenario.equals("missing")) {
            String removed = talents.remove(0).id();
            var before = actual();
            OrderGuard.normalize("serverStart", true);
            check(OrderGuard.degraded() && OrderGuard.payload() == null, "missing real core talent still rejected");
            check(before.equals(actual()), "missing core fails before all writes");
            check(OrderGuard.result("talent").error.contains(removed), "missing identity reported");
            finish(expected, scenario); return;
        }
        var inject = ProfessionHarness.class.getDeclaredMethod("inject", Class.class, String.class); inject.setAccessible(true);
        inject.invoke(null, Profession.class, "ZULU_MULTI"); inject.invoke(null, Profession.class, "ALPHA_MULTI");
        Profession alpha = Arrays.stream(Profession.values()).filter(p -> p.name().equals("ALPHA_MULTI")).findFirst().orElseThrow();
        Profession zulu = Arrays.stream(Profession.values()).filter(p -> p.name().equals("ZULU_MULTI")).findFirst().orElseThrow();
        Talent a = new Talent("multi_alpha", "Alpha", alpha, 3, false, false, 0, Set.of(), "");
        Talent z = new Talent("multi_zulu", "Zulu", zulu, 3, false, false, 0, Set.of(), "");
        talents.add(z); talents.add(a);
        List<String> tags = new ArrayList<>((List<String>) Reflect.getStatic(TalentRoller.class, "TAGS"));
        tags.add("ZULU_TAG"); tags.add("ALPHA_TAG"); Reflect.putStatic(TalentRoller.class, "TAGS", tags);
        String stable = null;
        Map<String, Talent> identities = new LinkedHashMap<>(); for (Talent talent : talents) identities.put(talent.id(), talent);
        for (int seed = 0; seed < 12; seed++) {
            Collections.shuffle(talents, new Random(seed));
            OrderGuard.normalize("matrix-" + seed, true);
            check(!OrderGuard.degraded() && OrderGuard.payload() != null, "normalization succeeds " + seed);
            if (stable == null) stable = OrderGuard.fingerprint();
            check(stable.equals(OrderGuard.fingerprint()), "injection ordering does not change fingerprint " + seed);
            for (String id : original.keySet()) check(OrderGuard.frozen().get(id).subList(0, Baseline.of(id).size()).equals(Baseline.of(id)), "full core prefix retained " + id);
            check(talents.stream().allMatch(t -> identities.get(t.id()) == t), "talent identities retained");
        }
        for (int i = 0; i < talents.size(); i++) check(Talent.byIndex(i) == talents.get(i) && talents.get(i).index() == i, "talent index round trip " + i);
        for (int i = 0; i < Profession.values().length; i++) check(Profession.byId(i) == Profession.values()[i] && Profession.values()[i].ordinal() == i, "profession ordinal round trip " + i);
        var canonical = OrderGuard.frozen();
        LinkedHashMap<String, List<String>> remote = new LinkedHashMap<>();
        canonical.forEach((id, keys) -> {
            var changed = new ArrayList<>(keys); Collections.reverse(changed.subList(Baseline.of(id).size(), changed.size())); remote.put(id, changed);
        });
        LayoutPayload payload = LayoutPayload.of(remote, "same-core-host", Fingerprint.hash(remote));
        // 最终发布 JAR 为 SRG 字节码；实际编解码另由 FrameworkHarness 校验。
        var outcome = OrderGuard.adoptFromHost(payload);
        check(outcome.aligned && !outcome.failed && actual().equals(remote), "host ordering adopted before world entry");
        var beforeMismatch = actual();
        var wrong = new LinkedHashMap<String, List<String>>(remote);
        var wrongTalents = new ArrayList<>(wrong.get("talent")); Collections.swap(wrongTalents, 0, 1); wrong.put("talent", wrongTalents);
        outcome = OrderGuard.adoptFromHost(LayoutPayload.of(wrong, "incompatible-core", Fingerprint.hash(wrong)));
        check(outcome.failed && beforeMismatch.equals(actual()), "wrong core prefix rejected without writes");
        OrderGuard.normalize("serverStart", true);
        check(OrderGuard.frozen().equals(canonical), "local layout restored after host");
        var report = JsonParser.parseString(Files.readString(OrderReport.reportPath())).getAsJsonObject();
        check(report.get("coreProfile").getAsString().equals("native-registration") && report.getAsJsonObject("coreClassSha256").size() == 4, "profile diagnosis in report");
        finish(expected, scenario);
    }
    private static Map<String, List<String>> actual() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        for (var table : Tables.all()) map.put(table.id(), table.snapshot(false, new ArrayList<>()).keys());
        return map;
    }
    private static void check(boolean ok, String message) { checks++; if (!ok) throw new AssertionError(message); }
    private static void finish(String profile, String scenario) { System.out.println("MULTICORE PASS " + profile + "/" + scenario + " (" + checks + " checks)"); }
}
