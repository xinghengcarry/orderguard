# 永生 · 序衡（OrderGuard）

永生 DLC 的内容排序、联机布局对齐与兼容检测模组。

- 当前版本：0.3.24，适配永生公测 1.3-hotfix1，保留原版 1.3 与已有旧核心支持
- Minecraft：1.20.1
- Forge 工程版本：47.4.28
- Java：17

## 0.3.24 更新

- 修复雷狱统一为 leiyu 标识后，缺失旧包名适配目标产生的两条兼容误报警。
- 仅当同一可选 `@Pseudo` 适配器同时声明新旧目标、且替代类实际存在时跳过缺失项；真正缺类、缺方法及必需目标仍会告警。
- 保留 0.3.23 的 hotfix1 核心档案及新旧雷狱支持，实际 Mixin 适配器保持不变。

验证：Java 17 完整构建、发行包检查及 18 项适配扫描回归通过，覆盖新包、旧 modid、旧包名、未安装、真实缺类、缺方法、必需目标与新旧共存。

回归入口：`tools/AdapterAliasChecks.java`，参数依次为序衡包、新雷狱包、旧雷狱包、核心包和输出目录。

## 0.3.23 更新

- 新增独立 `public13-hotfix1` 四类原始字节码指纹，修复新核心识别失败导致的布局不可用与登录拦截；原 `public13`、`test3`、`modern` 档案继续保留。
- 复用已核对同序的原生表，继续拒绝未知、不完整或不受支持的核心指纹组合。
- 同步旧／新雷狱标识识别、DCR 内容身份与兼容门禁支持。
- 默认构建与验证入口改为 hotfix1；`-PcoreJar` 可显式选择其他已支持核心。

验证：Java 17 完整构建、四核心矩阵、64 组菜单配置、9 个目标的 299 项实际 Mixin 变换及 13 项真实专服检查通过。专服检查确认冻结布局、主机布局载荷和登录门禁正常；本次未验收真实客户端接入与双端联机。

## 构建

准备永生公测 1.3-hotfix1 核心 JAR，通过 `-PcoreJar` 指定其路径。Windows 示例：

```powershell
$env:JAVA_HOME = 'D:/java17'
$env:GRADLE_USER_HOME = 'D:/gradle-home'
& .\gradlew.bat -g D:/gradle-home '-PcoreJar=D:/path/to/immortal-公测V1.3-hotfix1.jar' build
```

产物：`build/libs/immortal-序衡.0.3.24.jar`。

## 目录

- `src/main/java`：模组源码
- `src/main/resources`：资源、核心档案及 Mixin 配置
- `tools`：开发与自检代码

## 许可证

序衡原创代码与资源采用 **MIT License**，全文见 [LICENSE.txt](LICENSE.txt)。

第三方组件保留各自许可：Forge 模板的许可见 `third_party/forge/LICENSE.txt`，致谢见 `CREDITS.txt`；Gradle Wrapper 与启动脚本采用 Apache-2.0，许可见 `third_party/gradle/LICENSE.txt`。

构建依赖的永生核心、Minecraft 及其他第三方内容遵循各自许可，本项目的 MIT 许可不替代这些许可。
