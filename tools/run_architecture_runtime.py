"""Review or run architecture checks in the TWO EXISTING OrderGuard runtimes.

The default is read-only planning.  --execute queues for both OS byte locks,
backs up only runtime mods/config/settings (never a world), launches the existing
47.4.23 server and installed-profile client, then restores managed files by hash.
No Gradle invocation, new game directory, new save, or production installation.

Example, after both developer-only probes have been built for the final JAR::

    python tools/run_architecture_runtime.py --candidate <sealed.jar> \
      --probe <content-probe.jar> --client-probe <client-probe.jar> \
      --output compat-audit/architecture-final/native

Review that plan first; add --execute to run it.  Each invocation needs a new
artifact directory, but ALWAYS reuses the same two runtime directories/world.
RCON credentials and complete launch command lines are never written to reports.
"""
from __future__ import annotations

import argparse
from contextlib import contextmanager
from dataclasses import dataclass
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import shutil
import socket
import struct
import subprocess
import sys
import time
import tomllib
import uuid
import zipfile

from launch_installed_profile_isolated import allowed, flatten_argument


PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
SERVER = GAME / "validation-orderguard-0.3.22-dedicated"
CLIENT = GAME / "validation-orderguard-0.3.22-client"
JAVA = Path("D:/java17/bin/java.exe")
MANAGED = (
    "mods", "config", "defaultconfigs", "options.txt", "optionsof.txt",
    "resourcepacks", "shaderpacks", "server.properties", "quickplay.json",
    "orderguard-content-probe", "architecture-client-events.jsonl",
    "architecture-client-latest.json", "architecture-client-latest.json.tmp",
)
SCENARIOS = (
    "normal", "required-missing", "required-send-disabled", "optional-missing",
    "optional-send-disabled", "disabled", "audit",
)


def require(ok: bool, message: str) -> None:
    if not ok:
        raise RuntimeError(message)


def utc() -> str:
    return datetime.now(timezone.utc).isoformat()


def sha(path: Path) -> str:
    before = path.stat()
    with path.open("rb") as stream:
        result = hashlib.file_digest(stream, "sha256").hexdigest()
    after = path.stat()
    require((before.st_size, before.st_mtime_ns) == (after.st_size, after.st_mtime_ns),
            "Input changed while hashing: " + str(path))
    return result


def no_links(path: Path) -> None:
    require(not path.is_symlink() and not getattr(path, "is_junction", lambda: False)(),
            "Linked paths are not allowed: " + str(path))


def tree(path: Path):
    no_links(path)
    if not path.exists():
        return None
    if path.is_file():
        return {"kind": "file", "sha256": sha(path)}
    entries = {}
    for child in sorted(path.rglob("*")):
        no_links(child)
        entries[child.relative_to(path).as_posix()] = sha(child) if child.is_file() else None
    return {"kind": "directory", "entries": entries}


def write_json(path: Path, value) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_name(path.name + ".tmp")
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(temporary, path)


def read_json(path: Path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def managed_path(runtime: Path, name: str) -> Path:
    require(runtime.resolve() in (SERVER.resolve(), CLIENT.resolve()) and name in MANAGED,
            "Unexpected runtime restoration target")
    no_links(runtime)
    path = runtime / name
    require(path.resolve().parent == runtime.resolve(), "Managed path escaped its runtime")
    no_links(path)
    return path


def remove_managed(runtime: Path, name: str) -> None:
    path = managed_path(runtime, name)
    tree(path)  # Check ALL descendants before recursive removal.
    if path.is_dir():
        shutil.rmtree(path)
    elif path.exists():
        path.unlink()


def copy_path(source: Path, target: Path) -> None:
    if source.is_dir():
        shutil.copytree(source, target)
    elif source.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)


def mod_ids(path: Path) -> set[str]:
    with zipfile.ZipFile(path) as archive:
        try:
            raw = archive.read("META-INF/mods.toml").decode("utf-8-sig")
        except KeyError:
            return set()
    # Use TOML parsing: the core's [[mods]] header has a trailing comment.
    # Dependency modIds must not be mistaken for artifacts' own modIds.
    return {entry["modId"] for entry in tomllib.loads(raw).get("mods", [])}


def properties() -> dict[str, str]:
    return dict(line.split("=", 1) for line in (SERVER / "server.properties").read_text(
        encoding="utf-8-sig").splitlines() if "=" in line and not line.lstrip().startswith("#"))


def probe_provenance(args, inputs: dict[str, Path], hashes: dict[str, str]) -> dict:
    """Compilation of a draft helper is not evidence for the sealed release."""
    problems = []
    server_summary = args.probe_summary or inputs["probe"].parent / "summary.json"
    client_summary = inputs["client_probe"].with_suffix(".provenance.json")
    try:
        server = read_json(server_summary)
        require(server.get("status") == "PASS", "server probe compilation did not pass")
        require(server.get("sha256") == hashes["probe"], "server probe output differs from its build summary")
        require(server.get("source", {}).get("sha256") == sha(PROJECT / "tools/validation/ContentArchitectureProbe.java"),
                "server probe was compiled before its current source")
        api = server.get("api", [])
        require(len(api) == 1 and api[0].get("kind") == "jar" and api[0].get("sha256") == hashes["candidate"],
                "server probe must be rebuilt against the single final candidate JAR")
    except (OSError, ValueError, RuntimeError, KeyError) as error:
        problems.append("server: " + str(error))
    try:
        client = read_json(client_summary)
        require(client.get("status") == "PASS", "client probe compilation did not pass")
        require(client.get("output", {}).get("sha256") == hashes["client_probe"], "client probe differs from its provenance")
        for key in ("candidate", "core"):
            require(client.get(key, {}).get("sha256") == hashes[key], "client probe " + key + " input differs")
        require(client.get("source", {}).get("sha256") == sha(PROJECT / "tools/validation/ArchitectureClientProbe.java"),
                "client probe was compiled before its current source")
        require(client.get("profile", {}).get("sha256") == sha(GAME / (GAME.name + ".json")),
                "installed profile changed after the client probe compilation")
    except (OSError, ValueError, RuntimeError, KeyError) as error:
        problems.append("client: " + str(error))
    return {"readyForExecution": not problems, "serverSummary": str(server_summary),
            "clientSummary": str(client_summary), "problems": problems}


def matching_java() -> list[dict]:
    # CommandLine is inspected only in memory, never printed or persisted.
    script = ("$ErrorActionPreference='Stop'; @(" 
              "Get-CimInstance Win32_Process -Filter \"name = 'java.exe' OR name = 'javaw.exe'\" "
              "| Select-Object ProcessId,Name,CommandLine) | ConvertTo-Json -Compress")
    result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
                            capture_output=True, text=True, encoding="utf-8", errors="replace",
                            creationflags=subprocess.CREATE_NO_WINDOW, check=True)
    records = json.loads(result.stdout or "[]")
    if isinstance(records, dict):
        records = [records]
    found = []
    for record in records:
        command = (record.get("CommandLine") or "").replace("\\", "/").casefold()
        # Uninspectable Java processes are conservatively considered occupied.
        if not command or any(path.name.casefold() in command for path in (SERVER, CLIENT)):
            found.append({"pid": record["ProcessId"], "name": record["Name"]})
    return found


def wait_until_free(deadline: float) -> None:
    announced = False
    while matching_java():
        if not announced:
            print("Existing validation JVM still owns the pair; waiting without interruption.", flush=True)
            announced = True
        require(time.monotonic() < deadline, "Timed out waiting for the existing validation JVM")
        time.sleep(1)


@contextmanager
def pair_lock(timeout: float):
    """msvcrt LK_NBLCK is an OS exclusive byte lock, not a sentinel-file check.

    Every tool using codex-test.lock must lock byte zero.  The server's Minecraft
    session.lock is tested and immediately released before launch; Minecraft
    retains its own full-file lock during the run.  Acquire both leases as a
    group, releasing a partial acquisition before queueing to prevent deadlock.
    """
    import msvcrt

    deadline = time.monotonic() + timeout
    handles = []
    acquired = []
    for runtime in (SERVER, CLIENT):
        path = runtime / "codex-test.lock"
        no_links(path)
        handles.append(path.open("a+b"))
    try:
        announced = False
        while True:
            wait_until_free(deadline)
            try:
                for handle in handles:
                    handle.seek(0)
                    msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
                    acquired.append(handle)
                session_locks = [SERVER / "world/session.lock"]
                # Quick-play multiplayer never opens client saves. Core-created
                # templates may have level.dat before their first session.lock;
                # probe existing client locks without creating/opening a save.
                session_locks.extend(level.parent / "session.lock" for level in (CLIENT / "saves").glob("*/level.dat")
                                     if (level.parent / "session.lock").is_file())
                for lock_path in session_locks:
                    no_links(lock_path.parent)
                    no_links(lock_path)
                    require(lock_path.is_file(), "An existing validation world has no session.lock")
                    with lock_path.open("r+b") as world_lock:
                        world_lock.seek(0)
                        msvcrt.locking(world_lock.fileno(), msvcrt.LK_NBLCK, 1)
                        world_lock.seek(0)
                        msvcrt.locking(world_lock.fileno(), msvcrt.LK_UNLCK, 1)
                if matching_java():
                    raise OSError("Validation JVM appeared during lease acquisition")
                break
            except OSError:
                for handle in reversed(acquired):
                    handle.seek(0)
                    msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
                acquired.clear()
                if not announced:
                    print("Validation pair/session.lock occupied; queued until its owner releases it.", flush=True)
                    announced = True
                require(time.monotonic() < deadline, "Timed out queueing for the validation pair")
                time.sleep(1)
        yield
    finally:
        for handle in reversed(acquired):
            handle.seek(0)
            msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
        for handle in handles:
            handle.close()
        # Deliberately retain an empty newly-created lease file: another waiter
        # may already hold its inode/handle. Removing it can split the lock domain.


class RuntimeBackup:
    def __init__(self, output: Path):
        self.output = output
        self.backup = output / "original-runtime-files"
        self.before = {}
        self.ready = False

    def prepare(self) -> None:
        self.backup.mkdir(parents=True, exist_ok=False)
        for runtime in (SERVER, CLIENT):
            state = self.before[runtime.name] = {}
            for name in MANAGED:
                source = managed_path(runtime, name)
                state[name] = tree(source)
                target = self.backup / runtime.name / name
                copy_path(source, target)
                require(tree(target) == state[name], "Backup verification failed: " + str(source))
        self.ready = True
        self.journal("BACKED_UP")

    def journal(self, state: str, **extra) -> None:
        write_json(self.output / "restoration-journal.json", {
            "schemaVersion": 1, "state": state, "updatedAt": utc(),
            "server": str(SERVER), "client": str(CLIENT), "backup": str(self.backup),
            "managed": list(MANAGED), "before": self.before, **extra,
        })

    def restore(self) -> dict:
        if not self.ready:
            return {"status": "NOT_STAGED"}
        self.journal("RESTORING")
        failures = []
        for runtime in (SERVER, CLIENT):
            for name in MANAGED:
                try:
                    remove_managed(runtime, name)
                    copy_path(self.backup / runtime.name / name, runtime / name)
                    require(tree(runtime / name) == self.before[runtime.name][name],
                            "Restored file tree does not match original: " + str(runtime / name))
                except Exception as error:
                    failures.append(str(error))
        status = "RESTORED" if not failures else "RESTORATION_FAILED"
        self.journal(status, errors=failures)
        return {"status": status, "errors": failures, "verifiedBy": "complete file/directory SHA-256 trees"}


def base_config() -> dict:
    return {
        "schemaVersion": 1, "enabled": True, "reorder": True, "lockCoreSegment": True,
        "semanticTalentOrder": True, "requireClientOnDedicatedServer": True,
        "writeReport": True, "compatibilityMonitor": True, "showCompatibilityPopup": False,
        "watchdogTicks": 40, "scanDlcSwitchMaps": True, "sendLayoutOnLogin": True,
        "adoptHostLayout": True, "strictFullMatch": False, "dlcOrder": [],
        "tables": {"profession": "canonical", "talent": "canonical", "tags": "canonical", "debuff": "audit"},
        "pins": {"profession": [], "talent": [], "tags": [], "debuff": []},
    }


@dataclass(frozen=True)
class Scenario:
    name: str
    client_candidate: bool = True
    expected: str = "connected"
    require_adopt: bool = True
    entries: int = 1

    def server_config(self) -> dict:
        config = base_config()
        if self.name == "normal":
            config["dlcOrder"] = ["STELLAR_AXIS", "LEIYU", "mojian"]
        if self.name.startswith("optional"):
            config["requireClientOnDedicatedServer"] = False
        if self.name.endswith("send-disabled"):
            config["sendLayoutOnLogin"] = False
        if self.name == "disabled":
            config["enabled"] = False
        if self.name == "audit":
            config["reorder"] = False
        return config

    def client_config(self) -> dict:
        config = base_config()
        if self.name == "normal":
            config["dlcOrder"] = ["mojian", "LEIYU", "STELLAR_AXIS"]
        return config


CASES = {
    "normal": Scenario("normal", entries=2),
    "required-missing": Scenario("required-missing", False, "rejected", False),
    "required-send-disabled": Scenario("required-send-disabled", True, "rejected", False),
    "optional-missing": Scenario("optional-missing", False, "connected", False),
    "optional-send-disabled": Scenario("optional-send-disabled", True, "connected", False),
    "disabled": Scenario("disabled", False, "connected", False),
    "audit": Scenario("audit", False, "connected", False),
}


class Runner:
    def __init__(self, args, inputs: dict[str, Path], hashes: dict[str, str], backup: RuntimeBackup):
        self.args, self.inputs, self.hashes, self.backup = args, inputs, hashes, backup
        self.output = args.output
        self.server_process = None
        self.client_process = None
        self.logs = []
        self.dcr_armed = False
        self.results = []
        self.host_fingerprint = ""
        self.server_props = properties()

    def copy_input(self, key: str, destination: Path) -> None:
        source = self.inputs[key]
        require(sha(source) == self.hashes[key], "Sealed input changed: " + key)
        destination.mkdir(parents=True, exist_ok=True)
        target = destination / source.name
        require(not target.exists(), "Duplicate mod filename: " + source.name)
        shutil.copy2(source, target)
        require(sha(target) == self.hashes[key], "Staged input hash mismatch: " + key)

    def stage(self, scenario: Scenario) -> None:
        require(self.server_process is None and self.client_process is None, "Cannot stage a live runtime")
        self.backup.journal("STAGING", scenario=scenario.name)
        for runtime in (SERVER, CLIENT):
            remove_managed(runtime, "mods")
            (runtime / "mods").mkdir()
            for key in ("core", "career", "gecko"):
                self.copy_input(key, runtime / "mods")
            if runtime == SERVER or scenario.client_candidate:
                self.copy_input("candidate", runtime / "mods")
            self.copy_input("probe" if runtime == SERVER else "client_probe", runtime / "mods")
        reserved = set().union(*(mod_ids(path) for path in self.inputs.values())) | {"orderguard", "immortal"}
        for source in sorted((self.backup.backup / CLIENT.name / "mods").glob("*.jar")):
            ids = mod_ids(source)
            if ids & reserved or any("validation" in value or "probe" in value for value in ids):
                continue
            require(ids, "Unidentified client support mod: " + source.name)
            target = CLIENT / "mods" / source.name
            require(not target.exists(), "Duplicate client support JAR")
            shutil.copy2(source, target)
        write_json(SERVER / "config/orderguard.json", scenario.server_config())
        write_json(CLIENT / "config/orderguard.json", scenario.client_config())
        for name in ("architecture-client-events.jsonl", "architecture-client-latest.json"):
            remove_managed(CLIENT, name)
        if scenario.name == "normal":
            remove_managed(SERVER, "orderguard-content-probe")
        self.backup.journal("STAGED", scenario=scenario.name)

    def start(self, command: list[str], runtime: Path, stage: str):
        logfile = (self.output / stage / ("server-launch.log" if runtime == SERVER else "client-launch.log"))
        logfile.parent.mkdir(parents=True, exist_ok=True)
        log = logfile.open("w", encoding="utf-8")
        self.logs.append(log)
        process = subprocess.Popen(command, cwd=runtime, stdin=subprocess.PIPE if runtime == SERVER else subprocess.DEVNULL,
                                   stdout=log, stderr=subprocess.STDOUT, creationflags=subprocess.CREATE_NO_WINDOW)
        write_json(logfile.with_suffix(".process.json"), {"pid": process.pid, "startedAt": utc(),
            "runtime": str(runtime), "java": str(JAVA), "candidateSha256": self.hashes["candidate"]})
        return process

    def server_command(self) -> list[str]:
        command = read_json(SERVER / "server-command.json")
        require(isinstance(command, list) and all(isinstance(value, str) for value in command),
                "Existing server-command.json is not an argument list")
        command[0] = str(JAVA)
        command = [value for value in command if not value.startswith("-Dorderguard.validation")
                   and not value.startswith("-Dorderguard.architecture.")]
        command[1:1] = ["-Dorderguard.validation=true", "-Dorderguard.validation.existingRoot=" + str(SERVER),
                        "-Dorderguard.validation.candidateSha256=" + self.hashes["candidate"]]
        return command

    def client_command(self, scenario: Scenario) -> list[str]:
        profile = read_json(GAME / (GAME.name + ".json"))
        libraries = GAME.parents[1] / "libraries"
        native = GAME / (GAME.name + "-natives")
        classpath = [libraries / item["downloads"]["artifact"]["path"] for item in profile["libraries"]
                     if allowed(item, {}) and item.get("downloads", {}).get("artifact", {}).get("path")]
        classpath.append(GAME / (GAME.name + ".jar"))
        require(all(path.is_file() for path in classpath), "An installed client classpath entry is missing")
        name = "OgArchCheck"
        address = "127.0.0.1:" + self.server_props["server-port"]
        substitutions = {
            "${natives_directory}": str(native), "${launcher_name}": "OrderGuard-Architecture-Validation",
            "${launcher_version}": "1", "${classpath}": os.pathsep.join(map(str, classpath)),
            "${classpath_separator}": os.pathsep, "${library_directory}": str(libraries),
            "${version_name}": GAME.name, "${version_type}": "existing-runtime-validation",
            "${game_directory}": str(CLIENT), "${assets_root}": str(GAME.parents[1] / "assets"),
            "${assets_index_name}": str(profile["assetIndex"]["id"]), "${auth_player_name}": name,
            "${auth_uuid}": uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(), version=3).hex,
            "${auth_access_token}": "0", "${clientid}": "", "${auth_xuid}": "", "${user_type}": "legacy",
            "${resolution_width}": "960", "${resolution_height}": "540", "${quickPlayMultiplayer}": address,
            "${quickPlaySingleplayer}": "", "${quickPlayPath}": str(CLIENT / "quickplay.json"),
        }
        # The distinct-layout challenge connects only after a READY local
        # snapshot is captured. Quick-play could otherwise race that observation.
        quick_play = scenario.name != "normal"
        features = {"has_custom_resolution": True, "has_quick_plays_support": quick_play,
                    "is_quick_play_multiplayer": quick_play, "is_quick_play_singleplayer": False,
                    "is_quick_play_realms": False, "is_demo_user": False}

        def expand(entries):
            expanded = []
            for entry in entries:
                if isinstance(entry, dict):
                    if not allowed(entry, features):
                        continue
                    values = flatten_argument(entry["value"])
                else:
                    values = flatten_argument(entry)
                for value in values:
                    if value == "-XstartOnFirstThread":
                        continue
                    for key, replacement in substitutions.items():
                        value = value.replace(key, replacement)
                    require("${" not in value, "Unresolved installed-profile placeholder")
                    expanded.append(value)
            return expanded

        game_arguments = expand(profile["arguments"]["game"])
        if quick_play and "--quickPlayMultiplayer" not in game_arguments:
            game_arguments += ["--quickPlayMultiplayer", address]
        if not quick_play and "--quickPlayMultiplayer" in game_arguments:
            index = game_arguments.index("--quickPlayMultiplayer")
            del game_arguments[index:index + 2]
        props = {
            "orderguard.architecture.validation": "true",
            "orderguard.architecture.validation.root": str(CLIENT),
            "orderguard.architecture.client.server": address,
            "orderguard.architecture.client.expected": scenario.expected,
            "orderguard.architecture.client.entries": str(scenario.entries),
            "orderguard.architecture.client.requireAdopt": str(scenario.require_adopt).lower(),
            "orderguard.architecture.client.requireContentAvailable": str(scenario.client_candidate).lower(),
            "orderguard.architecture.client.requireReadonly": "true",
            "orderguard.architecture.client.requireDifferentLayout": str(scenario.name == "normal").lower(),
            "orderguard.architecture.client.expectedHostFingerprint": self.host_fingerprint,
        }
        return [str(JAVA), "-Xmx3G", "-Dfile.encoding=UTF-8", *["-D" + key + "=" + value for key, value in props.items()],
                *expand(profile["arguments"]["jvm"]), profile["mainClass"], *game_arguments]

    def rcon(self, command: str) -> str:
        with socket.create_connection(("127.0.0.1", int(self.server_props["rcon.port"])), timeout=5) as connection:
            def exact(size):
                data = b""
                while len(data) < size:
                    more = connection.recv(size - len(data))
                    if not more:
                        raise EOFError("RCON closed")
                    data += more
                return data

            def exchange(index, kind, text):
                body = struct.pack("<ii", index, kind) + text.encode("utf-8") + b"\0\0"
                connection.sendall(struct.pack("<i", len(body)) + body)
                size = struct.unpack("<i", exact(4))[0]
                require(10 <= size <= 1024 * 1024, "Invalid RCON packet size")
                body = exact(size)
                return struct.unpack("<ii", body[:8]), body[8:-2].decode("utf-8", errors="replace")

            header, _ = exchange(1, 3, self.server_props["rcon.password"])
            require(header[0] != -1, "Validation RCON authentication failed")
            _, text = exchange(2, 2, command)
            return text

    def start_server(self, stage: str) -> None:
        require(self.server_process is None, "Server already running")
        latest = SERVER / "orderguard-content-probe/latest.json"
        old_boot = read_json(latest).get("bootId") if latest.is_file() else None
        self.server_process = self.start(self.server_command(), SERVER, stage)
        deadline = time.monotonic() + self.args.start_timeout
        while True:
            require(self.server_process.poll() is None, "Validation server exited before it became ready")
            try:
                if latest.is_file():
                    startup = read_json(latest)
                    if startup.get("bootId") == old_boot or startup.get("action") != "startup":
                        raise OSError("Waiting for the new server's startup observation")
                    require(startup.get("status") == "PASS", "New server startup probe failed")
                    # Require the NEW server to accept commands and publish a new
                    # boot identity; an old marker is never readiness evidence.
                    self.rcon("list")
                    return
            except (OSError, EOFError, json.JSONDecodeError):
                pass
            require(time.monotonic() < deadline, "Validation server readiness timeout")
            time.sleep(1)

    def content_command(self, action: str, *arguments: str) -> dict:
        latest = SERVER / "orderguard-content-probe/latest.json"
        previous = latest.read_bytes() if latest.is_file() else None
        self.rcon("ogcontentprobe " + " ".join((action, *arguments)))
        deadline = time.monotonic() + 30
        while True:
            require(self.server_process is not None and self.server_process.poll() is None, "Server exited during DCR probe")
            if latest.is_file() and latest.read_bytes() != previous:
                result = read_json(latest)
                if result.get("action") == action:
                    require(result.get("status") == "PASS", "DCR probe failed: " + action + ": " + str(result.get("error")))
                    return result
            require(time.monotonic() < deadline, "No fresh DCR probe result: " + action)
            time.sleep(0.2)

    def wait_client(self, scenario: Scenario, stage: str) -> dict:
        self.client_process = self.start(self.client_command(scenario), CLIENT, stage)
        deadline = time.monotonic() + self.args.client_timeout
        latest = CLIENT / "architecture-client-latest.json"
        result = None
        while True:
            if latest.is_file():
                candidate = read_json(latest)
                if candidate.get("event") == "result":
                    result = candidate
                    break
            require(self.client_process.poll() is None, "Client exited without a final probe result")
            require(time.monotonic() < deadline, "Client probe timeout")
            time.sleep(1)
        # The helper normally stops Minecraft itself after flushing the result.
        try:
            code = self.client_process.wait(timeout=30)
        except subprocess.TimeoutExpired:
            raise RuntimeError("Client produced a result but did not exit")
        self.client_process = None
        require(code == 0, "Client process had a nonzero exit code")
        require(result.get("status") == "PASS", "Client probe failed: " + str(result.get("error", result)))
        return result

    def stop_server(self) -> None:
        process = self.server_process
        if process is None:
            return
        if process.poll() is None:
            try:
                self.rcon("save-all flush")
                self.rcon("stop")
            except (OSError, EOFError):
                if process.stdin:
                    try:
                        process.stdin.write(b"save-all flush\nstop\n")
                        process.stdin.flush()
                    except (OSError, BrokenPipeError):
                        pass
            deadline = time.monotonic() + 90
            while process.poll() is None:
                require(time.monotonic() < deadline,
                        "Our validation server did not stop; leaving files and backup intact")
                time.sleep(1)
        require(process.returncode == 0, "Validation server had a nonzero exit code")
        self.server_process = None

    def collect(self, stage: str) -> None:
        target = self.output / stage
        for runtime in (SERVER, CLIENT):
            side = target / ("server" if runtime == SERVER else "client")
            for name in ("logs/latest.log", "logs/debug.log", "logs/orderguard-report.json", "config/orderguard-last.json",
                         "config/orderguard.json", "orderguard-content-probe", "architecture-client-events.jsonl",
                         "architecture-client-latest.json"):
                source = runtime / name
                if source.exists():
                    destination = side / name
                    if source.is_dir():
                        shutil.copytree(source, destination, dirs_exist_ok=True)
                    else:
                        destination.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copy2(source, destination)

    def run_case(self, scenario: Scenario) -> None:
        print("Runtime scenario: " + scenario.name, flush=True)
        self.stage(scenario)
        self.start_server(scenario.name)
        details = {}
        if scenario.name == "normal":
            details["contentStatus"] = self.content_command("status")
            self.dcr_armed = True  # exercise has a recovery marker before its first write.
            details["contentExercise"] = self.content_command("exercise", "LEIYU")
            self.dcr_armed = False
        details["beforeClient"] = self.content_command("status")
        before = details["beforeClient"]["details"]
        self.host_fingerprint = before["fingerprint"]
        details["client"] = self.wait_client(scenario, scenario.name)
        details["afterClient"] = self.content_command("status")
        after = details["afterClient"]["details"]
        unchanged = ("config", "savedDataPresent", "savedAuthority", "savedBody", "layoutStatus",
                     "layoutGeneration", "fingerprint", "frozen", "tableOutcomes")
        for key in unchanged:
            require(before[key] == after[key], "Client connection/query changed server " + key)
        details["readonlyConnectionChecks"] = {key: "UNCHANGED" for key in unchanged}
        if scenario.require_adopt:
            client = details["client"]
            for observations in ("loginEvents", "firstEntries", "entries"):
                require(len(client[observations]) == scenario.entries, "Missing client observations: " + observations)
                for observation in client[observations]:
                    require(observation["fingerprint"] == before["fingerprint"] and observation["frozen"] == before["frozen"],
                            "Client differs from host frozen tables: " + observations)
            if scenario.name == "normal":
                require(client["localBeforeConnection"]["fingerprint"] != before["fingerprint"],
                        "Normal scenario did not challenge different layouts")
                require(len(client["disconnects"]) == scenario.entries, "Every normal entry must restore local state")
            details["hostLayoutObservations"] = "MATCH_AT_LOGGING_IN_FIRST_TICK_AND_STABLE_ENTRY"
        if scenario.name == "normal":
            # Mark before invoking the mutating command: a failed response may
            # still mean the state was written, so finally must restore it.
            self.dcr_armed = True
            details["contentArm"] = self.content_command("arm", "LEIYU", "TALENT")
            self.rcon("save-all flush")
            self.stop_server()
            self.collect(scenario.name)
            self.start_server("normal-restart")
            details["contentRestart"] = self.content_command("verify-restart")
            details["contentRestore"] = self.content_command("restore")
            self.rcon("save-all flush")
            self.dcr_armed = False
        self.stop_server()
        self.collect("normal-restart" if scenario.name == "normal" else scenario.name)
        self.results.append({"scenario": scenario.name, "status": "PASS", "details": details})
        write_json(self.output / "scenarios.json", self.results)

    def cleanup(self) -> dict:
        result = {"dcrRestored": not self.dcr_armed, "processesStopped": False, "errors": []}
        if self.client_process is not None:
            if self.client_process.poll() is None:
                # Only the exact Popen object created by this runner is stopped.
                self.client_process.terminate()
                try:
                    self.client_process.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    result["errors"].append("Our client process did not terminate")
            if self.client_process.poll() is not None:
                self.client_process = None
        if self.dcr_armed:
            try:
                if self.server_process is not None and self.server_process.poll() is not None:
                    self.server_process = None
                if self.server_process is None:
                    self.start_server("dcr-recovery")
                self.content_command("restore")
                self.rcon("save-all flush")
                self.dcr_armed = False
                result["dcrRestored"] = True
            except Exception as error:
                result["errors"].append("DCR restore needs recovery from retained marker: " + str(error))
        try:
            self.stop_server()
        except Exception as error:
            result["errors"].append(str(error))
        result["processesStopped"] = all(process is None or process.poll() is not None
                                         for process in (self.client_process, self.server_process))
        self.collect("final-evidence")
        for stream in self.logs:
            stream.close()
        return result


def preflight(args) -> tuple[dict, dict, dict]:
    require(os.name == "nt", "This runner uses Windows locks and the installed Java 17 profile")
    for runtime in (SERVER, CLIENT):
        require(runtime.is_dir(), "Existing runtime required; no new snapshot is permitted: " + str(runtime))
        no_links(runtime)
        require(runtime.resolve().parent == GAME.resolve(), "Runtime escaped the instance root")
    require((SERVER / "world/level.dat").is_file(), "Existing dedicated world is required")
    require((SERVER / "world/session.lock").is_file(), "Existing dedicated session.lock is required")
    for path in (SERVER / "world", SERVER / "world/level.dat", SERVER / "world/session.lock"):
        no_links(path)
    no_links(CLIENT / "saves")
    pending_marker = SERVER / "orderguard-content-probe/marker.json"
    if pending_marker.is_file():
        require(read_json(pending_marker).get("state") == "RESTORED",
                "An earlier DCR probe still needs recovery; preserve its marker and original backup")
    require(JAVA.is_file(), "D:/java17/bin/java.exe is required")
    command = read_json(SERVER / "server-command.json")
    for key, expected in (("--launchTarget", "forgeserver"), ("--fml.forgeVersion", "47.4.23"), ("--fml.mcVersion", "1.20.1")):
        require(key in command and command[command.index(key) + 1] == expected, "Unexpected existing server launcher " + key)
    profile = read_json(GAME / (GAME.name + ".json"))
    require(profile.get("javaVersion", {}).get("majorVersion") == 17, "Installed profile is not Java 17")
    require((GAME / (GAME.name + "-natives")).is_dir(), "Installed extracted natives missing")
    props = properties()
    require(props.get("level-name") == "world", "Only the existing world may be used")
    require(props.get("server-ip") == "127.0.0.1" and props.get("online-mode") == "false"
            and props.get("enable-rcon") == "true", "Expected an existing localhost/offline/RCON test server")
    inputs = {key: Path(getattr(args, key)).resolve(strict=True) for key in ("candidate", "core", "career", "gecko", "probe", "client_probe")}
    expected_ids = {"candidate": {"orderguard"}, "core": {"immortal"}, "career": {"leiyu", "stellaraxis", "mojian"},
                    "gecko": {"geckolib"}, "probe": {"orderguard_content_validation"}, "client_probe": {"orderguard_architecture_client"}}
    for key, path in inputs.items():
        no_links(path)
        ids = mod_ids(path)
        require(expected_ids[key].issubset(ids), "Unexpected modIds in " + key + ": " + repr(sorted(ids)))
        require(not path.is_relative_to(SERVER) and not path.is_relative_to(CLIENT), "Sealed inputs must live outside mutable runtimes")
    hashes = {key: sha(path) for key, path in inputs.items()}
    require(hashes["core"] == sha(GAME / "mods/immortal-公测V1.3-hotfix1.jar"),
            "Core input differs from the currently installed hotfix1 baseline")
    require(hashes["career"] == sha(GAME / "mods/immortal-雷狱星枢0.1.0.jar"),
            "Career input differs from the currently installed combined career pack")
    if args.expected_sha256:
        require(hashes["candidate"] == args.expected_sha256.lower(), "Final candidate hash does not match")
    provenance = probe_provenance(args, inputs, hashes)
    if args.execute:
        require(provenance["readyForExecution"], "Rebuild probes for the sealed candidate: " + "; ".join(provenance["problems"]))
    args.output = (args.output if args.output.is_absolute() else PROJECT / args.output).resolve()
    require(args.output.is_relative_to(PROJECT / "compat-audit") or args.output.is_relative_to(PROJECT / "build"),
            "Artifact output must be within this project's compat-audit or build directory")
    require(not args.output.exists(), "Use a new artifact directory; previous evidence/backups must be kept")
    require(args.output not in (PROJECT / "compat-audit", PROJECT / "build"), "Use an artifact subdirectory")
    for parent in args.output.parents:
        if parent == PROJECT:
            break
        no_links(parent)
    plan = {"mode": "EXECUTE" if args.execute else "READ_ONLY_PLAN", "createdAt": utc(),
            "server": str(SERVER), "client": str(CLIENT), "world": str(SERVER / "world"),
            "newSnapshots": 0, "forgeVersion": "47.4.23", "java": str(JAVA), "artifactDirectory": str(args.output),
            "inputs": {key: {"path": str(path), "sha256": hashes[key]} for key, path in inputs.items()},
            "probeProvenance": provenance,
            "scenarios": args.scenarios, "currentMatchingJava": matching_java(),
            "locks": "exclusive Windows byte-zero locks on BOTH codex-test.lock files; queue, never take over",
            "managedRestoration": list(MANAGED), "worldPolicy": "reuse existing dedicated world; DCR mask restored by real server command"}
    return inputs, hashes, plan


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--candidate", type=Path, required=True)
    parser.add_argument("--expected-sha256")
    parser.add_argument("--core", type=Path, default=GAME / "mods/immortal-公测V1.3-hotfix1.jar")
    parser.add_argument("--career", type=Path, default=GAME / "mods/immortal-雷狱星枢0.1.0.jar")
    parser.add_argument("--gecko", type=Path, default=GAME / "mods/geckolib-forge-1.20.1-4.8.4.jar")
    parser.add_argument("--probe", type=Path, required=True)
    parser.add_argument("--probe-summary", type=Path, help="content probe build summary, if not stored next to its JAR")
    parser.add_argument("--client-probe", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--scenarios", nargs="+", choices=SCENARIOS, default=list(SCENARIOS))
    parser.add_argument("--lock-timeout", type=float, default=3600)
    parser.add_argument("--start-timeout", type=float, default=240)
    parser.add_argument("--client-timeout", type=float, default=300)
    parser.add_argument("--execute", action="store_true", help="run the reviewed plan; otherwise no files or locks are touched")
    args = parser.parse_args()
    inputs, hashes, plan = preflight(args)
    print(json.dumps(plan, ensure_ascii=False, indent=2), flush=True)
    if not args.execute:
        return 0
    with pair_lock(args.lock_timeout):
        # Re-check after waiting: another test could have changed inputs/metadata.
        inputs, second_hashes, plan = preflight(args)
        require(second_hashes == hashes, "Inputs changed while waiting for the runtime lease")
        args.output.mkdir(parents=True, exist_ok=False)
        write_json(args.output / "plan.json", plan)
        original_production = tree(GAME / "mods")
        write_json(args.output / "production-mods-before.json", original_production)
        backup = RuntimeBackup(args.output)
        runner = None
        failure = None
        cleanup = {"processesStopped": True, "dcrRestored": True}
        restoration = {"status": "NOT_STAGED"}
        try:
            backup.prepare()
            runner = Runner(args, inputs, hashes, backup)
            for name in args.scenarios:
                runner.run_case(CASES[name])
        except BaseException as error:
            failure = type(error).__name__ + ": " + str(error)
        finally:
            if runner is not None:
                try:
                    cleanup = runner.cleanup()
                except Exception as error:
                    cleanup = {"processesStopped": False, "dcrRestored": False, "errors": [str(error)]}
            # Never remove a live JVM's mods/config. Retain backups/journal for
            # recovery if a process cannot stop or DCR persistence cannot restore.
            if cleanup.get("processesStopped") and cleanup.get("dcrRestored"):
                restoration = backup.restore()
            else:
                backup.journal("RECOVERY_REQUIRED", cleanup=cleanup)
            production_unchanged = tree(GAME / "mods") == original_production
            report = {"status": "PASS" if failure is None and not cleanup.get("errors")
                      and restoration["status"] == "RESTORED" and production_unchanged else "FAIL",
                      "finishedAt": utc(), "candidateSha256": hashes["candidate"], "error": failure,
                      "scenarios": runner.results if runner else [], "cleanup": cleanup,
                      "restoration": restoration, "productionModsUnchanged": production_unchanged,
                      "newSnapshots": 0, "note": "Dedicated world is reused and saved normally; no whole-world byte-equality claim."}
            write_json(args.output / "runtime-results.json", report)
        print("Runtime result: " + report["status"] + "; evidence: " + str(args.output), flush=True)
        return 0 if report["status"] == "PASS" else 1


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as error:
        print("Architecture runtime preparation failed: " + str(error), file=sys.stderr)
        raise SystemExit(1)
