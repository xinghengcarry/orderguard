"""Check content policy against its fixed legacy oracle and trace configured Mixin sources; never start Forge."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys


PROJECT = Path(__file__).resolve().parents[1]
PACKAGE = Path("com/immortaladdon/orderguard/content")
FIXTURES = PROJECT / "tools/fixtures/content"
SCOPE = ("source policy differential and configured Mixin target/method correspondence only; "
         "not release-JAR validation, actual Mixin transformation, gameplay coverage, or Forge runtime")


def describe(path):
    path = path.resolve()
    return {"path": str(path), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}


def execute(command, log):
    completed = subprocess.run(
        list(map(str, command)), cwd=PROJECT,
        env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8"),
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    text = completed.stdout + completed.stderr
    log.write(text)
    log.flush()
    print(text, end="", flush=True)
    if completed.returncode:
        raise subprocess.CalledProcessError(completed.returncode, command)
    return text


def require(condition, message):
    if not condition:
        raise AssertionError(message)


def adapter_evidence(source_root, capabilities, result):
    config_path = PROJECT / "src/main/resources/orderguard.mixins.json"
    result["config"] = describe(config_path)
    effective = set(json.loads(config_path.read_text(encoding="utf-8"))["mixins"])
    adapter_path = FIXTURES / "adapter-evidence.json"
    result["adapterDefinitions"] = describe(adapter_path)
    adapters = json.loads(adapter_path.read_text(encoding="utf-8"))["adapters"]
    used = {adapter for capability in capabilities for adapter in capability["adapterIds"]}
    require(set(adapters) == used, "orphan logical adapter/evidence entry")
    mixins = {}
    for adapter, definition in sorted(adapters.items()):
        for mixin in definition["mixins"]:
            require(mixin in effective, "inactive adapter Mixin: " + mixin)
            source = source_root / "com/immortaladdon/orderguard/mixin" / (mixin + ".java")
            text = source.read_text(encoding="utf-8")
            annotation = re.search(r"@Mixin\((.*?)\)\s*public", text, re.S)
            require(annotation is not None, "missing Mixin annotation: " + mixin)
            targets = re.findall(r'"([\w$]+(?:\.[\w$]+)+)"', annotation.group(1))
            require(bool(targets), "no static targets in " + mixin)
            methods = []
            for match in re.finditer(r'method\s*=\s*(\{[^}]*\}|"[^"\n]*")', text):
                methods.extend(re.findall(r'"([^"\n]+)"', match.group(1)))
            require(bool(methods), "no injection methods in " + mixin)
            if mixin not in mixins:
                item = describe(source)
                result["sources"].append(item)
                mixins[mixin] = dict(item, source=source.relative_to(source_root).as_posix(),
                                    targets=targets, methods=methods)
    evidence = []
    for capability in capabilities:
        for category in ["ALL", "TALENT", "EVENT", "WEAPON"]:
            if category not in capability["categories"]:
                evidence.append(dict(profession=capability["profession"], category=category,
                                     status="NOT_CONNECTED", runtimeStatus="NOT_RUN",
                                     shelved=capability["shelved"]))
                continue
            rows = 0
            for adapter in capability["adapterIds"]:
                definition = adapters[adapter]
                if category not in definition["categories"]:
                    continue
                for mixin in definition["mixins"]:
                    rows += 1
                    row = dict(
                        profession=capability["profession"], category=category, adapterId=adapter,
                        entry=mixin, targets=mixins[mixin]["targets"], status="STATIC_CHECKED",
                        verificationScope=("Configured Mixin entry and source-declared target/method correspondence only; "
                                           "not complete profession/category gameplay coverage or proof of installed "
                                           "target/actual transformation."),
                        runtimeStatus="RUNTIME_UNVERIFIED", shelved=capability["shelved"])
                    if capability["profession"] == "mojian" and category == "TALENT":
                        row["professionSpecificPath"] = (
                            "mojian InkTalents.enabled -> DcrIntegration.talentsEnabled plus MojianServiceMixin "
                            "grantTalent gate; generic OrderGuard talent entries alone do not establish "
                            "complete mojian talent integration.")
                    evidence.append(row)
            require(rows > 0, "declared category has no static entry: " + capability["profession"] + "/" + category)
    supplemental = [
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/mojian/Mojian.java",
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/mojian/InkTalents.java",
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/mojian/mixin/MojianDcrMixin.java",
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/mojian/mixin/MojianServiceMixin.java",
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/integration/dcr/DcrIntegration.java",
        PROJECT.parent / "职业DLC主工程/src/main/java/com/immortaladdon/stellaraxis/skill/StellarExplorationEvent.java",
    ]
    result.update(mixins=mixins, evidence=evidence,
                  supplementalSources=[describe(path) for path in supplemental],
                  counts=dict(logicalAdapters=len(adapters), configuredMixins=len(mixins),
                              professionCategoryEntries=len(evidence)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--source-root", type=Path, default=PROJECT / "src/main/java",
                        help="Exact Java source root; all policy and Mixin sources must exist here, with no draft fallback")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/content-catalog-checks")
    parser.add_argument("--summary", type=Path)
    args = parser.parse_args()
    source_root = args.source_root.resolve()
    output = args.output_dir.resolve()
    output.mkdir(parents=True, exist_ok=True)
    result = dict(schemaVersion=1, status="FAIL", scope=SCOPE, checks=0,
                  sourceRoot=str(source_root), sources=[], runtimeStatus="NOT_RUN", productionChanged=False)
    exit_code = 1
    try:
        sources = [source_root / PACKAGE / (name + ".java") for name in
                   ["ContentCategory", "ContentIdentity", "ContentOwners", "ContentCapabilityCatalog"]]
        legacy = FIXTURES / "LegacyContentOwners.java"
        sources.extend([legacy, FIXTURES / "ContentCatalogHarness.java"])
        # Fixtures are committed inputs. Missing fixtures fail instead of copying the current implementation.
        result["compiledSources"] = [describe(path) for path in sources]
        result["sources"].extend(result["compiledSources"])
        result["originalPolicyOracle"] = dict(describe(legacy), overwrite=False)
        classes = output / "classes"
        classes.mkdir(exist_ok=True)
        argfile = output / "compile.args"
        arguments = ["-encoding", "UTF-8", "-proc:none", "--release", "17", "-d", classes, *sources]
        argfile.write_text("\n".join('"' + str(value).replace("\\", "/") + '"' for value in arguments), encoding="utf-8")
        with (output / "execution.log").open("w", encoding="utf-8") as log:
            execute([args.java_home / "bin/javac.exe", "@" + str(argfile)], log)
            text = execute([args.java_home / "bin/java.exe", "-cp", classes, "ContentCatalogHarness"], log)
        match = re.search(r"CONTENT CATALOG PASS \((\d+) checks\)", text)
        require(match is not None, "Harness did not publish its check count")
        result["checks"] = int(match.group(1))
        capabilities = []
        for line in text.splitlines():
            if line.startswith("CAPABILITY|"):
                _, identity, categories, adapters, shelved = line.split("|")
                capabilities.append(dict(profession=identity, categories=categories.split(","),
                                         adapterIds=adapters.split(","), shelved=shelved == "true"))
        require(bool(capabilities), "Harness did not publish capability records")
        result["capabilities"] = sorted(capabilities, key=lambda item: item["profession"])
        adapter_evidence(source_root, result["capabilities"], result)
        result["status"] = "PASS"
        exit_code = 0
        print("ADAPTER EVIDENCE PASS", result["counts"]["logicalAdapters"], "logical adapters;",
              result["counts"]["configuredMixins"], "configured Mixins;",
              result["counts"]["professionCategoryEntries"], "profession/category/entry rows", flush=True)
    except Exception as error:
        result["error"] = type(error).__name__ + ": " + str(error)
        print("CONTENT CATALOG FAILED", result["error"], file=sys.stderr, flush=True)
    finally:
        summary = (args.summary or output / "summary.json").resolve()
        summary.parent.mkdir(parents=True, exist_ok=True)
        summary.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("CONTENT CATALOG SUMMARY", summary, result["status"], flush=True)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
