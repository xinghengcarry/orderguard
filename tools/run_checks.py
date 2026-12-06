"""Fail-fast checks with JDK 17/21; no game launch and no output pipelines."""
from pathlib import Path
import argparse
import json
import hashlib
import os
import sys
import subprocess
import time
import zipfile
from contextlib import contextmanager

from core_input import DEFAULT_CORE, describe_core, sha256_file

FIXTURES = None
SELECTED = set()
CORE_FIXTURE = None
FIXTURE_LAUNCHER = None
FORGE_FIXTURE_CP = None
SUMMARY = None
ACTIVE_GROUP = None
TEST_NAMES = ["ReorderSelfTest", "ReflectSelfTest", "DlcOrderSelfTest", "ContentSelfTest", "SortingMetadataHarness", "ProfessionHarness",
              "ConfigHarness", "DlcCatalogHarness", "ArchitectureHarness", "StabilityHarness", "BoundaryHarness", "NonInterferenceHarness", "ContentHarness", "NewDlcHarness", "AddedDlcHarness",
              "MixinTargetCheck", "CompatibilityHarness", "MechanismHarness", "MixinCoverageHarness",
              "MachinaEventHarness", "FrameworkHarness", "LayoutStateHarness", "RuntimeOutcomeHarness", "ForgeApiCheck", "ClientRestoreHarness", "CardActionHarness"]
NONINTERFERENCE_CASES = ["scan-no-init", "switch-lifecycle", "local-rollback", "foreign-add", "foreign-replace", "foreign-container", "foreign-cache",
                         "raw-rollback", "no-op", "startup-observe", "drift-report", "baseline-retry"]

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
SOURCE = PROJECT / "src/main/java/com/immortaladdon/orderguard"
PURE_TESTS = ["ReorderSelfTest", "ReflectSelfTest", "DlcOrderSelfTest", "ContentSelfTest", "SortingMetadataHarness"]


class CheckSummary:
    """Execution evidence, including failed preparation and optional subcase skips."""
    def __init__(self, args):
        self.path = args.summary.resolve()
        self.groups = {}
        self.core = {"path": str(args.core.resolve()), "used": False}
        self.selected = sorted(SELECTED) if SELECTED else list(TEST_NAMES)
        for name in [*TEST_NAMES, "LayoutEquivalenceHarness"]:
            selected = name in self.selected or name == "LayoutEquivalenceHarness" and bool(args.compare_baseline)
            self.groups[name] = {"name": name, "status": "SKIP", "coverage": "NONE", "selected": selected,
                                 "reason": "not executed; an earlier stage may have failed" if selected else "not selected"}
        self.release = str(args.release.resolve()) if args.release else None
        self.release_sha256 = None

    def write(self, error=None):
        groups = list(self.groups.values())
        failed = error is not None or any(group["status"] == "FAIL" for group in groups)
        selected = [group for group in groups if group.get("selected", True)]
        complete = not SELECTED and all(group["status"] == "PASS" and group["coverage"] == "COMPLETE" for group in selected)
        result = {"schemaVersion": 1, "status": "FAIL" if failed else "PASS",
                  "coverage": "COMPLETE" if complete and not failed else "PARTIAL", "core": self.core,
                  "release": self.release, "releaseSha256": self.release_sha256, "scope": "selected" if SELECTED else "full",
                  "selectedTests": self.selected, "groups": groups}
        if error is not None:
            result["error"] = type(error).__name__ + ": " + str(error)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self.path.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        for group in groups:
            note = group.get("reason", "")
            if group["coverage"] == "PARTIAL": note = "optional subcases skipped; see skippedChecks"
            print(group["status"], group["name"], note, flush=True)
        print("CHECK SUMMARY", self.path, "status=" + result["status"], "coverage=" + result["coverage"], flush=True)


@contextmanager
def check_group(name):
    global ACTIVE_GROUP
    previous = ACTIVE_GROUP
    group = {"name": name, "status": "RUNNING", "coverage": "NONE", "selected": True, "commands": []}
    if SUMMARY is not None: SUMMARY.groups[name] = group
    ACTIVE_GROUP = group
    started = time.monotonic()
    try:
        yield group
    except BaseException as error:
        group.update(status="FAIL", coverage="PARTIAL", reason=type(error).__name__ + ": " + str(error))
        raise
    else:
        if group["status"] == "RUNNING":
            group.update(status="PASS", coverage="PARTIAL" if group.get("skippedChecks") else "COMPLETE")
    finally:
        group["durationSeconds"] = round(time.monotonic() - started, 3)
        ACTIVE_GROUP = previous


def execute(command, *, env=None):
    """Stream output and retain explicit harness skips without hiding child failures."""
    command = list(map(str, command))
    if ACTIVE_GROUP is not None: ACTIVE_GROUP["commands"].append(command)
    with subprocess.Popen(command, cwd=PROJECT, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True, encoding="utf-8", errors="replace") as process:
        for line in process.stdout:
            print(line, end="", flush=True)
            if ACTIVE_GROUP is not None and line.strip().startswith("SKIP"):
                ACTIVE_GROUP.setdefault("skippedChecks", []).append(line.strip())
        returncode = process.wait()
    if returncode:
        raise subprocess.CalledProcessError(returncode, command)


def pure_sources(tests):
    manifest = json.loads((PROJECT / "tools/check_modules.json").read_text(encoding="utf-8"))
    paths = set()
    for test in tests:
        for module in manifest["tests"][test]:
            for pattern in manifest["modules"][module]:
                matches = sorted(SOURCE.glob(pattern))
                if not matches: raise FileNotFoundError("Pure module source missing: " + pattern)
                paths.update(matches)
        paths.add(PROJECT / "tools" / (test + ".java"))
    return sorted(paths)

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
        execute([executable, *args], env=env)
        return
    argfile = PROJECT / "build/audit-checks" / ("java-args-"+str(os.getpid())+".txt")
    argfile.parent.mkdir(parents=True, exist_ok=True)
    argfile.write_text("\n".join('"' + str(arg).replace("\\", "/").replace('"', '\\"') + '"' for arg in args), encoding="utf-8")
    execute([executable, "@" + str(argfile)], env=env)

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
        reason = "optional framework fixture is not installed"
        if ACTIVE_GROUP is not None: ACTIVE_GROUP.update(status="SKIP", coverage="NONE", reason=reason)
        print("SKIP MachinaEventHarness:", reason, flush=True)
        return
    event_cp = os.pathsep.join([str(event_out), cp, str(framework)])
    run(java_home / "bin/javac.exe", ["-encoding", "UTF-8", "-proc:none", "-cp", event_cp, "-d", event_out, PROJECT / "tools/ContentTestBackend.java", PROJECT / "tools/MachinaEventHarness.java"])
    run(java_home / "bin/java.exe", ["-cp", event_cp, "com.immortaldlc.machina.MachinaEventHarness"])

def main():
    global SELECTED, SUMMARY
    parser = argparse.ArgumentParser()
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", "D:/gradle-home")))
    parser.add_argument("--output-dir",type=Path,default=PROJECT / "build/audit-checks",help="isolated harness outputs for another runtime")
    parser.add_argument("--framework-only", action="store_true", help="rerun framework/API stages after earlier groups have passed")
    parser.add_argument("--fixtures", type=Path, help="optional offline JAR fixture directory; never installed")
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE, help="single raw core fixture; never select by mod directory order")
    parser.add_argument("--summary", type=Path, default=PROJECT / "build/audit-checks/check-summary.json", help="PASS/FAIL/SKIP evidence, also written on failure")
    parser.add_argument("--release", type=Path, help="run real-core harnesses against the final release JAR instead of build classes")
    parser.add_argument("--compare-baseline", type=Path, help="also compare actual layouts/fingerprints against a previous release JAR")
    parser.add_argument("--tests", nargs="+", choices=TEST_NAMES, help="run only named harnesses after earlier checks; reports selected scope")
    parser.add_argument("--noninterference-cases",nargs="+",choices=NONINTERFERENCE_CASES,
                        help="rerun only changed noninterference scenarios")
    args = parser.parse_args()
    SELECTED = set(args.tests or [])
    if args.framework_only:
        if args.compare_baseline: parser.error("--compare-baseline requires the real-core stages")
        if SELECTED - {"FrameworkHarness", "LayoutStateHarness", "RuntimeOutcomeHarness", "ForgeApiCheck"}: parser.error("--framework-only only runs FrameworkHarness/LayoutStateHarness/RuntimeOutcomeHarness/ForgeApiCheck")
        SELECTED = SELECTED or {"FrameworkHarness", "LayoutStateHarness", "RuntimeOutcomeHarness", "ForgeApiCheck"}
    SUMMARY = CheckSummary(args)
    try:
        run_suite(args)
    except BaseException as error:
        SUMMARY.write(error)
        raise
    else:
        SUMMARY.write()


def run_suite(args):
    global FIXTURES, CORE_FIXTURE, FIXTURE_LAUNCHER, FORGE_FIXTURE_CP
    FIXTURES = args.fixtures.resolve() if args.fixtures else None
    if FIXTURES and not FIXTURES.is_dir(): raise FileNotFoundError(FIXTURES)
    java = args.java_home / "bin/java.exe"
    javac = args.java_home / "bin/javac.exe"
    out = args.output_dir.resolve()
    out.mkdir(parents=True,exist_ok=True)
    pure_tests = [name for name in PURE_TESTS if wanted(name)]
    if pure_tests:
        pure = out / "pure"; pure.mkdir(parents=True, exist_ok=True)
        with check_group("PureCompilation"):
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-d", pure, *pure_sources(pure_tests)])
        for test in pure_tests:
            with check_group(test): run(java, ["-cp", pure, test])
    # Pure module checks require only JDK 17: no core, game profile or Forge cache reads.
    if SELECTED and SELECTED.issubset(PURE_TESTS) and not args.compare_baseline:
        return
    layout = sorted((SOURCE / "layout").glob("*.java"))
    with check_group("CoreFixturePreparation"):
        core = args.core.resolve()
        SUMMARY.core = dict(describe_core(core), used=True)
        print("CORE FIXTURE", core, "SHA-256", SUMMARY.core["sha256"], "PROFILE", SUMMARY.core["profile"], flush=True)
        CORE_FIXTURE = core
        libraries = GAME.parents[1] / "libraries"
        version = json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
        jars = []
        for library in version["libraries"]:
            artifact = library.get("downloads", {}).get("artifact", {}).get("path")
            if artifact:
                path = libraries / artifact
                if path.exists(): jars.append(path)
        mapped = args.gradle_home / "caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar"
        if not mapped.exists(): raise FileNotFoundError("先运行 gradlew -g D:/gradle-home build --offline：" + str(mapped))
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
        with check_group("ReleaseFixturePreparation"):
            if args.release: SUMMARY.release_sha256 = sha256_file(args.release.resolve())
            main_classes = named_release_fixture(args.release.resolve(),args.java_home,args.gradle_home,mapped,core,jars,out) \
                if args.release else PROJECT / "build/classes/java/main"
            if not main_classes.exists(): raise FileNotFoundError(main_classes)
        if wanted("ClientRestoreHarness"):
            with check_group("ClientRestoreHarness"):
                client_args = [sys.executable, str(PROJECT / "tools/run_client_restore_checks.py"), "--java-home", str(args.java_home)]
                if args.release: client_args.extend(["--release-fixture", str(main_classes)])
                execute(client_args, env=dict(os.environ, PYTHONIOENCODING="utf-8"))
        if wanted("CardActionHarness"):
            with check_group("CardActionHarness"):
                card_args = [sys.executable, str(PROJECT / "tools/run_card_action_checks.py"), "--java-home", str(args.java_home)]
                if args.release: card_args.extend(["--release", str(args.release.resolve())])
                execute(card_args, env=dict(os.environ, PYTHONIOENCODING="utf-8"))
        enum = out / "enum"; enum.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [enum, main_classes, core, mapped, *jars]))
        with check_group("ProfessionCompilation"):
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", enum, PROJECT / "tools/ProfessionHarness.java"])
        if wanted("ProfessionHarness"):
            with check_group("ProfessionHarness") as group:
                group["scenarios"] = ["A", "B", "JUMBO"]
                for injection in group["scenarios"]: run(java, ["-cp", cp, "ProfessionHarness", injection])
        config_out = out / "config-classes"; config_out.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [config_out, enum, main_classes, PROJECT / "build/resources/main", core, mapped, *jars]))
        with check_group("HarnessCompilation"):
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/TestFixtures.java", PROJECT / "tools/ArchitectureHarness.java", PROJECT / "tools/ConfigHarness.java", PROJECT / "tools/DlcCatalogHarness.java", PROJECT / "tools/ContentTestBackend.java", PROJECT / "tools/ContentHarness.java", PROJECT / "tools/NewDlcHarness.java", PROJECT / "tools/AddedDlcHarness.java", PROJECT / "tools/MixinTargetCheck.java", PROJECT / "tools/CompatibilityHarness.java", PROJECT / "tools/MechanismHarness.java"])
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/MixinCoverageHarness.java"])
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/StabilityHarness.java"])
        for test in ["ConfigHarness", "DlcCatalogHarness", "ArchitectureHarness", "StabilityHarness", "ContentHarness", "NewDlcHarness", "AddedDlcHarness", "MixinTargetCheck", "CompatibilityHarness", "MechanismHarness", "MixinCoverageHarness"]:
            if wanted(test):
                with check_group(test): run(java, ["-cp", cp, test])
        if wanted("BoundaryHarness"):
            with check_group("BoundaryHarness") as group:
                run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/BoundaryHarness.java"])
                boundary = out / "boundary"; boundary.mkdir(exist_ok=True)
                group["scenarios"] = ["deferred-add", "deferred-remove", "audit-profession-unlocked", "off-profession-menu", "host-rollback"]
                for scenario in group["scenarios"]:
                    run(java, ["-cp", cp, "BoundaryHarness", scenario, boundary / (scenario + ".json")])
        if wanted("NonInterferenceHarness"):
            with check_group("NonInterferenceHarness") as group:
                run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", config_out, PROJECT / "tools/NonInterferenceHarness.java"])
                group["scenarios"] = args.noninterference_cases or NONINTERFERENCE_CASES
                omitted = set(NONINTERFERENCE_CASES) - set(group["scenarios"])
                if omitted: group["skippedChecks"] = ["not selected scenario: " + name for name in sorted(omitted)]
                for scenario in group["scenarios"]:
                    run(java, ["-cp", cp, "NonInterferenceHarness", scenario, out / "noninterference"])
        if args.compare_baseline:
            with check_group("LayoutEquivalenceHarness") as group:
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
                group["scenarioCount"] = len(snapshots[0])
                print("LAYOUT EQUIVALENCE PASS (" + str(len(snapshots[0])) + " scenarios)", flush=True)
        if wanted("MachinaEventHarness"):
            with check_group("MachinaEventHarness"): run_machina_events(args.java_home, cp, out)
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
 public static OrderGuardConfig defaults() { return new OrderGuardConfig(); }
 public boolean enabled=true, reorder=true, adoptHostLayout=true, lockCoreSegment=true, writeReport=false, strictFullMatch=false, semanticTalentOrder=false;
 public java.util.List<String> dlcOrder = java.util.List.of();
 public final java.util.Map<String,java.util.List<String>> pins = new java.util.LinkedHashMap<>();
 public final java.util.Map<String,String> tableModes = new java.util.LinkedHashMap<>();
 public com.immortaladdon.orderguard.sort.LayoutOrdering.Options sortOptions() {
  return new com.immortaladdon.orderguard.sort.LayoutOrdering.Options(enabled,reorder,semanticTalentOrder,lockCoreSegment,dlcOrder,pins);
 }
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
 public static java.util.List<String> of(String id) { return Tables.byId(id).baseline(); }
 public static String profileId() { return "fixture"; } public static String coreVersion() { return "fixture"; }
 public static String source() { return "test-fixture"; } public static java.util.Map<String,String> signatures() { return java.util.Map.of(); }
 public static com.immortaladdon.orderguard.runtime.FailureCode failureCode() { return com.immortaladdon.orderguard.runtime.FailureCode.NONE; }
}''',
        "report/OrderReport.java": '''package com.immortaladdon.orderguard.report;
import com.immortaladdon.orderguard.*;
public final class OrderReport {
 public static java.nio.file.Path reportPath() { return java.nio.file.Path.of("test-report"); }
 public static void write(String pass,java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg) {}
 public static void writeAdopt(java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg,OrderGuard.AdoptOutcome o) {}
 public static String writeIncident(java.util.Map<String,TableResult> results,String label,String hash,OrderGuardConfig cfg) { return "test-incident"; }
 public static void write(LayoutState state, OrderGuardConfig cfg) { }
 public static void writeAdopt(LayoutState state, OrderGuardConfig cfg) { }
 public static String writeIncident(LayoutState state, OrderGuardConfig cfg) { return state.incident(); }
 public static String incidentReference(long operation) { return "test-incident-" + operation; }
}''',
    }
    for path, content in files.items():
        target = stubs / path; target.parent.mkdir(parents=True, exist_ok=True); target.write_text(content, encoding="utf-8")
    if any(wanted(test) for test in ["FrameworkHarness", "LayoutStateHarness", "RuntimeOutcomeHarness"]):
        with check_group("FrameworkCompilation"):
            framework = out / "framework"; framework.mkdir(exist_ok=True)
            cp = os.pathsep.join(map(str, [framework, core, mapped, *jars]))
            run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", framework, *stubs.rglob("*.java"), *layout,
                        SOURCE / "OrderGuard.java", SOURCE / "LayoutState.java", SOURCE / "net/LayoutPayload.java", SOURCE / "table/ManagedTable.java",
                        SOURCE / "report/TableResult.java", SOURCE / "report/LateInjections.java", SOURCE / "report/LayoutIssue.java", SOURCE / "sort/LayoutOrdering.java", SOURCE / "sort/DlcCatalog.java", SOURCE / "sort/DlcOrder.java", SOURCE / "sort/DlcGroup.java",
                        *sorted((SOURCE / "runtime").glob("*.java")), PROJECT / "tools/FrameworkHarness.java", PROJECT / "tools/LayoutStateHarness.java", PROJECT / "tools/RuntimeOutcomeHarness.java"])
        for test in ["FrameworkHarness", "LayoutStateHarness", "RuntimeOutcomeHarness"]:
            if wanted(test):
                with check_group(test): run(java, ["-cp", cp, test])
    if wanted("ForgeApiCheck"):
        with check_group("ForgeApiCheck") as group:
            api = out / "api"; api.mkdir(exist_ok=True)
            group["forgeVersions"] = ["47.4.23", "47.4.28"]
            for forge_version in group["forgeVersions"]:
                forge = libraries / f"net/minecraftforge/forge/1.20.1-{forge_version}/forge-1.20.1-{forge_version}-universal.jar"
                mc = libraries / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"
                cp = os.pathsep.join(map(str, [api, forge, mc, *jars]))
                run(javac, ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", api, PROJECT / "tools/ForgeApiCheck.java"])
                print("Forge API", forge_version, flush=True)
                api_args = ["-cp", cp, "ForgeApiCheck"]
                if args.release: api_args.append(args.release.resolve())
                run(java, api_args)

if __name__ == "__main__": main()
