# 永生 · 序衡（OrderGuard）

永生 DLC 的内容排序、联机布局对齐与兼容检测模组。

- 当前版本：0.3.22，适配永生公测 1.3
- Minecraft：1.20.1
- Forge 工程版本：47.4.28
- Java：17

## 构建

准备永生公测 1.3 核心 JAR，通过 `-PcoreJar` 指定其路径。Windows 示例：

```powershell
$env:JAVA_HOME = 'D:/java17'
$env:GRADLE_USER_HOME = 'D:/gradle-home'
& .\gradlew.bat -g D:/gradle-home '-PcoreJar=D:/path/to/immortal-公测V1.3.jar' build
```

产物：`build/libs/immortal-序衡.0.3.22.jar`。

## 目录

- `src/main/java`：模组源码
- `src/main/resources`：资源、核心档案及 Mixin 配置
- `tools`：开发与自检代码

许可证与第三方声明见 `LICENSE.txt`、`CREDITS.txt`。
