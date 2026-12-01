package com.immortaladdon.orderguard.net;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import io.netty.buffer.Unpooled;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.event.EventNetworkChannel;

/**
 * 联机布局同步（需求 2：客机进服时按主机排序）。
 *
 * <h2>时序</h2>
 * <pre>
 * 客机                 主机
 *  │  登录握手（mod 通道版本 og1，只校验协议，不校验布局）
 *  │ ────────────────▶ │
 *  │   ◀── 登录载荷：完整布局（每张表的身份序列）
 *  │ 就地重排（还没进世界，不会收到任何错位序号）
 *  │ ────────────────▶ │  进入世界
 * </pre>
 *
 * <p>用 Forge 的登录载荷（{@code GatherLoginPayloadsEvent} → {@code LoginPayloadEvent}）
 * 而不是 PLAY 阶段的普通包：登录载荷在「加入世界」之前送达，重排发生在任何世界数据之前，
 * 不需要事后纠错；PLAY 包发出去时客户端可能已经按旧序号处理过一轮同步了。</p>
 */
public final class LayoutSync {
    public static final ResourceLocation CHANNEL = new ResourceLocation(OrderGuardMod.MODID, "layout");

    private static volatile EventNetworkChannel channel;
    private static volatile byte[] cachedPayload;
    private static volatile boolean gatherHooked;
    private static volatile String cachedFor = "";

    private LayoutSync() {
    }

    public static void register() {
        if (channel != null) {
            return;
        }
        synchronized (LayoutSync.class) {
            if (channel != null) {
                return;
            }
            try {
                channel = NetworkRegistry.newEventChannel(CHANNEL,
                        () -> OrderGuardMod.PROTOCOL,
                        NetworkRegistry.acceptMissingOr(version -> version.equals(OrderGuardMod.PROTOCOL)),
                        NetworkRegistry.acceptMissingOr(version -> version.equals(OrderGuardMod.PROTOCOL)));
                // 客机侧：登录阶段收布局。服务端不会收到 LoginPayloadEvent，注册无副作用。
                channel.addListener(LayoutSync::onLoginPayload);
                // 服务端侧：GatherLoginPayloadsEvent 不是 NetworkEvent 的子类，且由「通道自己的网络总线」发出，
                // EventNetworkChannel.addListener 的泛型边界（T extends NetworkEvent）收不到它，
                // 必须走 NetworkInstance.addGatherListener —— 而那个实例没有公开访问器，只能反射拿。
                hookGather(channel);
                OrderGuardMod.LOG.info("[序衡] 布局同步通道已注册（协议 {}，登录阶段下发）", OrderGuardMod.PROTOCOL);
            } catch (Throwable failure) {
                OrderGuardMod.LOG.error("[序衡] 布局同步通道注册失败，客机将只能靠本地规则排序", failure);
            }
        }
    }

    /**
     * 把「收集登录载荷」的监听器挂到通道自己的网络总线上。
     *
     * <p>两条路径，先走公开字段再退回 NetworkRegistry 的内部表；都失败就只打日志 ——
     * 功能 2 的服务端下发会失效，但不会崩游戏（客机仍会按本地规范序启动）。</p>
     */
    @SuppressWarnings("unchecked")
    private static void hookGather(EventNetworkChannel target) {
        java.util.function.Consumer<NetworkEvent.GatherLoginPayloadsEvent> listener =
                LayoutSync::onGatherLoginPayloads;
        Object instance = null;
        String via = "";
        try {
            java.lang.reflect.Field field = EventNetworkChannel.class.getDeclaredField("instance");
            field.setAccessible(true);
            instance = field.get(target);
            via = "EventNetworkChannel.instance";
        } catch (Throwable ignored) {
            // 退回 NetworkRegistry.instances
        }
        if (instance == null) {
            try {
                java.lang.reflect.Field field = NetworkRegistry.class.getDeclaredField("instances");
                field.setAccessible(true);
                Object map = field.get(null);
                if (map instanceof java.util.Map<?, ?> instances) {
                    instance = instances.get(CHANNEL);
                    via = "NetworkRegistry.instances";
                }
            } catch (Throwable ignored) {
                // 走到下面统一报错
            }
        }
        if (instance == null) {
            OrderGuardMod.LOG.error("[序衡] 找不到网络实例，主机将无法下发布局（功能 2 失效）");
            return;
        }
        try {
            java.lang.reflect.Method method = instance.getClass()
                    .getMethod("addGatherListener", java.util.function.Consumer.class);
            method.invoke(instance, listener);
            gatherHooked = true;
            OrderGuardMod.LOG.info("[序衡] 登录载荷监听已挂载（{}）", via);
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 登录载荷监听挂载失败（{}），主机无法下发布局", via, failure);
        }
    }

    /** 服务端：把当前布局塞进登录载荷（登录握手中，每个连接一次）。 */
    public static void onGatherLoginPayloads(NetworkEvent.GatherLoginPayloadsEvent event) {
        try {
            byte[] bytes = payloadBytes();
            if (bytes == null || bytes.length == 0) {
                return;
            }
            // 第四个参数必须是 false（needsResponse=false），否则登录一定卡死 30 秒：
            //
            // Forge 的 HandshakeHandler.tickServer() 会给每个 needsResponse 的载荷记一个序号放进
            // sentMessages，而握手只有在 sentMessages.isEmpty() 时才结束。清掉序号的唯一入口是
            // HandshakeHandler.handleIndexedMessage()——它只处理 fml:handshake 通道上的消息。
            // 我们的 reply 走的是自己的通道，永远进不了那里，于是序号 0 永远留着，
            // 服务端一直不发 LoginSuccess，客户端停在「连接服务器」→ 双方 30 秒超时。
            //
            // 超时的后果不只是进不去：集成服务器还占着 session.lock，玩家退回标题后
            // 打开「选择世界」时 LevelStorageSource 读锁失败 → 整个存档被跳过 → 看起来像「存档丢失」。
            //
            // 我们下发布局不需要任何回执，所以正确语义就是不要求响应。
            event.add(new FriendlyByteBuf(Unpooled.copiedBuffer(bytes)), CHANNEL, "orderguard-layout", false);
            OrderGuardMod.LOG.debug("[序衡] 已向登录中的客户端下发布局（{} 字节，不需要回执）", bytes.length);
        } catch (Throwable failure) {
            OrderGuardMod.LOG.warn("[序衡] 布局下发失败：{}", failure.toString());
        }
    }

    /** 客机：收到主机布局，就地重排。 */
    private static void onLoginPayload(NetworkEvent.LoginPayloadEvent event) {
        NetworkEvent.Context context = event.getSource().get();
        try {
            LayoutPayload payload = LayoutPayload.decode(event.getPayload());
            // 与客户端处理世界数据使用同一执行线程，避免 Netty 线程改表与主线程读取交错。
            context.enqueueWork(() -> {
                Connection connection = context.getNetworkManager();
                if (!connection.isConnected()) {
                    return;
                }
                try {
                    OrderGuard.AdoptOutcome outcome = OrderGuard.adoptFromHost(payload);
                    OrderGuardMod.LOG.info("[序衡] {}", outcome.message());
                    if (outcome.failed || (!outcome.aligned && OrderGuardMod.config().strictFullMatch)) {
                        connection.disconnect(Component.literal(outcome.message()
                                + "\n本次连接已中止，请检查双端 DLC 与 logs/orderguard-report.json。"));
                    }
                } catch (Throwable failure) {
                    OrderGuardMod.LOG.error("[序衡] 主机布局处理失败，已中止连接", failure);
                    connection.disconnect(Component.literal("序衡无法处理主机布局，请检查客户端日志。"));
                }
            });
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 主机布局载荷无效，已中止连接", failure);
            context.getNetworkManager().disconnect(Component.literal("序衡收到无效的主机布局，请检查双端版本与日志。"));
        } finally {
            context.setPacketHandled(true);
        }
    }

    /** 对端是否装了本模组（判定「客户端缺失」）。 */
    public static boolean remoteInstalled(Connection connection) {
        EventNetworkChannel current = channel;
        if (current == null || connection == null) {
            return false;
        }
        try {
            return current.isRemotePresent(connection);
        } catch (Throwable failure) {
            return false;
        }
    }

    /** 序列化后的布局（按指纹缓存，避免每次登录都重排一遍）。 */
    private static synchronized byte[] payloadBytes() {
        if (!OrderGuardMod.config().enabled || !OrderGuardMod.config().reorder
                || !OrderGuardMod.config().sendLayoutOnLogin || OrderGuard.drifted()) {
            return null;
        }
        LayoutPayload payload = OrderGuard.payload();
        if (payload == null) {
            return null;
        }
        String current = payload.fingerprint;
        byte[] bytes = cachedPayload;
        if (bytes != null && current.equals(cachedFor)) {
            return bytes;
        }
        bytes = payload.toBytes();
        cachedPayload = bytes;
        cachedFor = current;
        OrderGuardMod.LOG.info("[序衡] 布局载荷已生成：{}（{} 字节，{}）",
                OrderGuard.label(), bytes.length, payload.describe());
        return bytes;
    }

    /** 便于诊断：当前是否已注册。 */
    public static boolean ready() {
        return channel != null;
    }

    /** 主机侧：登录载荷下发是否真的挂上了（没挂上功能 2 就只有客机侧生效）。 */
    public static boolean gatherHooked() {
        return gatherHooked;
    }
}
