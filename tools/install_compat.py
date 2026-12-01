"""Install verified 0.3.3 locally; preserve current config and all saves."""
from pathlib import Path
from datetime import datetime, timezone
import hashlib
import json
import re
import subprocess
import zipfile

project = Path(__file__).resolve().parents[1]
game = project.parents[2].resolve()
audit = game / "compat-audit/orderguard-compat-0.3.3"
out = project / "build/audit-checks"
verification = json.loads((out / "compat-verification.json").read_text(encoding="utf-8"))
artifact = verification["artifact"]
assert artifact["version"] == "0.3.3" and artifact["status"] == "PASS"
assert all(verification[jdk]["status"] == "PASS" for jdk in ["java17", "java21"])

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def orderguard(path):
    with zipfile.ZipFile(path) as jar:
        if "META-INF/mods.toml" not in jar.namelist(): return None
        text = jar.read("META-INF/mods.toml").decode("utf-8", errors="replace")
        for section in re.findall(r"(?ms)^\[\[mods\]\]\s*(.*?)(?=^\[|\Z)", text):
            if re.search(r'(?m)^\s*modId\s*=\s*"orderguard"', section):
                return re.search(r'(?m)^\s*version\s*=\s*"([^"]+)"', section).group(1)
    return None

installed = [(path, orderguard(path)) for path in (game / "mods").glob("*.jar")]
old = [(path, version) for path, version in installed if version is not None]
assert len(old) == 1 and old[0][1] == "0.3.2"
old_path = old[0][0]
assert sha(old_path) == "b64c0f44df7b2f93f053f6d70277330a92d6f649cf922d146641dbb6271a0009"
source = Path(artifact["jar"])
destination = game / "mods/immortal-模组排序事件管理.0.3.3.jar"
pending = destination.with_suffix(".jar.pending")
backup = audit / "installed-0.3.2-before-update.jar"
config = game / "config/orderguard.json"
for path in [old_path, source, destination, pending, backup, config]:
    assert path.resolve().is_relative_to(game), "all file operation targets must stay in the workspace"
assert not any(path.exists() for path in [destination, pending, backup])
assert sha(source) == artifact["sha256"] and orderguard(source) == "0.3.3"
with zipfile.ZipFile(source) as jar: assert jar.testzip() is None
subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
    "$runningJava = @(Get-Process -ErrorAction Stop | Where-Object { $_.ProcessName -in @('java','javaw') }); if ($runningJava.Count -gt 0) { Write-Output 'Java is running; local installation deferred'; exit 9 }"], check=True)
config_before = config.read_bytes()
config_hash = hashlib.sha256(config_before).hexdigest()
config_backup = audit / "config-at-install.json"
assert not config_backup.exists()
config_backup.write_bytes(config_before)
pending.write_bytes(source.read_bytes())
assert sha(pending) == artifact["sha256"]
old_moved = new_installed = False
try:
    old_path.rename(backup)
    old_moved = True
    pending.rename(destination)
    new_installed = True
    assert sha(destination) == artifact["sha256"] and sha(config) == config_hash
    assert sum(orderguard(path) is not None for path in (game / "mods").glob("*.jar")) == 1
except BaseException:
    if new_installed: destination.rename(pending)
    if old_moved: backup.rename(old_path)
    raise
record = {
    "status": "PASS", "installedAtUtc": datetime.now(timezone.utc).isoformat(),
    "installedJar": str(destination), "sha256": sha(destination),
    "oldJarBackup": str(backup), "oldJarBackupSha256": sha(backup),
    "onlyOneOrderguard": True, "javaProcessCheck": "none running before installation",
    "configUnchanged": True, "configSha256": config_hash, "configBackup": str(config_backup),
    "savesModified": False, "gameLaunched": False,
}
(out / "compat-installation.json").write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print("INSTALL PASS: one orderguard 0.3.3; old JAR backed up; configuration and saves unchanged")
