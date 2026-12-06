# 0.4.5 dispatcher 执行闭环

运行 `python tests045/mixin/run_dispatch_execution.py`。使用 `D:/java17`，输出在 `build/dispatcher-execution-045`；支持在命令后只列需要复核的变体。

本工具编译当前生产 `ContentAdapterPlugin`、`ContentCallbacks`、callback/dispatcher Mixin 和相关内容类型，读取实际 `immortal-dlc-framework.jar`，通过 Mixin 的 `transformClassBytes` 完整输出路径生成变换后字节码。完整变换字节码按变体保存在 `*-full-transformed`。执行前只裁去无关方法、字段，并用隔离的列表初始化替代静态初始化；实际被测 dispatch、注册和 accessor 方法体及最终栈映射保持原样。

所有执行均使用 `java -Xverify:all`。Minecraft 对象、DCR 权威状态和 logger 为受控 ABI 端口，没有启动 Forge、游戏或世界，也没有验证磁盘持久化。

| 变体 | 验证边界 |
| --- | --- |
| normal | 实际接口代理；额外拒绝缺 catch、过窄 catch、重叠 catch、反向 continuation 和未知 callback 操作 |
| erased-concrete | 具体注册类型实现对应 callback 接口，私有 holder 以原对象返回，完整 dispatch 管理可用 |
| concrete-mana | accessor 具体返回类型实现实际 Mana 接口，保留真实对象身份，完整 dispatch 管理可用 |
| runtime-proxy-failure | 来自不同包的非公开接口使 Proxy 实际失败；登记运行时能力缺失，已禁用 callback 静默跳过 |
| public-erased | 公开 holder 可能有未知调用者，保留明确能力缺失；已知框架 dispatch 仍安全跳过 |
| post-mutation | 预检后由其他变换破坏晚执行方法的 catch/continuation；能力明确拒绝、原节点完整、不抛启动异常 |

每种执行形态检查启用效果、连续 1200 次禁用 tick/Mana 调用无效果且无框架 ERROR、治疗量保持输入、运行结束清理、原 listener 重新启用、普通异常保留原日志以及后续无关 listener 继续执行。

实际外部框架本版没有 boolean `onDamagePre` dispatch。该中性返回值仅通过实际变换后的擦除 accessor 所产生的代理验证：禁用时 `true`，启用时保留原 listener 的 `false`。不要将这项描述为实际外部框架伤害事件运行验证。

直接 `ContentCallbacks.wrap(Object)` 与带状态端口的 `wrap` 保留未知调用者的拒绝语义。仅完整 private holder 注册/dispatch 合同已经证明的 accessor 使用 `wrapForDispatch` 或 `guardVerified`；未知/public holder 使用 `guard` 并登记能力缺失。
