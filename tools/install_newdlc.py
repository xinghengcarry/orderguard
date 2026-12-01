"""Install the audited local 0.3.2 upgrade with backups and rollback; no save writes."""
from pathlib import Path
from datetime import datetime, timezone
import hashlib
import json
import os
import re
import subprocess
import zipfile

project = Path(__file__).resolve().parents[1]
game = project.parents[2].resolve()
audit = game / "compat-audit/orderguard-newdlcs-0.3.2"
out = project / "build/audit-checks"
verification = json.loads((out / "newdlc-verification.json").read_text(encoding="utf-8"))
artifact, layout = verification["artifact"], verification["layoutUpgrade"]
assert all(verification[jdk]["status"] == "PASS" for jdk in ("java17", "java21"))
assert artifact["version"] == "0.3.2" and artifact["status"] == layout["status"] == "PASS"

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def metadata(path):
    with zipfile.ZipFile(path) as jar:
        if "META-INF/mods.toml" not in jar.namelist(): return []
        text = jar.read("META-INF/mods.toml").decode("utf-8", errors="replace")
        result = []
        for section in re.findall(r"(?ms)^\[\[mods\]\]\s*(.*?)(?=^\[|\Z)", text):
            fields = dict(re.findall(r'(?m)^\s*(modId|version|displayName)\s*=\s*"([^"]*)"', section))
            if "modId" in fields: result.append(fields)
        return result

inventory = [{"file": str(path), "mods": metadata(path), "sha256": sha(path)} for path in sorted((game / "mods").glob("*.jar"))]
old = [(Path(entry["file"]), mod) for entry in inventory for mod in entry["mods"] if mod["modId"] == "orderguard"]
assert len(old) == 1 and old[0][1]["version"] == "0.3.1", "expected exactly one installed orderguard 0.3.1"
assert any(mod["modId"] == "duelist" for entry in inventory for mod in entry["mods"])
assert not any("gladiator" in mod["modId"].lower() for entry in inventory for mod in entry["mods"])
old_path = old[0][0]
source = Path(artifact["jar"])
destination = game / "mods/immortal-模组排序事件管理.0.3.2.jar"
backup = audit / "installed-0.3.1-before-update.jar"
pending = destination.with_suffix(".jar.pending")
config = game / "config/orderguard.json"
config_pending = config.with_suffix(".json.newdlc-pending")
staged_config = Path(layout["stagedConfig"])
for path in [source, old_path, destination, backup, pending, config, config_pending, staged_config]:
    assert path.resolve().is_relative_to(game), "all copy/move targets must stay in this workspace"
assert not any(path.exists() for path in [destination, backup, pending, config_pending])
assert sha(source) == artifact["sha256"] and sha(staged_config) == layout["stagedConfigSha256"]
assert sha(config) == layout["configBeforeSha256"]
assert sha(audit / "config-before.json") == layout["configBeforeSha256"]
assert sha(game / "logs/orderguard-report.json") == layout["reportBeforeSha256"]
assert sha(old_path) == "e54e89cddf88ef42f7350e1a42c9401efd4552361dad653a5bc3de6509c52969"
assert metadata(source)[0]["modId"] == "orderguard" and metadata(source)[0]["version"] == "0.3.2"
with zipfile.ZipFile(source) as jar: assert jar.testzip() is None

# Read-only process check immediately before staging/replacing; do not stop processes.
subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
    "$runningJava = @(Get-Process -ErrorAction Stop | Where-Object { $_.ProcessName -in @('java','javaw') }); if ($runningJava.Count -gt 0) { Write-Output 'Java is running; local installation deferred'; exit 9 }"], check=True)
pending.write_bytes(source.read_bytes())
config_pending.write_bytes(staged_config.read_bytes())
assert sha(pending) == artifact["sha256"] and sha(config_pending) == layout["stagedConfigSha256"]
with zipfile.ZipFile(pending) as jar: assert jar.testzip() is None
old_moved = new_installed = config_installed = False
try:
    old_path.rename(backup)
    old_moved = True
    pending.rename(destination)
    new_installed = True
    os.replace(config_pending, config)
    config_installed = True
    assert sha(destination) == artifact["sha256"] and sha(config) == layout["stagedConfigSha256"]
    installed = [(path, mod) for path in (game / "mods").glob("*.jar") for mod in metadata(path) if mod["modId"] == "orderguard"]
    assert len(installed) == 1 and installed[0][1]["version"] == "0.3.2"
except BaseException:
    if config_installed:
        config_pending.write_bytes((audit / "config-before.json").read_bytes())
        os.replace(config_pending, config)
    if new_installed: destination.rename(pending)
    if old_moved: backup.rename(old_path)
    raise
result = {
    "status": "PASS", "installedAtUtc": datetime.now(timezone.utc).isoformat(),
    "installedJar": str(destination), "sha256": sha(destination),
    "oldJar": str(old_path), "oldJarBackup": str(backup), "oldJarBackupSha256": sha(backup),
    "config": str(config), "configBackup": str(audit / "config-before.json"),
    "configSha256": sha(config), "preservedReportIndices": layout["preservedIndices"],
    "onlyOneOrderguard": True, "javaProcessCheck": "none running before installation",
    "savesModified": False, "gameLaunched": False, "installedTargetsBeforeUpgrade": inventory,
}
(out / "newdlc-installation.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("INSTALL PASS: one orderguard 0.3.2, JAR and configuration hashes verified; old JAR/config backed up; saves untouched")
