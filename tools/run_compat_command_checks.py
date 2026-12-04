"""Execute production compat command bytecode with real report I/O and isolated command/lifecycle ports."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import subprocess

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2]
LIBRARIES = GAME.parents[1] / "libraries"

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", type=Path, required=True, help="actual candidate supplying production bytecode/dependencies")
    parser.add_argument("--source-root", type=Path, help="compile the actual command source, otherwise execute candidate command bytecode")
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--summary", type=Path)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    args = parser.parse_args()
    out = args.output_dir.resolve()
    out.mkdir(parents=True, exist_ok=True)
    if any(out.iterdir()): raise FileExistsError("Use a new empty evidence directory: " + str(out))
    release = args.release.resolve(strict=True)
    summary = (args.summary or out / "summary.json").resolve()
    javac, java = str(args.java_home / "bin/javac.exe"), str(args.java_home / "bin/java.exe")
    sources = [PROJECT / "tools/CompatCommandHarness.java"]
    stubs = {
        "net/minecraftforge/fml/loading/FMLPaths.java": "package net.minecraftforge.fml.loading; public enum FMLPaths { GAMEDIR; public static java.nio.file.Path ROOT; public java.nio.file.Path get(){return ROOT;} }",
        "com/immortaladdon/orderguard/compat/CompatibilityMonitor.java": "package com.immortaladdon.orderguard.compat; public final class CompatibilityMonitor {public static CompatResult TEST; public static int READS; public static CompatResult result(){READS++;return TEST;}}",
        "net/minecraft/network/chat/Component.java": "package net.minecraft.network.chat; public interface Component { String getString(); static MutableComponent literal(String s){return new MutableComponent(s);} static MutableComponent m_237113_(String s){return new MutableComponent(s);} }",
        "net/minecraft/network/chat/MutableComponent.java": "package net.minecraft.network.chat; public final class MutableComponent implements Component {private final String text; public MutableComponent(String s){text=s;} public String getString(){return text;}}",
        "net/minecraft/commands/CommandSourceStack.java": """package net.minecraft.commands; public class CommandSourceStack {
public final java.util.List<String> SUCCESS=new java.util.ArrayList<>(), FAILURE=new java.util.ArrayList<>(); public Runnable FIRST_SUCCESS;
public void sendSuccess(java.util.function.Supplier<net.minecraft.network.chat.Component> text,boolean broadcast){SUCCESS.add(text.get().getString()); if(FIRST_SUCCESS!=null){Runnable hook=FIRST_SUCCESS;FIRST_SUCCESS=null;hook.run();}}
public void m_288197_(java.util.function.Supplier<net.minecraft.network.chat.Component> text,boolean broadcast){sendSuccess(text,broadcast);}
public void sendFailure(net.minecraft.network.chat.Component text){FAILURE.add(text.getString());} public void m_81352_(net.minecraft.network.chat.Component text){sendFailure(text);} }""",
    }
    for relative, text in stubs.items():
        target=out / "stubs" / relative
        target.parent.mkdir(parents=True,exist_ok=True); target.write_text(text,encoding="utf-8"); sources.append(target)
    dependency_paths = [LIBRARIES / "com/google/code/gson/gson/2.10/gson-2.10.jar",
                        LIBRARIES / "org/ow2/asm/asm/9.5/asm-9.5.jar", LIBRARIES / "org/ow2/asm/asm-tree/9.5/asm-tree-9.5.jar"]
    classes=out / "classes"; classes.mkdir()
    classpath=os.pathsep.join(map(str,[classes,release,*dependency_paths]))
    commands=[]
    bytecode=release
    if args.source_root:
        bytecode=out / "production-classes"; bytecode.mkdir()
        mapped=Path("D:/gradle-home/caches/forge_gradle/minecraft_user_repo/net/minecraftforge/forge/1.20.1-47.4.28_mapped_official_1.20.1/forge-1.20.1-47.4.28_mapped_official_1.20.1.jar")
        if not mapped.is_file():
            candidates=list(Path("D:/gradle-home/caches").rglob("forge-1.20.1-47.4.28_mapped_official_1.20.1.jar"))
            if not candidates: raise FileNotFoundError("Mapped Forge compile dependency missing")
            mapped=candidates[0]
        profile=json.loads((GAME / (GAME.name + ".json")).read_text(encoding="utf-8"))
        compile_deps=[mapped,release,GAME / "mods/immortal-公测V1.3-hotfix1.jar"]
        for entry in profile["libraries"]:
            relative=entry.get("downloads",{}).get("artifact",{}).get("path")
            if relative and (LIBRARIES / relative).is_file(): compile_deps.append(LIBRARIES / relative)
        compile_deps += [p for p in (LIBRARIES / "net/minecraftforge").rglob("*47.4.28*.jar") if p.is_file()]
        source=args.source_root.resolve() / "com/immortaladdon/orderguard/command/OrderGuardCommand.java"
        commands.append([javac,"-encoding","UTF-8","--release","17","-proc:none","-cp",os.pathsep.join(map(str,dict.fromkeys(compile_deps))),"-d",str(bytecode),str(source)])
    commands += [[javac,"-encoding","UTF-8","--release","17","-proc:none","-cp",classpath,"-d",str(classes),*map(str,sources)],
                 [java,"-cp",classpath,"CompatCommandHarness",str(bytecode),str(out / "cases")]]
    def records(paths):
        return [{"path":str(path.resolve()),"sha256":hashlib.sha256(path.read_bytes()).hexdigest()} for path in dict.fromkeys(paths)]
    frozen_sources=[Path(__file__).resolve(), PROJECT / "tools/CompatCommandHarness.java"]
    if args.source_root: frozen_sources.append(source)
    result={"schemaVersion":1,"status":"FAIL","release":str(release),"releaseSha256":hashlib.sha256(release.read_bytes()).hexdigest(),
            "executionMode":"PRODUCTION_SOURCE" if args.source_root else "RELEASE","steps":[],
            "scope":"Executes unchanged command handler/reply bytecode extracted from the selected artifact; only Minecraft feedback/lifecycle/path ports are stubbed, report sink and presentation are actual candidate classes. No dispatcher registration/game/server run.",
            "sourceInputs":records(frozen_sources),"generatedPorts":records(sources[1:]),
            "dependencies":records([*dependency_paths, *(compile_deps if args.source_root else [])])}
    if args.source_root: result["sourceRoot"]=str(args.source_root.resolve())
    for index,command in enumerate(commands):
        log=out / f"{index}.log"
        # @argfile avoids Windows command length limits; forward-slash paths are safe inside quoted javac arguments.
        actual=command
        if command[0].endswith("javac.exe"):
            argfile=out / f"javac-{index}.args"
            argfile.write_text("\n".join('"'+str(a).replace('\\','/').replace('"','\\"')+'"' for a in command[1:])+"\n",encoding="utf-8")
            actual=[command[0],"@"+str(argfile)]
        with log.open("w",encoding="utf-8") as stream:
            executed=subprocess.run(actual,stdout=stream,stderr=subprocess.STDOUT,env=dict(os.environ,JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"))
        result["steps"].append({"status":"PASS" if executed.returncode == 0 else "FAIL","command":command,"returnCode":executed.returncode,"log":str(log)})
        if executed.returncode:
            result["error"]=log.read_text(encoding="utf-8",errors="replace"); print(result["error"]); break
    else:
        result["details"]=json.loads((out / "cases/command-summary.json").read_text(encoding="utf-8"))
        changed=[item["path"] for key in ("sourceInputs","generatedPorts","dependencies") for item in result[key]
                 if hashlib.sha256(Path(item["path"]).read_bytes()).hexdigest() != item["sha256"]]
        if hashlib.sha256(release.read_bytes()).hexdigest() != result["releaseSha256"]: changed.append(str(release))
        if changed:
            result["error"]="Inputs changed during command checks: " + ", ".join(changed)
        else:
            result.update(status="PASS",frozenInputsUnchanged=True)
            print("PASS", result["details"]["checks"], "command checks")
    summary.parent.mkdir(parents=True,exist_ok=True)
    summary.write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    return 0 if result["status"]=="PASS" else 1

if __name__=="__main__": raise SystemExit(main())
