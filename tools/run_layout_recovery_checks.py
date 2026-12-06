"""Bounded layout recovery checks; source coordinator, real raw-core snapshots, no game.

Prepare the existing source harness once, then run this isolated extension::
  python tools/run_checks.py --framework-only --tests FrameworkHarness LayoutStateHarness RuntimeOutcomeHarness --output-dir build/layout-recovery-045 --summary build/layout-recovery-045/check-summary.json
  python tools/run_layout_recovery_checks.py --prepared build/layout-recovery-045

The prepared source/environment harness must be PASS. The extension recompiles
the affected production sources and native parser, and captures real concrete
Profession/Talent/TAGS snapshots read-only before injecting faults into in-memory
adapters. It does not write Minecraft live tables, mods/config/saves or a world.
"""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "src/main/java/com/immortaladdon/orderguard"


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--prepared", type=Path, required=True)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--core", type=Path, help="Defaults to the prepared harness's explicit raw core")
    parser.add_argument("--review-only", action="store_true", help="Only compile and run additional handoff boundary cases")
    parser.add_argument("--actual-only", action="store_true", help="Only compile and revalidate actual core snapshot cases")
    args = parser.parse_args()
    out = args.prepared.resolve()
    base = json.loads((out / "check-summary.json").read_text(encoding="utf-8"))
    if base["status"] != "PASS":
        raise RuntimeError("Prepared source harness did not pass")
    group = next(item for item in base["groups"] if item["name"] == "FrameworkHarness")
    command = group["commands"][0]
    cp = command[command.index("-cp") + 1]
    core = (args.core or Path(base["core"]["path"])).resolve()
    main_classes = PROJECT / "build/classes/java/main"
    if not main_classes.is_dir():
        raise RuntimeError("Existing dependency classes are required; no implicit Gradle build")
    cp = os.pathsep.join([cp.split(os.pathsep)[0], str(main_classes), *cp.split(os.pathsep)[1:]])
    framework = out / "framework"
    sources = [SOURCE / path for path in (
        "OrderGuard.java", "LayoutState.java", "runtime/Normalization.java", "runtime/HostAlignment.java",
        "runtime/FailureCode.java", "runtime/OperationOutcome.java", "core/CoreProfiles.java", "core/CoreNativeOrder.java",
        "table/ProfessionTable.java", "table/TalentTable.java", "table/TagTable.java", "table/RawState.java", "util/Reflect.java")]
    sources += [PROJECT / "tools/LayoutRecoveryHarness.java"]
    env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")
    evidence = {"status": "RUNNING", "scope": "isolated offline source + actual snapshots",
                "core": {"path": str(core), "sha256": sha(core)}, "newSnapshots": 0, "gameLaunches": 0,
                "sources": {str(path.relative_to(PROJECT)): sha(path) for path in sources},
                "baseHarnessSummary": str(out / "check-summary.json"), "scenarios": []}
    if args.review_only:
        evidence["scope"] = "isolated offline source + handoff boundary fault injection"
    result_path = out / ("layout-review-result.json" if args.review_only else "layout-actual-review-result.json" if args.actual_only else "layout-recovery-result.json")

    def run(name, command):
        result = subprocess.run(list(map(str, command)), cwd=PROJECT, env=env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
        (out / (name + ".log")).write_text(result.stdout, encoding="utf-8")
        print(result.stdout, end="", flush=True)
        evidence["scenarios"].append({"name": name, "exitCode": result.returncode})
        if result.returncode:
            raise RuntimeError(name + " failed; see its retained log")

    try:
        # Direct Unicode argv, not a GBK launcher @argfile with a Chinese path.
        run("recovery-source-compile", [args.java_home / "bin/javac.exe", "-encoding", "UTF-8", "-proc:none",
                                       "--release", "17", "-cp", cp, "-d", framework, *sources])
        if args.review_only:
            run("review-boundary-cases", [args.java_home / "bin/java.exe", "-cp", cp, "LayoutRecoveryHarness", "--review"])
            evidence["status"] = "PASS"
            return
        if not args.actual_only:
            run("recovery-fault-injection", [args.java_home / "bin/java.exe", "-cp", cp, "LayoutRecoveryHarness"])
        libraries = PROJECT.parents[4] / "libraries"
        fixture_cp = os.pathsep.join(map(str, [out / "forge-fixture",
            libraries / "net/minecraftforge/fmlcore/1.20.1-47.4.28/fmlcore-1.20.1-47.4.28.jar",
            libraries / "net/minecraftforge/forgespi/7.0.1/forgespi-7.0.1.jar"]))
        run("recovery-actual-snapshots", [args.java_home / "bin/java.exe", "-Dorderguard.coreFixture=" + str(core),
                "-cp", fixture_cp + os.pathsep + cp, "ForgeFixtureLauncher", "LayoutRecoveryHarness", core])
        evidence["status"] = "PASS"
    except Exception as error:
        evidence.update(status="FAIL", error=str(error))
        raise
    finally:
        result_path.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("RECOVERY SUMMARY", result_path, evidence["status"])


if __name__ == "__main__":
    main()
