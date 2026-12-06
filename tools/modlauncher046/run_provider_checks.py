"""Real Mixin/ModLauncher provider regression, without booting Forge/Minecraft.

All generated files remain under tools/modlauncher046/output (or --output-dir).
Only compile the harness with javac; never invoke Gradle or alter installed mods.
"""
from pathlib import Path
import argparse
import hashlib
import io
import json
import os
import subprocess
import sys
import tomllib
import zipfile

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
DEFAULT_GAME = Path("D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3")
OLD_RELEASE = PROJECT.parents[1] / "交付/序衡-0.4.5-兼容与恢复优化-20261206/immortal-序衡.0.4.5.jar"


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(data)
    return digest.hexdigest()


def identities(archive):
    if "META-INF/mods.toml" not in archive.namelist():
        return []
    text = archive.read("META-INF/mods.toml").decode("utf-8-sig")
    metadata = tomllib.loads(text)
    return [{"id": row["modId"], "version": str(row.get("version", ""))}
            for row in metadata.get("mods", []) if "modId" in row]


def run(command, cwd, log):
    env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")
    with log.open("w", encoding="utf-8") as stream:
        process = subprocess.Popen(list(map(str, command)), cwd=cwd, env=env, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace")
        for line in process.stdout:
            stream.write(line)
            print(line, end="", flush=True)
        return process.wait()


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", type=Path, default=PROJECT / "build/libs/immortal-序衡.0.4.6.jar")
    parser.add_argument("--expect-legacy-failure", action="store_true")
    parser.add_argument("--legacy-release", action="store_true", help="use fixed 0.4.5 and require reproduction")
    parser.add_argument("--game", type=Path, default=DEFAULT_GAME)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--core", type=Path, help="sole core input (default: actual instance immortal core)")
    parser.add_argument("--output-dir", type=Path)
    args = parser.parse_args()
    release = (OLD_RELEASE if args.legacy_release else args.release).resolve(strict=True)
    legacy = args.expect_legacy_failure or args.legacy_release
    output = (args.output_dir or HERE / "output" / ("legacy045" if legacy else "candidate046")).resolve()
    output.mkdir(parents=True, exist_ok=True)
    summary = {"status": "FAIL", "release": str(release), "releaseSha256": sha256(release),
               "legacyExpected": legacy, "game": str(args.game.resolve()),
               "harnessSha256": sha256(HERE / "ModLauncherProviderHarness.java"),
               "runnerSha256": sha256(Path(__file__)),
               "boundary": "Real installed Mixin/ModLauncher provider; bottom loader serves resource bytes only. No Forge/Minecraft launch, no target class definition/initialization, no transformations or gameplay verification."}
    result = 1
    try:
        game = args.game.resolve(strict=True)
        libraries = game.parents[1] / "libraries"
        instance = json.loads((game / (game.name + ".json")).read_text(encoding="utf-8"))
        # Use only the installed launch profile's library artifact list; never include
        # its game arguments, credentials, installed mods, or Minecraft code on -cp.
        artifacts = []
        for entry in instance["libraries"]:
            name = entry.get("downloads", {}).get("artifact", {}).get("path")
            if name and (libraries / name).is_file():
                artifacts.append((libraries / name).resolve())
        required = ["org/spongepowered/mixin/0.8.5/mixin-0.8.5.jar",
                    "cpw/mods/modlauncher/10.0.9/modlauncher-10.0.9.jar"]
        explicit = [(libraries / name).resolve(strict=True) for name in required]
        summary["providerDependencies"] = [{"path": str(path), "sha256": sha256(path)} for path in explicit]
        # Restrict infrastructure jars to provider dependencies, keeping all target
        # class bytes exclusively behind IsolatedResources' resource URLs.
        prefixes = ("org/ow2/asm/", "org/apache/logging/log4j/", "com/google/guava/", "com/google/code/gson/",
                    "cpw/mods/modlauncher/", "cpw/mods/securejarhandler/", "org/spongepowered/mixin/",
                    "net/sf/jopt-simple/", "org/slf4j/", "org/apache/commons/commons-lang3/")
        infra = list(dict.fromkeys([*explicit, *(path for path in artifacts if path.relative_to(libraries).as_posix().startswith(prefixes))]))
        if not any("asm-analysis" in path.name for path in infra):
            infra.append(next((libraries / "org/ow2/asm/asm-analysis").rglob("*.jar")))
        selected, excluded, metadata = [], [], []
        core = args.core.resolve(strict=True) if args.core else None
        for path in sorted((game / "mods").glob("*.jar")):
            with zipfile.ZipFile(path) as archive:
                ids = identities(archive)
            row = {"path": str(path), "mods": ids, "sha256": sha256(path)}
            if any(item["id"] == "orderguard" for item in ids):
                row["reason"] = "explicit --release is sole OrderGuard input"; excluded.append(row)
            elif any(item["id"] == "immortal" for item in ids):
                if core is None:
                    core = path.resolve(); metadata.append(row)
                elif path.resolve() != core:
                    row["reason"] = "explicit/first actual core is sole raw core"; excluded.append(row)
            else:
                selected.append(path.resolve()); metadata.append(row)
        if core is None:
            raise ValueError("No actual immortal core found; specify --core")
        resources = [release, core, *selected]
        nested = []
        def extract_nested(data, owner, depth=0):
            if depth > 8:
                raise ValueError("Jar-in-Jar nesting exceeds 8: " + owner)
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                meta = "META-INF/jarjar/metadata.json"
                if meta not in archive.namelist():
                    return
                for row in json.loads(archive.read(meta)).get("jars", []):
                    member = row["path"]
                    blob = archive.read(member)
                    digest = hashlib.sha256(blob).hexdigest()
                    target = output / "nested" / (digest + ".jar")
                    target.parent.mkdir(parents=True, exist_ok=True)
                    if not target.exists() or sha256(target) != digest:
                        target.write_bytes(blob)
                    nested.append({"owner": owner, "member": member, "path": str(target), "sha256": digest})
                    resources.append(target)
                    extract_nested(blob, owner + "!/" + member, depth + 1)
        for path in [core, *selected]:
            with zipfile.ZipFile(path) as archive:
                if "META-INF/jarjar/metadata.json" in archive.namelist():
                    extract_nested(path.read_bytes(), str(path))
        # Resource precedence is explicit and auditable. Duplicate installed classes
        # are reported; this cannot reproduce Forge's duplicate-mod rejection/election.
        first = {}; duplicates = {}
        for path in resources:
            with zipfile.ZipFile(path) as archive:
                for name in archive.namelist():
                    if not name.endswith(".class") or name == "module-info.class":
                        continue
                    if name in first:
                        duplicates.setdefault(name, [first[name]]).append(str(path))
                    else:
                        first[name] = str(path)
        game_resources = [libraries / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar",
                          *sorted((libraries / "net/minecraftforge/forge").rglob("*-universal.jar"))]
        resources.extend(path.resolve() for path in game_resources if path.is_file())
        summary.update(core=str(core), coreSha256=sha256(core), installedArchives=metadata, excludedArchives=excluded,
                       nestedArchives=nested, infrastructureClasspath=list(map(str, infra)),
                       resourceArchives=list(map(str, resources)), duplicateClassCount=len(duplicates),
                       duplicateClasses=duplicates,
                       resourceOrder="explicit candidate; sole core; remaining installed top-level jars in Unicode filename order; declared nested jars; game/Forge resource-only jars")
        manifest = {"release": str(release), "mixinJar": str(explicit[0]), "modlauncherJar": str(explicit[1]),
                    "expectLegacyFailure": legacy, "resourceArchives": list(map(str, resources))}
        manifest_file = output / "input.json"
        manifest_file.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        classes = output / "classes"; classes.mkdir(exist_ok=True)
        cp = os.pathsep.join(map(str, [classes, *infra]))
        javac = args.java_home / "bin/javac.exe"
        # javac supports UTF-8 argfiles under -J-Dfile.encoding=UTF-8; Java itself
        # gets direct process arguments to avoid Windows native @argfile decoding.
        compiler_args = ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", str(classes), str(HERE / "ModLauncherProviderHarness.java")]
        argfile = output / "javac-args.txt"
        argfile.write_text("\n".join('"' + value.replace("\\", "/").replace('"', '\\"') + '"' for value in compiler_args), encoding="utf-8")
        code = run([javac, "-J-Dfile.encoding=UTF-8", "@" + str(argfile)], output, output / "compile.log")
        summary["compileReturnCode"] = code
        if code:
            raise RuntimeError("Provider harness compilation failed")
        report = output / "provider-report.json"
        code = run([args.java_home / "bin/java.exe", "-Dfile.encoding=UTF-8", "-cp", cp,
                    "ModLauncherProviderHarness", manifest_file, report], output, output / "provider.log")
        summary["providerReturnCode"] = code
        if report.exists():
            summary["provider"] = json.loads(report.read_text(encoding="utf-8"))
        if code:
            raise RuntimeError("Provider preflight failed; inspect provider-report.json unsupportedAdapters")
        summary["status"] = "PASS"; result = 0
    except Exception as failure:
        summary["error"] = str(failure)
        print(type(failure).__name__ + ": " + str(failure), file=sys.stderr, flush=True)
    finally:
        summary_file = output / "summary.json"
        summary_file.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("PROVIDER SUMMARY", summary["status"], summary_file, flush=True)
    return result


if __name__ == "__main__":
    raise SystemExit(main())
