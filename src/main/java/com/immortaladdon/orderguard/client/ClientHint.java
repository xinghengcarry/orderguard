package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.LayoutState;
import com.immortaladdon.orderguard.net.LayoutSync;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 客机进服后的提示（只在客户端加载）。
 *
 * <p>对齐发生在登录阶段，那时还没有玩家实体，没法发聊天栏；所以进服后补一句，
 * 让玩家知道「本端已按主机顺序重排」或「本端缺了哪些 DLC」。</p>
 */
@Mod.EventBusSubscriber(modid = OrderGuardMod.MODID, value = Dist.CLIENT)
public final class ClientHint {
    private static boolean restorePending;
    private static LayoutState.Token restoreToken;
    private ClientHint() {
    }

    @SubscribeEvent
    public static void loggedIn(ClientPlayerNetworkEvent.LoggingIn event) {
        onJoin();
    }

    /**
     * 回到标题界面 / 服务器列表 / 断线界面时，把上一台主机的布局还回去。
     *
     * <p>只看 {@code LoggingOut} 不够：登录阶段 {@code adoptFromHost} 已经把表整体换掉，
     * 而那时还没有 {@code LocalPlayer}，被踢、超时、握手失败都不会触发 {@code LoggingOut}，
     * 上一台的元素集合会残留到下一次连接（再连一台没装序衡的主机就直接错位）。
     * 被踢后落到 {@code DisconnectedScreen}，正常退出远程服回到 {@code JoinMultiplayerScreen}，
     * 退出集成服则回到 {@code TitleScreen}；
     * 这些界面初始化时恢复最稳，而且都在渲染线程（改枚举必须在这一侧）。</p>
     */
    @SubscribeEvent
    public static void screenInit(ScreenEvent.Init.Post event) {
        if (!isRestoreScreen(event.getScreen())) {
            return;
        }
        synchronized (OrderGuard.class) {
            if (restorePending && !OrderGuard.matches(restoreToken)) restorePending=false;
            if (!restorePending && OrderGuard.lastAdopt()!=null) requestRestore();
            restoreIfSafe();
        }
    }

    /** 等集成服完全停止后在客户端线程恢复，避免退出事件与服务器写表交错。 */
    public static void afterServerStopped() {
        Minecraft minecraft=Minecraft.getInstance();
        LayoutState.Token expectedToken=OrderGuard.state().token();
        minecraft.execute(() -> {
            synchronized (OrderGuard.class) {
                if(!OrderGuard.canRestoreLocal(expectedToken))return;
                restorePending=true;restoreToken=expectedToken;
                restoreIfSafe();
            }
        });
    }

    @SubscribeEvent
    public static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        synchronized (OrderGuard.class) {
            var expectedConnection=event.getConnection();
            var live=Minecraft.getInstance().getConnection();
            if(live!=null && live.getConnection()!=expectedConnection)return;
            if(!LayoutSync.clearClientSession(expectedConnection))return;
            clearRemoteState();
            requestRestore();
            restoreIfSafe();
        }
    }

    private static void requestRestore() {
        restorePending=true;restoreToken=OrderGuard.state().token();
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (restorePending && event.phase==TickEvent.Phase.END) restoreIfSafe();
    }

    private static void restoreIfSafe() {
        synchronized (OrderGuard.class) {
            if(!restorePending)return;
            if(!OrderGuard.matches(restoreToken)) {restorePending=false;return;}
            Minecraft minecraft=Minecraft.getInstance();
            if(!OrderGuard.canRestoreLocal(restoreToken) || minecraft.getSingleplayerServer()!=null
                    || minecraft.getConnection()!=null || !isRestoreScreen(minecraft.screen))return;
            if(!LayoutSync.clearClientSession(restoreToken))return;
            clearRemoteState();
            OrderGuardMod.restoreLocalLayout(OrderGuard.state().token());
            restorePending=false;
        }
    }

    private static boolean isRestoreScreen(Screen screen) {
        return screen instanceof TitleScreen || screen instanceof DisconnectedScreen
                || screen instanceof JoinMultiplayerScreen;
    }

    private static void clearRemoteState() {
        OrderGuard.clearAdopt();
        com.immortaladdon.orderguard.content.ContentClientState.clear();
        com.immortaladdon.orderguard.gameplay.GameplayClientState.clear();
    }

    public static void onJoin() {
        OrderGuard.AdoptOutcome outcome = OrderGuard.lastAdopt();
        if (outcome == null) {
            return;
        }
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.player == null) {
                return;
            }
            minecraft.player.displayClientMessage(
                    Component.literal(OrderGuardMod.PREFIX + outcome.message()), false);
        } catch (Throwable ignored) {
            // 提示失败不影响游戏
        }
    }
}
