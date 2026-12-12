"""Rendering and gameplay display ports for offline checks of the ClientHint lifecycle.

Network events and Connection are supplied separately: the session checks use
the actual Forge/Minecraft implementations; the standalone restore checks use
explicit boundary fixtures. Nothing here is included in the release.
"""


def client_ports():
    sources = {
        "net/minecraft/client/Minecraft.java": '''package net.minecraft.client;
public final class Minecraft {
 public static final Minecraft INSTANCE=new Minecraft();
 public net.minecraft.client.gui.screens.Screen screen;
 public net.minecraft.client.gui.screens.Screen f_91080_;
 public net.minecraft.client.multiplayer.ClientPacketListener connection;
 public net.minecraft.client.server.IntegratedServer server;
 public net.minecraft.client.player.LocalPlayer player;
 public net.minecraft.client.player.LocalPlayer f_91074_;
 public final java.util.ArrayDeque<Runnable> tasks=new java.util.ArrayDeque<>();
 public static Minecraft getInstance(){return INSTANCE;} public static Minecraft m_91087_(){return INSTANCE;}
 public net.minecraft.client.multiplayer.ClientPacketListener getConnection(){return connection;}
 public net.minecraft.client.multiplayer.ClientPacketListener m_91403_(){return connection;}
 public net.minecraft.client.server.IntegratedServer getSingleplayerServer(){return server;}
 public net.minecraft.client.server.IntegratedServer m_91092_(){return server;}
 public void execute(Runnable task){tasks.add(task);} public void drain(){while(!tasks.isEmpty())tasks.remove().run();}
}''',
        "net/minecraft/client/multiplayer/ClientPacketListener.java": '''package net.minecraft.client.multiplayer;
public final class ClientPacketListener {
 private final net.minecraft.network.Connection connection;
 public ClientPacketListener(net.minecraft.network.Connection connection){this.connection=connection;}
 public net.minecraft.network.Connection getConnection(){return connection;}
 public net.minecraft.network.Connection m_104910_(){return connection;}
}''',
        "net/minecraft/client/multiplayer/MultiPlayerGameMode.java": "package net.minecraft.client.multiplayer; public final class MultiPlayerGameMode {}",
        "net/minecraft/client/server/IntegratedServer.java": "package net.minecraft.client.server; public final class IntegratedServer {}",
        "net/minecraft/client/player/LocalPlayer.java": "package net.minecraft.client.player; public final class LocalPlayer { public void displayClientMessage(net.minecraft.network.chat.Component text,boolean bar){} public void m_5661_(net.minecraft.network.chat.Component text,boolean bar){} }",
        "net/minecraft/client/gui/screens/Screen.java": "package net.minecraft.client.gui.screens; public class Screen {}",
        "net/minecraft/client/gui/screens/multiplayer/JoinMultiplayerScreen.java": "package net.minecraft.client.gui.screens.multiplayer; public final class JoinMultiplayerScreen extends net.minecraft.client.gui.screens.Screen {}",
        "com/immortaladdon/orderguard/gameplay/GameplayClientState.java": "package com.immortaladdon.orderguard.gameplay; public final class GameplayClientState { public static void clear() {} }",
    }
    for name in ("TitleScreen", "DisconnectedScreen"):
        sources["net/minecraft/client/gui/screens/" + name + ".java"] = "package net.minecraft.client.gui.screens; public final class " + name + " extends Screen {}"
    return sources
