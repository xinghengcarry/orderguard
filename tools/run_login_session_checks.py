"""LayoutSync event -> real queue -> OrderGuard failure/reconnect checks with table and I/O ports isolated."""
from pathlib import Path
import argparse
import json
import hashlib
import os
import re
import subprocess
import sys

from core_input import PROJECT, GAME, DEFAULT_CORE, describe_core, sha256_file
from run_checks import named_release_fixture
from login_client_ports import client_ports
from hud045.effect_ports import EFFECT_PORTS


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path("D:/gradle-home"))
    parser.add_argument("--forge-version", choices=["47.4.23", "47.4.28"], default="47.4.28")
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE)
    parser.add_argument("--instance", type=Path, default=GAME, help="Minecraft instance containing its version profile")
    input_group = parser.add_mutually_exclusive_group()
    input_group.add_argument("--release", type=Path)
    input_group.add_argument("--draft-dir", type=Path, help="explicit Login classes directory before production integration")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/audit-checks/login-sessions")
    parser.add_argument("--summary", type=Path)
    parser.add_argument("--combined-hud", action="store_true", help="Interleaved layout/HUD login, binding, PLAY recovery and wire contracts")
    args = parser.parse_args()
    out = args.output_dir.resolve(); out.mkdir(parents=True, exist_ok=True)
    report = (args.summary or out / "summary.json").resolve()
    result = {"status": "FAIL", "scope": "ACTUAL_LOGIN_AND_CLIENT_LOGOUT_EVENTS_WITH_ISOLATED_TABLE_IO_RENDER_PORTS", "groups": [], "limitations": [
        "Real LayoutSync listener, real Forge network events, real Context queue, actual OrderGuard/HostAlignment/TableTransaction",
        "Table registry/baseline ownership, mod lifecycle/config owner, report I/O and client rendering are isolated ports",
        "ContentClientState is real; its DcrAccess.clientSessionCleared world/backend reset is an isolated no-op port, covered separately by content lifecycle checks",
        "No live game loader, world, network socket or multiplayer acceptance"
    ]}
    try:
        result["core"] = describe_core(args.core)
        instance = args.instance.resolve(strict=True)
        libraries = instance.parents[1] / "libraries"
        version = json.loads((instance / (instance.name + ".json")).read_text(encoding="utf-8"))
        jars = [libraries / entry["downloads"]["artifact"]["path"] for entry in version["libraries"]
                if entry.get("downloads", {}).get("artifact", {}).get("path")]
        jars = [path for path in jars if path.is_file()]
        for name in ["fmlcore", "javafmllanguage"]:
            jars.append(libraries / f"net/minecraftforge/{name}/1.20.1-{args.forge_version}/{name}-1.20.1-{args.forge_version}.jar")
        mapped = args.gradle_home / f"caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-{args.forge_version}_mapped_official_1.20.1/forge-1.20.1-{args.forge_version}_mapped_official_1.20.1.jar"
        core = args.core.resolve(strict=True)
        release = args.release.resolve(strict=True) if args.release else None
        if release:
            result.update(release=str(release), releaseSha256=sha256_file(release))
            candidate = named_release_fixture(release, args.java_home, args.gradle_home, mapped, core, jars, out)
            provenance_path = candidate.with_suffix(".json")
            provenance = json.loads(provenance_path.read_text(encoding="utf-8"))
            mappings = PROJECT / "build/reobfJar/mappings.tsrg"
            if provenance.get("releaseSha256") != result["releaseSha256"] or provenance.get("fixtureSha256") != sha256_file(candidate) \
                    or provenance.get("mappingsSha256") != sha256_file(mappings):
                raise ValueError("Reverse-mapped release fixture provenance does not match its inputs/output")
            result["runtimeFixture"] = {"path": str(candidate), "sha256": sha256_file(candidate),
                                        "provenance": str(provenance_path), "provenanceSha256": sha256_file(provenance_path),
                                        "mappings": str(mappings), "mappingsSha256": sha256_file(mappings),
                                        "transformation": "ForgeAutoRenamingTool reverse-mapping of release names only"}
        else:
            candidate = None
        manifest_path = PROJECT / "tools/login_check_sources.json"
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        source = PROJECT / manifest["sourceRoot"]
        net_source = args.draft_dir.resolve() if args.draft_dir else source / "net"
        result["executionMode"] = "RELEASE" if candidate else "EXPLICIT_DRAFT" if args.draft_dir else "PRODUCTION_SOURCE"
        if not candidate:
            result["transportSources"] = [{"path": str(path), "sha256": sha256_file(path)} for path in
                                           [net_source / Path(name).name for name in manifest["transport"]]]
        source_files = [PROJECT / name for name in manifest["sessionTools"]]
        if args.combined_hud:
            if args.draft_dir:
                raise ValueError("Combined check requires current production source or a fixed release, without draft substitution")
            if not candidate:
                source_files += [source / "debuff/DebuffNetwork.java", source / "debuff/DebuffContract.java", source / "debuff/DebuffSnapshot.java"]
            source_files.append(PROJECT / 'tools/hud045/BindingHarness.java')
            source_files.extend([PROJECT/'tools/hud045/NetworkHarness.java',PROJECT/'tools/HudContractHarness.java'])
        if not candidate:
            for pattern in manifest["sessionRuntime"]:
                if pattern == "client/ClientHint.java" and args.draft_dir:
                    matches = [net_source.parent / pattern]
                else:
                    matches = sorted(source.glob(pattern))
                if not matches or any(not path.is_file() for path in matches):
                    raise FileNotFoundError("Required login check source missing: " + pattern)
                source_files.extend(matches)
            source_files += [net_source / Path(name).name for name in manifest["transport"]]
        result["sourceInputs"] = [{"path": str(path.resolve()), "sha256": sha256_file(path),
                                  "role": "production" if source in path.parents else "draft" if args.draft_dir and net_source.parent in path.parents else "tool"}
                                 for path in sorted(set(source_files + [manifest_path, Path(__file__).resolve(), PROJECT / 'tools/hud045/effect_ports.py', PROJECT / "tools/login_client_ports.py", PROJECT / "tools/core_input.py", PROJECT / "tools/run_checks.py"]))]
        source_identity = hashlib.sha256(json.dumps(result["sourceInputs"], sort_keys=True).encode("utf-8")).hexdigest()[:16]
        classes = out / ("release-classes-" + result["releaseSha256"][:16] + "-" + source_identity if candidate else "source-classes-" + source_identity)
        stubs, fixture = out / "ports", out / "forge-fixture"
        classes.mkdir(exist_ok=True)
        port_sources = {
            "content/DcrAccess.java": '''package com.immortaladdon.orderguard.content;
/** Login-session boundary only: actual DCR lifecycle has its own content architecture checks. */
public final class DcrAccess { public static void clientSessionCleared() {} }
''',
            "OrderGuardMod.java": '''package com.immortaladdon.orderguard;
public final class OrderGuardMod {
 public static final String MODID="orderguard", PROTOCOL="og2", PREFIX="[序衡] ";
 public static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();
 public static final OrderGuardConfig config=OrderGuardConfig.defaults();
 public static OrderGuardConfig config() { return config; }
 public static void restoreLocalLayout(LayoutState.Token expected) { synchronized(OrderGuard.class) {
  if(OrderGuard.canRestoreLocal(expected))OrderGuard.normalize("clientDisconnect",false);
 } }
}''',
            "table/Tables.java": '''package com.immortaladdon.orderguard.table;
public final class Tables {
 public static final java.util.LinkedHashMap<String,ManagedTable> TEST=new java.util.LinkedHashMap<>();
 public static java.util.List<ManagedTable> all() { return java.util.List.copyOf(TEST.values()); }
 public static ManagedTable byId(String id) { return TEST.get(id); }
}''',
            "table/Baseline.java": '''package com.immortaladdon.orderguard.table;
public final class Baseline {
 public static void load() {} public static void retryTransientRead() {} public static String error() { return null; }
 public static java.util.List<String> of(String id) { return Tables.byId(id).baseline(); }
 public static String profileId() { return "table-port-fixture"; } public static String coreVersion() { return "table-port-fixture"; }
 public static String source() { return "explicit-table-port"; } public static java.util.Map<String,String> signatures() { return java.util.Map.of(); }
 public static com.immortaladdon.orderguard.runtime.FailureCode failureCode() { return com.immortaladdon.orderguard.runtime.FailureCode.NONE; }
}''',
            "report/OrderReport.java": '''package com.immortaladdon.orderguard.report;
import com.immortaladdon.orderguard.*;
public final class OrderReport {
 public static java.nio.file.Path reportPath() { return java.nio.file.Path.of("test-report"); }
 public static void write(LayoutState state,OrderGuardConfig cfg) {} public static void writeAdopt(LayoutState state,OrderGuardConfig cfg) {}
 public static String writeIncident(LayoutState state,OrderGuardConfig cfg) { return state.incident(); }
 public static String incidentReference(long operation) { return "test-incident-"+operation; }
}'''
        }
        files = []
        if args.combined_hud:
            result["scope"] = "ACTUAL_LAYOUT_AND_HUD_INTERLEAVED_FORGE_LOGIN_WIRE_CALLBACKS"
            result["limitations"].append("Production HUD Snapshot.bind with isolated effect registry, enum, server lifecycle and ordinal repair")
            port_sources.update({
                "debuff/DebuffSafety.java": '''package com.immortaladdon.orderguard.debuff;
public final class DebuffSafety {
 public record Sealed(net.minecraft.server.MinecraftServer owner,java.util.UUID generation,DebuffSnapshot snapshot,long revision){}
 private static final Sealed STATE=new Sealed(null,java.util.UUID.randomUUID(),DebuffSnapshot.capture(),0);
 public static Sealed server(){return STATE;} public static DebuffSnapshot loaded(){return STATE.snapshot();}
}''',
                "debuff/DebuffHud.java": "package com.immortaladdon.orderguard.debuff;public final class DebuffHud{public static void reset(){}}",
                "debuff/DebuffOrdinalRepair.java": "package com.immortaladdon.orderguard.debuff;public final class DebuffOrdinalRepair{public static void prepare(){}}",
                "core/CoreProfiles.java": '''package com.immortaladdon.orderguard.core;
public final class CoreProfiles{public static String sha256(byte[] b){try{return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));}catch(java.security.NoSuchAlgorithmException e){throw new AssertionError(e);}}}'''
            })
        for name, content in port_sources.items():
            file = stubs / "com/immortaladdon/orderguard" / name
            file.parent.mkdir(parents=True, exist_ok=True); file.write_text(content, encoding="utf-8"); files.append(file)
        ports = client_ports()
        if args.combined_hud:
            ports.update(EFFECT_PORTS)
        for name, content in ports.items():
            file = stubs / name
            file.parent.mkdir(parents=True, exist_ok=True); file.write_text(content, encoding="utf-8"); files.append(file)
        result["generatedPorts"] = [{"path": str(path), "sha256": sha256_file(path), "role": "isolated-boundary-port"} for path in files]
        files += source_files
        result["forgeInput"] = {"path": str(mapped), "sha256": sha256_file(mapped), "version": args.forge_version + "_mapped_official_1.20.1"}
        cp = os.pathsep.join(map(str, [classes, *([candidate] if candidate else []), core, mapped, *jars]))
        env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")

        def run(name, command):
            record = {"name": name, "status": "FAIL", "log": str(out / (name + ".log"))}; result["groups"].append(record)
            child = subprocess.run(list(map(str, command)), cwd=out, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace")
            Path(record["log"]).write_text(child.stdout + child.stderr, encoding="utf-8"); record["returncode"] = child.returncode
            if child.returncode:
                print((child.stdout + child.stderr)[-8000:], file=sys.stderr); raise subprocess.CalledProcessError(child.returncode, command)
            checks = sum(line.startswith("PASS ") for line in child.stdout.splitlines())
            if name == 'contract':
                summary = re.search(r'^HUD CONTRACT PASS: (\d+) assertions$', child.stdout, re.MULTILINE)
                checks = int(summary.group(1)) if summary else 0
            if name not in ('compile', 'event-preparation') and not checks:
                raise ValueError(f'{name} produced no passing assertions')
            record.update(status="PASS", checks=checks); print("PASS", name, flush=True)

        params = ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", classes, *files]
        argfile = out / "javac-args.txt"
        argfile.write_text("\n".join('"' + str(value).replace("\\", "/").replace('"', '\\"') + '"' for value in params), encoding="utf-8")
        run("compile", [args.java_home / "bin/javac.exe", "@" + str(argfile)])
        run("event-preparation", [args.java_home / "bin/java.exe", "-cp", cp, "LoginFixturePrepare", mapped, fixture])
        if args.combined_hud:
            run('binding', [args.java_home / 'bin/java.exe', '-cp', cp, 'com.immortaladdon.orderguard.debuff.BindingHarness'])
        run("login-sessions", [args.java_home / "bin/java.exe", "-cp", os.pathsep.join([str(fixture), cp]), "LoginSessionHarness",
                               *(["--expect-artifact", candidate] if candidate else []),
                               *(["--combined-hud"] if args.combined_hud else [])])
        if args.combined_hud:
            for label, harness in [('network','NetworkHarness'),('contract','HudContractHarness')]:
                run(label,[args.java_home/'bin/java.exe','-cp',os.pathsep.join([str(fixture),cp]),'com.immortaladdon.orderguard.debuff.'+harness])
        result["status"] = "PASS"
    except Exception as failure:
        result["error"] = type(failure).__name__ + ": " + str(failure); print(result["error"], file=sys.stderr)
    finally:
        report.parent.mkdir(parents=True, exist_ok=True); report.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("LOGIN SESSION SUMMARY", report, result["status"], flush=True)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
