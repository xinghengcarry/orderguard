# 永生 · 序衡（OrderGuard）

永生 DLC 的内容排序、联机布局对齐、Debuff HUD 扩容与兼容检测模组。

- 当前版本：0.4.0，适配永生公测 1.3-hotfix1
- Minecraft：1.20.1
- Forge 工程版本：47.4.28
- Java：17

## Debuff HUD

使用效果注册 ID 建立双端字典，通过动态位集和等级数组同步状态，避免 DLC 增加 Debuff 后发生固定 32 位掩码溢出或附加标志冲突。保留原有 Marks 与敌对／光环标志；显示排序不修改 `DebuffType` 的注册顺序或 ordinal。

- 在 DLC 排序界面进入 Debuff 显示排序，可调整分组与效果顺序，保存后立即生效。
- HUD 使用独立的必需协议 `oghud1`，客户端与服务端须同时更新到 0.4.0。字典、会话、代次与语义摘要须经 ACK 确认；超时、缺失能力或不一致会阻止进入世界。
- 容量保护与握手始终启用，不受 `enabled`、`reorder`、`sendLayoutOnLogin` 或 `adoptHostLayout` 影响；`debuffDisplaySort` 仅控制显示排序。
- 配置升级到 schema 2，首次读取旧配置时先保留原始文件备份，再迁移显示偏好字段。
- HUD 适配器校验六个核心类的原始字节码指纹，当前仅认证公测 1.3-hotfix1；未匹配的核心会被拒绝。旧版核心档案不代表 0.4.0 的 HUD 支持。

## 构建

准备永生公测 1.3-hotfix1 核心 JAR，通过 `-PcoreJar` 指定其路径。Windows 示例：

```powershell
$env:JAVA_HOME = 'D:/java17'
$env:GRADLE_USER_HOME = 'D:/gradle-home'
& .\gradlew.bat -g D:/gradle-home '-PcoreJar=D:/path/to/immortal-公测V1.3-hotfix1.jar' build
```

产物：`build/libs/immortal-序衡.0.4.0.jar`。

统一离线构建与验证入口：

```powershell
python tools/verify_workflow.py --core "D:/path/to/immortal-公测V1.3-hotfix1.jar"
```

该入口记录源码与核心指纹，并执行逻辑、Mixin、核心矩阵、架构契约及发行检查；实机与联机验证单独进行。

## 验证范围

本版已完成完整构建、实际核心 Mixin 变换 234 项检查、HUD 契约 207 项断言，以及配置迁移、原有登录协议和会话回归检查。HUD 专项入口为 `tools/run_hud_checks.py`；原生客户端与 LAN 探针分别见 `tools/run_hud_runtime.py`、`tools/run_hud_lan.py`。这些专项工具依赖本机安装的 Minecraft 库、实例目录及已有验证环境，不能仅凭独立源码目录运行。

- 原生客户端／专用服务端验证到 256 项；集成服／LAN 验证到 65 项，包含注册顺序相反、重新连接及清理。
- 离线边界验证覆盖 26、32、33、64、65、128、256、1024 项；1024 为协议预算，不代表大规模实体场景的性能认证。
- 缺失 ACK、错误 ACK、损坏 ordinal 及缺失 HUD 能力均已验证阻止进入。缺失能力时客户端仍可能只显示 Forge 通用断开提示，具名提示断言未通过；损坏 ordinal 的启动拒绝路径会产生原版部分启动清理异常。

原生验证使用本机回环连接与测试身份，未覆盖外网账号联机、任意第三方变换器或全部维度／实体复用场景。

## 目录

- `src/main/java`：模组源码
- `src/main/resources`：资源、核心档案及 Mixin 配置
- `tools`：开发与自检代码

## 许可证

序衡原创代码与资源采用 **MIT License**，全文见 [LICENSE.txt](LICENSE.txt)。

第三方组件保留各自许可：Forge 模板的许可见 `third_party/forge/LICENSE.txt`，致谢见 `CREDITS.txt`；Gradle Wrapper 与启动脚本采用 Apache-2.0，许可见 `third_party/gradle/LICENSE.txt`。

构建依赖的永生核心、Minecraft 及其他第三方内容遵循各自许可，本项目的 MIT 许可不替代这些许可。
