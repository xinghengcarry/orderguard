"""Fail-fast checks with JDK 17/21; no game launch and no output pipelines."""
from pathlib import Path
import argparse
import json
import hashlib
import os
import sys
import subprocess
import zipfile

FIXTURES = None
SELECTED = set()
CORE_FIXTURE = None
FIXTURE_LAUNCHER = None
FORGE_FIXTURE_CP = None
TEST_NAMES = ["ReorderSelfTest", "ReflectSelfTest", "DlcOrderSelfTest", "ContentSelfTest", "ProfessionHarness",
              "ConfigHarness", "DlcCatalogHarness", "ArchitectureHarness", "StabilityHarness", "BoundaryHarness", "NonInterferenceHarness", "ContentHarness", "NewDlcHarness", "AddedDlcHarness",
              "MixinTargetCheck", "CompatibilityHarness", "MechanismHarness", "MixinCoverageHarness",
              "MachinaEventHarness", "FrameworkHarness", "ForgeApiCheck", "ClientRestoreHarness", "CardActionHarness"]
NONINTERFERENCE_CASES = ["scan-no-init", "switch-lifecycle", "local-rollback", "foreign-add", "foreign-replace", "foreign-container", "foreign-cache",
                         "raw-rollback", "no-op", "startup-observe", "drift-report", "baseline-retry"]

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
SOURCE = PROJECT / "src/main/java/com/immortaladdon/orderguard"

def run(executable, args):
    env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")
    if executable.name == "java.exe":
        needs_forge_fixture = any(str(arg) in {"ConfigHarness", "DlcCatalogHarness", "ContentHarness", "NewDlcHarness", "AddedDlcHarness", "MixinTargetCheck", "CompatibilityHarness", "MechanismHarness", "MixinCoverageHarness", "BoundaryHarness", "NonInterferenceHarness", "LayoutEquivalenceHarness", "MultiCoreHarness"} for arg in args)
        if CORE_FIXTURE and FIXTURE_LAUNCHER and FORGE_FIXTURE_CP and needs_forge_fixture:
            args = list(args)
            cp_index = args.index("-cp") + 1
            args[cp_index] = os.pathsep.join([str(FIXTURE_LAUNCHER), str(FORGE_FIXTURE_CP), str(args[cp_index])])
            args.insert(cp_index + 1, "ForgeFixtureLauncher")
            args = ["-Dorderguard.coreFixture=" + str(CORE_FIXTURE), *args]
        if FIXTURES: args = ["-Dorderguard.fixtures=" + str(FIXTURES), *args]
        # JDK 17 的 launcher 在应用 file.encoding 前解析 @file，中文路径须走 Windows Unicode 参数。
        subprocess.run([str(executable), *map(str, args)], cwd=PROJECT, env=env, check=True)
        return
    argfile = PROJECT / "build/audit-checks" / ("java-args-"+str(os.getpid())+".txt")
    argfile.parent.mkdir(parents=True, exist_ok=True)
    argfile.write_text("\n".join('"' + str(arg).replace("\\", "/").replace('"', '\\"') + '"' for arg in args), encoding="utf-8")
    subprocess.run([str(executable), "@" + str(argfile)], cwd=PROJECT, env=env, check=True)

def optional_jar(entry):
    paths = sorted((GAME / "mods").glob("*.jar"))
    if FIXTURES:
        paths += sorted(p for p in FIXTURES.iterdir() if p.name.endswith((".jar", ".jar.disabled")))
    for path in paths:
        with zipfile.ZipFile(path) as jar:
            if entry in jar.namelist(): return path
    return None

def wanted(test):
    return not SELECTED or test in SELECTED


def named_release_fixture(release, java_home, gradle_home, mapped, core, jars, out):
    """Release bytecode uses SRG method names; offline mapped Minecraft requires a reverse-mapped fixture."""
    mappings = PROJECT / "build/reobfJar/mappings.tsrg"
    if not mappings.is_file(): raise FileNotFoundError(mappings)
    source_hash = hashlib.sha256(release.read_bytes()).hexdigest()
    mapping_hash = hashlib.sha256(mappings.read_bytes()).hexdigest()
    fixture_dir = out / "release-fixtures"; fixture_dir.mkdir(exist_ok=True)
    target = fixture_dir / (source_hash[:16] + "-" + mapping_hash[:8] + ".jar")
    provenance = target.with_suffix(".json")
    if not target.exists() or not provenance.exists():
        remapper = gradle_home / "caches/forge_gradle/maven_downloader/net/minecraftforge/ForgeAutoRenamingTool/1.0.2/ForgeAutoRenamingTool-1.0.2-all.jar"
        srg = gradle_home / "caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28/forge-1.20.1-47.4.28-srg.jar"
        params = [java_home / "bin/java.exe", "-jar", remapper, "--input", release, "--output", target,
                  "--names", mappings, "--reverse", "--threads", "1", "--lib", core, "--lib", srg]
        for path in jars: params.extend(["--lib", path])
        with target.with_suffix(".log").open("w",encoding="utf-8") as stream:
            subprocess.run(list(map(str,params)),cwd=PROJECT,env=dict(os.environ,JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"),
                           stdout=stream,stderr=subprocess.STDOUT,check=True)
        provenance.write_text(json.dumps(dict(release=str(release),releaseSha256=source_hash,mappingsSha256=mapping_hash,
                                             fixtureSha256=hashlib.sha256(target.read_bytes()).hexdigest()),indent=2),encoding="utf-8")
    print("RELEASE FIXTURE", source_hash, "(reverse-mapped for offline Minecraft names)", flush=True)
    return target


def run_machina_events(java_home, cp, out):
    # 真实框架接口触发 JDK Proxy 初始化参数类；仅该离线事件组用玩家身份替身，
    # 避免初始化游戏注册表。既不替换框架接口，也不把替身打包到发布 JAR。
    event_out = out / "machina-events"; event_out.mkdir(exist_ok=True)
    player_stub = out / "event-stubs/net/minecraft/server/level/ServerPlayer.java"
    player_stub.parent.mkdir(parents=True, exist_ok=True)
    player_stub.write_text("package net.minecraft.server.level; public final class ServerPlayer {}", encoding="utf-8")
    run(java_home / "bin/javac.exe", ["-encoding", "UTF-8", "-proc:none", "-d", event_out, player_stub])
    framework = optional_jar("com/immortaldlc/core/DlcEvents.class")
    if framework is None:
        print("SKIP MachinaEventHarness: optional framework fixture is not installed", flush=True)
        return
    event_cp = os.pathsep.join([str(event_out), cp, str(framework)])
    run(java_home / "bin/javac.exe", ["-encoding", "UTF-8", "-proc:none", "-cp", event_cp, "-d", event_out, PROJECT / "tools/MachinaEventHarness.java"])
    run(java_home / "bin/java.exe", ["-cp", event_cp, "com.immortaldlc.machina.MachinaEventHarness"])

def main():
    global FIXTURES, SELECTED, CORE_FIXTURE, FIXTURE_LAUNCHER, FORGE_FIXTURE_CP
    parser = argparse.ArgumentParser()
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", "D:/gradle-home")))
    parser.add_argument("--output-dir",type=Path,default=PROJECT / "build/audit-checks",help="isolated harness outputs for another runtime")
    parser.add_argument("--framework-only", action="store_true", help="rerun framework/API stages after earlier groups have passed")
    parser.add_argument("--fixtures", type=Path, help="optional offline JAR fixture directory; never installed")
    parser.add_argument("--core", type=Path, default=GAME / "mods/immortal-公测V1.3-hotfix1.jar", help="single raw core fixture; never select by mod directory order")
    parser.add_argument("--release", type=Path, help="run real-core harnesses against the final release JAR instead of build classes")
    parser.add_argument("--compare-baseline", type=Path, help="also compare actual layouts/fingerprints against a previous release JAR")
    parser.add_argument("--tests", nargs="+", choices=TEST_NAMES, help="run only named harnesses after earlier checks; reports selected scope")
    parser.add_argument("--noninterference-cases",nargs="+",choices=NONINTERFERENCE_CASES,
                        help="rerun only changed noninterference scenarios")
    args = parser.parse_args()
    FIXTURES = args.fixtures.resolve() if args.fixtures else None
    if FIXTURES and not FIXTURES.is_dir(): raise FileNotFoundError(FIXTURES)
    SELECTED = set(args.tests or [])
    if args.framework_only:
        if args.compare_baseline: parser.error("--compare-baseline requires the real-core stages")
        if SELECTED - {"FrameworkHarness", "ForgeApiCheck"}: parser.error("--framework-only only runs FrameworkHarness/ForgeApiCheck")
        SELECTED = SELECTED or {"FrameworkHarness", "ForgeApiCheck"}
    java = args.java_home / "bin/java.exe"
    javac = args.java_home / "bin/javac.exe"
    libraries = GAME.parents[1] / "libraries"
    version = json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
    jars = []
    for library in version["libraries"]:
        artifact = library.get("downloads", {}).get("artifact", {}).get("path")
        if artifact:
            path = libraries / artifact
            if path.exists(): jars.append(path)
    core = args.core.resolve()
    if not core.is_file(): raise FileNotFoundError(core)
    print("CORE FIXTURE", core, "SHA-256", hashlib.sha256(core.read_bytes()).hexdigest(), flush=True)
    CORE_FIXTURE = core
    mapped = args.gradle_home / "caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar"
    if not mapped.exists(): raise FileNotFoundError("先运行 gradlew build --offline：" + str(mapped))
    out = args.output_dir.resolve()
    out.mkdir(parents=True,exist_ok=True)
    prepare = out / "prepare"; prepare.mkdir(parents=True, exist_ok=True)
    prepare_cp = os.pathsep.join(map(str, [prepare, *jars]))
    run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", prepare_cp, "-d", prepare, PROJECT / "tools/PrepareCore.java"])
    prepared_core = out / "core-at.jar"
    run(java, ["-cp", prepare_cp, "PrepareCore", core, prepared_core, PROJECT / "src/main/resources/META-INF/accesstransformer.cfg"])
    core = prepared_core
    fixture_classes = out / "forge-fixture"; fixture_classes.mkdir(exist_ok=True)
    forge_loader = GAME.parents[1] / "libraries/net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar"
    forge_spi = GAME.parents[1] / "libraries/net/minecraftforge/forgespi/7.0.1/forgespi-7.0.1.jar"
    FORGE_FIXTURE_CP = os.pathsep.join(map(str, [forge_loader, forge_spi]))
    fixture_cp = os.pathsep.join(map(str, [fixture_classes, forge_loader, forge_spi, mapped, *jars]))
    run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", fixture_cp, "-d", fixture_classes, PROJECT / "tools/ForgeFixtureLauncher.java"])
    FIXTURE_LAUNCHER = fixture_classes
    if not args.framework_only:
        pure = out / "pure"; pure.mkdir(parents=True, exist_ok=True)
        layout = list((SOURCE / "layout").glob("*.java"))
        sorting = [SOURCE / "sort" / name for name in ["DlcGroup.java", "DlcOrder.java", "SortMenuLayout.java"]]
        content = [SOURCE / "content" / name for name in ["ContentState.java", "ContentCategory.java", "ContentOwners.java", "ContentPools.java"]]
        run(javac, ["-encoding", "UTF-8", "-d", pure, *layout, *sorting, *content, SOURCE / "util/Reflect.java",
                    PROJECT / "tools/ReorderSelfTest.java", PROJECT / "tools/ReflectSelfTest.java", PROJECT / "tools/DlcOrderSelfTest.java", PROJECT / "tools/ContentSelfTest.java"])
        for test in ["ReorderSelfTest", "ReflectSelfTest", "DlcOrderSelfTest", "ContentSelfTest"]:
            if wanted(test): run(java, ["-cp", pure, test])
        main_classes = named_release_fixture(args.release.resolve(),args.java_home,args.gradle_home,mapped,core,jars,out) \
            if args.release else PROJECT / "build/classes/java/main"
        if wanted("ClientRestoreHarness"):
            client_args = [sys.executable, str(PROJECT / "tools/run_client_restore_checks.py"), "--java-home", str(args.java_home)]
            if args.release: client_args.extend(["--release-fixture", str(main_classes)])
            subprocess.run(client_args, cwd=PROJECT, check=True)
        if wanted("CardActionHarness"):
            card_args = [sys.executable, str(PROJECT / "tools/run_card_action_checks.py"), "--java-home", str(args.java_home)]
            if args.release: card_args.extend(["--release", str(args.release.resolve())])
            subprocess.run(card_args, cwd=PROJECT, check=True)
        enum = out / "enum"; enum.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [enum, main_classes, core, mapped, *jars]))
        run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", enum, PROJECT / "tools/ProfessionHarness.java"])
        if wanted("ProfessionHarness"):
            for injection in ["A", "B", "JUMBO"]: run(java, ["-cp", cp, "ProfessionHarness", injection])
        config_out = out / "config-classes"; config_out.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [config_out, enum, main_classes, PROJECT / "build/resources/main", core, mapped, *jars]))
        run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/TestFixtures.java", PROJECT / "tools/ArchitectureHarness.java", PROJECT / "tools/ConfigHarness.java", PROJECT / "tools/DlcCatalogHarness.java", PROJECT / "tools/ContentHarness.java", PROJECT / "tools/NewDlcHarness.java", PROJECT / "tools/AddedDlcHarness.java", PROJECT / "tools/MixinTargetCheck.java", PROJECT / "tools/CompatibilityHarness.java", PROJECT / "tools/MechanismHarness.java"])
        run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/MixinCoverageHarness.java"])
        run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/StabilityHarness.java"])
        for test in ["ConfigHarness", "DlcCatalogHarness", "ArchitectureHarness", "StabilityHarness", "ContentHarness", "NewDlcHarness", "AddedDlcHarness", "MixinTargetCheck", "CompatibilityHarness", "MechanismHarness", "MixinCoverageHarness"]:
            if wanted(test): run(java, ["-cp", cp, test])
        if wanted("BoundaryHarness"):
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/BoundaryHarness.java"])
            boundary = out / "boundary"; boundary.mkdir(exist_ok=True)
            for scenario in ["deferred-add", "deferred-remove", "audit-profession-unlocked", "off-profession-menu", "host-rollback"]:
                run(java, ["-cp", cp, "BoundaryHarness", scenario, boundary / (scenario + ".json")])
        if wanted("NonInterferenceHarness"):
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/NonInterferenceHarness.java"])
            for scenario in args.noninterference_cases or NONINTERFERENCE_CASES:
                run(java, ["-cp", cp, "NonInterferenceHarness", scenario, out / "noninterference"])
        if args.compare_baseline:
            baseline = args.compare_baseline.resolve()
            if not baseline.is_file(): raise FileNotFoundError(baseline)
            baseline = named_release_fixture(baseline,args.java_home,args.gradle_home,mapped,core,jars,out)
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/LayoutEquivalenceHarness.java"])
            snapshots = []
            for name, classes in [("baseline", baseline), ("current", main_classes)]:
                comparison_cp = os.pathsep.join(map(str, [config_out, enum, classes, PROJECT / "build/resources/main", core, mapped, *jars]))
                result = out / ("layout-equivalence-" + name + ".json")
                run(java, ["-cp", comparison_cp, "LayoutEquivalenceHarness", result])
                snapshots.append(json.loads(result.read_text(encoding="utf-8")))
            if snapshots[0] != snapshots[1]:
                changed = [case for case in snapshots[0] if snapshots[0][case] != snapshots[1].get(case)]
                raise AssertionError("Layout/fingerprint changed: " + str(changed))
            print("LAYOUT EQUIVALENCE PASS (" + str(len(snapshots[0])) + " scenarios)", flush=True)
        if wanted("MachinaEventHarness"): run_machina_events(args.java_home, cp, out)
    else:
        layout = list((SOURCE / "layout").glob("*.java"))
    stubs = out / "stubs/com/immortaladdon/orderguard"
    files = {
        "OrderGuardMod.java": '''package com.immortaladdon.orderguard;
public final class OrderGuardMod {
 public static final Sink LOG = new Sink(); public static final OrderGuardConfig config = new OrderGuardConfig();
 public static OrderGuardConfig config() { return config; }
 public static class Sink { public void info(String s,Object... a) {} public void warn(String s,Object... a) {} public void error(String s,Object... a) {} }
}''',
        "OrderGuardConfig.java": '''package com.immortaladdon.orderguard;
public final class OrderGuardConfig {
 public boolean enabled=true, reorder=true, adoptHostLayout=true, lockCoreSegment=true, writeReport=false, strictFullMatch=false, semanticTalentOrder=false;
 public java.util.List<String> dlcOrder = java.util.List.of();
 public final java.util.Map<String,java.util.List<String>> pins = new java.util.LinkedHashMap<>();
 public final java.util.Map<String,String> tableModes = new java.util.LinkedHashMap<>();
 public String modeOf(String id) { return tableModes.getOrDefault(id, "canonical"); }
 public java.util.List<String> pinsOf(String id) { return java.util.List.of(); }
}''',
        "table/Tables.java": '''package com.immortaladdon.orderguard.table;
public final class Tables {
 public static final java.util.LinkedHashMap<String,ManagedTable> TEST = new java.util.LinkedHashMap<>();
 public static java.util.List<ManagedTable> all() { return java.util.List.copyOf(TEST.values()); }
 public static ManagedTable byId(String id) { return TEST.get(id); }
}''',
        "table/Baseline.java": '''package com.immortaladdon.orderguard.table;
public final class Baseline { public static void load() {} public static void retryTransientRead() {} public static String error() { return null; }
 public static java.util.List<String> of(String id) { return Tables.byId(id).baseline(); } }''',
        "report/OrderReport.java": '''package com.immortaladdon.orderguard.report;
import com.immortaladdon.orderguard.*;
public final class OrderReport {
 public static java.nio.file.Path reportPath() { return java.nio.file.Path.of("test-report"); }
 public static void write(String pass,java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg) {}
 public static void writeAdopt(java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg,OrderGuard.AdoptOutcome o) {}
 public static String writeIncident(java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg) { return "test-incident"; }
}''',
    }
    for path, content in files.items():
        target = stubs / path; target.parent.mkdir(parents=True, exist_ok=True); target.write_text(content, encoding="utf-8")
    framework = out / "framework"; framework.mkdir(exist_ok=True)
    cp = os.pathsep.join(map(str, [framework, core, mapped, *jars]))
    run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", framework, *stubs.rglob("*.java"), *layout,
                SOURCE / "OrderGuard.java", SOURCE / "net/LayoutPayload.java", SOURCE / "table/ManagedTable.java",
                SOURCE / "report/TableResult.java", SOURCE / "report/LateInjections.java", SOURCE / "report/LayoutIssue.java", SOURCE / "sort/LayoutOrdering.java", SOURCE / "sort/DlcCatalog.java", SOURCE / "sort/DlcOrder.java", SOURCE / "sort/DlcGroup.java",
                *sorted((SOURCE / "runtime").glob("*.java")), PROJECT / "tools/FrameworkHarness.java"])
    if wanted("FrameworkHarness"): run(java, ["-cp", cp, "FrameworkHarness"])
    api = out / "api"; api.mkdir(exist_ok=True)
    for forge_version in ["47.4.23", "47.4.28"]:
        forge = libraries / f"net/minecraftforge/forge/1.20.1-{forge_version}/forge-1.20.1-{forge_version}-universal.jar"
        mc = libraries / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
        cp = os.pathsep.join(map(str, [api, forge, mc, *jars]))
        run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", api, PROJECT / "tools/ForgeApiCheck.java"])
        print("Forge API", forge_version, flush=True)
        if wanted("ForgeApiCheck"): run(java, ["-cp", cp, "ForgeApiCheck"])
    print("SELECTED CHECK GROUPS PASSED: " + ", ".join(sorted(SELECTED)) if SELECTED else "ALL AVAILABLE CHECK GROUPS PASSED (see explicit optional SKIP entries)", flush=True)

if __name__ == "__main__": main()
