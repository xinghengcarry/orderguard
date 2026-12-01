"""Record checked mechanical event coverage and preserve the supporting artifacts."""
from pathlib import Path
import hashlib
import json
import shutil

project = Path(__file__).resolve().parents[1]
game = project.parents[2]
audit = game / "compat-audit/orderguard-machina-events-20261109"
logs = project / "build/workspace-build"
artifact_path = project / "build/audit-checks/release-0.3.11-artifact.json"
artifact = json.loads(artifact_path.read_text(encoding="utf-8"))
assert artifact["status"] == "PASS" and artifact["version"] == "0.3.11"
assert hashlib.sha256(Path(artifact["jar"]).read_bytes()).hexdigest() == artifact["sha256"]
results = {}
for name, marker in {
    "java17": "ALL CHECK GROUPS PASSED",
    "compat-java21": "ALL COMPAT CHECKS PASSED",
    "transform-java17": "SELF MIXIN TRANSFORM PASS (63 actual targets, 1379 checks)",
    "transform-java21": "SELF MIXIN TRANSFORM PASS (63 actual targets, 1379 checks)",
}.items():
    path = logs / ("machina-0.3.11-" + name + ".log")
    text = path.read_text(encoding="utf-8", errors="replace")
    assert marker in text, name + " did not pass"
    if name in ("java17", "compat-java21"):
        assert "MACHINA EVENT PASS (152 checks; installed NodeStart and ManaSpent interfaces)" in text
    if name == "java17":
        assert "INSTALLED MIXIN TARGET PASS (118 signatures)" in text
    shutil.copy2(path, audit / path.name)
    results[name] = "PASS"
for name in ["build", "baseline"]:
    path = logs / ("machina-0.3.11-" + name + ".log")
    shutil.copy2(path, audit / path.name)
baseline = (logs / "machina-0.3.11-baseline.log").read_text(encoding="utf-8", errors="replace")
assert "target method absent: com.immortaldlc.machina.PioneerPool [onRoomStart]" in baseline
report_path = project / "build/audit-checks/mechanism-installed-static.json"
report = json.loads(report_path.read_text(encoding="utf-8"))
assert report["complete"] and report["unresolved"] == 0 and not report["cards"]
shutil.copy2(report_path, audit / "installed-static.json")
shutil.copy2(artifact_path, audit / artifact_path.name)
shutil.copy2(project / "机械工程事件适配-0.3.11.md", audit / "机械工程事件适配-0.3.11.md")
before = json.loads((audit / "before/mods-sha256.json").read_text(encoding="utf-8-sig"))
entries = {entry["name"]: entry for entry in before}
changed_sources = []
for path in (project / "src").rglob("*"):
    if path.is_file():
        old = audit / "before" / path.relative_to(project)
        if not old.exists() or path.read_bytes() != old.read_bytes():
            changed_sources.append(str(path.relative_to(project)).replace("\\", "/"))
result = {
    "status": "PASS", "version": "0.3.11", "release": artifact,
    "minecraft": "1.20.1", "runtimeForge": "47.4.23", "developmentForge": "47.4.28",
    "results": results, "eventChecksPerJavaVersion": 152, "installedAdapterSignatures": 118,
    "actualMixinTargetsPerJavaVersion": 63, "mixinChecksPerJavaVersion": 1379,
    "mixinsEngine": "installed Mixin 0.8.5", "productionSourceChanges": sorted(changed_sources),
    "inspectedArchives": {name: entries[name] for name in ["immortal-dlc-machina.jar", "immortal-dlc-framework.jar"]},
    "compatibility": {"identifiedDlcArchives": len(report["extensions"]), "confirmedUnresolved": report["unresolved"],
                      "displayCards": len(report["cards"]), "diagnosticOnlyReviews": report["pendingReview"]},
    "automaticallyCovered": ["MachinaPioneer NodeStart", "UltimateReactor NodeStart", "DlcEvents Hook callbacks"],
    "fixed": ["PioneerPool onNodeStart guard before queue read", "ContentRegistry ManaHook accessor wrapping",
              "MachinaTalents hasCurrentDriver and currentDriverLevel gates"],
    "limits": ["No game/server launch or gameplay validation", "Event tests use player identity stand-in with actual framework interfaces",
               "Static diagnostics cannot prove all gameplay compatibility"],
}
(audit / "verification.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps({"status": result["status"], "version": result["version"], "checks": results}, ensure_ascii=False))
