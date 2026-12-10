# 序衡玩法接入 API v1

适用于序衡 0.5.0 起、Minecraft 1.20.1 和 Forge 47。玩法 DLC 通过 Forge IMC 登记开关，序衡提供世界保存、主机权限、指令和界面。DLC 在自己的奖励、消耗、刷怪等服务端入口查询生效状态。接入所需类型来自 Java、Minecraft 和 Forge，DLC 可以继续独立构建和运行。0.5.1 新增 DLC 总开关和物品清理。

## 注册开关

在 MOD 总线的 `InterModEnqueueEvent` 向 `orderguard` 发 `register_gameplay_v1`。按 Forge 的发送方 mod ID 确定命名空间。例如 `example_gameplay` 登记 `loot` 后，菜单、指令和存档使用 `example_gameplay:loot`，回调及查询使用本地 ID `loot`。同一个 mod 把全部条目放在同一条登记消息中。

| 消息字段 | Java 类型 | 含义 |
| --- | --- | --- |
| `title` | `String` | DLC 显示名称，最多 96 个 Java 字符 |
| `features` | `List<Map<String, ?>>` | 玩法列表，顺序用于同一 DLC 内的展示 |
| `bind` | `BiConsumer<BiPredicate<MinecraftServer, String>, Predicate<String>>` | 接收服务端和客户端的查询函数 |
| `onChanged` | `BiConsumer<MinecraftServer, Map<String, Boolean>>` | 可选，收到此 DLC 的生效状态变化 |
| `bindMaster` | `BiConsumer<Predicate<MinecraftServer>, BooleanSupplier>` | 0.5.1 起可选，接收总开关的服务端、客户端查询 |
| `onMasterChanged` | `BiConsumer<MinecraftServer, Boolean>` | 0.5.1 起可选，总开关被修改后收到目标值，即使没有子项生效状态变化也会调用 |

| 条目字段 | Java 类型 | 含义 |
| --- | --- | --- |
| `id` | `String` | 稳定本地 ID，可用小写字母、数字、点、下划线、短横线和斜杠分段。加命名空间后最长 128 字符 |
| `title` | `String` | 开关名称，最多 96 字符 |
| `description` | `String` | 可选，用于界面悬浮说明，最多 384 字符 |
| `defaultEnabled` | `Boolean` | 当前世界没有保存偏好时的初始值 |
| `parent` | `String` | 可选，同一 DLC 中已声明的本地 ID，支持多级继承 |
| `changeGuard` | `Function<MinecraftServer, String>` | 可选，返回拦截提示或空字符串。也接受 `null` 作为允许 |
| `cleanupItems` | `List<String>` | 0.5.1 起可选，填本 DLC 命名空间中的物品路径。子项停用时清理对应物品。同一物品路径分配给一个子项 |

一个世界最多汇总 256 个已登记条目。序衡校验 ID 重复、缺失父项、循环依赖和字段类型，日志会报告被拒的登记。发布后应沿用 ID，世界使用稳定 ID 恢复玩家在管理页设置的偏好。

```java
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.InterModComms;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent;

public final class ExampleGameplaySwitches {
    private record Queries(BiPredicate<MinecraftServer, String> server, Predicate<String> client) { }

    private static volatile Queries queries = new Queries((server, id) -> true, id -> true);

    // Register this listener on the mod event bus.
    public static void enqueue(InterModEnqueueEvent event) {
        if (!ModList.get().isLoaded("orderguard")) return;
        BiConsumer<BiPredicate<MinecraftServer, String>, Predicate<String>> bind =
                (server, client) -> queries = new Queries(server, client);
        InterModComms.sendTo("orderguard", "register_gameplay_v1", () -> Map.of(
                "title", "示例玩法",
                "bind", bind,
                "features", List.of(
                        Map.of("id", "expedition", "title", "远征", "defaultEnabled", true),
                        Map.of("id", "loot", "title", "远征奖励", "defaultEnabled", true,
                                "parent", "expedition", "description", "控制新的远征奖励结算。"))));
    }

    public static boolean lootEnabled(MinecraftServer server) {
        return queries.server().test(server, "loot");
    }

    public static boolean showLootControls() {
        return queries.client().test("loot");
    }
}
```

## 生效与保存

- `bind` 在 Forge 处理 IMC 时执行。DLC 提供自己的独立运行默认值。成功绑定后，服务端查询使用传入的服务器实例。客户端在收到对应连接的快照前使用登记默认值。UI 可以用客户端查询调整提示，实际动作始终在服务端重新查询。
- 父项停用时，子项的生效值为 `false`，同时保留子项自身偏好。修改父项时，序衡一并检查生效状态会变化的子项。`changeGuard` 也用于计算界面上的拦截提示，适合读取当前局阶段等轻量状态。
- `onChanged` 在服务器线程、世界偏好更新且标记待保存后执行。参数只包含此次生效值有变化的本地 ID，包含父项变化连带影响的子项。世界加载后可通过查询取初始值。回调应可重复执行，适合撤回或重算既有属性。回调异常将写入日志，偏好仍按已确认状态保存。
- 序衡把偏好保存到当前世界的 `data/orderguard_gameplay.dat`，包括暂时不在目录中的 ID。切换和进入新玩法是否影响正在运行的实例由 DLC 的门禁与清理逻辑定义。
- 单人房主和权限等级 2 以上的管理员可修改。可在 `DLC 内容开关 → 玩法` 操作，也可用 `/orderguard gameplay` 查看目录，执行 `/orderguard gameplay example_gameplay:loot off`。专服控制台权限同样有效。
- 可选 `orderguard:gameplay` 通道同步目录、偏好、生效值与写权限。在支持该通道的主机登录、查询、修改时刷新快照。职业布局和 HUD 仍使用各自的既有通道及兼容规则。运行中的世界读取已保存开关，序衡总配置关闭内容管理时拒绝写入。

## DLC 总开关与清理

序衡按发送方 mod ID 在玩法首页生成一行。`详细管理` 打开该 DLC 的条目。新世界和 0.5.0 存档的总开关缺省为开启，子项原偏好从已有存档读回。总开关关闭时每个子项的生效查询均为 `false`，开启时重新按原偏好和父子关系计算。总开关修改前也会检查此次生效状态将变化的条目的 `changeGuard`。控制台和管理员可用 `/orderguard gameplay dlc example_gameplay off`，旧的子项指令继续可用。

关闭确认后，主机会立即清理在线玩家身上的对应物品。总开关以物品在 Forge 注册表中的命名空间匹配，子项以 `cleanupItems` 中登记的物品匹配，包括因父项关闭而停用的子项。清理调用原版背包清理逻辑，覆盖随身物品栏、护甲、副手、个人合成格和光标。玩家登录及闭合状态下的每秒检查会清理重新带入的对应物品。箱子、其他容器和 DLC 自建仓库内容仍可按各自的规则访问。背包里的物品被直接删除。

修改时先更新世界，后执行 `onMasterChanged` 和 `onChanged`，再清理背包并下发状态。DLC 可以用总开关查询更新通用入口与共用被动效果，用子项生效查询控制具体功能。未绑定时由 DLC 提供独立运行的默认值。新增字段沿用 `register_gameplay_v1`，`orderguard:gameplay` 在原快照尾部附加总开关信息。总开关界面及关闭提示使用双端 0.5.1 与已适配的 DLC。

## 怪物头顶 HUD

普通 `MobEffect` 可在客户端 `InterModEnqueueEvent` 使用可选消息 `register_mob_hud_v1`，与玩法开关登记独立。消息是含 `icons` 和 `bind` 的 Map。`icons` 为 `Map<MobEffect, ResourceLocation>`，键是注册好的效果实例，值是纹理路径。`bind` 是 `Runnable`，收到后可让 DLC 停用自己的追加渲染。使用有序 Map 可指定同一 DLC 图标顺序。

序衡把追加图标放在本体异常和标记之后，并读取客户端实体的 MobEffect 级别。使用这个入口登记 DLC 自有的普通状态效果，本体 Debuff 和标记已经由核心字典管理。全局最多登记 256 个追加图标。效果本身的创建、传播和移除由 DLC 负责。
