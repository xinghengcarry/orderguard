"""Compile only diagnostic production classes against logger/failure-enum ports."""
from pathlib import Path
import hashlib
import json
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "src/main/java/com/immortaladdon/orderguard"
HERE = Path(__file__).resolve().parent
FILES = ["report/TableResult.java", "report/LateInjections.java", "compat/CompatFinding.java",
         "compat/CompatResult.java", "compat/CompatPresentation.java"]
with tempfile.TemporaryDirectory(prefix="diagnostics045-") as scratch:
    work = Path(scratch)
    stub = work / "com/immortaladdon/orderguard"
    (stub / "runtime").mkdir(parents=True)
    (stub / "OrderGuardMod.java").write_text('''package com.immortaladdon.orderguard;
import java.util.*;
public final class OrderGuardMod {
 public static final Log LOG = new Log();
 public static final class Log {
  public final List<String> lines = new ArrayList<>();
  public void info(String text, Object... args) { lines.add("INFO " + text + Arrays.toString(args)); }
  public void warn(String text, Object... args) { lines.add("WARN " + text + Arrays.toString(args)); }
  public void error(String text, Object... args) { lines.add("ERROR " + text + Arrays.toString(args)); }
 }
}''', encoding="utf-8")
    (stub / "runtime/FailureCode.java").write_text(
        "package com.immortaladdon.orderguard.runtime; public enum FailureCode { NONE }", encoding="utf-8")
    javac = Path("D:/java17/bin/javac.exe")
    java = Path("D:/java17/bin/java.exe")
    output = work / "classes"
    inputs = [SOURCE / name for name in FILES]
    subprocess.run([str(javac), "-encoding", "UTF-8", "-d", str(output),
                    str(stub / "OrderGuardMod.java"), str(stub / "runtime/FailureCode.java"),
                    *map(str, inputs), str(HERE / "Diagnostics045Harness.java")], check=True)
    result = subprocess.run([str(java), "-cp", str(output), "diagnostics045.Diagnostics045Harness"],
                            check=True, capture_output=True, text=True, encoding="utf-8")
    print(result.stdout, end="")
    (HERE / "result.json").write_text(json.dumps({
        "status": "PASS", "scope": "isolated production diagnostics; no game/Forge lifecycle",
        "java": str(java), "output": result.stdout.strip(),
        "sources": {str(path.relative_to(ROOT)): hashlib.sha256(path.read_bytes()).hexdigest() for path in inputs}
    }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
