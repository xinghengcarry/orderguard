"""Stage a report-based pin configuration and verify it with the real Java planner.

Does not install it or modify saves. Intended for the audited 0.3.1 -> 0.3.2 upgrade.
"""
from pathlib import Path
import hashlib
import json
import os
import subprocess

project = Path(__file__).resolve().parents[1]
game = project.parents[2]
audit = game / "compat-audit/orderguard-newdlcs-0.3.2"
out = project / "build/audit-checks/layout-upgrade"
out.mkdir(parents=True, exist_ok=True)
config_path = game / "config/orderguard.json"
report_path = game / "logs/orderguard-report.json"
config_bytes, report_bytes = config_path.read_bytes(), report_path.read_bytes()
config = json.loads(config_bytes)
report = json.loads(report_bytes)
baseline_path = project / "src/main/resources/data/orderguard/baseline.json"
baseline = json.loads(baseline_path.read_text(encoding="utf-8"))
assert report["mod"] == "orderguard 0.3.1"
assert config["enabled"] and config["reorder"] and config["lockCoreSegment"]
tables = {table["id"]: table for table in report["tables"]}
assert "DUELIST" not in tables["profession"]["order"]
assert "SWORD_GLADIATOR" not in tables["profession"]["order"]
counts = {}
for table_id in ("profession", "talent"):
    table = tables[table_id]
    assert table["contentIntact"] and table["holes"] == 0 and not table["duplicates"]
    order = table["order"]
    core = baseline[table_id]
    assert len(order) == table["size"] == len(set(order))
    assert order[:len(core)] == core and config["tables"][table_id] == "canonical"
    config["pins"][table_id] = order[len(core):]
    counts[table_id] = {"oldSize": len(order), "pins": len(config["pins"][table_id])}
config["dlcOrder"] = []
# Existing pins stay effective until the user explicitly saves a new grouped order.
staged = out / "orderguard-staged.json"
staged.write_text(json.dumps(config, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
gson = game.parents[1] / "libraries/com/google/code/gson/gson/2.10/gson-2.10.jar"
classes = out / "classes"
classes.mkdir(exist_ok=True)
java_home = Path("D:/java17")
env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")
sources = [*sorted((project / "src/main/java/com/immortaladdon/orderguard/layout").glob("*.java")), project / "tools/ReportLayoutCheck.java"]
# javac's UTF-8 argument file preserves Chinese source paths on JDK 17.
argfile = out / "javac-args.txt"
args = ["-encoding", "UTF-8", "-proc:none", "-cp", str(gson), "-d", str(classes), *map(str, sources)]
argfile.write_text("\n".join('"' + arg.replace("\\", "/") + '"' for arg in args), encoding="utf-8")
subprocess.run([str(java_home / "bin/javac.exe"), "@" + str(argfile)], cwd=project, env=env, check=True)
run = subprocess.run([str(java_home / "bin/java.exe"), "-cp", os.pathsep.join(map(str, [classes, gson])), "ReportLayoutCheck", str(report_path), str(staged), str(baseline_path)], cwd=project, env=env, check=True, capture_output=True)
log = run.stdout.decode("utf-8")
assert "REPORT LAYOUT PASS (319 preserved indices; DUELIST appended)" in log
(out / "planner.log").write_text(log, encoding="utf-8")
for name, data in [("config-before.json", config_bytes), ("layout-before.json", report_bytes)]:
    path = audit / name
    if path.exists(): assert path.read_bytes() == data, "do not replace an earlier upgrade backup"
    else: path.write_bytes(data)
result = {
    "status": "PASS", "method": "real LayoutPlanner with shuffled reported identities and restored DUELIST",
    "preservedIndices": 319, "tables": counts, "restoredProfessionIndex": 20,
    "removedSwordGladiatorAdded": False, "savesModified": False,
    "configBeforeSha256": hashlib.sha256(config_bytes).hexdigest(),
    "reportBeforeSha256": hashlib.sha256(report_bytes).hexdigest(),
    "stagedConfig": str(staged), "stagedConfigSha256": hashlib.sha256(staged.read_bytes()).hexdigest(),
    "boundary": "preserves the supplied report layout for unchanged identities; not a save migration or general DLC removal migration",
}
(project / "build/audit-checks/newdlc-layout-upgrade.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(log.strip())
