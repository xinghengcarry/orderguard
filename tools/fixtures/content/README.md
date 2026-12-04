# 内容层固定测试输入

这些文件从 2026-12-04 阶段 2 草稿逐字节复制，供正式工具入口读取。检查脚本不会从当前生产实现重新生成或覆盖旧实现基准；原始草稿继续保留。

| 文件 | 用途 | 迁入时 SHA-256 |
| --- | --- | --- |
| `LegacyContentOwners.java` | 重构前类别、资源与回调归属策略的差分基准 | `459946c370425feddf51bb62d232375a41ff4e0045f810c91f3d772a705d3132` |
| `LegacyDcrAccess.java` | 复现旧后端负缓存与正文缓存生命周期的对照实现 | `9989812610e65e8466c1457961a676d33c9265be7f737b3e7763050d564e755a` |
| `ContentCatalogHarness.java` | 原策略差分及目录不变量检查，迁入时 310 项断言 | `95385cbcf1739236b4cc5345e2702b4b8634ad54f19c55c3f0afdd8e61efc9f3` |
| `adapter-evidence.json` | 逻辑 adapter 到唯一生效 Mixin 配置条目的静态证据索引 | `dab3bc01535ba7bdf9a859b92f90ff1afc297b5da722c8237a7598dfa1ca1ba5` |

目录检查入口：

```powershell
python tools/run_content_catalog_checks.py --source-root src/main/java --summary build/content-catalog-checks/summary.json
```

入口默认使用 `D:/java17`，只编译所选 source root 的四个内容策略类和固定差分夹具；所有 Mixin 源文件也必须来自同一 source root。不存在草稿回退、当前实现复制或 oracle 自动重建。报告记录实际输入的绝对路径及 SHA-256、断言数、能力声明、配置摘要、Mixin target/method 与逐职业类别证据。

`adapter-evidence.json` 不决定运行时生效配置；生效入口仍是 `src/main/resources/orderguard.mixins.json`。报告中的 `STATIC_CHECKED` / `RUNTIME_UNVERIFIED` 只证明配置条目与声明源码可对应，不证明目标模组已安装、方法实际变换、完整玩法或联机运行。太极保持搁置标记，墨剑保持 ALL/TALENT 范围，未声明类别记录为 `NOT_CONNECTED`。

`LegacyDcrAccess.java` 供内容生命周期专用检查入口单独编译，不进入目录检查或发行 JAR。
