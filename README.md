# 永生 · 序衡（OrderGuard）

永生 DLC 的内容排序、玩法开关、联机布局对齐、Debuff HUD 扩容与兼容检测模组。[玩法接入 API](docs/gameplay-api.md)

- 当前版本：0.5.1，适配永生公测 1.3-hotfix1
- Minecraft：1.20.1
- Forge 工程版本：47.4.28
- Java：17



## 构建

准备永生公测 1.3-hotfix1 核心 JAR，通过 `-PcoreJar` 指定其路径。Windows 示例：

```powershell
$env:JAVA_HOME = 'D:/java17'
$env:GRADLE_USER_HOME = 'D:/gradle-home'
& .\gradlew.bat -g D:/gradle-home '-PcoreJar=D:/path/to/immortal-公测V1.3-hotfix1.jar' build
```

产物：`build/libs/immortal-序衡.0.5.1.jar`。

统一离线构建与验证入口：

```powershell
python tools/verify_workflow.py --core "D:/path/to/immortal-公测V1.3-hotfix1.jar"
```

该入口记录源码与核心指纹，并执行逻辑、Mixin、核心矩阵、架构契约及发行检查；实机与联机验证单独进行。



## 目录

- `src/main/java`：模组源码
- `src/main/resources`：资源、核心档案及 Mixin 配置
- `tools`：开发与自检代码

## 许可证

序衡原创代码与资源采用 **MIT License**，全文见 [LICENSE.txt](LICENSE.txt)。

第三方组件保留各自许可：Forge 模板的许可见 `third_party/forge/LICENSE.txt`，致谢见 `CREDITS.txt`；Gradle Wrapper 与启动脚本采用 Apache-2.0，许可见 `third_party/gradle/LICENSE.txt`。

构建依赖的永生核心、Minecraft 及其他第三方内容遵循各自许可，本项目的 MIT 许可不替代这些许可。
