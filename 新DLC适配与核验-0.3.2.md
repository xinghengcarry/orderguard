# 序衡 0.3.2：新 DLC 适配与核验

日期：2026-11-06。目标环境为 Minecraft 1.20.1、Forge 47.x、永生公测 1.2-测试3。构建 Forge 47.4.28、Java 17，Java 21 额外回归。界面继续使用核心 UiScreen、UiButton、UiTheme。

## 适配结果

用户截图中发明家、机械先驱、救赎者显示“事件未接入／武器未接入”。本版依据当前安装 JAR 的实际注册、技能、回调与装备池实现门禁，未修改各 DLC 工程、第三方 JAR 或存档。

| 当前 JAR | modid／版本 | 职业 | 事件接入 | 武器／装备接入 |
|---|---|---|---|---|
| fmj.jar | inventor 1.2.13 | 发明家 INVENTOR | 房间、探索、tick、经验倍率与玩法识别 | 战斗／探索奖励、武器／装备箱、菜单领取 |
| jdz.jar | duelist 1.0.0 | 决斗者 DUELIST | 低血玩法、主动技能、tick、伤害与战斗事件 | 无独立武器池，菜单显示“无独立武器” |
| jsz.jar | redeemer 1.9.21 | 救赎者 REDEEMER | 玩法事件、技能、虚空事件与天赋替换 | 无独立武器池，菜单显示“无独立武器” |
| 临界行者mod.jar | mydlc 1.0.1 | 临界行者 CRITICAL_WALKER | 框架回调／技能、直接 Forge 新触发与十类天赋事件 | 无独立武器池，菜单显示“无独立武器” |
| immortal-dlc-machina.jar | immortal_dlc_machina 1.20.1-1.0.0 | 高级工程师 SENIOR_ENGINEER | 框架回调／技能、天赋识别 | immortal_dlc:machina_*、ultimate_reactor 的新获取 |
| 同上 | 同上 | 机械先驱 MECHANICAL_PIONEER | 框架回调／技能、天赋识别、抽奖池与新复活触发 | immortal_dlc:pioneer_* 的装备／改件新获取 |
| immortal-dlc-framework.jar | immortal_dlc 1.20.1-1.0.0 | 两个机械职业与临界行者使用的 API | ContentRegistry、SkillRuntime、DlcEvents.Hook | DlcItem.give 与 itemEnabled |

原太极、星枢、雷狱行者、黎明使者适配保留。所有扩展职业仍可管理整职业与有 theme 归属的天赋。未知职业不假设支持事件／武器。

**“剑斗士”与“决斗者”是两个不同职业。** 当前 mods 没有旧剑斗士；仍安装的 jdz.jar 在 metadata 中写明“Duelist - 决斗者”。此前对话将 DUELIST 称为“剑斗者”不准确，本报告已纠正。本版不会从历史记录创造职业或恢复已删除 DLC。

## 框架与获取入口修复

共配置 26 个 Mixin，保留 0.3.1 的八个。核心 ProfessionService.grantTalent 拦截禁用天赋的新获取，覆盖自选箱、替换池与 API 绕行；核心随机装备及探索护甲／武器池同时过滤。全部过滤时返回空奖励，避免再次回退禁用池。

发明家箱子过滤真实候选，菜单关闭后继续点击旧窗口会被检查；使用实际 JAR 的 SRG 方法 m_150399_，避免 remap=false 下错过点击。救赎者天赋替换池拒绝禁用天赋。

新框架的 Profession／Talent enabled 查询、职业发放、物品 enabled 查询、DlcItem.give、SkillRuntime.cast 均读取同一份 DCR 世界状态。回调按实际所属类包装，执行时读取状态，关闭／恢复无需重新注册。机械包的两个职业分别控制，不修改共享 PackState。治疗回调关闭时保留传入治疗量；onRunEnd 清理、临界复活收尾、注销与绑定物品保护继续执行。

可选第三方目标使用 @Pseudo、require=0、remap=false，不增加对 DLC 框架的硬依赖。核心目标保持严格注入要求。其他第三方版本发生 API 变化时仍需重新核验；可选注入不等于任意版本兼容。

## 缺失职业与此次升级布局

最新 0.3.1 退出报告记录 20 个职业、299 个天赋，其中存在 11 个决斗者天赋，却没有 DUELIST 职业。这符合并行 Unsafe 注入覆盖 $VALUES 的情形。旧恢复只扫描核心枚举声明字段；第三方注入的 DUELIST 没有这些字段。

本版额外从本次运行实际 Talent.ALL 的 theme() 引用查找缺失职业，按对象身份去重；不运行第三方注册器、不使用旧报告注册职业。若 DLC 已删除且没有本次天赋引用，就不会出现它。

本工作区升级配置取最新退出报告的扩展 profession／talent 序列写入 pins，清空 dlcOrder，使已有数字位置继续按 pins 保持。实际 LayoutPlanner 在打乱输入并补回 DUELIST 的情形下验证 **319 个旧位置全部保留**，DUELIST 新位置为 20，菜单会使用 profession pins 展示原职业顺序。以后主动保存分组排序或恢复默认，会采用菜单的新布局，仍可能改变扩展数字。

此保护对应所提供的最新报告与未变动的内容身份，不是存档迁移，也不能修复此前已经发生的数字错位，或保证任意新增／删除 DLC 后的旧存档兼容。tags/debuff 设置未修改，存档未修改。

备份：工作区 compat-audit/orderguard-newdlcs-0.3.2/config-before.json、layout-before.json、before-src、gradle-before.properties；反编译参考保留在同目录各 *-source 中。

## 核验结果

- 离线 Gradle 构建通过，发布包为 Java 17 字节码，78 个类，26 个 Mixin 均实际打包。
- Java 17、Java 21 各 **239 项显式检查**通过，包含原 196 项与新增 43 项。新增检查覆盖分类、共享命名空间分离、回调关闭／恢复、治疗量、清理、独立职业／天赋门禁、真实核心孤儿引用与可控后端上的实际 handler。
- 已安装 JAR 的 **92 个目标注入／重定向签名**检查通过，Shadow 字段／方法存在性通过；三份旧探索 Mixin 的优先级检查通过。
- A、B 两种职业注入顺序与 74 职业 JumboEnumSet 场景通过；Forge 47.4.23、47.4.28 接线检查通过。
- 发布包 CRC、版本、资源、Mixin 配置与 manifest、无夹带第三方类、基线 11／152／13／19 及完整 SHA-256 校验通过。
- 真实计划器核验此次配置保留 319 个旧位置，恢复职业追加末尾。

**尚未执行实际 Mixin 变换、游戏内画面／操作、世界持久化或双机联机测试。** 离线 handler 与签名测试不能代替游戏加载。已取得的物品、属性、光环、投射物和持续效果保留；本版支持已接入玩法的新触发门禁，不支持运行中卸载 JAR 或统一清除既有效果。

证据均在 build/audit-checks：newdlc-build.log、newdlc-java17.log、newdlc-java21.log、newdlc-artifact.json、newdlc-layout-upgrade.json、newdlc-verification.json。旧 menu-* 与 content-* 记录保留。复现入口：python tools/run_checks.py、python tools/verify_release.py、python tools/record_newdlc_verification.py；prepare_layout_upgrade.py 是此次升级的只暂存检查脚本，要求仍持有原配置／0.3.1 报告，安装后不要对变更后的文件重复运行。

## 产物与部署

构建产物：build/libs/immortal-序衡.0.3.2.jar，188996 字节。

SHA-256：b64c0f44df7b2f93f053f6d70277330a92d6f649cf922d146641dbb6271a0009。

本工作区已确认没有 Java／Javaw 进程后完成安装，按 modid 识别并备份用户改名的旧包，现 mods 中仅保留 immortal-模组排序事件管理.0.3.2.jar 一个序衡版本。已安装 JAR 与构建产物 SHA-256 一致，升级配置与真实计划器核验的暂存配置一致。

旧版备份位于 compat-audit/orderguard-newdlcs-0.3.2/installed-0.3.1-before-update.jar；配置、退出布局报告也已备份。未启动游戏、未改动存档或其他 DLC JAR。部署记录为 build/audit-checks/newdlc-installation.json。主机与客机均需使用同版本并重新启动。

## 游戏回归项目

1. 发明家、机械两个职业与救赎者显示已接入的事件开关，三个无武器池职业正确显示“无独立武器”；决斗者职业与天赋出现在列表，旧剑斗士不出现。
2. 逐个关闭／恢复新增职业事件，确认新技能、tick、房间、探索、伤害、抽奖与复活触发符合所属职业状态；机械两个职业互不连带停用。
3. 关闭武器／装备，检查发明家箱子、已打开的箱子菜单、战斗／探索装备奖励和机械改件发放；已有背包内容保留。
4. 关闭天赋，检查随机候选、发明家自选箱、救赎者替换、直接获取及临界天赋触发；核心治疗与必要收尾继续。
5. 主机／管理员可改、普通玩家只读，换世界／重连／重启后状态正确，双端排序一致。手动保存排序仅下一次世界加载前应用。
