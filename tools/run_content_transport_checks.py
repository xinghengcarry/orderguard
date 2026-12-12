"""Run actual content transport callbacks with controlled MC/Forge ports, without launching a game."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import re
import subprocess

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "src/main/java"
PACKAGE = Path("com/immortaladdon/orderguard/content")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, default=Path("D:/java17"))
    parser.add_argument("--source-root", type=Path, default=SOURCE, help="Exact Java source root; no draft fallback")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/content-transport-checks")
    parser.add_argument("--summary", type=Path)
    args = parser.parse_args()
    output = args.output_dir.resolve(); output.mkdir(parents=True, exist_ok=True)
    generated = output / "generated"; classes = output / "classes"; classes.mkdir(exist_ok=True)
    result = {"schemaVersion": 1, "status": "FAIL", "scope": "actual ContentNet/Receiver callbacks; controlled MC/Forge/DCR boundaries; no runtime or wire-byte verification",
              "sourceRoot": str(args.source_root.resolve()), "sources": [], "checks": 0}
    stubs = {
        "com/immortaladdon/orderguard/OrderGuardMod.java": '''package com.immortaladdon.orderguard;
public final class OrderGuardMod { public static final Config CFG=new Config();public static Config config(){return CFG;}
 public static final Log LOG=new Log();public static final class Config{public boolean enabled=true;}
 public static final class Log{public void warn(String s,Object...a){}} }''',
        "com/immortaladdon/orderguard/OrderGuard.java": '''package com.immortaladdon.orderguard;
public final class OrderGuard {public static boolean failCatalog;public record Group(java.util.List<String> professions){}
 public static java.util.List<Group> catalog(){if(failCatalog)throw new IllegalStateException("catalog fault");
 return java.util.List.of(new Group(java.util.List.of("LEIYU","NEW_DLC")));}}''',
        "net/minecraft/network/Connection.java": "package net.minecraft.network;public final class Connection{public boolean present=true;}",
        "net/minecraft/resources/ResourceLocation.java": "package net.minecraft.resources;public record ResourceLocation(String namespace,String path){}",
        "net/minecraft/network/FriendlyByteBuf.java": '''package net.minecraft.network;
public final class FriendlyByteBuf{private final java.util.List<Object> values=new java.util.ArrayList<>();private int cursor;
 public FriendlyByteBuf writeUtf(String s,int max){if(s.length()>max)throw new IllegalArgumentException("too long");values.add(s);return this;}
 public String readUtf(int max){return(String)values.get(cursor++);}public FriendlyByteBuf writeBoolean(boolean b){values.add(b);return this;}
 public boolean readBoolean(){return(boolean)values.get(cursor++);}public FriendlyByteBuf writeEnum(Enum<?> e){values.add(e.ordinal());return this;}
 public <T extends Enum<T>>T readEnum(Class<T> t){return t.getEnumConstants()[(int)values.get(cursor++)];}public int remaining(){return values.size()-cursor;}}''',
        "net/minecraft/server/MinecraftServer.java": '''package net.minecraft.server;
public final class MinecraftServer{public final java.util.List<net.minecraft.server.level.ServerPlayer> players=new java.util.ArrayList<>();public String owner="";
 public boolean isSingleplayerOwner(Object profile){return owner.equals(profile);}public PlayerList getPlayerList(){return new PlayerList(players);}
 public record PlayerList(java.util.List<net.minecraft.server.level.ServerPlayer> players){public java.util.List<net.minecraft.server.level.ServerPlayer> getPlayers(){return players;}}}''',
        "net/minecraft/server/level/ServerPlayer.java": '''package net.minecraft.server.level;
public final class ServerPlayer{public final String name;private final net.minecraft.server.MinecraftServer server;public boolean permitted,failSend;
 public final Link connection=new Link();public static final class Link{public final net.minecraft.network.Connection connection=new net.minecraft.network.Connection();}
 public ServerPlayer(String n,net.minecraft.server.MinecraftServer s,boolean p){name=n;server=s;permitted=p;}
 public boolean hasPermissions(int level){return permitted;}public net.minecraft.server.MinecraftServer getServer(){return server;}public Object getGameProfile(){return name;}}''',
        "net/minecraft/client/Minecraft.java": '''package net.minecraft.client;
public final class Minecraft{private static final Minecraft INSTANCE=new Minecraft();public net.minecraft.client.multiplayer.ClientPacketListener connection;
 public static Minecraft getInstance(){return INSTANCE;}public net.minecraft.client.multiplayer.ClientPacketListener getConnection(){return connection;}}''',
        "net/minecraft/client/multiplayer/ClientPacketListener.java": "package net.minecraft.client.multiplayer;public record ClientPacketListener(net.minecraft.network.Connection connection){public net.minecraft.network.Connection getConnection(){return connection;}}",
        "net/minecraftforge/network/NetworkDirection.java": "package net.minecraftforge.network;public enum NetworkDirection{PLAY_TO_SERVER,PLAY_TO_CLIENT}",
        "net/minecraftforge/network/NetworkEvent.java": '''package net.minecraftforge.network;
public final class NetworkEvent{public static final class Context{private final net.minecraft.server.level.ServerPlayer sender;private final net.minecraft.network.Connection connection;
 private final java.util.ArrayDeque<Runnable> queue=new java.util.ArrayDeque<>();public boolean handled;
 public Context(net.minecraft.server.level.ServerPlayer s,net.minecraft.network.Connection c){sender=s;connection=c;}
 public net.minecraft.server.level.ServerPlayer getSender(){return sender;}public net.minecraft.network.Connection getNetworkManager(){return connection;}
 public void enqueueWork(Runnable task){queue.add(task);}public void setPacketHandled(boolean value){handled=value;}public void drain(){while(!queue.isEmpty())queue.remove().run();}}}''',
        "net/minecraftforge/network/NetworkRegistry.java": '''package net.minecraftforge.network;
public final class NetworkRegistry{public static net.minecraftforge.network.simple.SimpleChannel last;public static String protocol;
 public static net.minecraftforge.network.simple.SimpleChannel newSimpleChannel(net.minecraft.resources.ResourceLocation id,java.util.function.Supplier<String> version,java.util.function.Predicate<String> c,java.util.function.Predicate<String> s){protocol=version.get();return last=new net.minecraftforge.network.simple.SimpleChannel();}
 public static java.util.function.Predicate<String> acceptMissingOr(java.util.function.Predicate<String> predicate){return v->"ABSENT".equals(v)||predicate.test(v);}}''',
        "net/minecraftforge/network/PacketDistributor.java": '''package net.minecraftforge.network;
public final class PacketDistributor{public static final Player PLAYER=new Player();public static final class Player{
 public Target with(java.util.function.Supplier<net.minecraft.server.level.ServerPlayer> s){return new Target(s.get());}}
 public record Target(net.minecraft.server.level.ServerPlayer player){}}''',
        "net/minecraftforge/network/simple/SimpleChannel.java": '''package net.minecraftforge.network.simple;
public final class SimpleChannel{public final java.util.Map<Integer,java.util.function.BiConsumer<Object,java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context>>> handlers=new java.util.HashMap<>();
 public final java.util.List<Delivery> deliveries=new java.util.ArrayList<>();public final java.util.List<net.minecraft.server.level.ServerPlayer> attempts=new java.util.ArrayList<>();public Object outgoing;
 public record Delivery(net.minecraft.server.level.ServerPlayer player,Object packet){}
 public <T>void registerMessage(int id,Class<T> type,java.util.function.BiConsumer<T,net.minecraft.network.FriendlyByteBuf> encoder,java.util.function.Function<net.minecraft.network.FriendlyByteBuf,T> decoder,java.util.function.BiConsumer<T,java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context>> consumer,java.util.Optional<net.minecraftforge.network.NetworkDirection> direction){handlers.put(id,(p,c)->consumer.accept(type.cast(p),c));}
 public boolean isRemotePresent(net.minecraft.network.Connection c){return c.present;}public void sendToServer(Object packet){outgoing=packet;}
 public void send(net.minecraftforge.network.PacketDistributor.Target target,Object packet){var p=target.player();attempts.add(p);if(p.failSend)throw new IllegalStateException("injected send failure");deliveries.add(new Delivery(p,packet));}
 public void receive(int id,Object packet,net.minecraftforge.network.NetworkEvent.Context context){handlers.get(id).accept(packet,()->context);}
 public void reset(){deliveries.clear();attempts.clear();outgoing=null;}}''',
        "com/immortaladdon/orderguard/content/DcrAccess.java": '''package com.immortaladdon.orderguard.content;
public final class DcrAccess{private static final java.util.Map<String,Integer> masks=new java.util.HashMap<>();public static int writes,commands;public static boolean failRead;
 public static void reset(){masks.clear();writes=commands=0;failRead=false;}public static void clientSessionCleared(){}
 private static ContentStatePort.View view(){if(failRead)throw new IllegalStateException("read fault");StringBuilder b=new StringBuilder();
 masks.forEach((p,m)->{for(ContentCategory c:ContentCategory.values())if(c!=ContentCategory.ALL&&(m&c.mask)!=0)b.append("C:").append(p).append(':').append(c).append('\\n');});
 String body=b.toString();return new ContentStatePort.View(body,ContentState.parse(body),true,"RESOLVED","controlled",1,1);}
 public static ContentStatePort queries(net.minecraft.server.MinecraftServer server){return DcrAccess::view;}
 public static DcrCommandPort commands(net.minecraft.server.MinecraftServer server){return(p,c,on)->{commands++;int before=masks.getOrDefault(p,0),after=ContentChangeService.desired(before,c,on);if(before!=after){writes++;masks.put(p,after);}return view();};}}''',
    }
    stubs["com/immortaladdon/orderguard/content/ContentManagementCapabilities.java"] = """package com.immortaladdon.orderguard.content;
public final class ContentManagementCapabilities {public static String fault;
public static java.util.Optional<String> disabledReason(String p){return java.util.Optional.ofNullable(fault);}
public static java.util.Optional<String> disabledForMask(String profession,int mask){return java.util.Optional.ofNullable(fault);}
public static String statusMessage(){return fault==null?"":"adapter unavailable: "+fault;}}
"""
    try:
        sources = []
        for relative, text in stubs.items():
            file = generated / relative; file.parent.mkdir(parents=True, exist_ok=True); file.write_text(text, encoding="utf-8"); sources.append(file)
        for name in ["ContentNet", "ContentClientReceiver", "ContentClientState", "ContentStatePort", "DcrCommandPort", "ContentQueryService", "ContentChangeService"]:
            sources.append(args.source_root / PACKAGE / (name + ".java"))
        for name in ["ContentState", "ContentCategory", "ContentIdentity", "ContentOwners", "ContentCapabilityCatalog"]:
            sources.append(args.source_root / PACKAGE / (name + ".java"))
        sources.append(PROJECT / "tools/ContentTransportHarness.java")
        for source in sources:
            result["sources"].append({"path": str(source.resolve()), "sha256": hashlib.sha256(source.read_bytes()).hexdigest()})
        argfile = output / "compile.args"
        argfile.write_text("\n".join('"' + str(value).replace("\\", "/") + '"' for value in ["-encoding", "UTF-8", "-proc:none", "--release", "17", "-d", classes, *sources]), encoding="utf-8")
        with (output / "execution.log").open("w", encoding="utf-8") as log:
            for command in [[args.java_home / "bin/javac.exe", "@" + str(argfile)], [args.java_home / "bin/java.exe", "-cp", classes, "com.immortaladdon.orderguard.content.ContentTransportHarness"]]:
                completed = subprocess.run(list(map(str, command)), cwd=PROJECT, env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8", PYTHONIOENCODING="utf-8"), capture_output=True, text=True, encoding="utf-8", errors="replace")
                text = completed.stdout + completed.stderr; print(text, end="", flush=True); log.write(text); log.flush()
                if completed.returncode: raise subprocess.CalledProcessError(completed.returncode, command)
                match = re.search(r"CONTENT TRANSPORT PASS \((\d+) checks", text)
                if match: result["checks"] = int(match.group(1))
        if result["checks"] == 0: raise AssertionError("Harness did not publish its check count")
        result["status"] = "PASS"
    except Exception as error:
        result["error"] = type(error).__name__ + ": " + str(error)
        raise
    finally:
        summary = (args.summary or output / "summary.json").resolve(); summary.parent.mkdir(parents=True, exist_ok=True)
        summary.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print("CONTENT TRANSPORT SUMMARY", summary, result["status"], flush=True)


if __name__ == "__main__":
    main()
