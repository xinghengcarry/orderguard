"""Provenance/exit-gate regressions at process boundaries; no Java or game."""
from pathlib import Path
from contextlib import redirect_stderr, redirect_stdout
from unittest.mock import patch
import argparse
import io
import json
import tempfile
import unittest
import zipfile

import run_architecture_checks as checks


class ArchitectureGateTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="orderguard-architecture-gates-")
        self.addCleanup(self.temporary.cleanup)
        self.project = Path(self.temporary.name)
        self.source_root = self.project / "src/main/java"
        self.source = self.source_root / checks.PACKAGE / "OrderGuardConfig.java"
        self.source.parent.mkdir(parents=True)
        self.source.write_text("package com.immortaladdon.orderguard; public class OrderGuardConfig {}", encoding="utf-8")
        self.core = self.project / "core.jar"
        self.core.write_bytes(b"controlled-core")
        self.release = self.project / "candidate.jar"
        self.write_candidate("com/immortaladdon/orderguard/OrderGuardConfig.class")
        self.output = self.project / "evidence"
        for name in ("run_login_checks.py", "run_login_session_checks.py", "run_content_architecture_checks.py",
                     "run_content_transport_checks.py", "run_content_catalog_checks.py", "run_compat_golden.py", "run_compat_command_checks.py", "run_config_schema_checks.py"):
            script = self.project / "tools" / name
            script.parent.mkdir(exist_ok=True)
            script.write_text("# controlled process boundary\n", encoding="utf-8")
        self.core_record = {"path": str(self.core.resolve()), "sha256": checks.sha256_file(self.core), "profile": "controlled"}
        self.snapshot = {"sourceTreeSha256": "1" * 64, "files": [
            {"path": path.relative_to(self.project).as_posix(), "sha256": checks.sha256_file(path)}
            for root in (self.project / "src", self.project / "tools") for path in root.rglob("*") if path.is_file()]}
        self.calls = []

    def write_candidate(self, *names):
        with zipfile.ZipFile(self.release, "w") as archive:
            for name in names:
                archive.writestr(name, b"class-name fixture, not executable")

    def options(self):
        return argparse.Namespace(core=self.core, release=self.release, output_dir=self.output, summary=None,
                                  java_home=self.project / "java", gradle_home=self.project / "gradle",
                                  expected_source_tree_sha256=self.snapshot["sourceTreeSha256"])

    def run_gate(self, fault=None, snapshot_change=False):
        def execute(command, log, env):
            argv = list(map(str, command))
            self.calls.append(argv)
            folder = Path(argv[argv.index("--output-dir") + 1])
            folder.mkdir(parents=True)
            detail = {"status": "PASS", "sourceInputs": [{"path": str(self.source), "sha256": checks.sha256_file(self.source)}],
                      "executionMode": "RELEASE" if "--release" in argv else "PRODUCTION_SOURCE"}
            if "--source-root" in argv:
                detail["sourceRoot"] = str(self.source_root)
            if "--source" in argv:
                detail["source"] = str(self.source)
            if "--release" in argv:
                detail["releaseSha256"] = checks.sha256_file(self.release)
            if "--core" in argv:
                detail["core"] = dict(self.core_record)
            outcome = fault(log.stem, detail) if fault else None
            if outcome != "missing-summary":
                checks.write_json(folder / "summary.json", detail)
            log.write_text("controlled child boundary\n", encoding="utf-8")
            return {"returnCode": 23 if outcome == "nonzero" else 0, "log": str(log), "command": argv}

        snapshots = [self.snapshot, {**self.snapshot, "sourceTreeSha256": "2" * 64}] if snapshot_change else [self.snapshot, self.snapshot]
        with patch.object(checks, "PROJECT", self.project), patch.object(checks, "SOURCE_ROOT", self.source_root), \
                patch.object(checks, "parse_args", return_value=self.options()), \
                patch.object(checks, "describe_core", return_value=self.core_record), \
                patch.object(checks, "source_snapshot", side_effect=snapshots), \
                patch.object(checks, "execute", side_effect=execute), \
                redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
            code = checks.main()
        return code, json.loads((self.output / "summary.json").read_text(encoding="utf-8"))

    def test_all_required_groups_pass_and_bind_inputs(self):
        code, report = self.run_gate()
        self.assertEqual((code, report["status"], report["coverage"]), (0, "PASS", "COMPLETE"))
        self.assertEqual(len(self.calls), 8)
        self.assertEqual(report["sourceArtifactRelationship"], "WORKFLOW_SNAPSHOT_MATCHED")
        self.assertTrue(all(group["status"] == "PASS" for group in report["groups"]))
        command = next(argv for argv in self.calls if Path(argv[1]).name == "run_compat_command_checks.py")
        self.assertEqual(command[command.index("--release") + 1], str(self.release))
        self.assertIn("--java-home", command)
        self.assertIn("--summary", command)

    def test_compat_command_is_required_and_cannot_skip(self):
        def fault(name, detail):
            if name == "compat-command":
                detail["steps"] = [{"status": "SKIP", "name": "command-bytecode"}]
        code, report = self.run_gate(fault)
        group = next(group for group in report["groups"] if group["name"] == "compat-command")
        self.assertEqual((code, report["status"], group["status"]), (1, "FAIL", "SKIP"))
        self.assertEqual(len(self.calls), 7)

    def test_compat_command_requires_frozen_release_identity(self):
        def fault(name, detail):
            if name == "compat-command": detail["executionMode"] = "PRODUCTION_SOURCE"
        code, report = self.run_gate(fault)
        self.assertEqual(code, 1)
        self.assertIn("frozen candidate: compat-command", report["error"])

    def test_compat_command_controlled_generated_ports_are_accepted(self):
        def fault(name, detail):
            if name == "compat-command":
                generated = self.output / name / "stubs/CommandPort.java"
                generated.parent.mkdir(parents=True)
                generated.write_text("class CommandPort {}", encoding="utf-8")
                detail["generatedPorts"] = [{"path": str(generated), "sha256": checks.sha256_file(generated)}]
        code, report = self.run_gate(fault)
        group = next(group for group in report["groups"] if group["name"] == "compat-command")
        self.assertEqual((code, group["status"]), (0, "PASS"))
        self.assertTrue(any(item["role"] == "generated-controlled-port" for item in group["sourceInputs"]))

    def test_required_child_skip_cannot_pass(self):
        def fault(name, detail):
            detail["groups"] = [{"status": "SKIP", "name": "missing-forge"}]
        code, report = self.run_gate(fault)
        self.assertEqual((code, report["status"]), (1, "FAIL"))
        self.assertEqual(report["groups"][1]["status"], "SKIP")
        self.assertEqual(len(self.calls), 1)

    def test_nested_required_step_skip_cannot_pass(self):
        def fault(name, detail):
            detail["groups"] = [{"status": "PASS", "steps": [{"status": "SKIP", "name": "events"}]}]
        code, report = self.run_gate(fault)
        self.assertEqual((code, report["status"], report["groups"][1]["status"]), (1, "FAIL", "SKIP"))

    def test_missing_nested_status_cannot_pass(self):
        def fault(name, detail):
            detail["groups"] = [{"name": "missing-state"}]
        code, report = self.run_gate(fault)
        self.assertEqual((code, report["groups"][1]["status"]), (1, "FAIL"))

    def test_missing_summary_cannot_pass(self):
        code, report = self.run_gate(lambda name, detail: "missing-summary")
        self.assertEqual((code, report["groups"][1]["status"]), (1, "FAIL"))
        self.assertIn("required summary", report["error"])

    def test_wrong_candidate_identity_cannot_pass(self):
        def fault(name, detail):
            detail["releaseSha256"] = "0" * 64
        code, report = self.run_gate(fault)
        self.assertEqual(code, 1)
        self.assertIn("frozen candidate", report["error"])

    def test_draft_input_cannot_pass(self):
        draft = self.project / "build/architecture-drafts/Old.java"
        draft.parent.mkdir(parents=True)
        draft.write_text("class Old {}", encoding="utf-8")
        def fault(name, detail):
            detail["sourceInputs"] = [{"path": str(draft), "sha256": checks.sha256_file(draft)}]
        code, report = self.run_gate(fault)
        self.assertEqual(code, 1)
        self.assertIn("draft/build-only source", report["error"])

    def test_input_hash_lie_cannot_pass(self):
        def fault(name, detail):
            detail["sourceInputs"][0]["sha256"] = "0" * 64
        code, report = self.run_gate(fault)
        self.assertEqual(code, 1)
        self.assertIn("differs from actual", report["error"])

    def test_source_tree_drift_cannot_pass(self):
        code, report = self.run_gate(snapshot_change=True)
        self.assertEqual(code, 1)
        self.assertEqual(report["groups"][-1]["status"], "FAIL")

    def test_removed_or_moved_class_is_rejected(self):
        self.write_candidate("com/immortaladdon/orderguard/OrderGuardConfig.class", "com/immortaladdon/orderguard/sort/Old.class")
        code, report = self.run_gate()
        self.assertEqual(code, 1)
        self.assertIn("staleOrForeign", report["error"])
        self.assertEqual(self.calls, [])

    def test_missing_new_class_is_rejected(self):
        self.write_candidate("com/immortaladdon/orderguard/sort/Old.class")
        code, report = self.run_gate()
        self.assertEqual(code, 1)
        self.assertIn("missing", report["error"])

    def test_inner_class_does_not_substitute_for_its_missing_outer_class(self):
        self.write_candidate("com/immortaladdon/orderguard/OrderGuardConfig$Inner.class")
        code, report = self.run_gate()
        self.assertEqual(code, 1)
        self.assertIn("missing", report["error"])

    def test_old_evidence_is_not_reused(self):
        self.output.mkdir()
        (self.output / "summary.json").write_text('{"status":"PASS"}', encoding="utf-8")
        with self.assertRaises(FileExistsError):
            self.run_gate()


if __name__ == "__main__":
    unittest.main(verbosity=2)
