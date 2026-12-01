# 永生 · 序衡（OrderGuard）

永生 Minecraft Forge DLC 的内容排序、联机布局对齐及兼容检测模组。

本仓库为 2026-12-01 上传的 **0.3.22 / 公测 1.3** 当前源码快照，包含当时工程中的最新本地修改。

- Minecraft：1.20.1
- Forge 工程版本：47.4.28
- Java：17
- 入口说明与版本历史：[README-序衡DLC.md](README-序衡DLC.md)
- 本轮适配说明：[公测1.3兼容-0.3.22.md](公测1.3兼容-0.3.22.md)

## 构建

构建需要另行提供合法取得的永生公测 1.3 核心 JAR；核心文件不包含在本仓库中。
通过 `-PcoreJar` 指定核心路径。Windows 本机示例：

```powershell
$env:JAVA_HOME = 'D:/java17'
$env:GRADLE_USER_HOME = 'D:/gradle-home'
& .\gradlew.bat -g D:/gradle-home '-PcoreJar=D:/path/to/immortal-公测V1.3.jar' build
```

源码位于 `src/main/java`，资源位于 `src/main/resources`，开发与核验工具位于 `tools`。
历史文档中的安装路径、验证结果及版本状态应结合文档原日期阅读。

本次仅做源码上传与文件完整性验证，没有重新执行构建或游戏测试。
许可证及第三方声明保留工程原文件，见 `LICENSE.txt` 与 `CREDITS.txt`。
