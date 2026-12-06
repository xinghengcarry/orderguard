# 0.4.6 实际 ModLauncher provider 前置回归

这个入口直接使用复现实例安装的 Mixin 0.8.5 `org.spongepowered.asm.launch.MixinLaunchPluginLegacy` 和 `org.spongepowered.asm.service.modlauncher.MixinServiceModLauncher`，验证序衡最终 JAR 的 `ContentAdapterPlugin.onLoad`、全部 Mixin 目标的 `shouldApplyMixin` 以及可选目标缺失。没有使用 `OfflineService`、替换 provider 方法体或复制 provider 的拒绝逻辑。

在工程根目录运行：

```powershell
python -X utf8 tools/modlauncher046/run_provider_checks.py --legacy-release
python -X utf8 tools/modlauncher046/run_provider_checks.py --release 'build/libs/immortal-序衡.0.4.6.jar'
python -X utf8 tools/modlauncher046/run_provider_checks.py --release 'build/libs/immortal-序衡.0.4.6.jar' --java-home D:/java25 --output-dir tools/modlauncher046/output/candidate046-java25
```

第一条选用 `工作区/交付/序衡-0.4.5-兼容与恢复优化-20261206/immortal-序衡.0.4.5.jar`，并要求真实故障复现，成功结果是 `LEGACY_FAILURE_REPRODUCED`。第二条要求候选包通过所有实际存在的目标，成功结果是 `CANDIDATE_PROVIDER_PREFLIGHT_PASS`。如果显式选择其他旧包，用 `--release <path> --expect-legacy-failure`。支持 `--game`、`--core`、`--java-home` 和 `--output-dir`；默认 Java 是 `D:/java17`，不调用 Gradle。

默认实例是 `D:/mc/.minecraft/versions/1.3/.minecraft/versions/1.3`。脚本仅读取其版本 JSON 的 `libraries[].downloads.artifact.path`，不读取或输出启动认证参数。候选包始终是唯一序衡输入；实例安装的序衡被排除。核心默认来自实例的 `immortal` modId，`--core` 可以明确指定唯一核心。其余所有安装 JAR 与其 `META-INF/jarjar/metadata.json` 声明的嵌套 JAR 均作为资源输入。

每轮生成：

- `output/legacy045/` 或 `output/candidate046/` 中的 `summary.json`：完整输入、SHA-256、资源顺序、重复 class、依赖与报告；失败时也写出。
- `provider-report.json`：`onLoad` 之后的能力状态、全部目标决策、`unsupportedAdapters`、`unsupportedProfessions`、职业禁用理由、每次底层资源请求与 class 字节哈希、目标定义尝试列表。
- `compile.log` 与 `provider.log`：UTF-8 原始日志，包含全部 `ADAPTER APPLY/ABSENT/REJECT` 与 `UNSUPPORTED` 行。
- `nested/`、`classes/` 和 `input.json`：本轮提取资源、独立 javac 成品及 provider 输入。生成物均局限于本工具目录或明确给定的输出目录。

`provider-report.json` 中的 `falseContractException` 必须来自真实安装 provider：`getClassNode(name, false)` 抛出 `IllegalArgumentException: ModLauncher service does not currently support retrieval of untransformed bytecode`，并且底层 loader 请求数不变。默认重载必须能读出实际核心 class。随后加载指定成品中的真实插件并执行 `onLoad` 与声明枚举；另选一个真实 `@Pseudo` adapter 对明确不存在的目标验证：返回 false，且不能污染候选的能力状态。

隔离边界是测试结论的一部分。反射只将资源读取用的 `ITransformerLoader` 接入真实 `MixinLaunchPluginLegacy`，再调用真实 `MixinServiceModLauncher.onInit(provider)`，最后将 Mixin 服务单例绑定到这个真实服务。未调用 `initializeLaunch`，没有运行 Launcher 主流程、Forge 生命周期或 Mixin 应用。底层 `ITransformerLoader.buildTransformedClassNodeFor` 从实际安装 JAR 读取字节，记录 URL/长度/SHA，不执行其他 ModLauncher transformer。因此它能证明 provider API 契约与插件能力发现已恢复，不能证明其他 transformer 改写后的形状、真实职业开关、客户端渲染、进世界或联机已通过。

测试 JVM 的系统 classpath 只包含工具与 provider 所需基础库；游戏、核心、DLC 和候选 JAR 仅放在隔离资源 loader 的 URL 中。这个 loader 只允许定义指定候选的能力插件及其内部类，其他 class 的定义只能由基础库 parent 提供。尝试从资源输入加载目标 class 会记录并失败；正常通过时 `targetDefinitionAttempts=[]`，`definedCandidateClasses` 仅含插件类。Log4j 对缺失 Servlet/Jackson 等可选日志依赖的探测独立记录在 `infrastructureOptionalDependencyProbes`，没有被隐去或计作游戏目标初始化。

实际归档（含内嵌库）扫描发现 1,896 个重名 class 资源；此计数不等同于重复安装了相同 modId。脚本保留全部输入并明确资源优先顺序：指定候选、唯一核心、按文件名排序的其余顶层 JAR、声明的嵌套 JAR、Minecraft/Forge 资源。这是可复现的资源选择顺序；不模拟 Forge 的重复 modId 拒绝或 Jar-in-Jar 版本选举。最终完整整合包启动仍需用户实测。

2026-12-06 的首轮固定包结果（Java 17；复现实例核心 SHA-256 `5c0173efa2262de2c65bd3ba2dee85324016718455b3c6c3c84367e0870b542c`）：

| 项目 | 0.4.5 固定交付包 | 0.4.6 首轮候选 |
| --- | --- | --- |
| SHA-256 | `f18488ef504ac655cd491953fcecd00fc34701d7eb46feee19718ace35b8a76d` | `61aec3444a5bafe26af60faa1e4195914bf5247fc2119cfc0fa2c49ac339959e` |
| 工具检查数 | 17 | 81 |
| 目标声明数 | 63 | 63 |
| 接受 | 0 | 50 |
| 实际缺失可选目标 | 13，因 provider 错误被误记不支持 | 13，正常跳过 |
| `onLoad` 全局 unresolved | 出现，影响 `*` | 无 |
| 枚举后 `unsupportedAdapters` | 64 项，含全局项 | 0 |
| 明确缺失目标新增能力故障 | 是 | 否 |
| 目标 class 定义或初始化尝试 | 0 | 0 |

本轮 69 个非序衡安装归档包含唯一核心，另有 30 个嵌套资源输入；总资源路径 102 个，候选底层读取请求 317 次。候选 `onLoad` 后和全枚举后 `unsupportedAdapters` 都为空。43 条实际存在的 `@Pseudo` 目标与 7 条核心普通目标均接受；13 条可选缺失跳过。无启动游戏、部署、配置修改、存档打开或新建测试快照。

补充 Java 25 的相同候选、相同 provider 和完整安装输入回归也通过 81 项，63 条决策与 Java 17 一致，`unsupportedAdapters={}`、`targetDefinitionAttempts=[]`；独立证据位于 `output/candidate046-java25/`。编译使用该次指定的 JDK，未重新构建候选 JAR。
