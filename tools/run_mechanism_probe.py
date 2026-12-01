"""Compile and run the mechanism probes against the current compiled production code."""
from pathlib import Path
import importlib.util
import json
import os
import argparse

parser = argparse.ArgumentParser()
parser.add_argument("--baseline", action="store_true")
parser.add_argument("--compat", action="store_true")
args = parser.parse_args()

project = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("checks", project / "tools/run_checks.py")
checks = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checks)
game = project.parents[2]
libraries = game.parents[1] / "libraries"
version = json.loads((game / (game.name + ".json")).read_text(encoding="utf-8"))
jars = [libraries / entry["downloads"]["artifact"]["path"] for entry in version["libraries"] if entry.get("downloads", {}).get("artifact", {}).get("path")]
out = project / "build/audit-checks/mechanism-probe"
out.mkdir(exist_ok=True)
cp = os.pathsep.join(map(str, [out, project / "build/classes/java/main", *[jar for jar in jars if jar.exists()]]))
if args.compat:
    mapped = Path("D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar")
    cp += os.pathsep + os.pathsep.join(map(str, [project / "build/audit-checks/core-at.jar", mapped]))
test = "CompatibilityHarness" if args.compat else "MechanismHarness"
checks.run(Path("D:/java17/bin/javac.exe"), ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", out, project / ("tools/" + test + ".java")])
if args.baseline:
    original = game / "compat-audit/orderguard-mechanism-0.3.4/before-src/main/java/com/immortaladdon/orderguard/compat"
    old = project / "build/audit-checks/mechanism-baseline-classes"
    old.mkdir(exist_ok=True)
    checks.run(Path("D:/java17/bin/javac.exe"), ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", old,
            *[original / name for name in ["BytecodeAudit.java", "VerifiedGates.java", "CompatResult.java", "CompatFinding.java"]]])
    cp = str(old) + os.pathsep + cp
checks.run(Path("D:/java17/bin/java.exe"), ["-cp", cp, test, *(["--baseline"] if args.baseline else [])])
