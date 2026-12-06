import java.lang.reflect.Method;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Forge 公开登录接口自检（不启动游戏）。核对真实 API 与固定成品引用；
 * 实际 query/ACK 行为由双通道传输专项检查，不在本静态探针中宣称。
 *
 * <p>用 {@code Class.forName(name, false, ...)} 只加载不初始化，不影响任何静态状态。</p>
 */
public final class ForgeApiCheck {
    private static int checks;
    private static int failures;

    public static void main(String[] args) throws Exception {
        ClassLoader loader = ForgeApiCheck.class.getClassLoader();

        Class<?> channel = load(loader, "net.minecraftforge.network.simple.SimpleChannel");
        Class<?> builder = load(loader, "net.minecraftforge.network.simple.SimpleChannel$MessageBuilder");
        Class<?> registry = load(loader, "net.minecraftforge.network.NetworkRegistry");
        Class<?> networkEvent = load(loader, "net.minecraftforge.network.NetworkEvent");
        Class<?> login = load(loader, "net.minecraftforge.network.NetworkEvent$LoginPayloadEvent");
        Class<?> connection = load(loader, "net.minecraft.network.Connection");
        Class<?> location = load(loader, "net.minecraft.resources.ResourceLocation");
        Class<?> context = load(loader, "net.minecraftforge.network.NetworkEvent$Context");
        Class<?> direction = load(loader, "net.minecraftforge.network.NetworkDirection");
        Class<?> handshake = load(loader, "net.minecraftforge.network.HandshakeHandler");
        Class<?> handshakeConsumer = load(loader, "net.minecraftforge.network.HandshakeHandler$HandshakeConsumer");
        check("PlayerNegotiationEvent 可在进入世界前检查 Connection", () ->
                load(loader,"net.minecraftforge.event.entity.player.PlayerNegotiationEvent").getMethod("getConnection").getReturnType() == connection);
        check("PlayerNegotiationEvent 接受本连接 Future 屏障", () ->
                load(loader,"net.minecraftforge.event.entity.player.PlayerNegotiationEvent").getMethod("enqueueWork",java.util.concurrent.Future.class) != null);
        check("NetworkRegistry.newSimpleChannel 公开可用", () ->
                registry.getMethod("newSimpleChannel",location,Supplier.class,Predicate.class,Predicate.class).getReturnType() == channel);
        check("SimpleChannel.messageBuilder 指定登录方向", () ->
                channel.getMethod("messageBuilder",Class.class,int.class,direction).getReturnType() == builder);
        check("MessageBuilder.loginIndex 绑定原生索引", () ->
                builder.getMethod("loginIndex",Function.class,BiConsumer.class).getReturnType() == builder);
        check("MessageBuilder.buildLoginPacketList 公开收集登录包", () ->
                builder.getMethod("buildLoginPacketList",Function.class).getReturnType() == builder);
        check("MessageBuilder 编解码与网络线程处理器可用", () ->
                builder.getMethod("encoder",BiConsumer.class).getReturnType() == builder
                && builder.getMethod("decoder",Function.class).getReturnType() == builder
                && builder.getMethod("consumerNetworkThread",BiConsumer.class).getReturnType() == builder
                && builder.getMethod("add").getReturnType() == void.class);
        check("SimpleChannel.reply 保留 Context 查询索引", () ->
                channel.getMethod("reply",Object.class,context) != null);
        check("HandshakeHandler.packetNeedsResponse 公开校验待响应索引", () ->
                handshake.getMethod("packetNeedsResponse",connection,int.class).getReturnType() == boolean.class);
        check("HandshakeHandler.indexFirst 公开释放已验证索引屏障", () ->
                handshake.getMethod("indexFirst",handshakeConsumer).getReturnType() == BiConsumer.class);
        check("LoginPayloadEvent 是 NetworkEvent 子类", () -> networkEvent.isAssignableFrom(login));

        String bytes;
        if (args.length > 0) {
            try (var jar = new java.util.jar.JarFile(args[0])) {
                var entry = jar.getJarEntry("com/immortaladdon/orderguard/net/LayoutSync.class");
                if (entry == null) throw new IllegalStateException("固定成品缺少 LayoutSync");
                try (var input = jar.getInputStream(entry)) {
                    bytes = new String(input.readAllBytes(),java.nio.charset.StandardCharsets.ISO_8859_1);
                }
            }
        } else {
            bytes = new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(
                    "build/classes/java/main/com/immortaladdon/orderguard/net/LayoutSync.class")),
                    java.nio.charset.StandardCharsets.ISO_8859_1);
        }
        final String artifact = bytes;
        check("LayoutSync 成品引用公开登录注册与索引 API", () ->
                artifact.contains("net/minecraftforge/network/simple/SimpleChannel$MessageBuilder")
                && artifact.contains("loginIndex") && artifact.contains("buildLoginPacketList")
                && artifact.contains("consumerNetworkThread"));
        check("LayoutSync 成品引用待响应校验与 ACK 屏障 API", () ->
                artifact.contains("packetNeedsResponse") && artifact.contains("indexFirst"));
        check("LayoutSync 成品不依赖旧私有握手反射", () ->
                !artifact.contains("EventNetworkChannel") && !artifact.contains("GatherLoginPayloadsEvent")
                && !artifact.contains("java/lang/reflect/") && !artifact.contains("getDeclaredField"));

        check("NetworkEvent.getPayload() 存在", () -> networkEvent.getMethod("getPayload") != null);
        check("NetworkEvent$Context#getNetworkManager() 存在",
                () -> networkEvent.getDeclaredClasses().length > 0
                        && load(loader, "net.minecraftforge.network.NetworkEvent$Context")
                        .getMethod("getNetworkManager") != null);

        System.out.println();
        System.out.println(failures == 0
                ? "FORGE API OK (" + checks + " checks)"
                : failures + " / " + checks + " FAILED —— Forge 公开登录接口或成品引用不兼容");
        if (failures > 0) {
            System.exit(1);
        }
    }

    private static Class<?> load(ClassLoader loader, String name) throws ClassNotFoundException {
        return Class.forName(name, false, loader);
    }

    private interface Probe {
        boolean ok() throws Exception;
    }

    private static void check(String name, Probe probe) {
        checks++;
        try {
            if (probe.ok()) {
                System.out.println("  OK   " + name);
            } else {
                failures++;
                System.out.println("  FAIL " + name);
            }
        } catch (Throwable failure) {
            failures++;
            System.out.println("  FAIL " + name + "  (" + failure + ")");
        }
    }
}
