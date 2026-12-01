"""Execute actual ClientHint with Minecraft/event boundary fixtures, without rendering or networking."""
from pathlib import Path
import argparse
import subprocess
import os

PROJECT = Path(__file__).resolve().parents[1]
parser = argparse.ArgumentParser()
parser.add_argument('--java-home', type=Path, default=Path('D:/java17'))
parser.add_argument('--client-source', type=Path, default=PROJECT/'src/main/java/com/immortaladdon/orderguard/client/ClientHint.java')
parser.add_argument('--release-fixture', type=Path, help='Execute the reverse-mapped release class instead of compiling ClientHint source')
args = parser.parse_args()
out = PROJECT/'build/client-restore-checks'/args.java_home.name
sources = {
    'net/minecraft/client/gui/screens/Screen.java': 'package net.minecraft.client.gui.screens; public class Screen {}',
    'net/minecraft/network/chat/Component.java': 'package net.minecraft.network.chat; public interface Component { public static MutableComponent literal(String text) { return new MutableComponent(text); } }',
    'net/minecraft/network/chat/MutableComponent.java': 'package net.minecraft.network.chat; public record MutableComponent(String text) implements Component {}',
    'net/minecraft/client/Minecraft.java': '''package net.minecraft.client;
public final class Minecraft {
 public static final Minecraft INSTANCE=new Minecraft();
 public net.minecraft.client.gui.screens.Screen screen;
 public net.minecraft.client.multiplayer.ClientPacketListener connection;
 public net.minecraft.client.server.IntegratedServer server;
 public net.minecraft.client.player.LocalPlayer player;
 public final java.util.ArrayDeque<Runnable> tasks=new java.util.ArrayDeque<>();
 public static Minecraft getInstance(){return INSTANCE;}
 public net.minecraft.client.multiplayer.ClientPacketListener getConnection(){return connection;}
 public net.minecraft.client.server.IntegratedServer getSingleplayerServer(){return server;}
 public void execute(Runnable task){tasks.add(task);} public void drain(){while(!tasks.isEmpty())tasks.remove().run();}
}''',
    'net/minecraft/client/multiplayer/ClientPacketListener.java': 'package net.minecraft.client.multiplayer; public final class ClientPacketListener {}',
    'net/minecraft/client/server/IntegratedServer.java': 'package net.minecraft.client.server; public final class IntegratedServer {}',
    'net/minecraft/client/player/LocalPlayer.java': 'package net.minecraft.client.player; public final class LocalPlayer { public void displayClientMessage(net.minecraft.network.chat.Component text,boolean bar){} }',
    'net/minecraftforge/api/distmarker/Dist.java': 'package net.minecraftforge.api.distmarker; public enum Dist {CLIENT,DEDICATED_SERVER}',
    'net/minecraftforge/eventbus/api/SubscribeEvent.java': 'package net.minecraftforge.eventbus.api; public @interface SubscribeEvent {}',
    'net/minecraftforge/fml/common/Mod.java': 'package net.minecraftforge.fml.common; public @interface Mod { public @interface EventBusSubscriber { String modid(); net.minecraftforge.api.distmarker.Dist value(); } }',
    'net/minecraftforge/client/event/ClientPlayerNetworkEvent.java': 'package net.minecraftforge.client.event; public class ClientPlayerNetworkEvent { public static class LoggingIn {} public static class LoggingOut {} }',
    'net/minecraftforge/client/event/ScreenEvent.java': '''package net.minecraftforge.client.event;
public class ScreenEvent { public static class Init { public record Post(net.minecraft.client.gui.screens.Screen screen) { public net.minecraft.client.gui.screens.Screen getScreen(){return screen;} } } }''',
    'net/minecraftforge/event/TickEvent.java': 'package net.minecraftforge.event; public class TickEvent { public enum Phase {START,END} public static class ClientTickEvent { public Phase phase=Phase.END; } }',
    'com/immortaladdon/orderguard/OrderGuard.java': '''package com.immortaladdon.orderguard;
public final class OrderGuard {
 public static long gen=1; public static boolean active; public static AdoptOutcome adopt;
 public static long generation(){return gen;} public static boolean canRestoreLocal(long expected){return !active&&gen==expected;}
 public static AdoptOutcome lastAdopt(){return adopt;} public static void clearAdopt(){adopt=null;}
 public record AdoptOutcome(String message){}
}''',
    'com/immortaladdon/orderguard/OrderGuardMod.java': '''package com.immortaladdon.orderguard;
public final class OrderGuardMod { public static final String MODID="orderguard",PREFIX="[orderguard] "; public static int restores;
 public static void restoreLocalLayout(long expected){if(OrderGuard.canRestoreLocal(expected)){restores++;OrderGuard.gen++;}} }''',
    'com/immortaladdon/orderguard/content/ContentClientState.java': 'package com.immortaladdon.orderguard.content; public final class ContentClientState {public static int clears;public static void clear(){clears++;}}',
}
for name in ('TitleScreen', 'DisconnectedScreen'):
    sources['net/minecraft/client/gui/screens/'+name+'.java'] = 'package net.minecraft.client.gui.screens; public final class '+name+' extends Screen {}'
sources['net/minecraft/client/gui/screens/multiplayer/JoinMultiplayerScreen.java'] = 'package net.minecraft.client.gui.screens.multiplayer; public final class JoinMultiplayerScreen extends net.minecraft.client.gui.screens.Screen {}'
files=[]
for name, content in sources.items():
    path=out/'src'/name; path.parent.mkdir(parents=True,exist_ok=True);path.write_text(content,encoding='utf-8');files.append(path)
classes=out/'classes';classes.mkdir(parents=True,exist_ok=True)
env=dict(os.environ,JAVA_TOOL_OPTIONS='-Dfile.encoding=UTF-8')
if args.release_fixture:
    # A previous source-mode run must not shadow the release class on this classpath.
    previous=classes/'com/immortaladdon/orderguard/client/ClientHint.class'
    if previous.exists(): previous.unlink()
    compile_args=['-cp',str(args.release_fixture.resolve())]
    runtime_cp=os.pathsep.join([str(classes),str(args.release_fixture.resolve())])
else:
    compile_args=[str(args.client_source)]
    runtime_cp=str(classes)
subprocess.run([str(args.java_home/'bin/javac.exe'),'-encoding','UTF-8','-proc:none','-d',str(classes),*map(str,files),*compile_args,str(PROJECT/'tools/ClientRestoreHarness.java')],cwd=PROJECT,env=env,check=True)
subprocess.run([str(args.java_home/'bin/java.exe'),'-cp',runtime_cp,'ClientRestoreHarness'],cwd=PROJECT,env=env,check=True)
