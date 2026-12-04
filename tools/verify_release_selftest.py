"""Mutation checks for release validation; creates only small offline JAR fixtures."""
from pathlib import Path
import argparse
import json
import subprocess
import sys
import zipfile

from core_input import DEFAULT_CORE, PROJECT
from verify_release import current_version


def main():
    version = current_version()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE)
    parser.add_argument("--jar", type=Path, default=PROJECT / "build/libs" / f"immortal-序衡.{version}.jar")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/release-validator-selfcheck")
    args = parser.parse_args()
    out = args.output_dir.resolve()
    out.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(args.jar.resolve()) as archive:
        original = {item.filename: archive.read(item.filename) for item in archive.infolist()}
    catalog_name = "data/orderguard/core-profiles.json"
    selector = "com/immortaladdon/orderguard/core/CoreProfiles.class"
    anchor = "com/immortaladdon/orderguard/client/DlcSortScreen.class"

    def changed_keyset(entries):
        catalog = json.loads(entries[catalog_name])
        classes = catalog["profiles"][0]["classes"]
        old_key = next(iter(classes))
        classes["invalid/replaced-key.class"] = classes.pop(old_key)
        assert len(classes) == 4  # Former len(classes) == 4 validation missed this.
        entries[catalog_name] = json.dumps(catalog).encode("utf-8")

    def changed_major(entries):
        data = entries[anchor]
        entries[anchor] = data[:6] + b"\x00\x41" + data[8:]

    def missing_mixin(entries):
        config = json.loads(entries["orderguard.mixins.json"])
        entries.pop(config["package"].replace(".", "/") + "/" + config["mixins"][0] + ".class")

    def named_anchor(entries):
        data = entries[anchor]
        old = b"\x00\x09m_237113_"
        assert data.count(old) == 1
        entries[anchor] = data.replace(old, b"\x00\x07literal")

    def bundled_probe(entries):
        entries["com/immortaladdon/orderguard/validation/Probe.class"] = entries[selector]

    cases = [("baseline", None, None), ("same-count-wrong-key", changed_keyset, "profile-class-keys:test3"),
             ("java21-bytecode", changed_major, "class-header:" + anchor), ("missing-mixin", missing_mixin, "mixin-classes"),
             ("named-development-bytecode", named_anchor, "release-remapping-anchor"),
             ("bundled-validation-probe", bundled_probe, "no-development-inputs")]
    outcomes = []
    for name, mutation, failure_name in cases:
        entries = dict(original)
        if mutation:
            mutation(entries)
        candidate = out / (name + ".jar")
        with zipfile.ZipFile(candidate, "w", zipfile.ZIP_DEFLATED) as archive:
            for entry, data in entries.items():
                archive.writestr(entry, data)
        report = out / (name + ".json")
        command = [sys.executable, str(PROJECT / "tools/verify_release.py"), "--core", str(args.core.resolve()),
                   "--jar", str(candidate), "--output", str(report)]
        run = subprocess.run(command, cwd=PROJECT, capture_output=True, text=True, encoding="utf-8", errors="replace")
        result = json.loads(report.read_text(encoding="utf-8"))
        expected = "FAIL" if mutation else "PASS"
        assert result["status"] == expected and (run.returncode != 0) == bool(mutation), (name, result, run.stdout, run.stderr)
        if failure_name:
            assert any(item["name"] == failure_name and item["status"] == "FAIL" for item in result["checks"]), (name, result)
        outcomes.append({"name": name, "status": "PASS", "expectedValidatorStatus": expected,
                         "failureCheck": failure_name, "report": str(report), "command": command})
        print("RELEASE VALIDATOR SELFTEST PASS", name, flush=True)
    (out / "summary.json").write_text(json.dumps({"status": "PASS", "groups": outcomes}, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
