"""Real Forge login event/predicate/queue checks, independent of a Minecraft world."""
from pathlib import Path
import argparse
import json
import os
import subprocess
import sys

from core_input import PROJECT, GAME, DEFAULT_CORE, describe_core, sha256_file


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path("D:/gradle-home"))
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE)
    input_group = parser.add_mutually_exclusive_group()
    input_group.add_argument("--release", type=Path, help="candidate containing production LoginPolicy, when integrated")
    input_group.add_argument("--policy-source", type=Path, help="explicit draft source before production integration")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/audit-checks/login")
    parser.add_argument("--summary", type=Path)
    parser.add_argument("--forge-versions", nargs="+", default=["47.4.23", "47.4.28"])
    args = parser.parse_args()
    out = args.output_dir.resolve()
    out.mkdir(parents=True, exist_ok=True)
    report = (args.summary or out / "summary.json").resolve()
    summary = {"status": "FAIL", "scope": "ACTUAL_FORGE_EVENTS_PREDICATES_AND_QUEUE_WITH_ORIGINAL_FORGE_TRANSFORMERS", "groups": [], "limitations": [
        "Actual Forge events, registry predicates and Minecraft FIFO work queue run in isolated JVMs",
        "No game startup, world, live network socket, client gameplay or multiplayer acceptance",
        "Custom payload decoders may execute before their handlers enqueue; FIFO does not prove every DLC decoder safe"
    ]}
    try:
        summary["core"] = describe_core(args.core)
        libraries = GAME.parents[1] / "libraries"
        version = json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
        runtime = [libraries / entry["downloads"]["artifact"]["path"] for entry in version["libraries"]
                   if entry.get("downloads", {}).get("artifact", {}).get("path")]
        runtime = [path for path in runtime if path.is_file()]
        if args.release:
            release = args.release.resolve(strict=True)
            summary.update(release=str(release), releaseSha256=sha256_file(release))
        else:
            release = None
        source = args.policy_source or PROJECT / "src/main/java/com/immortaladdon/orderguard/net/LoginPolicy.java"
        if not release and not source.is_file():
            raise FileNotFoundError("Pass --policy-source for a draft, or --release after integration: " + str(source))
        summary["executionMode"] = "RELEASE" if release else "EXPLICIT_SOURCE" if args.policy_source else "PRODUCTION_SOURCE"
        if not release:
            summary["sources"] = [{"path": str(path.resolve()), "sha256": sha256_file(path)}
                                  for path in [source, source.with_name("LoginPayloadProbe.java"), source.with_name("LoginTransportHealth.java")]
                                  if path.is_file()]
        manifest_path = PROJECT / "tools/login_check_sources.json"
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        sources = [] if release else [source.with_name(Path(name).name) for name in manifest["policy"]]
        if any(not path.is_file() for path in sources):
            raise FileNotFoundError("Login policy source manifest is incomplete")
        summary["sourceInputs"] = [{"path": str(path.resolve()), "sha256": sha256_file(path),
                                    "role": "draft" if args.policy_source and path in sources else "production" if path in sources else "tool"}
                                   for path in [*sources, *(PROJECT / name for name in manifest["policyTools"]),
                                                manifest_path, Path(__file__).resolve(), PROJECT / "tools/core_input.py"]]
        env = dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8")

        def run(group, name, command, cwd):
            log = cwd / (name + ".log")
            result = subprocess.run(list(map(str, command)), cwd=cwd, env=env, capture_output=True,
                                    text=True, encoding="utf-8", errors="replace")
            log.write_text(result.stdout + result.stderr, encoding="utf-8")
            group.setdefault("steps", []).append({"name": name, "status": "PASS" if result.returncode == 0 else "FAIL",
                                                  "returncode": result.returncode, "log": str(log)})
            if result.returncode:
                print((result.stdout + result.stderr)[-6500:], file=sys.stderr)
                raise subprocess.CalledProcessError(result.returncode, command)
            print("PASS", group["name"], name, flush=True)
            return result.stdout

        for forge_version in args.forge_versions:
            folder = out / forge_version
            folder.mkdir(parents=True, exist_ok=True)
            group = {"name": "LoginForge-" + forge_version, "status": "FAIL", "scope": "actual event/predicate/queue and bytecode timing"}
            summary["groups"].append(group)
            forge = libraries / f"net/minecraftforge/forge/1.20.1-{forge_version}/forge-1.20.1-{forge_version}-universal.jar"
            minecraft = args.gradle_home / f"caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-{forge_version}/forge-1.20.1-{forge_version}-srg.jar"
            if not forge.is_file() or not minecraft.is_file():
                group.update(status="SKIP", reason="Required local Forge/patched Minecraft fixture absent")
                continue
            group.update(forge=str(forge), forgeSha256=sha256_file(forge), minecraft=str(minecraft), minecraftSha256=sha256_file(minecraft))
            fml = [libraries / f"net/minecraftforge/{name}/1.20.1-{forge_version}/{name}-1.20.1-{forge_version}.jar"
                   for name in ["fmlcore", "javafmllanguage"]]
            # Source-mode classes must never shadow a later candidate in a reused output folder.
            classes = folder / ("release-classes-" + summary["releaseSha256"][:16] if release else "source-classes")
            classes.mkdir(exist_ok=True)
            fixture = folder / "forge-fixture"
            paths = [classes, *([release] if release else []), forge, minecraft, *fml, *runtime]
            cp = os.pathsep.join(map(str, paths))
            params = ["-encoding", "UTF-8", "-proc:none", "-cp", cp, "-d", classes, PROJECT / "tools/LoginForgeHarness.java"]
            if not release:
                params.extend(path.resolve() for path in sources)
            argfile = folder / "javac-args.txt"
            argfile.write_text("\n".join('"' + str(item).replace("\\", "/").replace('"', '\\"') + '"' for item in params), encoding="utf-8")
            run(group, "compile", [args.java_home / "bin/javac.exe", "@" + str(argfile)], folder)
            run(group, "prepare", [args.java_home / "bin/java.exe", "-cp", cp, "LoginForgeHarness", "--prepare", forge, minecraft, fixture], folder)
            result = run(group, "events", [args.java_home / "bin/java.exe", "-cp", os.pathsep.join([str(fixture), cp]), "LoginForgeHarness",
                                           *(["--expect-artifact", release] if release else [])], folder)
            group.update(status="PASS", checks=sum(line.startswith("PASS ") for line in result.splitlines()))
        summary["status"] = "PASS" if summary["groups"] and all(group["status"] == "PASS" for group in summary["groups"]) else "FAIL"
        summary["coverage"] = "COMPLETE" if all(group["status"] == "PASS" for group in summary["groups"]) else "PARTIAL"
    except Exception as failure:
        summary["error"] = type(failure).__name__ + ": " + str(failure)
        print(summary["error"], file=sys.stderr)
    finally:
        report.parent.mkdir(parents=True, exist_ok=True)
        report.write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("LOGIN SUMMARY", report, summary["status"], flush=True)
    return 0 if summary["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
