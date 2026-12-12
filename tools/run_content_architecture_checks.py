"""Controlled content resolver/world/service/callback fixtures. Never starts Forge or writes world data."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "src/main/java"


def run(command, output):
    result = subprocess.run(list(map(str, command)), cwd=PROJECT,
                            env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8"),
                            capture_output=True, text=True, encoding="utf-8", errors="replace")
    output.write(result.stdout + result.stderr)
    print(result.stdout + result.stderr, end="", flush=True)
    if result.returncode: raise subprocess.CalledProcessError(result.returncode, command)
    return result.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--source-root", type=Path, default=SOURCE, help="Exact Java source root; no draft fallback")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/content-architecture-checks")
    parser.add_argument("--summary", type=Path)
    args = parser.parse_args()
    output = args.output_dir.resolve(); output.mkdir(parents=True, exist_ok=True)
    generated = output / "generated"; classes = output / "classes"; classes.mkdir(exist_ok=True)
    source_root = args.source_root.resolve()
    result = {"schemaVersion": 1, "status": "FAIL", "scope": "controlled ABI fixtures; not Forge runtime or disk persistence",
              "sourceRoot": str(source_root), "sources": []}
    try:
        stubs = {
            "com/immortaladdon/orderguard/OrderGuardMod.java": '''package com.immortaladdon.orderguard;
public final class OrderGuardMod {
 public static final Config CFG=new Config(); public static Config config(){return CFG;}
 public static final Log LOG=new Log(); public static final class Config { public boolean enabled=true; }
 public static final class Log { public void warn(String s,Object...v){} public void info(String s,Object...v){} }
}''',
            "net/minecraft/nbt/Tag.java": "package net.minecraft.nbt; public final class Tag { public static final int TAG_STRING=8, TAG_LIST=9; }",
            "net/minecraft/nbt/ListTag.java": "package net.minecraft.nbt; public final class ListTag extends java.util.ArrayList<String> { public String getString(int i){return get(i);} }",
            "net/minecraft/nbt/CompoundTag.java": '''package net.minecraft.nbt;
public final class CompoundTag {
 private final java.util.Map<String,ListTag> values=new java.util.HashMap<>();
 public ListTag getList(String key,int type){return values.getOrDefault(key,new ListTag());}
 public void put(String key,ListTag value){values.put(key,value);} public boolean contains(String key,int type){return values.containsKey(key);}
}''',
            "net/minecraft/world/level/saveddata/SavedData.java": '''package net.minecraft.world.level.saveddata;
public abstract class SavedData {
 private boolean dirty; public abstract net.minecraft.nbt.CompoundTag save(net.minecraft.nbt.CompoundTag tag);
 public boolean isDirty(){return dirty;} public void setDirty(){dirty=true;} public void setDirty(boolean value){dirty=value;}
}''',
            "net/minecraft/world/level/storage/DimensionDataStorage.java": '''package net.minecraft.world.level.storage;
public final class DimensionDataStorage {
 public net.minecraft.world.level.saveddata.SavedData data;
 private final java.util.Map<String,net.minecraft.world.level.saveddata.SavedData> worldRecords=new java.util.HashMap<>();
 public void remember(net.minecraft.world.level.saveddata.SavedData value){data=value;worldRecords.put("renamed_world_switch",value);}
 public <T extends net.minecraft.world.level.saveddata.SavedData> T get(java.util.function.Function<net.minecraft.nbt.CompoundTag,T> reader,String id){throw new AssertionError("must never read uncached world data");}
}''',
            "net/minecraft/server/MinecraftServer.java": '''package net.minecraft.server;
public final class MinecraftServer {
 public boolean sameThread=true;
 public final net.minecraft.world.level.storage.DimensionDataStorage storage=new net.minecraft.world.level.storage.DimensionDataStorage();
 public boolean isSameThread(){return sameThread;} public World overworld(){return new World(storage);}
 public record World(net.minecraft.world.level.storage.DimensionDataStorage storage){ public net.minecraft.world.level.storage.DimensionDataStorage getDataStorage(){return storage;} }
}''',
        }
        stubs.update({
            "com/immortaladdon/orderguard/compat/ContentAdapterPlugin.java": """package com.immortaladdon.orderguard.compat;
public final class ContentAdapterPlugin { public static String fault;
public static java.util.Optional<String> disabledReason(String profession){return java.util.Optional.ofNullable(fault);}
public static java.util.Optional<String> disabledReason(String profession, int mask){return java.util.Optional.ofNullable(fault);}
public static java.util.Map<String,String> unsupportedAdapters(){return fault==null?java.util.Map.of():java.util.Map.of("fixture",fault);}}
""",
            "net/minecraft/server/level/ServerPlayer.java": "package net.minecraft.server.level; public final class ServerPlayer {}",
            "com/tearhpi/immortal/profession/Profession.java": "package com.tearhpi.immortal.profession; public enum Profession { LEIYU, OTHER }",
            "com/tearhpi/immortal/profession/Talent.java": "package com.tearhpi.immortal.profession; public record Talent(String theme) {}",
            "com/tearhpi/immortal/profession/ProfessionService.java": "package com.tearhpi.immortal.profession; public final class ProfessionService { public static Profession profession(net.minecraft.server.level.ServerPlayer p){return Profession.LEIYU;} }",
            "com/immortaldlc/fanren/RawCallback.java": "package com.immortaldlc.fanren; public final class RawCallback { public int events,cleanups; public void onTick(){events++;} public void onRunEnd(){cleanups++;} }",
        })
        for owner in ("stellaraxis", "taiji", "leiyu", "thunderwalker"):
            base = "com/immortaladdon/" + owner + "/dcr/"
            package = "package com.immortaladdon." + owner + ".dcr; "
            stubs[base + "DcrBus.java"] = package + 'public final class DcrBus { public static boolean isLeader(){return com.immortaladdon.orderguard.content.ContentArchitectureHarness.leader.equals("' + owner + '");} }'
            stubs[base + "DcrProfessionSwitch.java"] = package + "public final class DcrProfessionSwitch extends com.immortaladdon.orderguard.content.ContentArchitectureHarness.Backend {}"
        sources = []
        for relative, text in stubs.items():
            file = generated / relative; file.parent.mkdir(parents=True, exist_ok=True); file.write_text(text, encoding="utf-8"); sources.append(file)
        package = Path("com/immortaladdon/orderguard/content")
        names = ["DcrBackendResolver", "DcrBackendProvider", "DcrPersistenceSnapshot", "DcrAccess", "ContentStatePort", "DcrCommandPort", "ContentQueryService", "ContentChangeService", "ContentClientState", "ContentGate", "ContentCallbacks", "ContentRuntimeCapabilities", "ContentManagementCapabilities"]
        sources.extend(source_root / package / (name + ".java") for name in names)
        for name in ["ContentState", "ContentCategory", "ContentIdentity", "ContentOwners", "ContentCapabilityCatalog"]:
            sources.append(source_root / package / (name + ".java"))
        sources += [PROJECT / "tools/fixtures/content/LegacyDcrAccess.java", PROJECT / "tools/ContentArchitectureHarness.java", PROJECT / "tools/ContentBoundaryHarness.java"]
        for file in sources:
            result["sources"].append({"path": str(file.resolve()), "sha256": hashlib.sha256(file.read_bytes()).hexdigest()})
        argfile = output / "compile.args"
        arguments = ["-encoding", "UTF-8", "-proc:none", "--release", "17", "-d", classes, *sources]
        argfile.write_text("\n".join('"' + str(value).replace("\\", "/") + '"' for value in arguments), encoding="utf-8")
        with (output / "execution.log").open("w", encoding="utf-8") as stream:
            run([args.java_home / "bin/javac.exe", "@" + str(argfile)], stream)
            text = run([args.java_home / "bin/java.exe", "-cp", classes, "com.immortaladdon.orderguard.content.ContentArchitectureHarness"], stream)
            boundary = run([args.java_home / "bin/java.exe", "-cp", classes, "com.immortaladdon.orderguard.content.ContentBoundaryHarness"], stream)
            result["boundaryChecks"] = int(re.search(r"CONTENT BOUNDARY PASS \((\d+) checks", boundary).group(1))
            result["checks"] = int(re.search(r"CONTENT ARCHITECTURE PASS \((\d+) checks", text).group(1))
        result["status"] = "PASS"
    except Exception as failure:
        result["error"] = type(failure).__name__ + ": " + str(failure)
        raise
    finally:
        summary = (args.summary or output / "summary.json").resolve(); summary.parent.mkdir(parents=True, exist_ok=True)
        summary.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("CONTENT ARCHITECTURE SUMMARY", summary, result["status"], flush=True)


if __name__ == "__main__": main()
