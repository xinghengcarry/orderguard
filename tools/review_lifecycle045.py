"""Execute actual OrderGuardMod lifecycle handlers against isolated module/event ports.
Does not start Forge, connect to sockets, load worlds or modify production files.
"""
from pathlib import Path
import hashlib
import json
import os
import subprocess

PROJECT = Path(__file__).resolve().parents[1]
OUT = PROJECT / "build/integration-review-045/lifecycle"
SOURCE = PROJECT / "src/main/java/com/immortaladdon/orderguard/OrderGuardMod.java"
PORTS = {
    "org/slf4j/Logger": "public class Logger {public void info(String s,Object...v){}public void warn(String s,Object...v){}public void error(String s,Object...v){review.Probe.logErrors++;}}",
    "com/mojang/logging/LogUtils": "public class LogUtils {public static org.slf4j.Logger getLogger(){return new org.slf4j.Logger();}}",
    "net/minecraft/network/chat/Component": "public record Component(String value){public static Component literal(String s){return new Component(s);}}",
    "net/minecraft/network/Connection": "public class Connection {public boolean connected=true;public Object listener;public String reason;public boolean isConnected(){return connected;}public Object getPacketListener(){return listener;}public void disconnect(net.minecraft.network.chat.Component c){reason=c.value();connected=false;review.Probe.events.add(\"disconnect\");}}",
    "net/minecraft/server/network/ServerLoginPacketListenerImpl": "public class ServerLoginPacketListenerImpl {public final net.minecraft.network.Connection connection;public ServerLoginPacketListenerImpl(net.minecraft.network.Connection c){connection=c;}public void disconnect(net.minecraft.network.chat.Component c){review.Probe.events.add(\"login-reason\");connection.disconnect(c);}}",
    "net/minecraft/server/MinecraftServer": "public class MinecraftServer {public boolean dedicated=true;public boolean isDedicatedServer(){return dedicated;}public int getTickCount(){return 20;}public PlayerList getPlayerList(){return new PlayerList();}public static class PlayerList{public java.util.List<net.minecraft.server.level.ServerPlayer> getPlayers(){return java.util.List.of();}}}",
    "net/minecraft/server/level/ServerPlayer": "public class ServerPlayer {public final Link connection=new Link();public net.minecraft.server.MinecraftServer server;public ServerPlayer(net.minecraft.server.MinecraftServer s){server=s;}public net.minecraft.server.MinecraftServer getServer(){return server;}public Profile getGameProfile(){return new Profile();}public void sendSystemMessage(net.minecraft.network.chat.Component c){}public static class Profile {public String getName(){return \"fixture\";}}public static class Link{public final net.minecraft.network.Connection connection=new net.minecraft.network.Connection();public void disconnect(net.minecraft.network.chat.Component c){connection.disconnect(c);}}}",
    "net/minecraftforge/eventbus/api/EventPriority": "public enum EventPriority {HIGHEST,LOWEST}",
    "net/minecraftforge/eventbus/api/IEventBus": "public class IEventBus {public <T> void addListener(java.util.function.Consumer<T> c){}public <T> void addListener(EventPriority p,java.util.function.Consumer<T> c){}}",
    "net/minecraftforge/common/MinecraftForge": "public class MinecraftForge {public static final net.minecraftforge.eventbus.api.IEventBus EVENT_BUS=new net.minecraftforge.eventbus.api.IEventBus();}",
    "net/minecraftforge/fml/common/Mod": "public @interface Mod {String value();}",
    "net/minecraftforge/api/distmarker/Dist": "public enum Dist {CLIENT,DEDICATED_SERVER}",
    "net/minecraftforge/fml/DistExecutor": "public class DistExecutor {public static void unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist d,java.util.function.Supplier<Runnable> r){r.get().run();}}",
    "net/minecraftforge/fml/javafmlmod/FMLJavaModLoadingContext": "public class FMLJavaModLoadingContext {public static FMLJavaModLoadingContext get(){return new FMLJavaModLoadingContext();}public net.minecraftforge.eventbus.api.IEventBus getModEventBus(){return new net.minecraftforge.eventbus.api.IEventBus();}}",
    "net/minecraftforge/event/entity/player/PlayerNegotiationEvent": "public class PlayerNegotiationEvent {private final net.minecraft.network.Connection c;public PlayerNegotiationEvent(net.minecraft.network.Connection c){this.c=c;}public net.minecraft.network.Connection getConnection(){return c;}}",
    "net/minecraftforge/event/entity/player/PlayerEvent": "public class PlayerEvent {public static class PlayerLoggedInEvent {private final Object entity;public PlayerLoggedInEvent(Object e){entity=e;}public Object getEntity(){return entity;}}}",
    "net/minecraftforge/event/TickEvent": "public class TickEvent {public enum Phase {START,END}public static class ServerTickEvent {public Phase phase=Phase.END;public net.minecraft.server.MinecraftServer getServer(){return new net.minecraft.server.MinecraftServer();}}}",
    "com/immortaladdon/orderguard/OrderGuardConfig": "public class OrderGuardConfig {public boolean enabled=true,reorder=true,lockCoreSegment=true,requireClientOnDedicatedServer=true;public int watchdogTicks=20;public java.util.Map<String,String> tableModes=java.util.Map.of();public boolean scanDlcSwitchMaps=true;public static OrderGuardConfig defaults(){return new OrderGuardConfig();}public static OrderGuardConfig load(){return defaults();}}",
    "com/immortaladdon/orderguard/LayoutState": "public class LayoutState {public record Token(long value){}}",
    "com/immortaladdon/orderguard/OrderGuard": "public class OrderGuard {public static class LayoutLockedException extends RuntimeException{}public static long generation(){return 0;}public static boolean canRestoreLocal(long v){return true;}public static boolean canRestoreLocal(LayoutState.Token t){return true;}public static void normalize(String s,boolean w){review.Probe.events.add(\"normalize\");}public static void preparationFailed(String s,Throwable t){}public static void sealServerLayout(){}public static void releaseServerLayout(){}public static String label(){return \"fixture\";}public static java.util.List<com.immortaladdon.orderguard.report.TableResult> results(){return java.util.List.of();}public static String loginRejection(){review.Probe.events.add(\"layout-preflight\");return review.Probe.layoutIssue;}public static boolean drifted(){return false;}}",
    "com/immortaladdon/orderguard/report/TableResult": "public class TableResult {public String status,table,error;}",
    "com/immortaladdon/orderguard/table/SwitchMaps": "public class SwitchMaps {public static void setScanDlc(boolean v){}}",
    "com/immortaladdon/orderguard/command/OrderGuardCommand": "public class OrderGuardCommand {public static void register(Object e){}}",
    "com/immortaladdon/orderguard/compat/CompatibilityMonitor": "public class CompatibilityMonitor {public static void capture(String s){}public static void finish(){}}",
    "com/immortaladdon/orderguard/client/ClientHint": "public class ClientHint {public static void afterServerStopped(){}public static void onJoin(){}}",
    "com/immortaladdon/orderguard/net/LayoutSync": "public class LayoutSync {public static void register(){}public static String loginRejection(net.minecraft.network.Connection c){review.Probe.events.add(\"transport-preflight\");return review.Probe.transportIssue;}public static void negotiate(net.minecraftforge.event.entity.player.PlayerNegotiationEvent e){review.Probe.events.add(\"layout-negotiate\");}public static boolean remoteInstalled(net.minecraft.network.Connection c){return true;}}",
    "com/immortaladdon/orderguard/debuff/DebuffNetwork": "public class DebuffNetwork {public static void register(){}public static void negotiate(net.minecraftforge.event.entity.player.PlayerNegotiationEvent e){review.Probe.events.add(\"hud-negotiate\");if(review.Probe.hudDisconnect)e.getConnection().disconnect(net.minecraft.network.chat.Component.literal(\"HUD failed\"));}}",
    "com/immortaladdon/orderguard/debuff/DebuffSafety": "public class DebuffSafety {public static void validateLocal(){}public static void stop(net.minecraft.server.MinecraftServer s){}}",
    "com/immortaladdon/orderguard/debuff/MobHudAddons": "public class MobHudAddons {public static void receive(net.minecraftforge.fml.event.lifecycle.InterModProcessEvent e){}}",
    "com/immortaladdon/orderguard/content/ContentNet": "public class ContentNet {public static void register(){}}",
    "com/immortaladdon/orderguard/gameplay/GameplayNet": """public class GameplayNet {
 public static void register(){} public static void sync(net.minecraft.server.level.ServerPlayer p){}
}""",
    "com/immortaladdon/orderguard/gameplay/GameplayService": """public class GameplayService {
 public static void receive(net.minecraftforge.fml.event.lifecycle.InterModProcessEvent e){}
 public static void start(net.minecraft.server.MinecraftServer s){} public static void stop(net.minecraft.server.MinecraftServer s){}
 public static void enforceInventory(net.minecraft.server.level.ServerPlayer p){}
}""",
    "com/immortaladdon/orderguard/content/DcrAccess": "public class DcrAccess {public static void serverStarting(net.minecraft.server.MinecraftServer s){}public static void serverStarted(net.minecraft.server.MinecraftServer s){review.Probe.events.add(\"dcr-started\");}public static void serverStopped(net.minecraft.server.MinecraftServer s){}public static Object state(){review.Probe.events.add(\"content-state\");if(review.Probe.readFailure)throw new IllegalStateException(\"fixture authority unavailable\");return new Object();}public static Query queries(net.minecraft.server.MinecraftServer s){return new Query();}public static class Query {public View read(){review.Probe.events.add(\"content-query\");return new View();}}public static class View{public Object state(){return DcrAccess.state();}}}",
    "com/immortaladdon/orderguard/content/ContentManagementCapabilities": "public class ContentManagementCapabilities {public static java.util.Map<String,String> validateDisabled(Object s){review.Probe.events.add(\"content-validate\");return review.Probe.contentIssue?java.util.Map.of(\"LEIYU\",\"unsupported callback fixture\"):java.util.Map.of();}}",
}
for event in ("ServerAboutToStartEvent", "ServerStartingEvent", "ServerStartedEvent", "ServerStoppedEvent"):
    PORTS["net/minecraftforge/event/server/" + event] = "public class " + event + " {private final net.minecraft.server.MinecraftServer s;public " + event + "(net.minecraft.server.MinecraftServer s){this.s=s;}public net.minecraft.server.MinecraftServer getServer(){return s;}}"
for event in ("FMLCommonSetupEvent", "FMLLoadCompleteEvent", "InterModProcessEvent"):
    PORTS["net/minecraftforge/fml/event/lifecycle/" + event] = "public class " + event + " {public void enqueueWork(Runnable r){r.run();}}"
PORTS["review/Probe"] = r'''public final class Probe {
 public static final java.util.List<String> events=new java.util.ArrayList<>();
 public static boolean contentIssue,readFailure,hudDisconnect;public static String layoutIssue,transportIssue;public static int logErrors,checks;
 static void check(boolean b,String s){if(!b)throw new AssertionError(s+" events="+events);checks++;System.out.println("PASS "+s);}
 static void reset(){events.clear();contentIssue=readFailure=hudDisconnect=false;layoutIssue=transportIssue=null;logErrors=0;var c=com.immortaladdon.orderguard.OrderGuardMod.config();c.enabled=true;c.reorder=true;}
 static void call(Object mod,String name,Object event)throws Exception{var m=mod.getClass().getDeclaredMethod(name,event.getClass());m.setAccessible(true);m.invoke(mod,event);}
 static net.minecraft.network.Connection negotiate(Object mod)throws Exception{var c=new net.minecraft.network.Connection();call(mod,"playerNegotiating",new net.minecraftforge.event.entity.player.PlayerNegotiationEvent(c));return c;}
 static void rejects(Object mod,String label)throws Exception{var c=negotiate(mod);check(!c.connected,label+" rejects login");check(!events.contains("layout-negotiate")&&!events.contains("hud-negotiate"),label+" creates neither pending future");}
 public static void main(String[] args)throws Exception{
  var mod=new com.immortaladdon.orderguard.OrderGuardMod();var server=new net.minecraft.server.MinecraftServer();
  check(com.immortaladdon.orderguard.OrderGuardMod.PROTOCOL.equals("og2"),"layout format upgraded to og2");
  reset();var c=negotiate(mod);check(c.connected,"healthy dual negotiation remains connected");
  check(events.equals(java.util.List.of("content-state","content-validate","layout-preflight","transport-preflight","hud-negotiate","layout-negotiate")),"both connection futures follow all successful preflights exactly once");
  reset();contentIssue=true;rejects(mod,"persisted unsupported disable");
  reset();contentIssue=true;com.immortaladdon.orderguard.OrderGuardMod.config().reorder=false;rejects(mod,"reorder=false persisted disable");
  reset();readFailure=true;com.immortaladdon.orderguard.OrderGuardMod.config().reorder=false;rejects(mod,"reorder=false authority read exception");
  reset();layoutIssue="drift fixture";rejects(mod,"layout drift");
  reset();transportIssue="registration fixture";rejects(mod,"transport unavailable");
  reset();hudDisconnect=true;c=negotiate(mod);check(!c.connected&&!events.contains("layout-negotiate"),"HUD preparation disconnect prevents layout pending future");
  reset();com.immortaladdon.orderguard.OrderGuardMod.config().reorder=false;c=negotiate(mod);check(c.connected&&events.equals(java.util.List.of("content-state","content-validate","hud-negotiate")),"reorder=false retains content validation and HUD negotiation");
  reset();com.immortaladdon.orderguard.OrderGuardMod.config().enabled=false;contentIssue=true;c=negotiate(mod);check(c.connected&&events.equals(java.util.List.of("hud-negotiate")),"explicit module disabled respects config while HUD channel remains mandatory");
  reset();contentIssue=true;com.immortaladdon.orderguard.OrderGuardMod.config().reorder=false;var p=new net.minecraft.server.level.ServerPlayer(server);call(mod,"playerLoggedIn",new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent(p));check(!p.connection.connection.connected,"loggedIn cannot bypass persisted disable with reorder=false");check(events.contains("content-query"),"loggedIn uses fresh server-bound content query");
  reset();contentIssue=true;call(mod,"serverStarted",new net.minecraftforge.event.server.ServerStartedEvent(server));check(events.equals(java.util.List.of("dcr-started","content-state","content-validate")),"serverStarted validates after DCR world load");check(logErrors==1,"serverStarted publishes unsupported-disable diagnosis");
  System.out.println("LIFECYCLE REVIEW PASS ("+checks+" assertions; isolated event/module ports)");
 }
}'''

def main():
    OUT.mkdir(parents=True, exist_ok=True)
    files = []
    for name, text in PORTS.items():
        path = OUT / "ports" / (name + ".java")
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("package " + name.rsplit("/", 1)[0].replace("/", ".") + ";\n" + text + "\n", encoding="utf-8")
        files.append(path)
    classes = OUT / "classes"
    classes.mkdir(exist_ok=True)
    commands = [["D:/java17/bin/javac.exe", "-encoding", "UTF-8", "--release", "17", "-d", str(classes), str(SOURCE), *map(str, files)],
                ["D:/java17/bin/java.exe", "-cp", str(classes), "review.Probe"]]
    report = {"scope": __doc__, "status": "FAIL", "productionSource": str(SOURCE),
              "productionSha256": hashlib.sha256(SOURCE.read_bytes()).hexdigest(), "steps": []}
    for index, cmd in enumerate(commands):
        result = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", env=dict(os.environ, JAVA_TOOL_OPTIONS="-Dfile.encoding=UTF-8"))
        output = result.stdout + result.stderr
        (OUT / f"step-{index}.log").write_text(output, encoding="utf-8")
        print(output, end="")
        report["steps"].append({"returncode": result.returncode})
        if result.returncode:
            break
    else:
        report["status"] = "PASS"
    (OUT / "summary.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    raise SystemExit(0 if report["status"] == "PASS" else 1)

if __name__ == "__main__":
    main()
