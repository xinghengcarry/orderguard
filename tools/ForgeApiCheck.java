import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.Consumer;

/**
 * Forge 接线自检（不启动游戏）：确认序衡依赖的那几个「非公开但稳定」的点还在。
 *
 * <p>序衡的联机下发要挂 {@code NetworkInstance.addGatherListener}，而
 * {@code EventNetworkChannel} 没有公开的实例访问器，只能反射取私有字段。
 * 这类依赖一旦被 Forge 版本升级改掉，会在运行时静默失效（功能 2 只有客机侧生效），
 * 所以单列一个检查，升级 Forge 后先跑它。</p>
 *
 * <p>用 {@code Class.forName(name, false, ...)} 只加载不初始化，不影响任何静态状态。</p>
 */
public final class ForgeApiCheck {
    private static int checks;
    private static int failures;

    public static void main(String[] args) throws Exception {
        ClassLoader loader = ForgeApiCheck.class.getClassLoader();

        Class<?> channel = load(loader, "net.minecraftforge.network.event.EventNetworkChannel");
        Class<?> registry = load(loader, "net.minecraftforge.network.NetworkRegistry");
        Class<?> instance = load(loader, "net.minecraftforge.network.NetworkInstance");
        Class<?> networkEvent = load(loader, "net.minecraftforge.network.NetworkEvent");
        Class<?> gather = load(loader, "net.minecraftforge.network.NetworkEvent$GatherLoginPayloadsEvent");
        Class<?> login = load(loader, "net.minecraftforge.network.NetworkEvent$LoginPayloadEvent");
        check("PlayerNegotiationEvent 可在进入世界前检查 Connection", () ->
                load(loader,"net.minecraftforge.event.entity.player.PlayerNegotiationEvent").getMethod("getConnection") != null);

        check("EventNetworkChannel.instance 字段存在", () -> {
            Field field = channel.getDeclaredField("instance");
            return instance.isAssignableFrom(field.getType());
        });

        check("NetworkRegistry.instances 静态表存在", () -> {
            Field field = registry.getDeclaredField("instances");
            return java.util.Map.class.isAssignableFrom(field.getType());
        });

        check("NetworkInstance.addGatherListener(Consumer) 公开可用", () -> {
            Method method = instance.getMethod("addGatherListener", Consumer.class);
            return method.getParameterTypes()[0] == Consumer.class;
        });

        check("GatherLoginPayloadsEvent 不是 NetworkEvent 子类（所以要反射挂载）",
                () -> !networkEvent.isAssignableFrom(gather));

        check("LoginPayloadEvent 是 NetworkEvent 子类（所以能走 addListener）",
                () -> networkEvent.isAssignableFrom(login));

        check("GatherLoginPayloadsEvent.add(Buf, ResourceLocation, String) 存在", () -> {
            Class<?> buf = load(loader, "net.minecraft.network.FriendlyByteBuf");
            Class<?> rl = load(loader, "net.minecraft.resources.ResourceLocation");
            Method method = gather.getMethod("add", buf, rl, String.class);
            return method != null;
        });

        check("GatherLoginPayloadsEvent.add(..., boolean) 存在（不要求回执的那个重载）", () -> {
            Class<?> buf = load(loader, "net.minecraft.network.FriendlyByteBuf");
            Class<?> rl = load(loader, "net.minecraft.resources.ResourceLocation");
            return gather.getMethod("add", buf, rl, String.class, boolean.class) != null;
        });

        // 语义断言不构造对象（那会连锁拉进 guava / DFU / fastutil 一堆依赖），
        // 改为直接读 LayoutSync 的编译产物：常量池里必须以 4 参数描述符调用 add(...)。
        // 这样谁把调用改回 3 参数版本，这里立刻红。
        check("LayoutSync 以 4 参数 add(..., boolean) 下发布局（3 参数会卡死登录）", () -> {
            java.nio.file.Path cls = java.nio.file.Paths.get(
                    "build/classes/java/main/com/immortaladdon/orderguard/net/LayoutSync.class");
            if (!java.nio.file.Files.exists(cls)) {
                throw new IllegalStateException("先跑 gradlew build，找不到 " + cls);
            }
            String bytes = new String(java.nio.file.Files.readAllBytes(cls),
                    java.nio.charset.StandardCharsets.ISO_8859_1);
            String fourArg = "(Lnet/minecraft/network/FriendlyByteBuf;"
                    + "Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;Z)V";
            String threeArg = "(Lnet/minecraft/network/FriendlyByteBuf;"
                    + "Lnet/minecraft/resources/ResourceLocation;Ljava/lang/String;)V";
            if (!bytes.contains(fourArg)) {
                throw new IllegalStateException("没有找到 4 参数 add 调用");
            }
            if (bytes.contains(threeArg)) {
                throw new IllegalStateException("仍有 3 参数 add 调用（needsResponse=true，会卡死登录）");
            }
            return true;
        });

        check("NetworkEvent.getPayload() 存在", () -> networkEvent.getMethod("getPayload") != null);
        check("NetworkEvent$Context#getNetworkManager() 存在",
                () -> networkEvent.getDeclaredClasses().length > 0
                        && load(loader, "net.minecraftforge.network.NetworkEvent$Context")
                        .getMethod("getNetworkManager") != null);

        System.out.println();
        System.out.println(failures == 0
                ? "FORGE API OK (" + checks + " checks)"
                : failures + " / " + checks + " FAILED —— 升级 Forge 后需要修 LayoutSync.hookGather()");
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
