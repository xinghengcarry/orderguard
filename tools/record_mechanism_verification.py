"""Record mechanism release evidence, keeping all previous release records."""
from pathlib import Path
import hashlib
import json
import re
import difflib

project = Path(__file__).resolve().parents[1]
game = project.parents[2]
out = project / "build/audit-checks"
backup = game / "compat-audit/orderguard-mechanism-0.3.4"
artifact = json.loads((out / "mechanism-artifact.json").read_text(encoding="utf-8"))
assert artifact["version"] == "0.3.4" and artifact["status"] == "PASS"
assert hashlib.sha256(Path(artifact["jar"]).read_bytes()).hexdigest() == artifact["sha256"]
assert "BUILD SUCCESSFUL" in (out / "mechanism-build.log").read_text(encoding="utf-8", errors="replace")
groups = {"FORGE AT PASS": 3, "ALL PASS": 22, "REFLECT PASS": 5, "DLC ORDER PASS": 30,
          "CONTENT PURE PASS": 28, "CONFIG PASS": 12, "DLC CATALOG PASS": 24,
          "CONTENT FRAMEWORK PASS": 147, "FRAMEWORK PASS": 33, "NEW DLC PASS": 43,
          "COMPATIBILITY PASS": 41, "MECHANISM PASS": 29}
result = {"artifact": artifact, "build": "PASS", "configuredMixins": 26,
          "inGameVisualTest": "not run for 0.3.4", "actualMixinTransformationTest": "not run for 0.3.4",
          "twoMachineMultiplayerTest": "not run", "lifecycleInGameTest": "0.3.3 evidence retained; not run for 0.3.4",
          "contentTransitionCases": 64, "oldBaselineMechanismChecks": 18, "oldBaselineFailures": 14}
baseline = (out / "mechanism-before-expanded.log").read_text(encoding="utf-8", errors="replace")
assert "MECHANISM FAILED (18 checks; 14 failures)" in baseline
for jdk in ["java17", "java21"]:
    path = out / f"mechanism-{jdk}.log"
    log = path.read_text(encoding="utf-8", errors="replace")
    assert "ALL CHECK GROUPS PASSED" in log
    for name, count in groups.items():
        assert re.search(re.escape(name) + rf" \({count} (?:checks|fields)(?:; 0 failures)?\)", log), name
    assert log.count("FORGE API OK (10 checks)") == 2
    assert "INSTALLED MIXIN TARGET PASS (92 signatures)" in log and "INSTALLED MIXIN ORDER PASS (3 competitors)" in log
    assert "INSTALLED COMPAT SCAN PASS (11 archives, 2 static findings, 92 signatures)" in log
    assert all(f"[{scenario}]" in log for scenario in ["A", "B", "JUMBO"])
    assert "JumboEnumSet" in log and log.count("[enumset] rebuild + iteration + cardinality PASS") == 3
    assert "Exception in thread" not in log and "AssertionError" not in log
    result[jdk] = {"status": "PASS", "explicitChecks": sum(groups.values()) + 20,
                   "installedMixinSignatures": 92, "installedExplorationMixinPriorities": 3,
                   "professionScenarios": ["A", "B", "JUMBO74"], "forgeApi": ["47.4.23", "47.4.28"],
                   "log": str(path), "logSha256": hashlib.sha256(path.read_bytes()).hexdigest()}
static = json.loads((out / "mechanism-installed-static.json").read_text(encoding="utf-8"))
assert static["complete"] and static["unresolved"] == 0 and static["pendingReview"] == 0
assert len(static["findings"]) == 2 and all(item["code"].startswith("COORDINATED_MIXIN:") for item in static["findings"])
result["installedStaticReport"] = str(out / "mechanism-installed-static.json")
result["staticFindings"] = static["findings"]
live = json.loads((backup / "orderguard-compatibility.json").read_text(encoding="utf-8"))
assert live["complete"] and live["unresolved"] == 0
result["priorLiveEvidence"] = {"release": "0.3.3", "generatedAtUtc": live["generatedAtUtc"],
                               "compatibilityReport": str(backup / "orderguard-compatibility.json"),
                               "log": str(backup / "latest.log")}
diff = []
for folder, original in [("src", "before-src"), ("tools", "before-tools")]:
    for path in sorted((project / folder).rglob("*")):
        if not path.is_file() or path.suffix not in {".java", ".py", ".json"}: continue
        relative = path.relative_to(project / folder)
        previous = backup / original / relative
        before = previous.read_text(encoding="utf-8").splitlines(True) if previous.exists() else []
        after = path.read_text(encoding="utf-8").splitlines(True)
        diff.extend(difflib.unified_diff(before, after, fromfile="0.3.3/" + folder + "/" + relative.as_posix(),
                                        tofile="0.3.4/" + folder + "/" + relative.as_posix()))
(out / "mechanism-source-diff.patch").write_text("".join(diff), encoding="utf-8")
(out / "mechanism-verification.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"Release evidence PASS: {sum(groups.values()) + 20} checks per JDK; 11 extension archives, 92 signatures; no unresolved risks or pending reviews")
