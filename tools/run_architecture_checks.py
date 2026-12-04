"""Required architecture checks bound to one core, candidate and source snapshot.

This supplements verify_workflow's existing logic/Mixin/matrix/release groups.
Every required child must pass, including its subgroups. Source harnesses retain
their controlled-port scope; this runner does not claim a live Forge acceptance.
"""
from pathlib import Path
import argparse
import json
import os
import re
import sys
import zipfile

from core_input import PROJECT, describe_core, sha256_file
from verify_workflow import execute, now, source_snapshot, write_json

SOURCE_ROOT = PROJECT / "src/main/java"
PACKAGE = "com/immortaladdon/orderguard/"
CHECKS = ("login-forge", "login-sessions", "content-architecture", "content-transport",
          "content-catalog", "compat-golden", "compat-command", "config-schema")


def stage_specs(args, output):
    common = ["--java-home", args.java_home]
    login = [*common, "--gradle-home", args.gradle_home, "--core", args.core, "--release", args.release]
    source = [*common, "--source-root", SOURCE_ROOT]
    specs = [
        ("login-forge", "run_login_checks.py", login, "RELEASE", True),
        ("login-sessions", "run_login_session_checks.py", login, "RELEASE", True),
        ("content-architecture", "run_content_architecture_checks.py", source, "PRODUCTION_SOURCE", False),
        ("content-transport", "run_content_transport_checks.py", source, "PRODUCTION_SOURCE", False),
        ("content-catalog", "run_content_catalog_checks.py", source, "PRODUCTION_SOURCE", False),
        ("compat-golden", "run_compat_golden.py", [*common, "--release", args.release], "RELEASE", False),
        ("compat-command", "run_compat_command_checks.py", [*common, "--release", args.release], "RELEASE", False),
        ("config-schema", "run_config_schema_checks.py",
         [*common, "--source", SOURCE_ROOT / PACKAGE / "OrderGuardConfig.java"], "PRODUCTION_SOURCE", False),
    ]
    for name, script, options, mode, uses_core in specs:
        folder = output / name
        summary = folder / "summary.json"
        command = [sys.executable, PROJECT / "tools" / script, *options, "--output-dir", folder]
        if name != "config-schema":
            command += ["--summary", summary]
        yield {"name": name, "script": PROJECT / "tools" / script, "command": command,
               "folder": folder, "summary": summary, "mode": mode, "usesCore": uses_core}


def source_class_closure(release, snapshot):
    """Outer production class names must match current Java source identities."""
    expected = set()
    for item in snapshot["files"]:
        relative = item["path"]
        if not relative.startswith("src/main/java/") or not relative.endswith(".java") or not item["sha256"]:
            continue
        file = PROJECT / relative
        if file.stem in {"module-info", "package-info"}:
            continue
        text = file.read_text(encoding="utf-8")
        package = re.search(r"^\s*package\s+([\w.]+)\s*;", text, re.M)
        if not package:
            raise ValueError("Production source lacks a package declaration: " + relative)
        expected.add(package.group(1).replace(".", "/") + "/" + file.stem)
    with zipfile.ZipFile(release) as archive:
        class_names = {name[:-6] for name in archive.namelist() if name.endswith(".class")}
        packaged = {name.split("$", 1)[0] for name in class_names}
    missing, stale = sorted(expected - class_names), sorted(packaged - expected)
    if not expected or missing or stale:
        raise ValueError("Production source/release class mismatch: " + json.dumps({"missing": missing, "staleOrForeign": stale}, ensure_ascii=False))
    return {"productionOuterClasses": len(expected), "packagedOuterClasses": len(packaged),
            "reason": "Every current production outer class is packaged; every packaged outer class has current source."}


def validate_inputs(detail, spec, snapshot):
    """Accept persistent sources and this run's explicitly generated port inputs."""
    frozen = {(PROJECT / item["path"]).resolve(): item["sha256"] for item in snapshot["files"] if item["sha256"]}
    records = []
    for key in ("sourceInputs", "sources", "transportSources", "generatedPorts", "generatedStubs"):
        if isinstance(detail.get(key), list):
            records.extend(detail[key])
    if not records:
        raise ValueError("Harness did not record its real source inputs")
    records.append({"path": str(spec["script"]), "sha256": sha256_file(spec["script"])})
    validated = {}
    generated_roots = [spec["folder"] / name for name in ("generated", "ports", "stubs")]
    for record in records:
        if not isinstance(record, dict) or not isinstance(record.get("path"), str) or not re.fullmatch(r"[0-9a-f]{64}", record.get("sha256", "")):
            raise ValueError("Malformed source input record")
        path = Path(record["path"]).resolve(strict=True)
        digest = sha256_file(path)
        if digest != record["sha256"]:
            raise ValueError("Harness input SHA-256 differs from actual file: " + str(path))
        if path in frozen:
            if digest != frozen[path]:
                raise ValueError("Harness input changed after the source snapshot: " + str(path))
            role = "production" if path.is_relative_to(SOURCE_ROOT) else "persistent-tool-or-oracle"
        elif path.suffix == ".java" and any(path.is_relative_to(root) for root in generated_roots):
            role = "generated-controlled-port"
        else:
            raise ValueError("Required harness depends on an unfrozen/draft/build-only source: " + str(path))
        validated[str(path)] = {"path": str(path), "sha256": digest, "role": role}
    if spec["mode"] == "PRODUCTION_SOURCE" and not any(item["role"] == "production" for item in validated.values()):
        raise ValueError("Source harness did not record any frozen production input")
    if "sourceRoot" in detail and Path(detail["sourceRoot"]).resolve() != SOURCE_ROOT.resolve():
        raise ValueError("Harness used a source tree other than the active production tree")
    if spec["name"] == "config-schema" and Path(detail.get("source", "")).resolve() != (SOURCE_ROOT / PACKAGE / "OrderGuardConfig.java").resolve():
        raise ValueError("Config harness did not use the active production config")
    return list(validated.values())


def required_child_status(detail):
    if detail.get("status") not in {"PASS", "FAIL", "SKIP"}:
        raise ValueError("Harness summary must declare PASS, FAIL or SKIP")
    if detail["status"] != "PASS":
        return detail["status"]
    children = [child for key in ("groups", "checks", "steps") if isinstance(detail.get(key), list)
                for child in detail[key]]
    statuses = [required_child_status(child) for child in children]
    if "FAIL" in statuses:
        return "FAIL"
    if "SKIP" in statuses or detail.get("coverage") == "PARTIAL" or detail.get("complete") is False:
        return "SKIP"
    return "PASS"


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--release", type=Path, required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--summary", type=Path)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--gradle-home", type=Path, default=Path("D:/gradle-home"))
    parser.add_argument("--expected-source-tree-sha256", help="workflow's snapshot taken before building this candidate")
    return parser.parse_args()


def main():
    args = parse_args()
    output = args.output_dir.resolve()
    if any(output.is_relative_to(PROJECT / name) for name in ("src", "tools")):
        raise ValueError("Evidence must stay outside production/tool inputs")
    output.mkdir(parents=True, exist_ok=True)
    if any(output.iterdir()):
        raise FileExistsError("Architecture checks require a new, empty output directory: " + str(output))
    summary = (args.summary or output / "summary.json").resolve()
    groups = [{"name": name, "status": "SKIP", "reason": "not reached"} for name in ("source-release-closure", *CHECKS, "input-integrity")]
    result = {"schemaVersion": 1, "status": "FAIL", "startedAt": now(), "scope": "required-offline-architecture",
              "groups": groups, "externalCoverage": [{"name": "sorting-metadata", "owner": "verify_workflow/logic-and-core/SortingMetadataHarness"}],
              "limitations": ["Content/config source harnesses use isolated ports and are explicitly recorded as source checks.",
                              "No client, dedicated server, network socket or world is started by this runner.",
                              "A matching source/candidate pair is established by the enclosing build workflow, not by source class-name closure alone."]}
    by_name = {group["name"]: group for group in groups}
    current = None
    write_json(summary, result)
    try:
        args.core, args.release = args.core.resolve(strict=True), args.release.resolve(strict=True)
        args.java_home, args.gradle_home = args.java_home.absolute(), args.gradle_home.absolute()
        core = describe_core(args.core, require_supported=True)
        release_sha = sha256_file(args.release)
        before = source_snapshot()
        if args.expected_source_tree_sha256 and before["sourceTreeSha256"] != args.expected_source_tree_sha256:
            raise ValueError("Architecture inputs differ from the workflow source snapshot")
        write_json(output / "source-state.json", before)
        result.update(core=core, release=str(args.release), releaseSha256=release_sha,
                      sourceTreeSha256=before["sourceTreeSha256"], sourceSnapshot=str(output / "source-state.json"),
                      sourceArtifactRelationship="WORKFLOW_SNAPSHOT_MATCHED" if args.expected_source_tree_sha256 else "NOT_ESTABLISHED_BY_THIS_RUNNER")
        env = dict(os.environ, JAVA_HOME=str(args.java_home), GRADLE_USER_HOME=str(args.gradle_home),
                   JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8", PYTHONUTF8="1")
        current = by_name["source-release-closure"]
        current.update(status="RUNNING", startedAt=now())
        current.pop("reason", None)
        current.update(source_class_closure(args.release, before), status="PASS")
        write_json(summary, result)
        for spec in stage_specs(args, output):
            current = by_name[spec["name"]]
            current.update(status="RUNNING", startedAt=now(), inputMode=spec["mode"], coreUse="DIRECT" if spec["usesCore"] else "CONTEXT_ONLY")
            current.pop("reason", None)
            write_json(summary, result)
            current.update(execute(spec["command"], output / (spec["name"] + ".log"), env))
            if not spec["summary"].is_file():
                raise ValueError("Harness did not write its required summary: " + str(spec["summary"]))
            detail = json.loads(spec["summary"].read_text(encoding="utf-8"))
            current.update(summary=str(spec["summary"]), summarySha256=sha256_file(spec["summary"]), details=detail)
            current["status"] = "FAIL" if current["returnCode"] else required_child_status(detail)
            if current["status"] != "PASS":
                current["reason"] = detail.get("reason", "Required child or child subcase did not pass")
                raise RuntimeError(spec["name"] + ": " + current["reason"])
            current["sourceInputs"] = validate_inputs(detail, spec, before)
            if spec["mode"] == "RELEASE" and (detail.get("executionMode") != "RELEASE" or detail.get("releaseSha256") != release_sha):
                raise ValueError("Harness did not execute the frozen candidate: " + spec["name"])
            if spec["usesCore"] and any(detail.get("core", {}).get(key) != core[key] for key in ("path", "sha256", "profile")):
                raise ValueError("Harness core provenance differs from the selected core: " + spec["name"])
            write_json(summary, result)
        current = by_name["input-integrity"]
        current.update(status="RUNNING", startedAt=now())
        current.pop("reason", None)
        if source_snapshot()["sourceTreeSha256"] != before["sourceTreeSha256"]:
            raise ValueError("Production/tool inputs changed while architecture checks ran")
        if sha256_file(args.core) != core["sha256"] or sha256_file(args.release) != release_sha:
            raise ValueError("Core or candidate changed while architecture checks ran")
        for group in groups:
            if group.get("summary") and sha256_file(group["summary"]) != group["summarySha256"]:
                raise ValueError("Child summary changed during verification: " + group["name"])
            for item in group.get("sourceInputs", []):
                if sha256_file(item["path"]) != item["sha256"]:
                    raise ValueError("Child input changed during verification: " + item["path"])
        current.update(status="PASS", reason="core, release, production/tool sources and recorded child inputs remained unchanged")
        result.update(status="PASS", coverage="COMPLETE")
    except (Exception, KeyboardInterrupt) as failure:
        result["error"] = type(failure).__name__ + ": " + str(failure)
        if current is not None and current["status"] != "SKIP":
            current.update(status="FAIL", reason=str(failure))
        for group in groups:
            if group.get("reason") == "not reached":
                group["reason"] = "not run after earlier architecture check failure"
        print(result["error"], file=sys.stderr, flush=True)
    finally:
        result["finishedAt"] = now()
        write_json(summary, result)
        for group in groups:
            print(group["status"], group["name"], group.get("reason", ""), flush=True)
        print("ARCHITECTURE SUMMARY", summary, result["status"], flush=True)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
