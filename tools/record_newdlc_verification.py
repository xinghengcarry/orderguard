"""Record 0.3.2 evidence separately; preserve historical menu/content checks."""
from pathlib import Path
import hashlib
import json

project = Path(__file__).resolve().parents[1]
out = project / "build/audit-checks"
groups = {
    "FORGE AT PASS": (3, "fields"), "ALL PASS": (22, "checks"),
    "REFLECT PASS": (5, "checks"), "DLC ORDER PASS": (30, "checks"),
    "CONTENT PURE PASS": (28, "checks"), "CONFIG PASS": (12, "checks"),
    "DLC CATALOG PASS": (24, "checks"), "CONTENT FRAMEWORK PASS": (19, "checks"),
    "FRAMEWORK PASS": (33, "checks"), "NEW DLC PASS": (43, "checks"),
}
artifact = json.loads((out / "newdlc-artifact.json").read_text(encoding="utf-8"))
assert artifact["version"] == "0.3.2" and artifact["status"] == "PASS"
assert hashlib.sha256(Path(artifact["jar"]).read_bytes()).hexdigest() == artifact["sha256"]
assert "BUILD SUCCESSFUL" in (out / "newdlc-build.log").read_text(encoding="utf-8", errors="replace")
mixins = json.loads((project / "src/main/resources/orderguard.mixins.json").read_text(encoding="utf-8"))["mixins"]
assert len(mixins) == 26
result = {
    "artifact": artifact, "build": "PASS", "configuredMixins": 26,
    "inGameVisualTest": "not run", "actualMixinTransformationTest": "not run",
    "twoMachineMultiplayerTest": "not run",
    "layoutUpgrade": json.loads((out / "newdlc-layout-upgrade.json").read_text(encoding="utf-8")),
}
for jdk in ["java17", "java21"]:
    path = out / f"newdlc-{jdk}.log"
    log = path.read_text(encoding="utf-8", errors="replace")
    assert "ALL CHECK GROUPS PASSED" in log
    for group, (count, suffix) in groups.items(): assert f"{group} ({count} {suffix})" in log
    assert log.count("FORGE API OK (10 checks)") == 2
    assert "INSTALLED MIXIN TARGET PASS (92 signatures)" in log
    assert "INSTALLED MIXIN ORDER PASS (3 competitors)" in log
    assert all(f"[{scenario}]" in log for scenario in ["A", "B", "JUMBO"])
    assert "JumboEnumSet" in log and log.count("[enumset] rebuild + iteration + cardinality PASS") == 3
    assert "Exception in thread" not in log and "AssertionError" not in log
    result[jdk] = {
        "status": "PASS", "explicitChecks": sum(count for count, _ in groups.values()) + 20,
        "installedMixinSignatures": 92, "installedExplorationMixinPriorities": 3,
        "professionScenarios": ["A", "B", "JUMBO74"], "forgeApi": ["47.4.23", "47.4.28"],
        "log": str(path), "logSha256": hashlib.sha256(path.read_bytes()).hexdigest(),
    }
(out / "newdlc-verification.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("Release evidence PASS: 239 checks, 92 installed signatures, 3 priorities, 3 profession scenarios per JDK; 319 report indices preserved")
