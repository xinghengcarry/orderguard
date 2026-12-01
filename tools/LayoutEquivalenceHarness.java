import com.google.gson.GsonBuilder;
import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.sort.DlcOrdering;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import java.nio.file.*;
import java.util.*;

/** 用同一组真实核心表输入分别运行旧、新构建，输出布局与指纹供逐项比较。 */
public final class LayoutEquivalenceHarness {
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Throwable {
        new TalentTable().snapshot(false, new ArrayList<>());
        var injection = ProfessionHarness.class.getDeclaredMethod("inject", Class.class, String.class);
        injection.setAccessible(true);
        injection.invoke(null, Profession.class, "ZULU_COMPARE");
        injection.invoke(null, Profession.class, "ALPHA_COMPARE");
        Profession alpha = Arrays.stream(Profession.values()).filter(p -> p.name().equals("ALPHA_COMPARE")).findFirst().orElseThrow();
        Profession zulu = Arrays.stream(Profession.values()).filter(p -> p.name().equals("ZULU_COMPARE")).findFirst().orElseThrow();
        List<Talent> talents = (List<Talent>) Reflect.getStatic(Talent.class, "ALL");
        talents.add(new Talent("z_alpha", "Alpha", alpha, 1, false, false, 0, Set.of(), ""));
        talents.add(new Talent("a_zulu", "Zulu", zulu, 1, false, false, 0, Set.of(), ""));
        talents.add(new Talent("zz_alpha_team", "Team", alpha, 5, false, true, 0, Set.of(), ""));
        talents.add(new Talent("aa_alpha_rare", "Rare", alpha, 4, false, false, 0, Set.of(), ""));
        talents.add(new Talent("general", "General", Profession.SOLDIER, 3, false, false, 0, Set.of(), ""));
        talents.add(new Talent("no_theme", "Other", null, 2, false, false, 0, Set.of(), ""));
        var registry = Tables.class.getDeclaredField("REGISTRY"); registry.setAccessible(true);
        ((Map<String, ManagedTable>) registry.get(null)).remove("debuff");
        java.lang.reflect.Method prepare = null;
        try { prepare = DlcOrdering.class.getMethod("prepare", OrderGuardConfig.class); }
        catch (NoSuchMethodException expected) { /* 0.3.17 将规则解析收进服务。 */ }
        Map<String, Object> output = new LinkedHashMap<>();
        for (boolean semantic : List.of(true, false)) {
            for (String scenario : List.of("default", "pins", "menu-alpha", "menu-zulu", "unlocked", "audit", "off", "disabled")) {
                OrderGuardConfig config = OrderGuardConfig.defaults(); config.writeReport = false;
                config.semanticTalentOrder = semantic;
                config.scanDlcSwitchMaps = false;
                if (scenario.equals("pins")) {
                    config.pins.put("profession", List.of("ZULU_COMPARE", "ALPHA_COMPARE"));
                    config.pins.put("talent", List.of("no_theme", "z_alpha"));
                }
                if (scenario.startsWith("menu-")) {
                    config.dlcOrder = scenario.equals("menu-alpha") ? List.of("ALPHA_COMPARE", "ZULU_COMPARE") : List.of("ZULU_COMPARE", "ALPHA_COMPARE");
                    config.lockCoreSegment = false; // 菜单偏好仍须强制固定核心段。
                }
                if (scenario.equals("unlocked")) {
                    config.lockCoreSegment = false;
                    config.pins.put("profession", List.of("NONE")); // 核心 byId(0) 的固定哨兵。
                }
                if (scenario.equals("audit")) config.reorder = false;
                if (scenario.equals("off")) config.tableModes.put("talent", "off");
                if (scenario.equals("disabled")) config.enabled = false;
                Reflect.putStatic(OrderGuardMod.class, "config", config);
                if (prepare != null) prepare.invoke(null, config);
                OrderGuard.normalize("equivalence", true);
                if (OrderGuard.degraded()) throw new AssertionError(scenario + " failed: " + OrderGuard.results().stream().map(r -> r.summary()).toList());
                Map<String, Object> state = new LinkedHashMap<>();
                state.put("fingerprint", OrderGuard.fingerprint()); state.put("frozen", OrderGuard.frozen());
                Map<String, List<String>> actual = new LinkedHashMap<>();
                for (ManagedTable table : Tables.all()) actual.put(table.id(), table.snapshot(false, new ArrayList<>()).keys());
                state.put("actual", actual); output.put(scenario + "/semantic=" + semantic, state);
            }
        }
        Files.writeString(Path.of(args[0]), new GsonBuilder().setPrettyPrinting().create().toJson(output));
        System.out.println("LAYOUT EQUIVALENCE SNAPSHOTS (" + output.size() + " scenarios)");
    }
}
