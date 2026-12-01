"""Launch the installed 1.20.1 Forge profile with a disposable game directory."""
from __future__ import annotations

import json
import argparse
import hashlib
import os
import platform
import re
import shutil
import subprocess
import sys
import uuid
import zipfile
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[1]
GAME = Path(__file__).resolve().parents[4]
PROFILE = GAME / (GAME.name + ".json")
VERSION = GAME.name
MINECRAFT_HOME = GAME.parents[1]
LIBRARIES = MINECRAFT_HOME / "libraries"
ASSETS = MINECRAFT_HOME / "assets"
NATIVES = GAME / f"{VERSION}-natives"
MOD_VERSION = re.search(r"^mod_version=(.+)$", (PROJECT / "gradle.properties").read_text(encoding="utf-8"), re.M).group(1).strip()
CANDIDATE = PROJECT / f"build/libs/immortal-序衡.{MOD_VERSION}.jar"


def sha256(path: Path) -> str:
    import hashlib
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def matches_rule(rule: dict, features: dict[str, bool]) -> bool:
    os_rule = rule.get("os", {})
    if os_rule.get("name") not in (None, "windows"):
        return False
    arch = platform.machine().lower()
    if os_rule.get("arch") and not re.search(os_rule["arch"], arch):
        return False
    if os_rule.get("version") and not re.search(os_rule["version"], platform.version()):
        return False
    for name, value in rule.get("features", {}).items():
        if features.get(name, False) != value:
            return False
    return True


def allowed(entry: dict, features: dict[str, bool]) -> bool:
    rules = entry.get("rules")
    if not rules:
        return True
    result = False
    for rule in rules:
        if matches_rule(rule, features):
            result = rule.get("action") == "allow"
    return result


def flatten_argument(value) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, list):
        return [str(item) for item in value]
    raise TypeError(f"Unsupported launcher argument: {value!r}")


def copy_instance_snapshot(destination: Path, candidate: Path, extra_mods: list[Path], world: Path | None) -> None:
    if destination.exists():
        raise FileExistsError(f"Refusing to reuse a validation directory: {destination}")
    destination.mkdir(parents=True)
    mods = destination / "mods"
    mods.mkdir()
    for source in sorted((GAME / "mods").glob("*.jar")):
        with zipfile.ZipFile(source) as archive:
            metadata = archive.read("META-INF/mods.toml").decode("utf-8") if "META-INF/mods.toml" in archive.namelist() else ""
            if re.search(r'(?m)^\s*modId\s*=\s*"orderguard"', metadata):
                continue
        shutil.copy2(source, mods / source.name)
    shutil.copy2(candidate, mods / candidate.name)
    for source in extra_mods:
        if (mods / source.name).exists(): raise FileExistsError(source.name)
        shutil.copy2(source, mods / source.name)
    for name in ("config", "defaultconfigs"):
        source = GAME / name
        if source.is_dir():
            shutil.copytree(source, destination / name)
    options = GAME / "options.txt"
    if options.is_file():
        shutil.copy2(options, destination / options.name)
    if world is not None:
        shutil.copytree(world, destination / "saves/orderguard-validation-world", ignore=shutil.ignore_patterns("session.lock"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate", type=Path, default=CANDIDATE)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--mod", type=Path, action="append", default=[])
    parser.add_argument("--world", type=Path, help="copy one world into this disposable game directory")
    parser.add_argument("--server", help="quick-play server host:port")
    parser.add_argument("--name", default="OrderGuardCheck")
    parser.add_argument("--jvm-arg", action="append", default=[])
    parser.add_argument("--detach", action="store_true")
    args = parser.parse_args()
    if os.name != "nt":
        raise RuntimeError("This profile launch helper expects Windows.")
    candidate = args.candidate.resolve()
    if sha256(candidate) != args.expected_sha256:
        raise RuntimeError("Candidate JAR hash differs from the specified build.")
    extra_mods = [path.resolve(strict=True) for path in args.mod]
    world = args.world.resolve(strict=True) if args.world else None
    if world and args.server: parser.error("--world and --server select different launch modes")
    profile = json.loads(PROFILE.read_text(encoding="utf-8"))
    if profile.get("id") != VERSION or profile.get("javaVersion", {}).get("majorVersion") != 17:
        raise RuntimeError("Unexpected installed Minecraft profile metadata.")
    if not NATIVES.is_dir() or not ASSETS.is_dir():
        raise FileNotFoundError("Installed profile assets or extracted natives are missing.")

    destination = args.output.resolve()
    if destination == GAME or destination == PROJECT or GAME in destination.parents and "saves" in destination.relative_to(GAME).parts:
        raise ValueError("Use a new validation directory outside the production saves")

    classpath: list[str] = []
    for library in profile["libraries"]:
        if not allowed(library, {}):
            continue
        artifact = library.get("downloads", {}).get("artifact", {}).get("path")
        if artifact:
            path = LIBRARIES / Path(artifact)
            if not path.is_file():
                raise FileNotFoundError(f"Installed profile library is missing: {path}")
            classpath.append(str(path))
    client_jar = GAME / f"{VERSION}.jar"
    if not client_jar.is_file():
        raise FileNotFoundError(client_jar)
    classpath.append(str(client_jar))
    classpath_value = os.pathsep.join(classpath)

    features = {"is_demo_user": False, "has_custom_resolution": True}
    variables = {
        "${natives_directory}": str(NATIVES),
        "${launcher_name}": "Codex-Isolated-Profile-Check",
        "${launcher_version}": "1",
        "${classpath}": classpath_value,
        "${classpath_separator}": os.pathsep,
        "${library_directory}": str(LIBRARIES),
        "${version_name}": VERSION,
        "${version_type}": "Codex isolated verification",
        "${game_directory}": str(destination),
        "${assets_root}": str(ASSETS),
        "${assets_index_name}": str(profile["assetIndex"]["id"]),
        "${auth_player_name}": args.name,
        "${auth_uuid}": uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + args.name).encode()).digest(), version=3).hex,
        "${auth_access_token}": "0",
        "${clientid}": "",
        "${auth_xuid}": "",
        "${user_type}": "legacy",
        "${resolution_width}": "1280",
        "${resolution_height}": "720",
        "${quickPlaySingleplayer}": "orderguard-validation-world" if world else "",
        "${quickPlayMultiplayer}": args.server or "",
        "${quickPlayPath}": str(destination / "quickplay.json"),
    }

    def substitute(argument: str) -> str:
        for key, value in variables.items():
            argument = argument.replace(key, value)
        if "${" in argument:
            raise RuntimeError(f"Unresolved profile placeholder: {argument}")
        return argument

    jvm_args: list[str] = []
    for entry in profile["arguments"]["jvm"]:
        if isinstance(entry, dict):
            if not allowed(entry, features):
                continue
            values = flatten_argument(entry["value"])
        else:
            values = flatten_argument(entry)
        for value in values:
            if value == "-XstartOnFirstThread":
                continue  # macOS-only option, despite being unconditional in this profile template.
            jvm_args.append(substitute(value))

    game_features = {**features, "is_quick_play_singleplayer": world is not None,
                     "is_quick_play_multiplayer": bool(args.server), "is_quick_play_realms": False,
                     "has_quick_plays_support": bool(world or args.server)}
    game_args: list[str] = []
    for entry in profile["arguments"]["game"]:
        if isinstance(entry, dict):
            if not allowed(entry, game_features):
                continue
            values = flatten_argument(entry["value"])
        else:
            values = flatten_argument(entry)
        game_args.extend(substitute(value) for value in values)

    # Validate every launcher substitution and dependency before creating the isolated gameDir.
    copy_instance_snapshot(destination, candidate, extra_mods, world)
    java = Path("D:/java17/bin/javaw.exe")
    if not java.is_file():
        raise FileNotFoundError(java)
    command = [str(java), "-Xmx3G", "-Dmixin.debug.export=true", *args.jvm_arg, *jvm_args, profile["mainClass"], *game_args]
    log_path = destination / "codex-profile-launch.log"
    print(f"Profile: {PROFILE}", flush=True)
    print(f"Isolated gameDir: {destination}; copied world: {world or 'none'}", flush=True)
    print(f"Mods copied: {len(list((destination / 'mods').glob('*.jar')))}; classpath entries: {len(classpath)}", flush=True)
    print(f"Launch log: {log_path}", flush=True)
    print("Starting installed Forge profile with Java 17…", flush=True)
    with log_path.open("w", encoding="utf-8") as output:
        process = subprocess.Popen(command, cwd=destination, stdout=output, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
        print(f"Java PID: {process.pid}", flush=True)
        (destination / "validation-launch.json").write_text(json.dumps(dict(pid=process.pid, candidate=str(candidate), sha256=sha256(candidate), gameDir=str(destination), profile=str(PROFILE), name=args.name), ensure_ascii=False, indent=2), encoding="utf-8")
        if args.detach: return 0
        try:
            return_code = process.wait()
        except KeyboardInterrupt:
            process.terminate()
            return_code = process.wait(timeout=15)
            print("Stopped isolated game after log inspection.", flush=True)
            return 130
    print(f"Game process exited with code {return_code}.", flush=True)
    return return_code


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as error:
        print(f"Launch preparation failed: {error}", file=sys.stderr)
        raise
