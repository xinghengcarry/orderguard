"""Compile the developer-only SRG client observer; this script never launches Minecraft.

Inputs are recorded by SHA-256. No Gradle, runtime lock, snapshot copy, mods/config
replacement, or world access is performed. The output is confined to PROJECT/build.
The helper intentionally has no mandatory dependency on OrderGuard, so the same
JAR can observe the real server rejection when the candidate is absent on a client.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import zipfile

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
JAVA = Path("D:/java17/bin/javac.exe")


def sha256(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=PROJECT / "build/architecture-client-probe/orderguard-architecture-client.jar")
    args = parser.parse_args()
    candidate, core = args.candidate.resolve(strict=True), args.core.resolve(strict=True)
    output = args.output.resolve()
    build = (PROJECT / "build").resolve()
    if output.suffix.lower() != ".jar" or not output.is_relative_to(build):
        raise ValueError("Probe output must be a .jar inside this project's build directory")
    source = PROJECT / "tools/validation/HudRuntimeProbe.java"
    profile_path = GAME / (GAME.name + ".json")
    profile = json.loads(profile_path.read_text(encoding="utf-8-sig"))
    if profile.get("javaVersion", {}).get("majorVersion") != 17:
        raise ValueError("Installed profile must target Java 17")
    libraries = GAME.parents[1] / "libraries"
    runtime = [libraries / name for name in (
        "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar",
        "net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar",
        "net/minecraftforge/fmlcore/1.20.1-47.4.23/fmlcore-1.20.1-47.4.23.jar",
        "net/minecraftforge/javafmllanguage/1.20.1-47.4.23/javafmllanguage-1.20.1-47.4.23.jar",
    )]
    for required in (JAVA, candidate, core, source, *runtime):
        if not required.is_file():
            raise FileNotFoundError(required)
    additional = [libraries / entry["downloads"]["artifact"]["path"] for entry in profile["libraries"]
                  if entry.get("downloads", {}).get("artifact", {}).get("path")]
    jars = list(dict.fromkeys([*runtime, candidate, core, *[path for path in additional if path.is_file()]]))
    classpath = os.pathsep.join(str(path) for path in jars)
    sources = [source, *[PROJECT / 'tools/validation' / name for name in (
        'HudLanProbe.java', 'HudLanLoopbackMixin.java', 'HudHandshakeProbeMixin.java', 'HudDelayProbeMixin.java')]]
    provenance = {"candidate": {"path": str(candidate), "sha256": sha256(candidate)},
                  "core": {"path": str(core), "sha256": sha256(core)},
                  "source": {"path": str(source), "sha256": sha256(source)},
                  "profile": {"path": str(profile_path), "sha256": sha256(profile_path)},
                  "java": str(JAVA), "minecraft": "1.20.1", "forge": "47.4.23",
                  "classpathEntries": len(jars), "gameLaunched": False,
                  "sourceInputs": [{"path": str(p), "sha256": sha256(p)} for p in sources]}
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="client-probe-", dir=output.parent) as temporary:
        classes = Path(temporary) / "classes"
        classes.mkdir()
        command = [str(JAVA), "-encoding", "UTF-8", "-proc:none", "--release", "17", "-cp", classpath,
                   "-d", str(classes), *map(str, sources)]
        # Passing Unicode argv directly avoids the local GBK @argfile decoding issue.
        if len(subprocess.list2cmdline(command)) > 32000:
            raise RuntimeError("javac command is too long; use a short-path classpath manifest before proceeding")
        result = subprocess.run(command, cwd=PROJECT, capture_output=True, text=True, encoding="utf-8", errors="replace",
                                creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
        (output.parent / "client-probe-compile.log").write_text(result.stdout + result.stderr, encoding="utf-8")
        if result.returncode:
            print(result.stdout + result.stderr)
            raise RuntimeError(f"javac failed: {result.returncode}; see client-probe-compile.log")
        for key, path in (("candidate", candidate), ("core", core), ("source", source), ("profile", profile_path)):
            if sha256(path) != provenance[key]["sha256"]:
                raise RuntimeError(f"Build input changed during compilation: {key}")
        for item in provenance['sourceInputs']:
            if sha256(Path(item['path'])) != item['sha256']:
                raise RuntimeError('Probe source changed during compilation: '+item['path'])
        staged = Path(temporary) / "probe.jar"
        with zipfile.ZipFile(staged, "w", zipfile.ZIP_DEFLATED) as jar:
            jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nMixinConfigs: orderguard-hud-probe.mixins.json\n\n")
            jar.writestr("orderguard-hud-probe.mixins.json",json.dumps({"required":True,"minVersion":"0.8.5","package":"com.immortaladdon.orderguard.validation.hud.mixin","compatibilityLevel":"JAVA_17","mixins":["HudHandshakeProbeMixin","HudDelayProbeMixin","HudLanLoopbackMixin"]}))
            for path in sorted(classes.rglob("*.class")):
                jar.write(path, path.relative_to(classes).as_posix())
            jar.writestr("pack.mcmeta", json.dumps({"pack": {"pack_format": 15,
                                                           "description": "Developer-only architecture client observation"}}))
            jar.writestr("META-INF/mods.toml", '''modLoader="javafml"
loaderVersion="[47,)"
license="MIT"
[[mods]]
modId="orderguard_hud_probe"
version="0.0.1"
displayName="OrderGuard HUD Runtime Probe"
displayTest="IGNORE_SERVER_VERSION"
[[dependencies.orderguard_hud_probe]]
modId="orderguard"
mandatory=true
versionRange="[0,)"
ordering="AFTER"
side="BOTH"
''')
        inherited = output.with_suffix(".inherited.jar")
        inherited.write_bytes(staged.read_bytes())
        inherited.replace(output)
    provenance["output"] = {"path": str(output), "sha256": sha256(output)}
    provenance["status"] = "PASS"
    output.with_suffix(".provenance.json").write_text(json.dumps(provenance, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({"status": "PASS", "output": str(output), "sha256": provenance["output"]["sha256"],
                      "gameLaunched": False}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
