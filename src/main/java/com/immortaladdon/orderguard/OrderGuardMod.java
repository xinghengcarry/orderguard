package com.immortaladdon.orderguard;

import com.immortaladdon.orderguard.command.OrderGuardCommand;
import com.immortaladdon.orderguard.gameplay.GameplayNet;
import com.immortaladdon.orderguard.gameplay.GameplayService;
import com.immortaladdon.orderguard.net.LayoutSync;
import com.immortaladdon.orderguard.report.TableResult;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerNegotiationEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

/**
 * 序衡（OrderGuard）—— DLC 枚举排序管理器。
 *
 * <h2>要解决的问题</h2>
 * 核心的 {@code Profession} 是封闭枚举，DLC 用 Unsafe 往 {@code $VALUES} 表尾塞常量。
 * 谁先塞，谁就占小序号；而「谁先」取决于 mod 发现顺序、文件系统枚举顺序、并行加载线程调度。
 * 于是不同玩家的 {@code ordinal} 不一样，但网络包和玩家 NBT 传的都是这个数字 ——
 * 同一个数字在 A 端是「泰拉旅人」，在 B 端就是「星枢」，甚至直接数组越界崩溃。
 *
 * <h2>做法</h2>
 * 进游戏前把每张表重排成<b>与加载顺序无关的规范顺序</b>：
 * 基线段（核心自带常量）按内置名单钉死，扩展段（DLC 注入 + 核心新增）按身份键排序。
 * 排完把「最终身份序列」算成指纹，通过登录载荷让客机与主机对齐。
 *
 * <h2>启动流程</h2>
 * <pre>
 * mod 构造          读配置、登记事件监听（不碰任何表）
 *   ↓
 * commonSetup       只读观察：其他 DLC 仍可能在自己的 commonSetup 工作中注册
 *   ↓               注册布局校验通道（固定协议 og2，登录时下发布局）
 * loadComplete      归一 Pass B：捕获在 commonSetup 里迟到注入的内容，幂等
 *   ↓
 * serverAboutToStart 归一 Pass C + 写报告：进世界前最后一道闸
 *   ↓
 * playerLoggedIn    校验对端是否装本模组（专用服务端按配置踢人 / 提示）
 *   ↓
 * serverTick        看门狗：只比对指纹，不重排（运行期重排会打断已发出的序号）
 * </pre>
 */
@Mod(OrderGuardMod.MODID)
public final class OrderGuardMod {
    public static final String MODID = "orderguard";
    public static final String PREFIX = "[序衡] ";
    /**
     * 通道协议版本：只表示「格式」，不表示布局。
     *
     * <p>0.1.0 曾把布局指纹当协议版本用（不一致直接连不上），但那样客机就没有机会
     * 按主机排序了 —— 握手先于登录载荷。现在改成固定值，是否一致交给登录载荷处理。</p>
     */
    public static final String PROTOCOL = "og2";
    public static final Logger LOG = LogUtils.getLogger();

    private static volatile OrderGuardConfig config = OrderGuardConfig.defaults();

    public OrderGuardMod() {
        config = OrderGuardConfig.load();
        LOG.info("[序衡] 配置：enabled={} reorder={} lockCore={} 模式={}",
                config.enabled, config.reorder, config.lockCoreSegment, config.tableModes);

        com.immortaladdon.orderguard.table.SwitchMaps.setScanDlc(config.scanDlcSwitchMaps);

        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener(this::commonSetup);
        modBus.addListener(GameplayService::receive);
        modBus.addListener(com.immortaladdon.orderguard.debuff.MobHudAddons::receive);
        modBus.addListener(this::loadComplete);

        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::serverAboutToStart);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.HIGHEST, this::gameplayStarting);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::serverStarted);
        MinecraftForge.EVENT_BUS.addListener(this::serverStopped);
        MinecraftForge.EVENT_BUS.addListener(this::playerNegotiating);
        MinecraftForge.EVENT_BUS.addListener(this::playerLoggedIn);
        MinecraftForge.EVENT_BUS.addListener(this::serverTick);
        MinecraftForge.EVENT_BUS.addListener(OrderGuardCommand::register);
    }

    public static OrderGuardConfig config() {
        return config;
    }

    /** Pass A 只读：不给仍在 commonSetup 注册的 DLC 改写其依赖的表。 */
    private void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            LayoutSync.register();
            com.immortaladdon.orderguard.debuff.DebuffNetwork.register();
            com.immortaladdon.orderguard.content.ContentNet.register();
            GameplayNet.register();
            com.immortaladdon.orderguard.compat.CompatibilityMonitor.capture("commonSetup");
            normalizeLocalLayout("commonSetup", false);
        });
    }

    /** Pass B：兜住「在 commonSetup 里才注入」的 DLC，同时确认 A 的结果没被覆盖。 */
    private void loadComplete(FMLLoadCompleteEvent event) {
        event.enqueueWork(() -> {
            com.immortaladdon.orderguard.compat.CompatibilityMonitor.capture("loadComplete");
            normalizeLocalLayout("loadComplete");
            com.immortaladdon.orderguard.debuff.DebuffSafety.validateLocal();
            for (TableResult result : OrderGuard.results()) {
                if ("FAILED".equals(result.status)) {
                    LOG.error("[序衡] {} 在加载完成后仍处于 FAILED，双端一致性无保障：{}", result.table, result.error);
                }
            }
            com.immortaladdon.orderguard.compat.CompatibilityMonitor.finish();
        });
    }

    /** Pass C：进世界前再核一次，并落盘报告。 */
    private void serverAboutToStart(ServerAboutToStartEvent event) {
        com.immortaladdon.orderguard.content.DcrAccess.serverStarting(event.getServer());
        config = OrderGuardConfig.load();
        normalizeLocalLayout("serverStart");
        OrderGuard.sealServerLayout();
        LOG.info("[序衡] 服务端布局指纹 {}（客户端必须一致才能进服）", OrderGuard.label());
    }

    private void gameplayStarting(ServerStartingEvent event) {
        GameplayService.start(event.getServer());
    }

    private void serverStarted(ServerStartedEvent event) {
        com.immortaladdon.orderguard.content.DcrAccess.serverStarted(event.getServer());
        String rejection = contentRejection(null);
        if (rejection != null) LOG.error("[序衡] 本世界内容开关待恢复：{}", rejection);
    }

    /** 离开远程连接后读取菜单保存的新偏好；仍在运行的集成服务器不走此入口。 */
    public static void restoreLocalLayout() {
        restoreLocalLayout(OrderGuard.generation());
    }

    public static void restoreLocalLayout(long expectedGeneration) {
        synchronized (OrderGuard.class) {
            if (!OrderGuard.canRestoreLocal(expectedGeneration)) return;
            config = OrderGuardConfig.load();
            normalizeLocalLayout("clientDisconnect");
        }
    }

    public static void restoreLocalLayout(LayoutState.Token expectedToken) {
        synchronized (OrderGuard.class) {
            if (!OrderGuard.canRestoreLocal(expectedToken)) return;
            config = OrderGuardConfig.load();
            normalizeLocalLayout("clientDisconnect");
        }
    }

    public static void normalizeLocalLayout(String pass) {
        normalizeLocalLayout(pass, true);
    }

    private static void normalizeLocalLayout(String pass, boolean write) {
        try {
            OrderGuard.normalize(pass, write);
        } catch (OrderGuard.LayoutLockedException locked) {
            LOG.warn("[序衡] 已阻止运行期重排：{}", pass);
        } catch (Throwable failure) {
            OrderGuard.preparationFailed(pass, failure);
        }
    }

    private void serverStopped(ServerStoppedEvent event) {
        GameplayService.stop(event.getServer());
        com.immortaladdon.orderguard.debuff.DebuffSafety.stop(event.getServer());
        com.immortaladdon.orderguard.content.DcrAccess.serverStopped(event.getServer());
        OrderGuard.releaseServerLayout();
        DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> com.immortaladdon.orderguard.client.ClientHint::afterServerStopped);
    }

    private void playerNegotiating(PlayerNegotiationEvent event) {
        String rejection = contentRejection(null);
        if (rejection == null && config.enabled && config.reorder) {
            rejection = OrderGuard.loginRejection();
            if (rejection == null) rejection = LayoutSync.loginRejection(event.getConnection());
        }
        if (rejection != null) {
            LOG.error("[序衡] 登录协商已拒绝：{}", rejection);
            var connection = event.getConnection();
            var reason = Component.literal(rejection);
            // The login listener sends the reason packet before closing; raw Connection only closes.
            // Both readiness checks above have released OrderGuard's monitor before Netty is awaited.
            if (connection.getPacketListener() instanceof ServerLoginPacketListenerImpl login) {
                login.disconnect(reason);
            } else {
                connection.disconnect(reason);
            }
            return;
        }
        com.immortaladdon.orderguard.debuff.DebuffNetwork.negotiate(event);
        if (event.getConnection().isConnected() && config.enabled && config.reorder) LayoutSync.negotiate(event);
    }

    private void playerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            // 客机侧：进服后把对齐结果告诉玩家（客户端专属类，服务端不会加载）
            DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> com.immortaladdon.orderguard.client.ClientHint::onJoin);
            return;
        }
        if (player.getServer() == null) return;
        String rejection = contentRejection(player.getServer());
        if (rejection == null && config.enabled && config.reorder) rejection = OrderGuard.loginRejection();
        if (rejection != null) {
            LOG.error("[序衡] 拒绝玩家 {} 进入：{}", player.getGameProfile().getName(), rejection);
            player.connection.disconnect(Component.literal(rejection));
            return;
        }
        GameplayService.enforceInventory(player);
        GameplayNet.sync(player);
        if (!config.enabled || !config.reorder) return;
        if (!player.getServer().isDedicatedServer()) {
            return;
        }
        if (LayoutSync.remoteInstalled(player.connection.connection)) {
            return;
        }
        String detail = "服务端布局 " + OrderGuard.label() + "；本模组用于保证双端职业/天赋序号一致。";
        if (config.requireClientOnDedicatedServer) {
            LOG.warn("[序衡] 玩家 {} 未安装序衡，已拒绝进入（requireClientOnDedicatedServer=true）",
                    player.getGameProfile().getName());
            player.connection.disconnect(Component.literal(
                    "请安装「永生 · 序衡」后再进入服务器。\n" + detail));
        } else {
            LOG.warn("[序衡] 玩家 {} 未安装序衡，枚举顺序可能与服务端不一致", player.getGameProfile().getName());
            player.sendSystemMessage(Component.literal(PREFIX + "你未安装「序衡」，" + detail));
        }
    }

    /** Validate persisted disables independently of enum sorting; a later successful read recovers. */
    private static String contentRejection(net.minecraft.server.MinecraftServer server) {
        if (!config.enabled) return null;
        try {
            var state = server == null
                    ? com.immortaladdon.orderguard.content.DcrAccess.state()
                    : com.immortaladdon.orderguard.content.DcrAccess.queries(server).read().state();
            var violations = com.immortaladdon.orderguard.content.ContentManagementCapabilities.validateDisabled(state);
            if (violations.isEmpty()) return null;
            var issue = violations.entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).findFirst().orElseThrow();
            return "序衡暂不能保证本世界已禁用的内容保持关闭（" + issue.getKey() + "）：" + issue.getValue()
                    + "。请检查内容适配或恢复开关读取后重新连接。";
        } catch (RuntimeException | LinkageError failure) {
            LOG.warn("[序衡] 本次连接的内容开关读取失败", failure);
            return "序衡暂不能确认本世界的内容开关，请恢复读取后重新连接（" + failure.getClass().getSimpleName() + "）。";
        }
    }

    private void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var server = event.getServer();
        int tick = server.getTickCount();
        if (tick % 20 == 0) server.getPlayerList().getPlayers().forEach(GameplayService::enforceInventory);
        int interval = config.watchdogTicks;
        if (interval > 0 && tick % interval == 0) OrderGuard.drifted();
    }
}
