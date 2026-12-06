"""Compile the real config parser/I/O with only logging/path stubs; no game launch."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess

PROJECT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=PROJECT / "src/main/java/com/immortaladdon/orderguard/OrderGuardConfig.java")
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/config-schema-checks")
    parser.add_argument("--support-source", type=Path, action="append", default=[],
                        help="Additional real Java source file or directory (repeatable); overrides automatic pure sorting dependencies")
    args = parser.parse_args()
    out = args.output_dir.absolute()
    out.mkdir(parents=True, exist_ok=True)
    stubs = {
        "com/immortaladdon/orderguard/OrderGuardMod.java": """package com.immortaladdon.orderguard; public final class OrderGuardMod {
public static final Log LOG=new Log(); public static final class Log {
public void info(String message,Object... values){} public void warn(String message,Object... values){}
public void error(String message,Object... values){} }}""",
        "net/minecraftforge/fml/loading/FMLPaths.java": """package net.minecraftforge.fml.loading;
public enum FMLPaths { CONFIGDIR; public java.nio.file.Path get(){ throw new AssertionError("test must use explicit temporary path"); }}""",
    }
    sources = [args.source.absolute(), PROJECT / "tools/ConfigRecovery045Harness.java", PROJECT / "tools/ConfigHarness.java"]
    support = args.support_source
    if not support and "LayoutOrdering.Options" in args.source.read_text(encoding="utf-8"):
        package = PROJECT / "src/main/java/com/immortaladdon/orderguard"
        support = [package / "layout", *[package / "sort" / (name + ".java") for name in
                    ("DlcGroup", "DlcOrder", "DlcCatalog", "LayoutOrdering", "LayoutPreview")]]
    for path in support:
        sources.extend(sorted(path.rglob("*.java")) if path.is_dir() else [path.absolute()])
    sources = list(dict.fromkeys(source.absolute() for source in sources))
    source_inputs = [{"path": str(source), "sha256": hashlib.sha256(source.read_bytes()).hexdigest()} for source in sources]
    for relative, text in stubs.items():
        target = out / "stubs" / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text, encoding="utf-8")
        sources.append(target)
    gson = PROJECT.parents[4] / "libraries/com/google/code/gson/gson/2.10/gson-2.10.jar"
    classes = out / "classes"
    classes.mkdir(exist_ok=True)
    (out / "case-files").mkdir(exist_ok=True)
    legacy_workspace = out / "legacy-workspace"
    legacy_workspace.mkdir(exist_ok=True)
    commands = [[str(args.java_home / "bin/javac.exe"), "-encoding", "UTF-8", "-proc:none", "--release", "17",
                 "-cp", str(gson), "-d", str(classes), *map(str, sources)],
                [str(args.java_home / "bin/java.exe"), "-cp", os.pathsep.join(map(str, [classes, gson])),
                 "ConfigRecovery045Harness", str(out / "case-files")],
                [str(args.java_home / "bin/java.exe"), "-cp", os.pathsep.join(map(str, [classes, gson])), "ConfigHarness"]]
    names = ("compile", "config-recovery-045", "config-roundtrip")
    result = {"status": "FAIL", "source": str(args.source.absolute()), "sourceInputs": source_inputs,
              "scope": "actual 0.4.5 config parser and I/O; log and unused FMLPaths stubbed; isolated recovery, field-level repairs, schema compatibility and I/O failure injection",
              "commands": commands,
              "checks": [{"name": name, "status": "SKIP", "log": str(out / (str(index) + ".log"))}
                         for index, name in enumerate(names)]}
    try:
        for index, command in enumerate(commands):
            with (out / (str(index) + ".log")).open("w", encoding="utf-8") as stream:
                executed = subprocess.run(command, cwd=legacy_workspace if index == 2 else PROJECT, stdout=stream, stderr=subprocess.STDOUT,
                                          env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"))
            result["checks"][index]["status"] = "PASS" if executed.returncode == 0 else "FAIL"
            if executed.returncode:
                raise RuntimeError((out / (str(index) + ".log")).read_text(encoding="utf-8", errors="replace"))
        result["status"] = "PASS"
        print((out / "1.log").read_text(encoding="utf-8"), end="")
        print((out / "2.log").read_text(encoding="utf-8"), end="")
    except Exception as error:
        result["error"] = str(error)
        print(result["error"])
    finally:
        (out / "summary.json").write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())
