"""Run the installed Mixin transformer against an explicit core and release JAR.

This is an offline bytecode check. It does not launch Forge, install mods, or
establish that client/server gameplay works. Optional omissions remain visible
in the summary even when the exercised transformations pass.
"""
from pathlib import Path
import argparse
import json
import os
import re
import subprocess
import sys
import tomllib
import zipfile

from core_input import DEFAULT_CORE, GAME, PROJECT, describe_core, sha256_file


GROUP_NAMES = ("MixinCompile", "MixinRegistrationGuard", "SelfMixinTransform")


def mod_ids(archive):
    """Only [[mods]] owns an id; dependency entries do not identify a JAR."""
    if "META-INF/mods.toml" not in archive.namelist():
        return set()
    metadata = tomllib.loads(archive.read("META-INF/mods.toml").decode("utf-8-sig"))
    return {entry["modId"] for entry in metadata.get("mods", []) if "modId" in entry}


def selected_archives(core, fixtures=None):
    """Installed archives take precedence over optional supplied fixtures."""
    selected, omitted, known_ids, seen = [], [], set(), {core.resolve()}
    candidates = [("installed", path) for path in sorted((GAME / "mods").glob("*.jar"))]
    if fixtures:
        candidates.extend(("fixture", path) for path in sorted(fixtures.iterdir())
                          if path.is_file() and path.name.endswith((".jar", ".jar.disabled")))
    for origin, file in candidates:
        file = file.resolve()
        if file in seen:
            continue
        seen.add(file)
        with zipfile.ZipFile(file) as archive:
            identities = mod_ids(archive)
        reason = None
        if "immortal" in identities:
            reason = "Different core excluded; --core is the sole raw core input"
        elif "orderguard" in identities:
            reason = "Installed/fixture OrderGuard excluded; --release is the sole candidate"
        elif origin == "fixture" and identities & known_ids:
            reason = "An installed archive already supplies: " + ", ".join(sorted(identities & known_ids))
        if reason:
            omitted.append({"path": str(file), "origin": origin, "modIds": sorted(identities), "reason": reason})
        else:
            selected.append(file)
            known_ids.update(identities)
    return selected, omitted


def write_summary(path, summary):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE)
    parser.add_argument("--release", type=Path, help="final reobfuscated candidate JAR")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/audit-checks/self-mixin")
    parser.add_argument("--summary", type=Path, help="machine-readable group results, also written on failure")
    parser.add_argument("--fixtures", type=Path, help="optional read-only offline JAR/.jar.disabled directory")
    parser.add_argument("--installed-only", action="store_true",
                        help="transform only targets present in the selected installed/fixture combination")
    args = parser.parse_args()
    out = args.output_dir.resolve()
    report = (args.summary or out / "summary.json").resolve()
    groups = [{"name": name, "status": "SKIP", "reason": "Not reached"} for name in GROUP_NAMES]
    summary = {"status": "FAIL", "core": {"path": str(args.core.resolve())},
               "groups": groups, "installedOnly": args.installed_only,
               "limitations": ["Offline Mixin transformation; no Forge lifecycle or gameplay verification"],
               "transformedOutput": str(out / "transformed")}
    active = None
    try:
        out.mkdir(parents=True, exist_ok=True)
        core = args.core.resolve(strict=True)
        summary["core"] = describe_core(core)
        print("CORE FIXTURE", core, "SHA-256", summary["core"]["sha256"],
              "PROFILE", summary["core"]["profile"], flush=True)
        version = re.search(r"^mod_version=(.+)$", (PROJECT / "gradle.properties").read_text(encoding="utf-8"), re.M).group(1).strip()
        release = (args.release or PROJECT / f"build/libs/immortal-序衡.{version}.jar").resolve(strict=True)
        summary.update(release=str(release), releaseSha256=sha256_file(release))
        fixtures = args.fixtures.resolve(strict=True) if args.fixtures else None
        if fixtures and not fixtures.is_dir():
            raise NotADirectoryError(fixtures)
        dlcs, omitted = selected_archives(core, fixtures)
        summary["archives"] = [str(path) for path in dlcs]
        summary["excludedArchives"] = omitted
        libraries = GAME.parents[1] / "libraries"
        config = json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
        jars = []
        for library in config["libraries"]:
            path = library.get("downloads", {}).get("artifact", {}).get("path")
            if path and (libraries / path).exists():
                jars.append((libraries / path).resolve())
        for owner in ["taiji", "stellaraxis", "thunderwalker"]:
            text = {"required": True, "minVersion": "0.8", "package": f"com.immortaladdon.{owner}.dcr.mixin",
                    "compatibilityLevel": "JAVA_17", "mixins": ["DcrWeaponPoolMixin", "DcrTalentPoolMixin", "DcrExplorationWeaponPoolMixin"],
                    "injectors": {"defaultRequire": 1}}
            (out / f"audit-{owner}.json").write_text(json.dumps(text), encoding="utf-8")
        runtime = [libraries / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar",
                   libraries / "net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar"]
        # The explicit core precedes third-party archives and occurs exactly once.
        classpath = list(dict.fromkeys(path.resolve() for path in [out, release, core, *dlcs, *runtime, *jars]))
        cp = os.pathsep.join(map(str, classpath))
        summary["classpath"] = [str(path) for path in classpath]
        env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")

        def run_group(index, binary, params):
            nonlocal active
            active = groups[index]
            active.pop("reason", None)
            log = out / (active["name"] + ".log")
            active.update(log=str(log), status="FAIL")
            executable = args.java_home / "bin" / (binary + ".exe")
            if binary == "javac":
                argfile = out / "javac-args.txt"
                argfile.write_text("\n".join('"' + str(value).replace("\\", "/").replace('"', '\\"') + '"' for value in params), encoding="utf-8")
                command = [str(executable), "@" + str(argfile)]
            else:
                # Java's Windows launcher reads @files before file.encoding.
                command = [str(executable), *map(str, params)]
            active["command"] = command
            skipped = []
            with log.open("w", encoding="utf-8") as stream:
                process = subprocess.Popen(command, cwd=PROJECT, env=env, stdout=subprocess.PIPE,
                                           stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
                for line in process.stdout:
                    stream.write(line)
                    print(line, end="", flush=True)
                    if line.lstrip().startswith("SKIP "):
                        skipped.append(line.strip())
                returncode = process.wait()
            active["returncode"] = returncode
            active["skippedChecks"] = skipped
            active["coverage"] = "PARTIAL" if skipped else "COMPLETE"
            if returncode:
                active["reason"] = "Child process exited with code " + str(returncode)
                raise subprocess.CalledProcessError(returncode, command)
            active["status"] = "PASS"
            print(active["name"], "PASS", active["coverage"], flush=True)
            active = None

        run_group(0, "javac", ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", out, PROJECT / "tools/SelfMixinHarness.java"])
        run_group(1, "java", ["-cp", cp, "SelfMixinHarness", "--registration-guard"])
        run_group(2, "java", [*(["-Dorderguard.installedOnly=true"] if args.installed_only else []),
                               "-Dorderguard.mixinOutput=" + str(out / "transformed"), "-cp", cp, "SelfMixinHarness"])
        summary["status"] = "PASS"
        summary["coverage"] = "PARTIAL" if any(group.get("coverage") == "PARTIAL" for group in groups) else "COMPLETE"
    except Exception as error:
        summary["error"] = type(error).__name__ + ": " + str(error)
        if active:
            active.setdefault("reason", summary["error"])
        else:
            summary["setupStatus"] = "FAIL"
        print(summary["error"], file=sys.stderr, flush=True)
    finally:
        write_summary(report, summary)
        print("MIXIN SUMMARY", report, summary["status"], flush=True)
    return 0 if summary["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
