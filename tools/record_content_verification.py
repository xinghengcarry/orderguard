"""Record 0.3.1 evidence separately from the retained 0.3.0 release checks."""
from pathlib import Path
import hashlib
import json

project = Path(__file__).resolve().parents[1]
out = project / "build/audit-checks"
groups = {
    "FORGE AT PASS": (3, "fields"),
    "ALL PASS": (22, "checks"),
    "REFLECT PASS": (5, "checks"),
    "DLC ORDER PASS": (30, "checks"),
    "CONTENT PURE PASS": (28, "checks"),
    "CONFIG PASS": (12, "checks"),
    "DLC CATALOG PASS": (24, "checks"),
    "CONTENT FRAMEWORK PASS": (19, "checks"),
    "FRAMEWORK PASS": (33, "checks"),
}
artifact = json.loads((out / "content-artifact.json").read_text(encoding="utf-8"))
assert artifact["version"] == "0.3.1" and artifact["status"] == "PASS"
assert hashlib.sha256(Path(artifact["jar"]).read_bytes()).hexdigest() == artifact["sha256"]
assert "BUILD SUCCESSFUL" in (out / "content-build.log").read_text(encoding="utf-8", errors="replace")
result = {
    "artifact": artifact,
    "build": "PASS",
    "inGameVisualTest": "not run",
    "actualMixinTransformationTest": "not run",
    "twoMachineMultiplayerTest": "not run",
}
for jdk in ["java17", "java21"]:
    path = out / f"content-{jdk}.log"
    log = path.read_text(encoding="utf-8", errors="replace")
    assert "ALL CHECK GROUPS PASSED" in log, f"incomplete {jdk}"
    for group, (count, suffix) in groups.items():
        assert f"{group} ({count} {suffix})" in log, f"missing {jdk}: {group}"
    assert log.count("FORGE API OK (10 checks)") == 2
    assert "INSTALLED MIXIN TARGET PASS (15 signatures)" in log
    assert "INSTALLED MIXIN ORDER PASS (3 competitors)" in log
    assert all(f"[{scenario}]" in log for scenario in ["A", "B", "JUMBO"])
    assert "JumboEnumSet" in log and log.count("[enumset] rebuild + iteration + cardinality PASS") == 3
    assert "Exception in thread" not in log and "AssertionError" not in log
    result[jdk] = {
        "status": "PASS",
        "explicitChecks": sum(count for count, _ in groups.values()) + 20,
        "installedMixinSignatures": 15,
        "installedExplorationMixinPriorities": 3,
        "professionScenarios": ["A", "B", "JUMBO74"],
        "forgeApi": ["47.4.23", "47.4.28"],
        "log": str(path),
        "logSha256": hashlib.sha256(path.read_bytes()).hexdigest(),
    }
(out / "content-verification.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("Release evidence PASS: 196 explicit checks, 15 installed signatures, 3 mixin priorities and 3 profession scenarios per JDK")
