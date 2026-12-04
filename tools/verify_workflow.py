"""Build and verify one explicit core/candidate, retaining each harness's own scope.

This is an offline workflow. Live client, dedicated-server and multiplayer
acceptance are separate, explicitly skipped groups; no world or installation
is created or modified here.
"""
from pathlib import Path
from datetime import datetime, timezone, timedelta
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import time
import zipfile

from core_input import PROJECT, describe_core, sha256_file

ZONE = timezone(timedelta(hours=8))
SOURCE_SCOPES = ["src", "tools", "build.gradle", "gradle.properties", "settings.gradle",
                 "gradlew", "gradlew.bat", "gradle"]
OFFLINE_GROUPS = ["build", "logic-and-core", "actual-mixin", "core-matrix", "architecture-contracts", "release-jar", "input-integrity"]
RUNTIME_GROUPS = ["client-runtime", "dedicated-runtime", "multiplayer"]


def now():
    return datetime.now(ZONE).isoformat(timespec="seconds")


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    temporary.replace(path)


def git(*args):
    return subprocess.run(["git", *args], cwd=PROJECT, capture_output=True, check=True).stdout


def source_snapshot():
    paths = sorted(set(p for p in git("ls-files", "-z", "--cached", "--others", "--exclude-standard",
                                      "--", *SOURCE_SCOPES).decode("utf-8").split("\0") if p))
    files = []
    for relative in paths:
        file = PROJECT / relative
        files.append({"path": relative, "sha256": sha256_file(file) if file.is_file() else None})
    encoded = json.dumps(files, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    # Preserve NUL-delimited status safely, including filenames with whitespace.
    status = git("status", "--porcelain=v1", "-z", "--untracked-files=all").decode("utf-8").split("\0")
    changes = []
    index = 0
    while index < len(status):
        row = status[index]
        index += 1
        if not row:
            continue
        change = {"status": row[:2], "path": row[3:]}
        if "R" in row[:2] or "C" in row[:2]:
            change["originalPath"] = status[index]
            index += 1
        changes.append(change)
    return {"revision": git("rev-parse", "HEAD").decode().strip(),
            "branch": git("branch", "--show-current").decode().strip(),
            "dirty": bool(changes), "changes": changes, "files": files,
            "sourceTreeSha256": hashlib.sha256(encoded).hexdigest(),
            "scopes": SOURCE_SCOPES}


def execute(command, log, env):
    """Stream a command without a shell pipeline and retain its exact argv."""
    print("RUN " + subprocess.list2cmdline(list(map(str, command))), flush=True)
    started = time.monotonic()
    with log.open("w", encoding="utf-8") as stream:
        process = subprocess.Popen(list(map(str, command)), cwd=PROJECT, env=env,
                                   stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                   text=True, encoding="utf-8", errors="replace")
        for line in process.stdout:
            stream.write(line)
            stream.flush()
            print(line, end="", flush=True)
        code = process.wait()
    return {"command": list(map(str, command)), "returnCode": code,
            "seconds": round(time.monotonic() - started, 3), "log": str(log)}


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True, help="one explicit raw core for compilation and all primary checks")
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path("D:/gradle-home"))
    parser.add_argument("--output-dir", type=Path, help="new, unique evidence directory (default build/verification/<time>)")
    parser.add_argument("--fixtures", type=Path, help="existing optional offline DLC fixtures, never installed")
    parser.add_argument("--matrix-core", action="append", nargs=3, default=[], metavar=("NAME", "PROFILE", "JAR"),
                        help="additional explicit raw core fixture; missing profiles remain SKIP")
    parser.add_argument("--compare-baseline", type=Path, help="previous release for layout/fingerprint equivalence")
    parser.add_argument("--compare-baseline-matrix", type=Path,
                        help="completed baseline matrix directory; require layout/fingerprint equality for every core profile")
    parser.add_argument("--build-mode", choices=["gradle", "workspace", "skip"], default="gradle")
    parser.add_argument("--skip-build-reason", help="required when reusing an existing candidate")
    parser.add_argument("--online", action="store_true", help="allow Gradle dependency downloads (offline by default)")
    parser.add_argument("--all-mixin-fixtures", action="store_true", help="require all historical optional targets; default checks installed targets")
    args = parser.parse_args()
    if args.build_mode == "skip" and not args.skip_build_reason:
        parser.error("--build-mode skip requires --skip-build-reason")
    return args


def main():
    args = parse_args()
    # Keep the explicitly configured Windows aliases (these may be junctions).
    # In particular, every wrapper invocation must spell -g D:/gradle-home.
    args.java_home = args.java_home.absolute()
    args.gradle_home = args.gradle_home.absolute()
    label = datetime.now(ZONE).strftime("%Y%m%d-%H%M%S-%f")
    out = (args.output_dir or PROJECT / "build/verification" / label).resolve()
    out.mkdir(parents=True, exist_ok=True)
    manifest_path = out / "verification.json"
    if any(out.iterdir()):
        raise FileExistsError("Verification requires a new, empty evidence directory: " + str(out))
    groups = [{"name": name, "status": "SKIP", "reason": "not reached"} for name in OFFLINE_GROUPS]
    groups += [{"name": name, "status": "SKIP", "reason": "offline verification; no live runtime started"} for name in RUNTIME_GROUPS]
    result = {"schemaVersion": 1, "startedAt": now(), "status": "RUNNING", "scope": "offline-release",
              "project": str(PROJECT), "groups": groups,
              "limitations": ["Offline harnesses and actual bytecode transformations do not replace live Forge lifecycle, client, server or multiplayer acceptance.",
                              "Optional fixtures and skipped subcases are recorded by their owning harness; PASS does not imply those subcases ran."]}
    by_name = {group["name"]: group for group in groups}
    current = None
    artifact = None
    env = dict(os.environ, JAVA_HOME=str(args.java_home),
               GRADLE_USER_HOME=str(args.gradle_home),
               JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8", PYTHONUTF8="1")
    write_json(manifest_path, result)
    try:
        core = describe_core(args.core, require_supported=True)
        result["core"] = core
        core_path = Path(core["path"])
        before = source_snapshot()
        write_json(out / "source-state.json", before)
        (out / "source.patch").write_bytes(git("diff", "--binary", "--no-ext-diff", "HEAD", "--", *SOURCE_SCOPES))
        with zipfile.ZipFile(out / "source-inputs.zip", "x", zipfile.ZIP_DEFLATED) as archive:
            for file in before["files"]:
                if file["sha256"] is not None:
                    archive.write(PROJECT / file["path"], file["path"])
        result["source"] = {key: before[key] for key in ["revision", "branch", "dirty", "changes", "sourceTreeSha256", "scopes"]}
        result["source"]["snapshot"] = str(out / "source-state.json")
        result["source"]["archive"] = str(out / "source-inputs.zip")
        result["source"]["archiveSha256"] = sha256_file(out / "source-inputs.zip")
        properties = dict(re.findall(r"^([^#\s=]+)=(.*)$", (PROJECT / "gradle.properties").read_text(encoding="utf-8"), re.M))
        version = properties["mod_version"].strip()
        java_version = subprocess.run([str(args.java_home / "bin/java.exe"), "-version"], capture_output=True,
                                      text=True, encoding="utf-8", errors="replace", check=True)
        java_text = java_version.stderr.strip() or java_version.stdout.strip()
        if not re.search(r'version "17[.\"]', java_text):
            raise ValueError("This Forge 1.20.1 workflow requires Java 17: " + java_text)
        result["build"] = {"mode": args.build_mode, "version": version,
                           "minecraft": properties["minecraft_version"], "forge": properties["forge_version"],
                           "javaHome": str(args.java_home), "javaVersion": java_text,
                           "gradleHome": str(args.gradle_home)}
        result["sourceArtifactRelationship"] = "UNVERIFIED_REUSED_CANDIDATE" if args.build_mode == "skip" else "CURRENT_BUILD_PENDING"
        print("CORE " + json.dumps(core, ensure_ascii=False), flush=True)
        candidate = PROJECT / "build/libs" / ("immortal-序衡." + version + ".jar")

        def stage(name, command, summary=None):
            nonlocal current
            current = name
            group = by_name[name]
            group.pop("reason", None)
            group.update(status="RUNNING", startedAt=now())
            write_json(manifest_path, result)
            group.update(execute(command, out / (name + ".log"), env))
            group["status"] = "PASS" if group["returnCode"] == 0 else "FAIL"
            if summary and summary.is_file():
                detail = json.loads(summary.read_text(encoding="utf-8"))
                group["summary"] = str(summary)
                group["details"] = detail
                if detail.get("status") == "SKIP" and group["returnCode"] == 0:
                    group.update(status="SKIP", reason=detail.get("reason", "child skipped this required verification group"))
                elif detail.get("status") != "PASS":
                    group["status"] = "FAIL"
                child_core = detail.get("core")
                if not isinstance(child_core, dict) or any(child_core.get(key) != core[key] for key in ["path", "sha256", "profile"]):
                    group.update(status="FAIL", reason="harness core provenance differs from workflow input")
                if artifact is not None:
                    checked_sha = detail.get("releaseSha256") or detail.get("sha256")
                    if checked_sha != artifact["sha256"]:
                        group.update(status="FAIL", reason="harness did not verify the frozen candidate SHA-256")
            elif summary:
                group.update(status="FAIL", reason="harness did not write its scope summary")
            write_json(manifest_path, result)
            if group["status"] != "PASS":
                raise RuntimeError("Required verification group did not pass: " + name)
            return group

        if args.build_mode == "gradle":
            command = [PROJECT / "gradlew.bat", "-g", args.gradle_home, "build", "--no-daemon",
                       "--max-workers=1", "--console=plain", "-PcoreJar=" + str(core_path),
                       "-PexpectedCoreSha256=" + core["sha256"]]
            if not args.online:
                command.append("--offline")
            stage("build", command)
            compile_record = PROJECT / "build/core-input.json"
            if not compile_record.is_file():
                raise RuntimeError("Gradle did not record actual compilation core: " + str(compile_record))
            actual = json.loads(compile_record.read_text(encoding="utf-8"))
            by_name["build"]["core"] = actual
            if any(actual.get(key) != core[key] for key in ["path", "sha256", "profile"]):
                raise RuntimeError("Gradle selected a different compilation core")
        elif args.build_mode == "workspace":
            stage("build", [sys.executable, PROJECT / "tools/build_workspace.py", "--core", core_path,
                            "--java-home", args.java_home, "--gradle-home", args.gradle_home,
                            "--expected-core-sha256", core["sha256"],
                            "--summary", out / "build-summary.json"], out / "build-summary.json")
        else:
            by_name["build"]["reason"] = args.skip_build_reason

        current = "build"
        if not candidate.is_file():
            raise FileNotFoundError(candidate)
        frozen = out / "candidate" / candidate.name
        frozen.parent.mkdir(exist_ok=True)
        shutil.copy2(candidate, frozen)
        artifact = {"path": str(frozen), "buildPath": str(candidate), "bytes": frozen.stat().st_size,
                    "sha256": sha256_file(frozen), "version": version}
        result["artifact"] = artifact
        if args.build_mode == "workspace":
            workspace_sha = by_name["build"]["details"].get("sha256")
            if workspace_sha != artifact["sha256"]:
                raise RuntimeError("Workspace build did not produce the frozen candidate SHA-256")
        if args.build_mode != "skip":
            result["sourceArtifactRelationship"] = "CURRENT_BUILD"
        write_json(manifest_path, result)
        command = [sys.executable, PROJECT / "tools/run_checks.py", "--core", core_path, "--release", frozen,
                   "--java-home", args.java_home, "--gradle-home", args.gradle_home,
                   "--output-dir", out / "logic", "--summary", out / "logic-summary.json"]
        if args.fixtures:
            command += ["--fixtures", args.fixtures.resolve()]
        if args.compare_baseline:
            command += ["--compare-baseline", args.compare_baseline.resolve()]
        stage("logic-and-core", command, out / "logic-summary.json")
        command = [sys.executable, PROJECT / "tools/run_self_mixin_checks.py", "--core", core_path,
                   "--release", frozen, "--java-home", args.java_home, "--output-dir", out / "mixin",
                   "--summary", out / "mixin-summary.json"]
        if not args.all_mixin_fixtures:
            command.append("--installed-only")
        if args.fixtures:
            command += ["--fixtures", args.fixtures.resolve()]
        stage("actual-mixin", command, out / "mixin-summary.json")
        command = [sys.executable, PROJECT / "tools/run_multicore_checks.py", "--core", core_path, "--release", frozen,
                   "--java-home", args.java_home, "--gradle-home", args.gradle_home,
                   "--output-dir", out / "matrix", "--summary", out / "matrix-summary.json"]
        for name, profile, path in args.matrix_core:
            command += ["--matrix-core", name, profile, str(Path(path).resolve())]
        if args.compare_baseline_matrix:
            command += ["--compare-baseline-matrix", args.compare_baseline_matrix.resolve()]
        stage("core-matrix", command, out / "matrix-summary.json")
        stage("architecture-contracts", [sys.executable, PROJECT / "tools/run_architecture_checks.py",
              "--core", core_path, "--release", frozen,
              "--java-home", args.java_home, "--gradle-home", args.gradle_home,
              "--expected-source-tree-sha256", before["sourceTreeSha256"],
              "--output-dir", out / "architecture", "--summary", out / "architecture-summary.json"],
              out / "architecture-summary.json")
        stage("release-jar", [sys.executable, PROJECT / "tools/verify_release.py", "--core", core_path,
                              "--jar", frozen, "--output", out / "release-summary.json"], out / "release-summary.json")
        current = "input-integrity"
        by_name[current].update(status="RUNNING", startedAt=now())
        by_name[current].pop("reason", None)
        after = source_snapshot()
        if before["sourceTreeSha256"] != after["sourceTreeSha256"]:
            raise RuntimeError("Source/build inputs changed while verification was running")
        if sha256_file(core_path) != core["sha256"]:
            raise RuntimeError("Core input changed while verification was running")
        if sha256_file(candidate) != artifact["sha256"] or sha256_file(frozen) != artifact["sha256"]:
            raise RuntimeError("Candidate changed while verification was running")
        by_name[current].update(status="PASS", reason="source, core and frozen release unchanged throughout checks")
        result["offlineCoverage"] = "PARTIAL" if any(
            group.get("status") == "SKIP" or group.get("details", {}).get("coverage") == "PARTIAL"
            or group.get("details", {}).get("complete") is False
            or any(child.get("status") == "SKIP" or child.get("coverage") == "PARTIAL"
                   for child in group.get("details", {}).get("groups", []))
            for group in groups if group["name"] in OFFLINE_GROUPS) else "COMPLETE"
        result["status"] = "PASS"
    except (Exception, KeyboardInterrupt) as error:
        result.update(status="FAIL", error=type(error).__name__ + ": " + str(error))
        if current:
            if by_name[current]["status"] != "SKIP":
                by_name[current].update(status="FAIL", reason=str(error))
        else:
            result["setupStatus"] = "FAIL"
        for group in groups:
            if group["status"] == "SKIP" and group.get("reason") == "not reached":
                group["reason"] = "not run after earlier workflow failure"
        print(result["error"], file=sys.stderr, flush=True)
    finally:
        result["finishedAt"] = now()
        write_json(manifest_path, result)
        for group in groups:
            print(group["status"] + " " + group["name"] + (": " + group["reason"] if group.get("reason") else ""), flush=True)
        print("VERIFICATION " + str(manifest_path), flush=True)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
