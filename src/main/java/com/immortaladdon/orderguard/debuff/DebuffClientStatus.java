package com.immortaladdon.orderguard.debuff;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Client-only visible recovery status. Never substitutes stale levels for authoritative data indefinitely. */
public final class DebuffClientStatus {
    private static long nextNotice;
    private DebuffClientStatus(){}
    public static void show(DebuffHud.View view) {
        if(view.authoritative())return;
        show(view.issue());
    }
    public static void show(String issue) {
        if(System.nanoTime()<nextNotice)return;
        var player=Minecraft.getInstance().player;if(player==null)return;
        nextNotice=System.nanoTime()+5_000_000_000L;
        player.displayClientMessage(Component.literal("序衡 HUD："+issue),true);
    }
}
