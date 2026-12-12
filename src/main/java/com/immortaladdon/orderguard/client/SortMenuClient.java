package com.immortaladdon.orderguard.client;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.glfw.GLFW;
import com.tearhpi.immortal.profession.ProfessionSelectionScreen;
import com.tearhpi.uikit.widget.UiButton;

/**
 * 客户端菜单入口：注册排序快捷键、Forge 配置页、标题/暂停界面按钮和客户端命令。
 *
 * <p>兼容报告弹窗只在客户端线程、无覆盖层且界面稳定一段时间后打开；这里不承担服务端状态修改，
 * 内容开关和排序操作由各自界面通过网络入口交给服务端校验。</p>
 */
@Mod.EventBusSubscriber(modid = OrderGuardMod.MODID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SortMenuClient {
    private static final KeyMapping OPEN = new KeyMapping("key.orderguard.sort", KeyConflictContext.IN_GAME,
            KeyModifier.CONTROL, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_O, "key.categories.orderguard");
    private SortMenuClient() { }
    private static final com.immortaladdon.orderguard.compat.StartupNotice NOTICE = new com.immortaladdon.orderguard.compat.StartupNotice();
    private static int readyTicks;
    @SubscribeEvent public static void registerKeys(RegisterKeyMappingsEvent event) { event.register(OPEN); }
    /** 在客户端生命周期中挂接配置页和游戏总线监听；实际界面仍在客户端线程创建。 */
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((minecraft, parent) -> new DlcSortScreen(parent)));
        MinecraftForge.EVENT_BUS.addListener(SortMenuClient::tick);
        MinecraftForge.EVENT_BUS.addListener(SortMenuClient::screenInit);
        MinecraftForge.EVENT_BUS.addListener(SortMenuClient::commands);
    }
    /** 在 tick 末尾消费一次性兼容提示和快捷键，避免在覆盖层或界面切换中途打开菜单。 */
    private static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        com.immortaladdon.orderguard.debuff.DebuffNetwork.clientTick();
        Minecraft minecraft = Minecraft.getInstance();
        boolean suitable = minecraft.getOverlay() == null && (minecraft.screen instanceof TitleScreen
                || minecraft.screen == null && minecraft.player != null);
        readyTicks = suitable ? Math.min(20, readyTicks + 1) : 0;
        if (NOTICE.claim(com.immortaladdon.orderguard.compat.CompatibilityMonitor.result(),
                OrderGuardMod.config().showCompatibilityPopup, readyTicks >= 10)) {
            minecraft.setScreen(new DlcCompatibilityScreen(minecraft.screen));
        }
        while (OPEN.consumeClick()) if (minecraft.screen == null && minecraft.player != null) minecraft.setScreen(new DlcSortScreen(null));
    }
    private static void screenInit(ScreenEvent.Init.Post event) {
        var screen = event.getScreen();
        if (screen instanceof TitleScreen || screen instanceof PauseScreen) {
            event.addListener(Button.builder(Component.literal("DLC 管理"), ignored -> Minecraft.getInstance().setScreen(new DlcSortScreen(screen)))
                    .bounds(screen.width - 106, 8, 98, 20).build());
        }
        if (screen instanceof ProfessionSelectionScreen professionScreen) {
            var w = professionScreen.window();
            UiButton button = new UiButton(w.x() + 82, w.y() + 12, Component.literal("DLC开关"),
                    UiButton.Variant.GLASS, UiButton.Size.M, () -> Minecraft.getInstance().setScreen(new DlcContentScreen(new DlcSortScreen(screen))));
            event.addListener(button);
        }
    }
    private static void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("dlcsort").executes(context -> {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.execute(() -> minecraft.setScreen(new DlcSortScreen(minecraft.screen)));
            return 1;
        }));
    }
}
