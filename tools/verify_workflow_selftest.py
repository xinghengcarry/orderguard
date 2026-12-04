"""Narrow offline regressions for verification manifests and provenance guards.

Uses real temporary Git/source snapshots and dummy candidate files. Core
selection, Java version output and child tool execution are substituted at
their process boundaries; no Gradle, Minecraft or installed data is touched.
"""
from pathlib import Path
from contextlib import redirect_stderr, redirect_stdout
from unittest.mock import patch
import argparse
import io
import json
import subprocess
import tempfile
import unittest
import zipfile

import verify_workflow as workflow


class WorkflowContractTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="orderguard-workflow-selftest-")
        self.addCleanup(self.temporary.cleanup)
        self.project = Path(self.temporary.name)
        self.evidence = self.project / "evidence"
        (self.project / "src").mkdir()
        (self.project / "tools").mkdir()
        self.source = self.project / "src/Fixture.java"
        self.source.write_text("final class Fixture {}\n", encoding="utf-8")
        self.original_source = self.source.read_bytes()
        (self.project / "tools/fixture.py").write_text("# process boundary fixture\n", encoding="utf-8")
        (self.project / "gradle.properties").write_text(
            "mod_version=0.3.24\nminecraft_version=1.20.1\nforge_version=47.4.28\n", encoding="utf-8")
        (self.project / ".gitignore").write_text("build/\nevidence/\n*.jar\n", encoding="utf-8")
        self.real_run = subprocess.run
        for args in [["init", "--quiet"], ["add", "."],
                     ["-c", "user.name=Workflow Selftest", "-c", "user.email=workflow-selftest@example.invalid",
                      "commit", "--quiet", "-m", "temporary verification fixture"]]:
            self.real_run(["git", *args], cwd=self.project, capture_output=True, check=True)
        self.core = self.project / "core.jar"
        self.core.write_bytes(b"controlled raw core")
        self.core_description = {"path": str(self.core.resolve()), "sha256": workflow.sha256_file(self.core),
                                 "profile": "public13-hotfix1"}
        self.candidate = self.project / "build/libs/immortal-序衡.0.3.24.jar"
        self.candidate.parent.mkdir(parents=True)
        self.candidate.write_bytes(b"controlled candidate")
        self.candidate_sha = workflow.sha256_file(self.candidate)
        self.calls = []

    def options(self, **changes):
        values = dict(output_dir=self.evidence, java_home=self.project / "java", gradle_home=self.project / "gradle",
                      core=self.core, build_mode="skip", skip_build_reason="controlled existing candidate",
                      online=False, fixtures=None, compare_baseline=None, compare_baseline_matrix=None,
                      all_mixin_fixtures=False, matrix_core=[])
        values.update(changes)
        return argparse.Namespace(**values)

    def run_workflow(self, fault=None, *, build_mode="skip", missing_core=False, compare_baseline_matrix=None):
        def run(command, *args, **kwargs):
            if Path(str(command[0])).name == "java.exe":
                return subprocess.CompletedProcess(command, 0, "", 'openjdk version "17.0.1"\n')
            return self.real_run(command, *args, **kwargs)

        def describe(*args, **kwargs):
            if missing_core:
                raise FileNotFoundError("controlled missing core")
            return dict(self.core_description)

        def execute(command, log, env):
            command = list(map(str, command))
            self.calls.append((log.stem, command, dict(env)))
            log.write_text("controlled tool execution\n", encoding="utf-8")
            detail = {"status": "PASS", "core": dict(self.core_description), "releaseSha256": self.candidate_sha}
            summary_flag = "--summary" if "--summary" in command else "--output" if "--output" in command else None
            summary = Path(command[command.index(summary_flag) + 1]) if summary_flag else None
            if log.stem == "build":
                if build_mode == "gradle":
                    workflow.write_json(self.project / "build/core-input.json", dict(self.core_description))
                else:
                    detail["sha256"] = self.candidate_sha
            outcome = fault(log.stem, detail, summary) if fault else None
            if outcome != "missing" and summary:
                if outcome == "malformed":
                    summary.write_text("{not JSON", encoding="utf-8")
                else:
                    workflow.write_json(summary, detail)
            return {"command": command, "returnCode": 19 if outcome == "nonzero" else 0,
                    "seconds": 0, "log": str(log)}

        transcript = io.StringIO()
        with patch.object(workflow, "PROJECT", self.project), \
                patch.object(workflow, "parse_args", return_value=self.options(build_mode=build_mode, compare_baseline_matrix=compare_baseline_matrix)), \
                patch.object(workflow, "describe_core", side_effect=describe), \
                patch.object(workflow, "execute", side_effect=execute), \
                patch.object(workflow.subprocess, "run", side_effect=run), \
                redirect_stdout(transcript), redirect_stderr(transcript):
            code = workflow.main()
        result = json.loads((self.evidence / "verification.json").read_text(encoding="utf-8"))
        return code, result

    def assert_failure(self, result, group=None):
        code, manifest = result
        self.assertEqual(code, 1)
        self.assertEqual(manifest["status"], "FAIL")
        self.assertTrue(manifest["error"])
        self.assertIn("finishedAt", manifest)
        if group:
            groups = {row["name"]: row for row in manifest["groups"]}
            self.assertEqual(groups[group]["status"], "FAIL")
        return manifest

    def test_all_skipped_without_provenance_cannot_pass(self):
        def fault(name, detail, summary):
            detail.clear()
            detail.update(status="SKIP", reason="all fixture subcases skipped")
        manifest = self.assert_failure(self.run_workflow(fault), "logic-and-core")
        self.assertEqual(len(self.calls), 1)
        self.assertTrue(all(row["status"] == "SKIP" for row in manifest["groups"] if row["name"] == "actual-mixin"))

    def test_required_skip_keeps_skip_and_fails_workflow(self):
        def fault(name, detail, summary):
            detail.update(status="SKIP", reason="required fixture not available")
        code, manifest = self.run_workflow(fault)
        self.assertEqual((code, manifest["status"]), (1, "FAIL"))
        group = next(row for row in manifest["groups"] if row["name"] == "logic-and-core")
        self.assertEqual(group["status"], "SKIP")
        self.assertEqual(group["reason"], "required fixture not available")

    def test_nonzero_child_preserves_failure_and_stops(self):
        result = self.run_workflow(lambda *args: "nonzero")
        manifest = self.assert_failure(result, "logic-and-core")
        groups = {row["name"]: row for row in manifest["groups"]}
        self.assertEqual(groups["logic-and-core"]["returnCode"], 19)
        self.assertEqual(groups["actual-mixin"]["status"], "SKIP")
        self.assertIn("earlier workflow failure", groups["actual-mixin"]["reason"])

    def test_missing_child_summary_fails(self):
        self.assert_failure(self.run_workflow(lambda *args: "missing"), "logic-and-core")

    def test_malformed_child_summary_fails(self):
        manifest = self.assert_failure(self.run_workflow(lambda *args: "malformed"), "logic-and-core")
        self.assertIn("JSONDecodeError", manifest["error"])

    def test_wrong_candidate_sha_fails(self):
        def fault(name, detail, summary):
            detail["releaseSha256"] = "0" * 64
        self.assert_failure(self.run_workflow(fault), "logic-and-core")

    def test_wrong_core_profile_fails(self):
        def fault(name, detail, summary):
            detail["core"]["profile"] = "another-profile"
        self.assert_failure(self.run_workflow(fault), "logic-and-core")

    def test_source_changed_during_checks_fails_integrity(self):
        def fault(name, detail, summary):
            if name == "logic-and-core":
                self.source.write_text("final class Fixture { int changed; }\n", encoding="utf-8")
        manifest = self.assert_failure(self.run_workflow(fault), "input-integrity")
        self.assertIn("Source/build inputs changed", manifest["error"])
        with zipfile.ZipFile(self.evidence / "source-inputs.zip") as archive:
            self.assertEqual(archive.read("src/Fixture.java"), self.original_source)

    def test_build_candidate_changed_during_checks_fails_integrity(self):
        def fault(name, detail, summary):
            if name == "logic-and-core":
                self.candidate.write_bytes(b"foreign candidate replacement")
        manifest = self.assert_failure(self.run_workflow(fault), "input-integrity")
        self.assertIn("Candidate changed", manifest["error"])

    def test_frozen_candidate_changed_during_checks_fails_integrity(self):
        def fault(name, detail, summary):
            if name == "logic-and-core":
                frozen = self.evidence / "candidate" / self.candidate.name
                frozen.write_bytes(b"foreign frozen replacement")
        manifest = self.assert_failure(self.run_workflow(fault), "input-integrity")
        self.assertIn("Candidate changed", manifest["error"])

    def test_missing_core_keeps_initial_failure_manifest(self):
        manifest = self.assert_failure(self.run_workflow(missing_core=True))
        self.assertIn("FileNotFoundError: controlled missing core", manifest["error"])
        self.assertEqual(self.calls, [])

    def test_existing_evidence_cannot_supply_stale_summary(self):
        self.evidence.mkdir()
        stale = self.evidence / "logic-summary.json"
        stale.write_text('{"status":"PASS"}', encoding="utf-8")
        with self.assertRaises(FileExistsError):
            self.run_workflow()
        self.assertEqual(stale.read_text(encoding="utf-8"), '{"status":"PASS"}')
        self.assertFalse((self.evidence / "verification.json").exists())

    def test_reused_candidate_relationship_stays_unverified(self):
        code, manifest = self.run_workflow()
        self.assertEqual((code, manifest["status"]), (0, "PASS"))
        self.assertEqual(manifest["sourceArtifactRelationship"], "UNVERIFIED_REUSED_CANDIDATE")
        self.assertEqual(manifest["offlineCoverage"], "PARTIAL")
        self.assertEqual(manifest["artifact"]["sha256"], self.candidate_sha)
        groups = {row["name"]: row for row in manifest["groups"]}
        self.assertEqual(groups["build"]["status"], "SKIP")
        self.assertTrue(all(groups[name]["status"] == "SKIP" for name in workflow.RUNTIME_GROUPS))

    def test_matrix_comparison_uses_frozen_candidate_and_explicit_baseline(self):
        baseline = self.project / "baseline-matrix"
        code, manifest = self.run_workflow(compare_baseline_matrix=baseline)
        self.assertEqual((code, manifest["status"]), (0, "PASS"))
        commands = {name: command for name, command, _ in self.calls}
        matrix = commands["core-matrix"]
        self.assertEqual(matrix[matrix.index("--compare-baseline-matrix") + 1], str(baseline.resolve()))
        self.assertEqual(matrix[matrix.index("--release") + 1], manifest["artifact"]["path"])
        self.assertNotIn("--compare-baseline-matrix", commands["logic-and-core"])

    def test_gradle_core_and_java_arguments_are_explicit(self):
        code, manifest = self.run_workflow(build_mode="gradle")
        self.assertEqual((code, manifest["status"]), (0, "PASS"))
        _, command, env = self.calls[0]
        self.assertEqual(command[command.index("-g") + 1], str((self.project / "gradle").absolute()))
        self.assertIn("-PcoreJar=" + str(self.core.resolve()), command)
        self.assertIn("-PexpectedCoreSha256=" + self.core_description["sha256"], command)
        self.assertEqual(env["JAVA_HOME"], str((self.project / "java").absolute()))
        self.assertEqual(env["GRADLE_USER_HOME"], str((self.project / "gradle").absolute()))
        self.assertEqual(manifest["sourceArtifactRelationship"], "CURRENT_BUILD")

    def test_junction_alias_spelling_survives_commands_env_and_manifest(self):
        # Model D:/gradle-home -> E:/agent/.gradle without creating a junction
        # or requiring administrator rights. Core/output canonicalization is
        # unchanged; only the two deliberately named tool-home aliases map.
        aliases = {self.project / "java": self.project / "junction-target-java",
                   self.project / "gradle": self.project / "junction-target-gradle"}
        path_type = type(self.project)
        original_resolve = path_type.resolve

        def junction_resolve(path, *args, **kwargs):
            return aliases[path] if path in aliases else original_resolve(path, *args, **kwargs)

        with patch.object(path_type, "resolve", new=junction_resolve):
            self.assertNotEqual((self.project / "gradle").resolve(), (self.project / "gradle").absolute())
            code, manifest = self.run_workflow(build_mode="gradle")
        self.assertEqual((code, manifest["status"]), (0, "PASS"))
        java_alias = str((self.project / "java").absolute())
        gradle_alias = str((self.project / "gradle").absolute())
        _, build_command, _ = self.calls[0]
        self.assertEqual(build_command[build_command.index("-g") + 1], gradle_alias)
        self.assertEqual(manifest["build"]["javaHome"], java_alias)
        self.assertEqual(manifest["build"]["gradleHome"], gradle_alias)
        for _, command, env in self.calls:
            self.assertEqual(env["JAVA_HOME"], java_alias)
            self.assertEqual(env["GRADLE_USER_HOME"], gradle_alias)
            if "--java-home" in command:
                self.assertEqual(command[command.index("--java-home") + 1], java_alias)
            if "--gradle-home" in command:
                self.assertEqual(command[command.index("--gradle-home") + 1], gradle_alias)

    def test_workspace_build_candidate_sha_is_checked(self):
        def fault(name, detail, summary):
            if name == "build":
                detail["sha256"] = "0" * 64
        manifest = self.assert_failure(self.run_workflow(fault, build_mode="workspace"), "build")
        self.assertIn("Workspace build did not produce", manifest["error"])


if __name__ == "__main__":
    unittest.main(verbosity=2)
