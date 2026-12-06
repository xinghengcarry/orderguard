# 0.4.5 诊断与第一轮独立设计审查

2026-12-06。范围：局部诊断源码及正在实现的协议／恢复方案。没有运行完整 Forge 生命周期、启动游戏、修改正式 mods/config/saves、创建快照或执行全局构建。

## 本代理修改

- `report/LateInjections.java`：加载完成前通过表校验且内容守恒、无重复的新增按 INFO 记录；未通过校验或加载完成后观察到新增按 WARN。新增身份、数量、前后阶段及累计证据保留。`strict` 字段表示需复核，不再表示职业必报 ERROR；新增 `collected` 字段保存是否通过本次表校验。日志只报告实际表观察，不推断构造器返回、物品注册遗漏、注册表同步失败或联机被踢。表减少也不再推测原因。
- `compat/CompatResult.java`：即使已有风险或已修复项，未完成扫描的摘要仍明确说明部分检测未完成。其余现有状态和历史插件哈希诊断分类保持。

局部执行：`python tools/diagnostics045/run.py`。使用 `D:/java17` 将五个实际生产诊断类与仅日志和 FailureCode 枚举端口一同编译，28 项断言通过。结果及输入 SHA-256 见 `result.json`。不应将这些隔离诊断检查记作原生 Mixin、Forge 登录或实机联机验证。

## 第一轮设计审查

1. 直接读取本机 Forge 47.4.23 sources 中的 `LoginWrapper`、`SimpleChannel`、`NetworkEvent`、`HandshakeHandler` 与 `ServerLoginPacketListenerImpl.java.patch`。`reply` 保留 query 的 loginSequence，补丁后的服务器监听器将响应交给 Forge；同一个 index 经 Hello → 服务器 Descriptor → 客户端 Ack 多轮对话有公开路由基础。Hello 不解除 Forge 屏障，最终业务校验成功后才 `indexFirst`，与这一结构相符。仍要求实际双向 dispatcher harness 验证，不能用源码审查代替。
2. `packetNeedsResponse(connection,index)` 只证明全局 index 等待应答，不能单独证明属于哪个通道。已提醒 layout/HUD 两代理测试错误 index、重复 Hello、旧 token、跨连接 Ack 和双通道并存；布局代理准备加入限量、限时 offer nonce。两个独立业务 future 和原始 query 屏障也需一起验证，避免仅测其中一层。
3. 归一代理说明：职业与天赋联合事务，tags 独立事务；任一参与同步的可写表／联合组失败则禁止发布完整布局；只有独立只读审计失败才允许 `PARTIAL_SUCCESS`，保留明确表失败证据。此定义可行。已提醒将 `READY` 作为布局可发布而非全部检查完成解释，并在部分完成日志保留审计失败状态。看门狗只能在完整冻结映射连续匹配后恢复，不学习漂移结果为基线。
4. DCR 新设计保留同世界 last-good，避免短时读取失败重新开放内容；跨世界失效、管理查询 unavailable、有限频重试是必要边界。审查中发现 `set` 的 `finally` 无条件重新读 body 可在写后持久化验证和回滚同时失败时覆盖唯一安全 last-good：原禁用 mask=7，尝试启用后 body=0，验证失败且回滚抛异常，finally 将0发布为有效状态。已向内容代理发出具体失败场景，要求只在明确成功／确认回滚后发布；最终审查需复核修复和测试。
5. HUD 更新按 generation、revision、token 隔离，坏实体包保留最后有效显示并请求重传，运行字典重绑前先迁移 ordinal 缓存，是必要方向。已提醒同 generation+revision 下改变字典契约不可静默覆盖，及客户端恢复失败后必须用真正替换对象／冲突解除场景证明能够重新绑定和显示；仅不踢人或不抛异常不是功能验收。

以上后半部分是第一轮静态设计审查与已发送的修改建议；相关代码由其他代理继续实现，此文件不宣称它们已全部修复或通过测试。
