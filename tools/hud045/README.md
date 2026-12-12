# HUD 0.5.2 恢复验证

Java 17 离线验证。无需启动游戏或创建世界。下述参数中的实例和核心路径应替换为本机输入。

## 生产行为

- 协议为 `oghud2`，双端需同步。稳定效果 ID 和 `leveled` 决定位集解码，显示契约不强制玩法元数据 `powerful/maxLevel` 完全相等。
- 登录使用公开 SimpleChannel 多轮 Offer → Hello → Descriptor → Ack；仅验证完成的最终 Ack 释放原始 Forge query index。通过 `LoginQueryOwnership` 的公开 Netty 出站观察，将实际 native query index、通道、offer nonce 绑定；客户端也核验 Descriptor 与本通道 Offer index 一致。
- 字典运行中变化先执行 ordinal/cache 修复，再重新捕获快照；线格式变化递增 revision 并经 PLAY 下发。每个服务器 tick 仅完整检查一次字典。失败暂停该字典发布并发可见状态，后续重试；没有停服副作用。
- 新字典绑定失败、服务端字典故障和本地字典故障各有独立状态。旧字典本地复核成功不会误清新字典绑定故障；有效重传或相应状态恢复会清除对应问题。
- 单实体异常请求重传。最近有效样本只保留五秒，随后显示实际本地已知效果并给出提示；不会无限显示旧服务器级别。服务端每 20 tick 发送 `OGHeartbeat`，客户端重复读取同一旧包不能延长样本寿命，倒退心跳不能替换有效样本。
- 实际渲染缓存继续使用显示顺序配置。首次尚无服务器字典时可使用本地唯一身份显示本地效果。身份歧义或资源/渲染缓存更新失败被局部隔离，actionbar 明确显示恢复问题，后续回调继续重试；不将空缓存标为有效状态。
- `Integer.MAX_VALUE` 放大器显示饱和，负放大器不产生正层级。

## 工具与证据

在工程根运行 `python tools/hud045/run.py --instance "D:/path/to/instance"`，检查 57 项恢复、显示和排序行为。

- 实际生产 `DebuffContract / DebuffSnapshot / DebuffSafety / DebuffHud / DebuffPresentation / DebuffClientStatus / HudCacheMixin` 独立 javac 并执行。
- 包括正常层级、坏包保持和过期、本地效果、重传恢复、心跳新旧、旧 generation 隔离、对象重建、字典增长、revision 投影、缓存迁移失败不发布及恢复、重复身份拒绝、世界 stop/start，以及实际渲染回调排序和 actionbar 调用。
- 游戏实体/效果所有权、UI 展示端口、网络和 ordinal/cache 迁移为显式隔离端口。这里不将端口模拟成功推导成实际缓存迁移或完整生命周期验收。
- 结果：`build/audit-checks/hud052/summary.json`、`recovery.log`；生产输入 SHA-256 写入 summary。

运行 `python tools/hud045/run_network.py --instance "D:/path/to/instance" --core "D:/path/to/core.jar" --release "build/libs/immortal-序衡.0.5.2.jar"`。该入口直接调用 `tools/run_login_session_checks.py --combined-hud`，省略 `--release` 可检查源码。

- 实际生产 `DebuffNetwork / DebuffContract / LoginQueryOwnership`、实际 Forge SimpleChannel 编解码、NetworkInstance dispatcher、原生 custom payload packet、Context 与客户端工作队列。
- 包括 descriptor 在队列前后安装、绑定失败状态、旧本地检查不能误清、重传成功、同 revision 冲突恢复、Status generation/revision 隔离、断线重连、旧连接迟到包和请求节流重置。
- 使用生产 `DebuffSnapshot.bind`，隔离效果注册表、枚举和客户端连接。覆盖未注册、注册后漏项、延迟补齐、失效任务和 ACK 发送失败。缺少必需映射时不得确认登录。
- 结果：`build/audit-checks/hud052-network/summary.json`、`binding.log`、`login-sessions.log`、`network.log`、`contract.log`；固定包验收分别为 8、114、71、243 项。

登录双通道互相交错、错误 Hello index / ACK index / token、close/reconnect 由 `tools/run_login_session_checks.py --combined-hud` 单独覆盖；两种 Forge 版本的结果以该工具实际 summary 为准。

这些离线检查不等同于完整游戏、远程多人或战斗图标实机验证。真实 ordinal/cache 迁移工具和最终发行包构建由对应专项与根任务统一验收。
