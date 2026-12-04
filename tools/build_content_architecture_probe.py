"""Compile the developer-only content probe against an explicit API input and the installed SRG runtime."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess
import tempfile
import zipfile

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
SOURCE = PROJECT / "tools/validation/ContentArchitectureProbe.java"


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def api_digest(path):
    if path.is_file():
        return digest(path)
    entries = [(file.relative_to(path).as_posix(), digest(file)) for file in sorted(path.rglob("*.class"))]
    if not entries:
        raise ValueError("API class directory is empty: " + str(path))
    return hashlib.sha256(json.dumps(entries, separators=(",", ":")).encode("utf-8")).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--api", type=Path, action="append", required=True,
                        help="Candidate release JAR or explicit API class directory; may repeat for draft compilation")
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/content-runtime-probe")
    parser.add_argument("--summary", type=Path)
    args = parser.parse_args()
    output = args.output_dir.resolve()
    output.mkdir(parents=True, exist_ok=True)
    result = {"schemaVersion": 1, "status": "FAIL", "scope": "developer-only SRG compilation; no Forge launch",
              "source": {"path": str(SOURCE), "sha256": digest(SOURCE)}, "api": []}
    try:
        api = [path.resolve(strict=True) for path in args.api]
        for path in api:
            result["api"].append({"path": str(path), "kind": "classes" if path.is_dir() else "jar",
                                  "sha256": api_digest(path)})
        libraries = GAME.parents[1] / "libraries"
        profile = json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
        runtime = [libraries / "net/minecraft/client/1.20.1-20230612.114412/client-1.20.1-20230612.114412-srg.jar"]
        for module in ["forge", "fmlcore", "javafmllanguage"]:
            suffix = "-universal" if module == "forge" else ""
            runtime.append(libraries / f"net/minecraftforge/{module}/1.20.1-47.4.23/{module}-1.20.1-47.4.23{suffix}.jar")
        for path in runtime:
            if not path.is_file():
                raise FileNotFoundError(path)
        jars = []
        for entry in profile["libraries"]:
            artifact = entry.get("downloads", {}).get("artifact", {}).get("path")
            if artifact and (libraries / artifact).is_file():
                jars.append(libraries / artifact)
        classpath = os.pathsep.join(map(str, [*api, *runtime, *jars]))
        with tempfile.TemporaryDirectory(prefix="compile-", dir=output) as temporary:
            classes = Path(temporary).resolve()
            if not classes.is_relative_to(output):
                raise ValueError("Compilation directory escaped the selected output")
            arguments = ["-encoding", "UTF-8", "-proc:none", "--release", "17", "-cp", classpath, "-d", classes, SOURCE]
            argfile = output / "compile.args"
            argfile.write_text("\n".join('"' + str(value).replace("\\", "/") + '"' for value in arguments), encoding="utf-8")
            with (output / "compile.log").open("w", encoding="utf-8") as log:
                subprocess.run([str(args.java_home / "bin/javac.exe"), "@" + str(argfile)], cwd=PROJECT,
                               env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"),
                               stdout=log, stderr=subprocess.STDOUT, check=True)
            probe = output / "orderguard-content-validation.jar"
            staged = classes / "probe.jar"
            with zipfile.ZipFile(staged, "w", zipfile.ZIP_DEFLATED) as archive:
                for path in sorted(classes.rglob("*.class")):
                    relative = path.relative_to(classes).as_posix()
                    if not relative.startswith("com/immortaladdon/orderguard/validation/content/ContentArchitectureProbe"):
                        raise AssertionError("Unexpected class in developer probe: " + relative)
                    archive.write(path, relative)
                archive.writestr("pack.mcmeta", json.dumps({"pack": {"pack_format": 15, "description": "Existing-world content validation only"}}))
                archive.writestr("META-INF/mods.toml", '''modLoader="javafml"
loaderVersion="[47,)"
license="MIT"
[[mods]]
modId="orderguard_content_validation"
version="0.0.1"
displayName="OrderGuard Content Architecture Validation"
displayTest="IGNORE_ALL_VERSION"
[[dependencies.orderguard_content_validation]]
modId="orderguard"
mandatory=true
versionRange="[0.3.24,)"
ordering="AFTER"
side="SERVER"
''')
            if digest(SOURCE) != result["source"]["sha256"]:
                raise ValueError("Probe source changed during compilation; previous probe retained")
            for entry in result["api"]:
                if api_digest(Path(entry["path"])) != entry["sha256"]:
                    raise ValueError("Candidate API input changed during compilation; previous probe retained")
            staged.replace(probe)
            result.update(status="PASS", jar=str(probe), sha256=digest(probe), bytes=probe.stat().st_size)
    except Exception as failure:
        result["error"] = type(failure).__name__ + ": " + str(failure)
        raise
    finally:
        summary = (args.summary or output / "summary.json").resolve()
        summary.parent.mkdir(parents=True, exist_ok=True)
        summary.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(json.dumps(result, ensure_ascii=False), flush=True)


if __name__ == "__main__":
    main()
