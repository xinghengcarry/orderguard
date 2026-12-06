import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.sort.*;
import com.immortaladdon.orderguard.runtime.*;
import com.immortaladdon.orderguard.table.*;
import com.immortaladdon.orderguard.util.Reflect;
import com.tearhpi.immortal.profession.*;
import java.nio.file.*;
import java.util.*;

/** 在核心真实的 Profession/Talent 表上验证关联、暂存和下次加载应用。 */
public final class DlcCatalogHarness {
    private static int checks;
    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Throwable {
        List<String> coreProfession = new ProfessionTable().snapshot(false, new ArrayList<>()).keys();
        List<String> coreTalent = new TalentTable().snapshot(false, new ArrayList<>()).keys();
        check(coreProfession.equals(Baseline.of("profession")), "profession baseline matches actual core");
        check(coreTalent.equals(Baseline.of("talent")), "talent baseline matches actual core");
        var injection = ProfessionHarness.class.getDeclaredMethod("inject", Class.class, String.class);
        injection.setAccessible(true);
        injection.invoke(null, Profession.class, "ALPHA_MENU");
        injection.invoke(null, Profession.class, "ZULU_MENU");
        // 注入前 Talent 已用过枚举；旧 valueOf 缓存要等 ProfessionTable.apply 才修复。
        Profession alpha = Arrays.stream(Profession.values()).filter(value -> value.name().equals("ALPHA_MENU")).findFirst().orElseThrow();
        Profession zulu = Arrays.stream(Profession.values()).filter(value -> value.name().equals("ZULU_MENU")).findFirst().orElseThrow();
        List<Talent> live = (List<Talent>) Reflect.getStatic(Talent.class, "ALL");
        live.add(new Talent("a_zulu", "Zulu 天赋", zulu, 1, false, false, 0, Set.of(), ""));
        live.add(new Talent("z_alpha", "Alpha 天赋", alpha, 1, false, false, 0, Set.of(), ""));
        live.add(new Talent("general_menu", "本体职业的扩展天赋", Profession.SOLDIER, 1, false, false, 0, Set.of(), ""));
        live.add(new Talent("null_theme_menu", "无归属扩展天赋", null, 1, false, false, 0, Set.of(), ""));
        List<DlcGroup> groups = OrderGuard.catalog();
        check(groups.size() == 3, "each extension profession and other talents represented");
        Map<String,DlcGroup> byId = new HashMap<>(); groups.forEach(group -> byId.put(group.id(), group));
        check(byId.get("ALPHA_MENU").talents().equals(List.of("z_alpha")), "association uses actual theme despite crossed ID");
        check(byId.get("ZULU_MENU").talents().equals(List.of("a_zulu")), "other profession association uses identity");
        check(new HashSet<>(byId.get("_OTHER_TALENTS").talents()).equals(Set.of("general_menu", "null_theme_menu")), "general and null-theme extensions retained");
        check(groups.stream().flatMap(group -> group.talents().stream()).distinct().count() == 4, "every expansion talent appears once");
        check(groups.stream().flatMap(group -> group.talents().stream()).noneMatch(coreTalent::contains), "all core talents excluded from menu");
        Path file = Path.of("build/audit-checks/config/menu-order.json");
        OrderGuardConfig original = OrderGuardConfig.defaults();
        original.watchdogTicks = 123; original.pins.put("tags", List.of("untouched")); original.saveChecked(file);
        var snapshots = OrderGuard.sortSnapshots();
        String activeBefore = OrderGuardMod.config().toJson().toString();
        OrderGuardConfig pending = DlcOrdering.save(file, DlcOrder.ordered(groups, List.of("ZULU_MENU", "ALPHA_MENU")), List.of("ABSENT_MENU"), false);
        check(OrderGuard.sortSnapshots().get("profession").keys().equals(snapshots.get("profession").keys())
                && OrderGuard.sortSnapshots().get("talent").keys().equals(snapshots.get("talent").keys()), "save never mutates active tables");
        check(OrderGuardMod.config().toJson().toString().equals(activeBefore), "save never mutates active config");
        check(pending.watchdogTicks == 123 && pending.pinsOf("tags").equals(List.of("untouched")), "save preserves unrelated config");
        check(pending.dlcOrder.contains("ABSENT_MENU"), "absent DLC setting survives disk save");
        String savedText = Files.readString(file);
        List<String> absent = java.util.stream.IntStream.range(0, 512).mapToObj(i -> "ABSENT_" + i).toList();
        try { DlcOrdering.save(file, groups, absent, false); throw new AssertionError("oversized merged preference saved"); }
        catch (IllegalArgumentException expected) { check(Files.readString(file).equals(savedText), "oversized merged preference preserves valid settings"); }
        OrderGuardConfig next = OrderGuardConfig.read(file);
        String savedConfig = next.toJson().toString();
        LayoutOrdering.Rules rules = rules(next);
        check(rules.pinsOf("profession").equals(List.of("ZULU_MENU", "ALPHA_MENU")), "restart expands saved order");
        check(rules.pinsOf("talent").equals(List.of("a_zulu", "z_alpha", "general_menu", "null_theme_menu")), "all talents follow profession order");
        for (String id : List.of("profession", "talent")) {
            ManagedTable table = Tables.byId(id);
            Snapshot snapshot = table.snapshot(true, new ArrayList<>());
            Plan plan = rules.plan(id, snapshot, table.baseline());
            table.apply(snapshot, plan.ordered, new ArrayList<>());
            Snapshot after = table.snapshot(false, new ArrayList<>());
            check(after.keys().equals(plan.keys) && Fingerprint.contentHash(snapshot.entries).equals(Fingerprint.contentHash(after.entries)), id + " actual table applies without changing contents");
        }
        check(Profession.byId(coreProfession.size()) == zulu && Profession.byId(coreProfession.size() + 1) == alpha, "actual profession numeric indices follow the selected core prefix");
        check(Talent.byIndex(coreTalent.size()).id().equals("a_zulu") && Talent.byId("a_zulu").index() == coreTalent.size(), "actual talent numeric indices changed");
        check(new TalentTable().snapshot(false, new ArrayList<>()).keys().subList(0, coreTalent.size()).equals(coreTalent), "core talent positions stay fixed");
        check(rules(next).equals(rules), "repeated rule resolution is deterministic");
        check(next.toJson().toString().equals(savedConfig), "resolved rules never overwrite saved preferences");
        rejects(() -> rules.pins().clear(), "resolved rules map immutable");
        rejects(() -> rules.pinsOf("talent").clear(), "resolved pins immutable");
        OrderGuardConfig reset = DlcOrdering.save(file, List.of(), List.of(), true);
        check(reset.dlcOrder.isEmpty() && reset.pinsOf("profession").isEmpty() && reset.pinsOf("talent").isEmpty(), "reset clears order and only controlled pins");
        check(reset.pinsOf("tags").equals(List.of("untouched")), "reset preserves other table preferences");
        var talentSnapshot = new TalentTable().snapshot(false, new ArrayList<>());
        Plan defaultPlan = LayoutPlanner.plan(talentSnapshot, coreTalent, List.of(), true);
        check(defaultPlan.keys.subList(coreTalent.size(), defaultPlan.keys.size()).equals(List.of("a_zulu", "general_menu", "null_theme_menu", "z_alpha")), "default preview and application use original flat canonical order");
        // 实际入口回归：同品质、相反字典序的两个职业，不能只测试 pins 规划器。
        var registryField = Tables.class.getDeclaredField("REGISTRY"); registryField.setAccessible(true);
        ((Map<String, ManagedTable>) registryField.get(null)).remove("debuff"); // 离线 JVM 不初始化药水注册表。
        live.add(new Talent("zz_alpha_team", "Alpha team", alpha, 5, false, true, 0, Set.of(), ""));
        live.add(new Talent("aa_alpha_rare", "Alpha rare", alpha, 4, false, false, 0, Set.of(), ""));
        groups = OrderGuard.catalog();
        List<DlcGroup> edited = DlcOrder.ordered(groups, List.of("ALPHA_MENU", "ZULU_MENU"));
        for (boolean semantic : List.of(true, false)) {
            OrderGuardConfig source = original.copy(); source.semanticTalentOrder = semantic; source.writeReport = false;
            for (boolean resetting : List.of(false, true)) {
                OrderGuardConfig preview = DlcOrdering.pending(source, edited, List.of("ABSENT_MENU"), resetting);
                LayoutOrdering.Rules previewRules = rules(preview);
                Map<String, List<String>> expected = new HashMap<>();
                for (String id : List.of("profession", "talent")) {
                    ManagedTable table = Tables.byId(id);
                    expected.put(id, previewRules.plan(id, table.snapshot(false, new ArrayList<>()), table.baseline()).keys);
                }
                source.saveChecked(file);
                OrderGuardConfig applied = DlcOrdering.save(file, edited, List.of("ABSENT_MENU"), resetting);
                String activeConfig = applied.toJson().toString();
                check(Reflect.putStatic(OrderGuardMod.class, "config", applied), "isolated config replaced");
                OrderGuard.normalize("menu-regression", true);
                check(!OrderGuard.degraded(), "real normalization healthy");
                check(applied.toJson().toString().equals(activeConfig), "normalization cannot mutate activity config");
                for (String id : List.of("profession", "talent")) check(OrderGuard.result(id).after.equals(expected.get(id)), "preview equals normalize " + id + "/" + semantic + "/" + resetting);
                List<String> actual = OrderGuard.result("talent").after;
                if (!resetting) {
                    check(actual.indexOf("z_alpha") < actual.indexOf("a_zulu"), "explicit group order precedes lexical/semantic sorting");
                    if (semantic) check(actual.indexOf("zz_alpha_team") < actual.indexOf("z_alpha") && actual.indexOf("z_alpha") < actual.indexOf("aa_alpha_rare"), "team then rarity sorted within group: " + actual);
                    else check(actual.indexOf("aa_alpha_rare") < actual.indexOf("z_alpha"), "disabled semantic uses lexical group order");
                } else if (semantic) {
                    check(actual.indexOf("zz_alpha_team") < actual.indexOf("a_zulu") && actual.indexOf("a_zulu") < actual.indexOf("z_alpha"), "reset preserves legacy global semantic order");
                }
                check(actual.subList(0, coreTalent.size()).equals(coreTalent), "normalization preserves core indices");
            }
        }
        OrderGuardConfig custom = OrderGuardConfig.defaults(); custom.writeReport = false; custom.semanticTalentOrder = false;
        custom.pins.put("talent", List.of("null_theme_menu", "z_alpha"));
        Reflect.putStatic(OrderGuardMod.class, "config", custom);
        OrderGuard.normalize("custom-pins", true);
        check(OrderGuard.result("talent").after.subList(coreTalent.size(), coreTalent.size() + 2)
                .equals(List.of("null_theme_menu", "z_alpha")), "no menu plus semantic disabled honors custom pins");
        custom.lockCoreSegment = false;
        Map<String, List<String>> beforeInvalid = currentKeys();
        Map<String, String> contentBeforeInvalid = currentContents();
        ManagedTable tags = Tables.byId("tags");
        List<String> expectedIndependentTags = LayoutOrdering.resolve(custom.sortOptions(), OrderGuard.sortSnapshots(),
                Map.of("profession", Baseline.of("profession"), "talent", Baseline.of("talent")))
                .plan("tags", tags.snapshot(false, new ArrayList<>()), tags.baseline()).keys;
        var invalid = Normalization.run(Tables.all(), custom, true);
        check(invalid.failed() && invalid.tables().get("profession").error.contains("NONE"), "unlocked sorting cannot displace the core byId(0) sentinel");
        Map<String, List<String>> afterInvalid = currentKeys();
        check(afterInvalid.get("profession").equals(beforeInvalid.get("profession")) && afterInvalid.get("talent").equals(beforeInvalid.get("talent")),
                "invalid profession sentinel plan leaves the joint profession/talent transaction unchanged");
        check(currentKeys().get("tags").equals(expectedIndependentTags), "independent valid tags transaction still completes");
        check(currentContents().equals(contentBeforeInvalid), "all real tables retain exactly the original content despite partial group completion");
        beforeInvalid = currentKeys();
        var remote = new LinkedHashMap<>(beforeInvalid);
        var wrongOrder = new ArrayList<>(remote.get("profession")); Collections.reverse(wrongOrder); remote.put("profession", wrongOrder);
        var rejected = HostAlignment.run(Tables.all(), custom, remote);
        check(rejected.failed() && rejected.preflightFailed(), "host sentinel mismatch rejected before writing");
        check(currentKeys().equals(beforeInvalid), "host sentinel rejection leaves every table unchanged");
        ManagedTable professions = Tables.byId("profession");
        Snapshot originalProfessions = professions.snapshot(true, new ArrayList<>());
        var invalidEntries = new ArrayList<>(originalProfessions.entries); Collections.reverse(invalidEntries);
        try {
            professions.apply(originalProfessions, invalidEntries, new ArrayList<>());
            throw new AssertionError("direct apply accepted invalid sentinel");
        } catch (IllegalStateException expected) {
            check(currentKeys().equals(beforeInvalid), "direct table writer also rejects invalid sentinel without mutation");
        }
        custom.lockCoreSegment = true;
        Talent victim = live.get(1); int oldIndex = victim.index(); live.add(1, null);
        check(victim.index() == oldIndex + 1 && OrderGuard.drifted() && OrderGuard.payload() == null, "real Talent null hole blocks stale payload");
        live.remove(1);
        OrderGuard.normalize("recovered", true);
        check(!OrderGuard.drifted() && OrderGuard.payload() != null, "real Talent table can recover and publish");
        System.out.println("DLC CATALOG PASS (" + checks + " checks)");
    }
    private static LayoutOrdering.Rules rules(OrderGuardConfig config) {
        return LayoutOrdering.resolve(config.sortOptions(), OrderGuard.sortSnapshots(), Map.of("profession", Baseline.of("profession"), "talent", Baseline.of("talent")));
    }
    private static Map<String, List<String>> currentKeys() {
        Map<String, List<String>> keys = new LinkedHashMap<>();
        for (ManagedTable table : Tables.all()) keys.put(table.id(), table.snapshot(false, new ArrayList<>()).keys());
        return keys;
    }
    private static Map<String, String> currentContents() {
        Map<String, String> hashes = new LinkedHashMap<>();
        for (ManagedTable table : Tables.all()) hashes.put(table.id(), Fingerprint.contentHash(table.snapshot(false, new ArrayList<>()).entries));
        return hashes;
    }
    private static void rejects(Runnable action, String name) {
        try { action.run(); } catch (UnsupportedOperationException expected) { check(true, name); return; }
        throw new AssertionError(name);
    }
    private static void check(boolean ok, String name) { checks++; if (!ok) throw new AssertionError(name); }
}
