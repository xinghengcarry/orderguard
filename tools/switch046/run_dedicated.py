"""Real Forge switch regression using only the existing dedicated runtime.

No client is launched or staged. The existing pair locks are acquired together;
only server files are backed up and restored. The existing world is saved
normally and DCR masks are restored using the actual authoritative commands.
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import sys

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TOOLS))
import run_architecture_runtime as rt

MANAGED = ("mods", "config", "defaultconfigs", "server.properties", "orderguard-content-probe", "logs", "crash-reports")


def managed(name):
    rt.require(name in MANAGED, "Unexpected dedicated restoration path")
    path = rt.SERVER / name
    rt.require(path.resolve().parent == rt.SERVER.resolve(), "Dedicated managed path escaped runtime")
    rt.no_links(path)
    return path


class ServerBackup(rt.RuntimeBackup):
    def prepare(self):
        self.backup.mkdir(parents=True, exist_ok=False)
        state = self.before[rt.SERVER.name] = {}
        for name in MANAGED:
            source = managed(name)
            state[name] = rt.tree(source)
            target = self.backup / rt.SERVER.name / name
            rt.copy_path(source, target)
            rt.require(rt.tree(target) == state[name], "Dedicated backup verification failed: " + name)
        self.ready = True
        self.journal("BACKED_UP")

    def journal(self, state, **extra):
        rt.write_json(self.output / "restoration-journal.json", {
            "schemaVersion": 1, "state": state, "updatedAt": rt.utc(),
            "server": str(rt.SERVER), "backup": str(self.backup), "managed": list(MANAGED),
            "before": self.before, "clientFilesModified": False, **extra})

    def restore(self):
        if not self.ready:
            return {"status": "NOT_STAGED"}
        import shutil
        self.journal("RESTORING")
        failures = []
        for name in MANAGED:
            try:
                path = managed(name)
                rt.tree(path)  # validate all descendants before recursive removal
                if path.is_dir():
                    shutil.rmtree(path)
                elif path.exists():
                    path.unlink()
                rt.copy_path(self.backup / rt.SERVER.name / name, path)
                rt.require(rt.tree(path) == self.before[rt.SERVER.name][name], "Restored dedicated tree differs: " + name)
            except Exception as error:
                failures.append(str(error))
        status = "RESTORED" if not failures else "RESTORATION_FAILED"
        self.journal(status, errors=failures)
        return {"status": status, "errors": failures, "verifiedBy": "complete SHA-256 file/directory trees"}


class ServerRunner(rt.Runner):
    def stage_server(self):
        rt.require(self.server_process is None and self.client_process is None, "Cannot stage a live runtime")
        self.backup.journal("STAGING")
        rt.remove_managed(rt.SERVER, "mods")
        (rt.SERVER / "mods").mkdir()
        for key in ("core", "career", "gecko", "candidate", "probe"):
            self.copy_input(key, rt.SERVER / "mods")
        config = rt.base_config()
        config["dlcOrder"] = ["STELLAR_AXIS", "LEIYU", "mojian"]
        rt.write_json(rt.SERVER / "config/orderguard.json", config)
        rt.remove_managed(rt.SERVER, "orderguard-content-probe")
        self.backup.journal("STAGED")

    def collect(self, stage):
        target = self.output / stage / "server"
        for name in ("logs", "crash-reports", "config/orderguard.json", "config/orderguard-last.json", "orderguard-content-probe"):
            source = rt.SERVER / name
            if source.exists():
                rt.copy_path(source, target / name)

    def run_switches(self):
        self.stage_server()
        print("Starting existing Forge 47.4.23 dedicated server; candidate SHA-256 " + self.hashes["candidate"], flush=True)
        self.start_server("initial")
        self.results.append({"stage": "initial-status", "result": self.content_command("status")})
        print("Dedicated startup PASS; DCR resolved; exercising LEIYU and STELLAR_AXIS.", flush=True)
        for profession in self.args.professions:
            self.dcr_armed = True
            result = self.content_command("exercise", profession)
            self.dcr_armed = False
            self.results.append({"stage": "exercise", "profession": profession, "result": result})
            rt.write_json(self.output / "scenarios.json", self.results)
            print(profession + " all-category off/on exercise PASS; " + str(result["checkCount"]) + " checks.", flush=True)
        self.dcr_armed = True
        self.results.append({"stage": "arm", "result": self.content_command("arm", "LEIYU", "TALENT")})
        self.rcon("save-all flush")
        self.stop_server()
        self.collect("before-restart")
        print("DCR target flushed; restarting existing dedicated world for disk persistence check.", flush=True)
        self.start_server("restart")
        self.results.append({"stage": "verify-restart", "result": self.content_command("verify-restart")})
        self.results.append({"stage": "restore", "result": self.content_command("restore")})
        self.rcon("save-all flush")
        self.dcr_armed = False
        self.results.append({"stage": "final-status", "result": self.content_command("status")})
        self.stop_server()
        self.collect("after-restart")
        rt.write_json(self.output / "scenarios.json", self.results)
        print("Real restart persistence PASS; original authority masks restored and flushed.", flush=True)


def preflight(args):
    rt.require(os.name == "nt", "Windows byte locks are required")
    for runtime in (rt.SERVER, rt.CLIENT):
        rt.require(runtime.is_dir() and runtime.resolve().parent == rt.GAME.resolve(), "Existing runtime is required")
        rt.no_links(runtime)
    for name in ("world", "world/level.dat", "world/session.lock"):
        path = rt.SERVER / name
        rt.no_links(path)
        rt.require(path.exists(), "The existing dedicated world must be present")
    marker = rt.SERVER / "orderguard-content-probe/marker.json"
    if marker.is_file():
        rt.require(rt.read_json(marker).get("state") == "RESTORED", "Earlier probe needs recovery first")
    rt.require(rt.JAVA.is_file(), "D:/java17 is required")
    command = rt.read_json(rt.SERVER / "server-command.json")
    for key, value in (("--launchTarget", "forgeserver"), ("--fml.forgeVersion", "47.4.23"), ("--fml.mcVersion", "1.20.1")):
        rt.require(key in command and command[command.index(key)+1] == value, "Unexpected existing server launcher " + key)
    props = rt.properties()
    rt.require(props.get("level-name") == "world" and props.get("server-ip") == "127.0.0.1"
               and props.get("online-mode") == "false" and props.get("enable-rcon") == "true", "Expected existing localhost dedicated configuration")
    inputs = {key: Path(getattr(args, key)).resolve(strict=True) for key in ("candidate", "core", "career", "gecko", "probe")}
    expected = {"candidate": {"orderguard"}, "core": {"immortal"}, "career": {"leiyu", "stellaraxis", "mojian"},
                "gecko": {"geckolib"}, "probe": {"orderguard_content_validation"}}
    for key, path in inputs.items():
        rt.no_links(path)
        rt.require(expected[key].issubset(rt.mod_ids(path)), "Unexpected input mod identity: " + key)
        rt.require(not path.is_relative_to(rt.SERVER) and not path.is_relative_to(rt.CLIENT), "Sealed input must be outside runtimes")
    hashes = {key: rt.sha(path) for key, path in inputs.items()}
    rt.require(hashes["candidate"] == args.expected_sha256, "Candidate changed; review before launch")
    for key, baseline in (("core", "mods/immortal-公测V1.3-hotfix1.jar"), ("career", "mods/immortal-雷狱星枢0.1.1.jar")):
        rt.require(hashes[key] == rt.sha(rt.GAME / baseline), "Input differs from current baseline: " + key)
    summary = rt.read_json(args.probe.parent / "summary.json")
    rt.require(summary["status"] == "PASS" and summary["sha256"] == hashes["probe"], "Probe compilation must pass")
    rt.require(summary["source"]["sha256"] == rt.sha(rt.PROJECT / "tools/validation/ContentArchitectureProbe.java"), "Probe source changed")
    rt.require(len(summary["api"]) == 1 and summary["api"][0]["sha256"] == hashes["candidate"], "Probe must match sealed candidate")
    args.output = args.output.resolve()
    rt.require(args.output.is_relative_to(rt.PROJECT / "compat-audit") and args.output != rt.PROJECT / "compat-audit", "Evidence must stay in project's compat-audit subdirectory")
    rt.require(not args.output.exists(), "Preserve prior evidence; select unused output")
    for parent in args.output.parents:
        if parent == rt.PROJECT:
            break
        rt.no_links(parent)
    return inputs, hashes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--expected-sha256", required=True)
    parser.add_argument("--core", type=Path, default=rt.GAME / "mods/immortal-公测V1.3-hotfix1.jar")
    parser.add_argument("--career", type=Path, default=rt.GAME / "mods/immortal-雷狱星枢0.1.1.jar")
    parser.add_argument("--gecko", type=Path, default=rt.GAME / "mods/geckolib-forge-1.20.1-4.8.4.jar")
    parser.add_argument("--probe", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--professions", nargs="+", default=["LEIYU", "STELLAR_AXIS"])
    parser.add_argument("--lock-timeout", type=float, default=3600)
    parser.add_argument("--start-timeout", type=float, default=240)
    args = parser.parse_args()
    inputs, hashes = preflight(args)
    with rt.pair_lock(args.lock_timeout):
        inputs, after_wait = preflight(args)
        rt.require(after_wait == hashes, "Inputs changed while waiting for test locks")
        args.output.mkdir(parents=True, exist_ok=False)
        rt.write_json(args.output / "plan.json", {"createdAt": rt.utc(), "server": str(rt.SERVER), "java": str(rt.JAVA),
            "forge": "47.4.23", "newSnapshots": 0, "clientLaunched": False, "clientFilesModified": False,
            "inputs": {key: {"path": str(path), "sha256": hashes[key]} for key, path in inputs.items()},
            "professions": args.professions, "managed": list(MANAGED), "pairLocks": True})
        production = {name: rt.tree(rt.GAME / name) for name in ("mods", "config")}
        client = {name: rt.tree(rt.CLIENT / name) for name in rt.MANAGED}
        backup = ServerBackup(args.output)
        runner = None
        failure = None
        cleanup = {"processesStopped": True, "dcrRestored": True, "errors": []}
        restoration = {"status": "NOT_STAGED"}
        try:
            backup.prepare()
            runner = ServerRunner(args, inputs, hashes, backup)
            runner.run_switches()
        except BaseException as error:
            failure = type(error).__name__ + ": " + str(error)
            print("Dedicated regression stopped on exact failure: " + failure, flush=True)
        finally:
            if runner is not None:
                try:
                    cleanup = runner.cleanup()
                except Exception as error:
                    cleanup = {"processesStopped": False, "dcrRestored": False, "errors": [str(error)]}
            if cleanup.get("processesStopped") and cleanup.get("dcrRestored"):
                restoration = backup.restore()
            else:
                backup.journal("RECOVERY_REQUIRED", cleanup=cleanup)
            production_unchanged = production == {name: rt.tree(rt.GAME / name) for name in production}
            client_unchanged = client == {name: rt.tree(rt.CLIENT / name) for name in client}
            passed = failure is None and not cleanup.get("errors") and restoration["status"] == "RESTORED" and production_unchanged and client_unchanged
            report = {"status": "PASS" if passed else "FAIL", "finishedAt": rt.utc(), "candidateSha256": hashes["candidate"],
                "error": failure, "scenarios": runner.results if runner else [], "cleanup": cleanup, "restoration": restoration,
                "productionModsConfigUnchanged": production_unchanged, "clientFilesUnchanged": client_unchanged,
                "newSnapshots": 0, "clientLaunched": False,
                "worldPolicy": "existing world normally saved; authority masks restored by normal DCR commands"}
            rt.write_json(args.output / "runtime-results.json", report)
        print("Dedicated switch regression " + report["status"] + "; evidence: " + str(args.output), flush=True)
        return 0 if passed else 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as error:
        print("Dedicated switch preparation failed: " + str(error), file=sys.stderr)
        raise SystemExit(1)
