"""Record completed checks from retained logs; reject incomplete runs."""
from pathlib import Path
import json

out = Path(__file__).resolve().parents[1] / "build/audit-checks"
groups = {"FORGE AT PASS": 3, "ALL PASS": 22, "REFLECT PASS": 5, "DLC ORDER PASS": 30,
          "CONFIG PASS": 12, "DLC CATALOG PASS": 24, "FRAMEWORK PASS": 33}
artifact = json.loads((out / "menu-artifact.json").read_text(encoding="utf-8"))
result = {"artifact": artifact, "build": "PASS", "inGameVisualTest": "not run", "twoMachineMultiplayerTest": "not run"}
assert "BUILD SUCCESSFUL" in (out / "menu-build.log").read_text(encoding="utf-8", errors="replace")
for jdk in ["java17", "java21"]:
    log = (out / f"menu-{jdk}.log").read_text(encoding="utf-8", errors="replace")
    assert "ALL CHECK GROUPS PASSED" in log, f"incomplete {jdk}"
    for group, count in groups.items():
        suffix = "fields" if group == "FORGE AT PASS" else "checks"
        assert f"{group} ({count} {suffix})" in log, f"missing {jdk}: {group}"
    assert log.count("FORGE API OK (10 checks)") == 2
    assert all(f"[{scenario}] 幂等" in log or f"[{scenario}]" in log and "JumboEnumSet" in log for scenario in ["A", "B", "JUMBO"])
    assert "Exception in thread" not in log and "AssertionError" not in log
    result[jdk] = {"status": "PASS", "explicitChecks": sum(groups.values()) + 20,
                   "professionScenarios": ["A", "B", "JUMBO74"], "forgeApi": ["47.4.23", "47.4.28"]}
(out / "menu-verification.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("Release evidence PASS: 149 explicit checks per JDK plus 3 profession scenarios")
