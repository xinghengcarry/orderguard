# 永生 · 序衡（OrderGuard）0.3.22

0.3.22（2026-11-29，公测1.3已安装）新增独立 `public13` 档案，保留测试3与modern；补齐卡片词条动作与扩展职业序号冲突，复核菜单有效性，并在 `TalentCardState.claimable` 阻止已关闭内容经已生成卡片领取。沿用0.3.21的冻结、漂移报告及事务恢复。当前38个Mixin、104个主源码Java文件。成品340,077字节，SHA-256 `6ab1b37c4211cf3eaebadd5c074bacd8f5b6ac154bfa704921e6fbe5109d248e`；安装为 `mods/immortal-DLC管理.0.3.22.jar`。

完整构建、三核心矩阵、16组历史布局对照、237项实际Mixin变换、275项处理器检查、35职业单机世界28项检查通过。现场双端联机、真实旧世界迁移及其他DLC新组合未验收。详细范围与证据见[公测1.3兼容-0.3.22.md](公测1.3兼容-0.3.22.md)。以下旧版本的安装与计数记录按原日期阅读。

0.3.20（2026-11-19，公测1.2旧实例历史安装）在独立兼容工程内基于 0.3.19 迭代，适配救赎者 1.9.22 与雷狱/星枢合并包（`leiyu`/`stellaraxis`）：移除指向旧 `RedeemerPools.isIllegal` 的失效 `RedeemerReplacementMixin`（Mixin 数 38→37，Java 文件 101→100），改由核心读取 `Talent.all()` 时按 DCR 天赋开关预过滤；兼容扫描按 `leiyu` 识别 `com.immortaladdon.thunderwalker` 包并同时兼容旧 `thunderwalker` modid。产物 `build/libs/immortal-序衡.0.3.20.jar`（313,750 B，SHA-256 `b45666c1fa0bbecb25a90bdbe1c2fa5aa8d1dda5e4815315b237aa4f70b73da7`）已部署为 `mods/immortal-DLC管理.0.3.20.jar`。详见 [兼容新版救赎与合并雷狱-0.3.20.md](兼容新版救赎与合并雷狱-0.3.20.md)。

0.3.19（2026-11-17）新增多核心基线：支持公测1.2-测试3、公测V1.2j和武器内测3。
从 Forge 实际加载的 immortal 文件读取四个原始类的 SHA-256；测试3使用旧名单，1.2j/武器内测3使用现代名单。
修复现代核心已移除的十条团队天赋被误报为缺失、导致服务器拒绝登录的问题；真正缺项仍然拒绝重排。
报告新增 `coreProfile`、`coreSource`、`coreClassSha256` 和失败时的 `coreProfileError`。
三份实际核心通过离线归一、主机对齐及失败回滚；测试3与0.3.18的16组布局/指纹相同。
尚未做实机双端或真实存档升级测试；未覆盖测试2、1.2h等更早核心。详细范围、既有DLC告警见 [多版本兼容-0.3.19.md](多版本兼容-0.3.19.md)。
（历史说明：0.3.19 当时仅留档未部署，当时的公测1.2实例由本工程升级安装至 **0.3.20**。）

0.3.18（2026-11-15）修复 0.3.17 复核发现的两项回归：写入前复核快照，变化时最多进行三轮预检与规划，
避免覆盖延迟新增、移除或替换的元素；audit 校验活动表结构，不再因未执行的排序目标阻断其他表。
本地归一和主机对齐均检查对象引用、内容、索引、ordinal、EnumSet 和 switch 缓存；主机失败只恢复实际尝试写入的表。
无重试成功写表的快照读取为每表 4 次（其中含缓存 3 次），纯审计为 1 次；旧版每表 2 次的指标已撤回。
已部署到当前实例 `mods/immortal-DLC管理.0.3.18.jar`。详情见 [回归修复与部署-0.3.18.md](../../文档/序衡DLC/回归修复与部署-0.3.18.md)。

0.3.17（2026-11-15）拆分运行服务：`OrderGuard` 集中维护同步锁、冻结布局和报告；
`Normalization` 负责本地归一，`HostAlignment` 负责主机对齐与失败恢复，`TableOperations` 统一写回校验。
排序规则由同一轮快照生成不可变 `LayoutOrdering.Rules`，不再向活动配置写入展开后的临时 pins。
预览与内容页复用快照，查询诊断返回独立副本；表适配器在预检阶段验证结构约束，阻止职业 `NONE` 离开 0 号位。
详见 [架构优化与回归-0.3.17.md](架构优化与回归-0.3.17.md)。

0.3.16（2026-11-15）修复架构核验的 7 项运行逻辑缺陷及自检工具问题：核心缺项全表预检拦截、
索引空洞漂移检测、安全解析表模式与 watchdog 间隔、预览/应用统一排序、DCR 原状态回滚、序号冲突精确匹配。
另补未解析切片的保守比较。菜单分组顺序优先于组内语义排序；未设置菜单顺序时保持既有全局语义规则。
构建、测试范围和明确跳过的可选集成见 [修复与回归-0.3.16.md](修复与回归-0.3.16.md)。

0.3.15（2026-11-13）修 P0 四项：停用 DLC 内容后 `onDamagePre` 不再返回 false（旧行为会把整次攻击取消，
表现为"打了没伤害"）；`semanticTalentOrder` 补进 `toJson`（此前任何一次保存都会把它抹掉）；
`/orderguard reorder` 失败时不再报"完成"；整职业启用改为「失败按反序翻回去」，不再留半开状态。
详见 [P0修复-0.3.15.md](P0修复-0.3.15.md)。

0.3.14（2026-11-13）修 P1 四项检测/清理缺陷：序号冲突的「已修复」改逐条按序号判断（不再被同表其他冲突连坐）；
兼容检测的 `@Slice` 改为内容指纹参与同源比较（同切片同调用点的两个 Redirect 不再被降级漏报）；
`@Inject` 适配校验补上「handler 必须返回 void」；客机在 `TitleScreen` / `DisconnectedScreen` 初始化时
清掉上一台主机残留（登录阶段被踢不会触发 `LoggingOut`，旧实现会把上一台的顺序带进下一次连接）。
只改检测器与客户端清理，不碰排序规则与指纹。详见 [缺陷修复-0.3.14.md](缺陷修复-0.3.14.md)。

0.3.13（2026-11-13）新增**迟到注入检测**。同一进程里，后一次归一比前一次多出元素，就说明有 DLC 在
`commonSetup` 之后才往核心枚举里塞常量 —— 而 Forge 的物品/方块注册表在 `FMLLoadCompleteEvent` 之前
就已冻结，这类「半加载」在本机看不出问题（职业能选、天赋能抽，只是少了物品），一联机就是
`Failed to synchronize registry data` 被踢，FML 还会把账算到本体头上（DLC 借用 `immortal:` 命名空间时
尤其误导，界面显示成「Immortal 1.0.0 vs 1.0.0」）。判据只看同进程两次归一的差集，**不排序、不改指纹、
不阻断进服**。分级：`profession` 晚到报 ERROR（职业是构造期标准注入点，晚到基本等于构造期提前 return）；
`talent` / `tags` 晚到只记录 INFO（DLC 里普遍懒注入，本机实测首次启动一次补 50 条天赋，属正常）。
详见 [迟到注入检测-0.3.13.md](迟到注入检测-0.3.13.md)。

0.3.12（2026-11-11）修天赋抉择界面左侧/中间「确认选择」点不动。核心 `ProfessionMenu.clickMenuButton` 用
`action < Profession.values().length` 判定「选职业」，而天赋卡的确认按钮就是 `20 + slot`；DLC 把职业枚举补到 22 个之后，
20、21 被职业分支吞掉且静默返回 false。新增 `ProfessionCardActionMixin`（priority 2000）在 HEAD 按 `card() && 20..24`
截走，交回核心 `ProfessionService.confirm`，其余 action 原样放行。**该 mixin 依赖 `Profession.values().length > 20`
才成为必要**，核心若把天赋卡按钮挪到 200+ 区间即可整体删除。详见 [天赋卡按钮与职业枚举冲突-0.3.12.md](天赋卡按钮与职业枚举冲突-0.3.12.md)。

0.3.8（2026-11-09）将兼容检查收紧到 DLC 之间。非 DLC（含光影、性能模组及其嵌套库）不进入完整扫描，其文件读取失败不产生兼容告警。条件 Inject、可串联修改器、未知插件／切片等无法确认的重叠不再出现在弹窗、检测列表、命令、日志提示和提示统计中；明确的覆盖、重定向抢占、无条件取消和内容表冲突仍会提示。报告保留诊断证据供开发排查，诊断项不代表冲突。

0.3.7（2026-11-09）扩展兼容检测：扫描所有加载的模组文件，通过依赖和核心字节码引用识别 DLC；检查跨 DLC／其他模组的注入交叉。新增取消式 Inject、参数／局部变量／常量修改，以及 MixinExtras 注入的检查；解析 refmap，区分重载、调用序号、切片和参数位置。无条件 HEAD 取消、Overwrite、相同调用点 Redirect 列为风险；条件注入和可串联修改器列为待核验，普通共享 Inject 不报冲突。配置声明／注册用于排除 JAR 内未启用的其他加载器配置。

提示默认按 DLC 组合与问题类型合并，显示涉及的 DLC、受影响的功能和处理建议；完整类名、调用点与文件名通过“查看详情”和报告查看。界面汇总采用提示组数，JSON 保留原始证据计数及所有证据。见 [兼容检测优化与核验-0.3.7.md](兼容检测优化与核验-0.3.7.md)。

> DLC 枚举排序管理器。**启动时**把核心的封闭枚举与静态表归一成与加载顺序无关的规范顺序；
> **联机时**主机把布局下发给客机，客机在进世界之前按主机顺序重排自己。
>
> - modid：`orderguard`　产物：`build/libs/immortal-序衡.0.3.19.jar`　依赖：`immortal [1.0.0,) ordering=AFTER`
>
> **0.3.5（2026-11-07）天赋扩展段语义排序**：`Talent.ALL` 扩展段的归位规则从「身份键字典序」改为
> 「团队 → 品质升序（传说→神话）→ id」，与核心原版职业排法一致。实现走 pins 机制（0.3.16 抽取到 `LayoutOrdering`），
> 不改规划器核心；**语义 pins 优先于配置文件里的历史 talent pins**（旧配置那份字典序清单会被忽略，
> 否则语义排序永远不生效——0.3.5 首版就栽在这里）。配置 `semanticTalentOrder=false` 回退字典序。
> 动机与分工：三家 DLC（星枢/雷狱/太极）在展示层只排自己的职业卡片；其余 DLC 职业的排序由序衡统一承担。
> 实机验证：`orderguard-report.json` 中黎明使者 19 条 `rc_*`、雷狱专属等全部归入语义序；`P21/T299` 无注入错误。
>
> **机制复核与修复**：见 [机制核验与修复-0.3.4.md](机制核验与修复-0.3.4.md)。启动监测初版见 [启动DLC兼容监测与核验-0.3.3.md](启动DLC兼容监测与核验-0.3.3.md)。新 DLC 内容适配范围见 [新DLC适配与核验-0.3.2.md](新DLC适配与核验-0.3.2.md)。核心同款界面初版见 [核心同款界面与内容开关-0.3.1.md](核心同款界面与内容开关-0.3.1.md)。
> 排序框架上一版核验见 [框架与排序菜单核验-0.3.0.md](框架与排序菜单核验-0.3.0.md)；原热开关缺口分析见 [DLC热开关可行性-20261106.md](DLC热开关可行性-20261106.md)。
> 客机缺少主机元素始终拒绝连接；只有本端额外元素可在非严格模式下追加到尾部。
> 静态字段先初始化再读取；DISABLED 整体重建；通过 AT 去除三个可替换字段的 final。
> 自检入口为 `python tools/run_checks.py`，支持 `--java-home D:/java21`，任何失败立即返回非零。
> - 工程：`工作区/开发/序衡DLC-开发工程`（Forge MDK 47.4.28 起手，**不使用前置框架 immortaldlc_lib**）
> - 重排既有内容，不注册职业/天赋/词条；0.3.15 仍为 38 个 Mixin（这几版只改检测、清理与回调语义，不新增注入），接入 DCR、核心获取入口、DLC 框架技能与回调、已核验玩法门禁，以及天赋卡按钮分发补位。

## DLC 管理界面（0.3.2）

主菜单／暂停菜单右上角“DLC 管理”，或游戏中 Ctrl+O、`/dlcsort`；模组列表中的序衡配置按钮也可进入。排序、预览与内容开关直接使用核心 `UiScreen`、`UiButton` 与主题，复用核心窗口、背景模糊、动画与 GUI 缩放。

0.3.3 增加“兼容监测”页。启动修复前保留职业／天赋／词条／减益表的身份重复、缺失、孤儿职业、空洞与序号冲突证据；加载完成后扫描已加载的核心扩展 JAR、同名类内容、覆盖／重定向竞争以及序衡适配接口。存在错误／风险或已修复冲突时，进入主菜单后自动提示一次；无冲突或仅有插件选举协调说明时不自动弹窗。完整报告为 `logs/orderguard-compatibility.json`，专用服务器可用 `/orderguard compat`（权限等级 2）。这份报告记录本次启动，不会把上次报告作为本次结果。

`compatibilityMonitor` 与 `showCompatibilityPopup` 默认 true，旧配置自动采用默认值；分别控制监测与自动提示。总开关 enabled=false 同时停用监测。0.3.4 将未知插件／切片范围的重叠列为“待核验”，单独统计并在启动后提示；它不代表已确认冲突。已核验且选举身份不同的内置兼容副本仍只显示协调说明。监测不会执行第三方插件来探测，也不证明所有游戏行为兼容。若致命错误使 Forge 无法完成启动，无法显示游戏内提示，仍须查看崩溃日志。已打开的检测页会跟随最新结果刷新，“打开报告”导出当前完成的结果，未完成或已关闭的结果不能覆盖报告。

“内容开关”页列出所有已加载的扩展职业；核心职业选择界面也新增“DLC开关”入口。主机／权限等级 2 的管理员可切换整职业、天赋、事件、武器／装备，普通玩家只读。内容开关由服务器验证并写入现有 DCR 世界数据，立即改变当前世界的选择、获取与已接入的新触发；保留已取得内容与持续效果。

已接入太极、星枢、雷狱行者、黎明使者，以及发明家、决斗者、救赎者、临界行者、高级工程师、机械先驱。三个无独立武器池的职业（决斗者、救赎者、临界行者）显示“无独立武器”；其技能由事件开关管理。发明家装备箱、机械装备／改件归入武器／装备。其他 DLC 的事件／武器仍显示“未接入”。需要整合包中存在可用的 DCR leader；`enabled=false` 时此功能停用。完整范围见 0.3.2 报告。

职业表会从本次运行已有的 `Talent.theme()` 引用补回被并行注入挤出的职业，避免有天赋却没有职业菜单。不会读取历史报告来注册职业，也不会重新安装已删除的“剑斗士”；当前 `jdz.jar` 是另一职业“决斗者（DUELIST）”。

## 职业／天赋实际排序

上下移动 DLC 职业分组，其扩展天赋一起移动。分组以实际 `Talent.theme()` 关联；附属于本体职业或没有主题的扩展天赋放入“其他扩展天赋”。本体职业／天赋段固定；同组天赋默认按团队、品质、身份键排序，`semanticTalentOrder=false` 时按身份键排序。

“预览”显示当前与计划的数字序号。保存只写 `config/orderguard.json` 的 `dlcOrder`，下次加载世界前才应用。远程联机仍采用主机布局；客户端菜单保存本地偏好。职业、天赋表需为 canonical，且 enabled/reorder 为 true。恢复默认并保存，会清空 dlcOrder 和这两张表的 pins，恢复无菜单偏好的规则：职业按身份键，天赋默认按全局语义序；关闭语义序时按身份键。

专用服务端可用 `/orderguard order` 查看身份，`/orderguard order set <ID...>` 保存顺序，`/orderguard order reset` 恢复默认（权限等级 2）。这些命令也不在线改序。

实际改序会影响旧存档中以数字记录的 DLC 职业／天赋；本版本没有存档迁移。此前 0.3.2 工作区升级按最新 0.3.1 退出报告保存 profession/talent pins，清空 dlcOrder，保留原有 20 个职业与 299 个天赋的数字位置；恢复的决斗者追加在末尾。0.3.4 安装保留当前配置与排序偏好。用户之后主动保存分组排序或恢复默认，仍会改变扩展序号。安装时双端更新到 0.3.4 并完整重启。

## 主要功能对应的实现

| 需求 | 实现 | 位置 |
|---|---|---|
| **核心同款界面与内容开关** | 复用核心 UI，服务端校验目标状态，使用 DCR 世界数据；覆盖十个职业的已核验内容门禁 | 0.3.2 核验报告 |
| **启动 DLC 兼容监测** | 修复前取证、加载后静态扫描、报告与一次提示；核验已知选举插件避免误报 | 0.3.3 核验报告 |
| **DLC 排序菜单** | 保存扩展职业分组顺序，所属扩展天赋随组移动，提供当前／计划序号预览；下次加载前应用 | 本文开头、0.3.0 核验报告 |
| **1. 启动游戏时对 DLC 进行枚举排序，防止枚举冲突** | 构造完成后三次归一（commonSetup / loadComplete / serverAboutToStart），把 `Profession` / `Talent.ALL` / `TAGS` 排成「基线段钉死 + 扩展段按身份键」；同步改写 `ordinal`、`$VALUES`、`$SwitchMap`、`EnumSet` | §2、§4.1、§5 |
| **2. 联机时客机进主机时对齐排序** | 主机在**登录阶段**下发完整布局；客机收到后立刻按主机顺序重排（早于任何世界数据），共同元素逐位一致，本地独有元素排到表尾 | §2.4、§4.2、§6 |

---

## 1. 问题：一个数字，两套含义

核心 `Profession` 是**封闭枚举**，DLC 用 Unsafe 往 `$VALUES` 表尾塞常量：

```java
// 每个 DLC 在构造期做一次
professionArray[n] = newConstant;   // n = 当前表长（或第一个 null 空洞）
```

「谁是 n」取决于 **mod 发现顺序 → 文件系统枚举 → 并行加载线程调度**。这三者都不是稳定量，
于是同一份整合包在不同机器上得到不同序号。而序号是要发出去、存下去的：

| 使用点 | 代码 | 后果 |
|---|---|---|
| 职业网络包 | 写 `Profession` = `ordinal`；`Profession.byId(int)` 反解 | A 端的「泰拉旅人」到了 B 端变成「星枢」 |
| 玩家存档 | `ProfessionSavedData` 的 `Profession` 字段 | 重进世界职业错位 |
| switch 分支 | `switch (Profession)` + `$SwitchMap$...$Profession` | `ArrayIndexOutOfBoundsException`，或静默跑错分支 |
| 天赋卡候选 | `offers[] = Talent.index()`，`Talent.byIndex(int)` 反解 | 抽到的天赋与显示的不是同一条 |
| 词条筛选 | `TalentRoller.TAGS.get(action - 30)` | 点「暴击」筛出「生存」 |

**实测证据**（本工作区 `logs/latest.log`，2026-11-06 16:56）：

```
[雷狱行者] 已注入异常状态 THUNDER ordinal=19      ← 单独注入 debuff，序号 19
[ImmortalDLC] 注入职业常量 TERRA_TRAVELER -> 可用编号 12   ← 复用空洞，12
[太极] 已注入职业 TAIJI ordinal=11
[雷狱行者] 已注册职业常量 THUNDER_WALKER ordinal=13
[星枢] 已注册职业常量 STELLAR_AXIS ordinal=14
```

同一次启动里，同一个「雷狱」先拿 19 又落 13 —— 序号完全由「谁先跑、谁占了哪个空洞」决定。

---

## 2. 排序依据

### 2.1 身份键（stable key）

排序**只认身份，不认位置**：

| 表 | 身份键 | 示例 |
|---|---|---|
| `profession` | 枚举常量名 `name()` | `NONE` / `SOLDIER` / `TAIJI` / `TERRA_TRAVELER` |
| `talent` | `Talent.id()` | `war` / `taiji_gangrou` / `terra_blade` |
| `tags` | 词条字符串本身 | `伤害` / `暴击` / `资源` |
| `debuff` | `DebuffType.name()` | `BURNING` / `THUNDER`（只审计） |

冲突兜底（同键两条）用**内容串**而不是位置：`Profession` 用 `title|icon|color`，
`Talent` 用 record 的 `toString()`（含全部字段）。即便真出现同名，两端也能算出同一个次序。

### 2.2 两段式布局（启动时）

```
┌──────────── 基线段 CORE ────────────┬──────── 扩展段 EXT ────────┐
│ 核心自带常量，按内置名单顺序钉死     │ 其余元素，按身份键排序      │
│ 数量由已识别的核心档案决定           │ 已识别核心之外的 DLC 注入   │
└─────────────────────────────────────┴────────────────────────────┘
```

- 测试3基线为11职业/152天赋/13词条；1.2j与武器内测3为12职业/155天赋/14词条。
- **基线段顺序不允许变**：玩家存档里存的是 `ordinal`，一旦把 `SOLDIER` 从1挪到5，
  老存档的「军人」就变成别人。固定核心序号保护核心职业身份；跨核心升级和DLC扩展段的旧存档仍需另行验证。
- **扩展段排序**（三段比较，全序、无随机、无区域设置依赖）：
  1. `pins` 名次（未列出 = `Integer.MAX_VALUE`，排在已列出项之后）
  2. `key.toLowerCase(Locale.ROOT)` 逐字符比较
  3. `key` 原样逐字符比较（打破大小写并列）

  第 3 段不是多余的：只比小写时 `AB` 与 `ab` 相等，顺序会退回「输入顺序」，也就是又变回加载顺序。

### 2.3 为什么不用 ID 数字 / 加载顺序

- 加载顺序：不可复现（见 §1），本末倒置；
- 自增 ID / 注册编号：同样由加载顺序决定；
- `hashCode()`：会撞，且与「人眼可读的顺序」无关，排障时看不懂；
- 按 `title`（中文显示名）：翻译或文案改一个错别字就换顺序。

**结论**：`namespace:id` 形式的字符串 + 字典序，是唯一同时满足「稳定、可复现、可读、可校验」的依据。
建议 DLC 常量带前缀（`TAIJI_*` / `TERRA_*` / `THUNDER_*`），同族常量在扩展段自然聚在一起。

### 2.4 跟随主机（联机时）

规则优先级切换：**只要收到主机布局，就不再用本地规则算，改成照抄主机**。

```
主机下发：[CORE_A, ZULU, ALPHA]         （主机只有这 3 个）
客机本地：CORE_A, MIKE, ALPHA, ZULU     （客机多装了 MIKE）
排完结果：CORE_A, ZULU, ALPHA | MIKE
          └── 共同元素逐位等于主机 ──┘ └ 本地独有，追加表尾
```

- **共同元素逐位与主机一致** → 主机发来的每个序号，客机都解析成同一个职业/天赋；
- **本地独有元素排到表尾**，只占主机用不到的尾部区间（主机不会发越界序号，客机 `byId` 越界返回 `NONE`）；
- **客机缺少的元素**（主机装了、客机没装）在写入前拒绝连接，并在日志／报告里列出缺失身份；不能压缩缺失位置，否则后续序号全部错位。

本端额外元素可在非严格模式下追加尾部；缺少主机元素始终拒绝。Forge 物品／实体注册表还须满足自身的握手要求，序衡只负责受管表的布局。

---

## 3. 配置

文件：`config/orderguard.json`（首次启动自动生成）

```json
{
  "_doc": "序衡：DLC 枚举排序管理。mode=canonical 重排 / audit 只报告 / off 跳过。",
  "enabled": true,
  "reorder": true,
  "lockCoreSegment": true,
  "sendLayoutOnLogin": true,
  "adoptHostLayout": true,
  "strictFullMatch": false,
  "dlcOrder": [],
  "requireClientOnDedicatedServer": true,
  "writeReport": true,
  "watchdogTicks": 600,
  "scanDlcSwitchMaps": true,
  "tables": {
    "profession": "canonical",
    "talent": "canonical",
    "tags": "canonical",
    "debuff": "audit"
  },
  "pins": {
    "profession": [],
    "talent": [],
    "tags": [],
    "debuff": []
  }
}
```

| 字段 | 默认 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关。`false` 时完全不碰任何表（仍写报告） |
| `reorder` | `true` | `false` = 所有表降级为只审计 |
| `lockCoreSegment` | `true` | 基线段是否钉死。**改 `false` 会移动核心常量序号、破坏老存档兼容** |
| `sendLayoutOnLogin` | `true` | **主机**：登录阶段是否下发布局（功能 2 的主机侧开关） |
| `adoptHostLayout` | `true` | **客机**：是否按主机布局重排自己（功能 2 的客机侧开关） |
| `strictFullMatch` | `false` | **客机**：是否同时拒绝本端额外元素；缺失主机元素始终拒绝 |
| `dlcOrder` | `[]` | 菜单保存的扩展职业分组顺序；启动前展开为 profession/talent pins，空列表使用原有 pins |
| `requireClientOnDedicatedServer` | `true` | 专用服务端是否要求客户端也装本模组（未装则踢出并给原因） |
| `writeReport` | `true` | 是否写 `logs/orderguard-report.json` |
| `compatibilityMonitor` | `true` | 启动兼容监测；启用时单独写兼容报告，不受 writeReport 控制 |
| `showCompatibilityPopup` | `true` | 有错误／风险或已修复冲突时，启动完成后自动提示一次；手动入口保留 |
| `watchdogTicks` | `600` | 看门狗间隔（tick），`0` = 关闭 |
| `scanDlcSwitchMaps` | `true` | 是否扫描 DLC jar 自己的 `$SwitchMap` |
| `tables.<表>.mode` | 见上 | `canonical` 重排 / `audit` 只记录 / `off` 跳过 |
| `pins.<表>` | `[]` | 扩展段强制先后；指向基线段或不存在元素的会被忽略并记原因 |

配置读失败（JSON 语法错、类型错）→ 原文件改名 `orderguard.json.bad`、用默认值继续启动。

---

## 4. 执行时机与启动流程

### 4.1 单机 / 启动

```
① mod 构造（modloading-worker，各 mod 并行）
   读配置 → 登记事件监听 → 什么都不改
        │   （此时 DLC 常量可能只注入了一半，任何排序都是错的）
        ▼
② FMLCommonSetupEvent → enqueueWork
   Pass A 归一：所有 mod 构造器都已跑完（DLC 常量齐了），这是最早可靠时点
   注册布局同步通道（协议常量 og1）
        ▼
③ FMLLoadCompleteEvent
   Pass B 归一：兜住「在 commonSetup 里才注入」的 DLC；幂等
   与 Pass A 的元素集合比对：profession 变多 → ERROR（迟到注入，多半漏了物品注册）
                              talent/tags 变多 → INFO（懒注入常态）
   有表 FAILED → ERROR + degraded
        ▼
④ ServerAboutToStartEvent
   Pass C 归一 + 落盘报告：进世界前最后一道闸
        ▼
⑤ PlayerLoggedInEvent（主机侧）
   degraded → 踢出；对端未装本模组 → 按配置踢出/提示
        ▼
⑥ ServerTickEvent（每 watchdogTicks）
   只比对指纹，不改表；发现运行期被改动 → WARN + 报告
```

三个归一时机都**幂等**（已规范的表再跑 `moved = 0`）。

### 4.2 联机进服（功能 2）

```
客机                                     主机
 │  ① 登录握手：mod 通道版本 = og1（只校验协议格式）
 │ ───────────────────────────────────▶ │
 │                                      │  ② GatherLoginPayloadsEvent
 │  ③ ◀── 登录载荷：每张表的完整身份序列 + 指纹 + 标签
 │
 │  ④ LoginPayloadEvent → enqueueWork 在客户端游戏线程预检并重排
 │     共同元素逐位跟主机，本地独有排表尾
 │     （此刻还没进世界，不会收到任何错位序号）
 │
 │  ⑤ 进入世界            ───────────▶ │  ⑥ PlayerLoggedInEvent：确认对端装了序衡
 │  ⑦ 聊天栏提示对齐结果（完全一致 / 缺 N 条 / 多 N 条）
```

为什么用**登录载荷**而不是普通 PLAY 包：
登录载荷在「加入世界」之前送达，重排发生在任何世界数据之前，不需要事后纠错；
PLAY 包发出去时客户端可能已经按旧序号处理过一轮同步了。

为什么通道版本从「指纹」改成常量：0.1.0 把指纹当协议版本，双端不一致会在握手阶段被直接拒连 ——
那样客机根本没机会按主机排序。现在握手只管格式，布局交给登录载荷。

> **被挤出 `$VALUES` 的常量（0.2.4 实机抓到的第二个注入冲突形态）**：DLC 在并行加载线程上
> 各自算「第一个空位」，两个 DLC 会看中同一个序号（实机 18:07 那次：`RADIANT` 和 `DUELIST` 都拿 11，
> `TAIJI` 和 `SWORD_GLADIATOR` 都拿 12）。后写的把先写的从 `$VALUES` 里挤出去 ——
> 常量在类里还在（`valueOf` 能拿到），但 `values()` 里没有它，**这个职业就凭空消失**。
> 18:07 那次启动最终只有 19 个职业（DUELIST 没了），18:00 / 18:25 两次是 20 个。
> 序衡 0.2.4 起每次快照都对账一遍「静态枚举常量字段 vs `$VALUES` 成员」，缺的补回并写进 notes。
> 回归用例：`ProfessionHarness.checkOrphanRestore`（挤出 ELEMENTALIST → 快照识别 → 归一补回）。

> **`needsResponse` 的坑（0.2.4 实机抓到，比接线坑更致命）**：`GatherLoginPayloadsEvent.add(buf, channel, ctx)`
> 这个 3 参数重载**默认 `needsResponse = true`**。服务端 `HandshakeHandler.tickServer()` 会把该载荷的
> 序号记进 `sentMessages`，而握手**只有在 `sentMessages` 清空后**才结束（`if (sentMessages.isEmpty() && ...) return true;`）。
> 清号的唯一入口是 `HandshakeHandler.handleIndexedMessage()`，**它只处理 `fml:handshake` 通道上的消息** ——
> 我们的回执走自己的通道，永远进不去。结果：序号 0 永远留着 → 服务端一直不发 LoginSuccess →
> 客户端停在「连接服务器」→ **30 秒后双方超时**（日志里查得到的形状：
> `Recieved login wrapper packet event for channel orderguard:layout with index 0` 之后
> **没有** `Dispatching wrapped packet reply ... index 0`，30 秒后 `ServerLoginPacketListenerImpl` 断开）。
>
> 二次伤害（这才是「存档丢失」的真身）：超时后集成服务器还在关世界、仍占着 `session.lock`，
> 玩家退回标题马上点「单人游戏」，`LevelStorageSource` 读锁失败 → 直接 `return null` → **整个存档被跳过**。
> 也就是说「存档丢了」从来不是存档坏了，先是登录卡死、再是锁没释放。
>
> 正确写法（0.2.4 起）：`add(buf, channel, ctx, **false**)`。我们下发布局不需要任何回执。
> `tools/ForgeApiCheck` 直接读 `LayoutSync.class` 的常量池断言用的是 4 参数描述符，改回 3 参数立刻红。

> **接线细节（踩过的坑）**：`GatherLoginPayloadsEvent` **不是** `NetworkEvent` 的子类，
> 而且它由「通道自己的网络总线」发出（不是 `MinecraftForge.EVENT_BUS`）。所以
> `EventNetworkChannel.addListener`（泛型边界 `T extends NetworkEvent`）收不到它；
> Forge 只为它提供了 `NetworkInstance.addGatherListener(...)`，而那个实例没有公开访问器 ——
> 只能反射取 `EventNetworkChannel.instance`（取不到再退回 `NetworkRegistry.instances`）。
> 这两条路径都有保底：挂不上就只打 ERROR，客机仍按本地规范序启动，不会崩。
> `tools/ForgeApiCheck` 专门校验这几个点，**升级 Forge 后先跑它**。

---

## 5. 重排到底改了什么（四个必须一起做的动作）

以 `Profession` 为例，少做任何一步都会留下隐性错乱：

| # | 动作 | 不做会怎样 |
|---|---|---|
| 1 | 给每个常量写新的 `Enum.ordinal` | `switch`、`EnumSet`、`compareTo` 仍按旧序；`byId` 与新表不一致 |
| 2 | 整体替换 `$VALUES`（顺手压掉 DLC 注入留下的 `null` 空洞） | 空洞让下次注入又复用错位置，问题复发 |
| 3 | 清 `Class.enumConstants` / `enumConstantDirectory` | `Enum.valueOf(String)` 仍按旧表解析 |
| 4 | 按「旧 ordinal → 新 ordinal」**置换并扩容**所有 `$SwitchMap$...$Profession` | 短表 `ArrayIndexOutOfBoundsException`；长表静默跑错分支 |

`EnumSet`（`Profession.DISABLED`）按 ordinal 存位，重排后按身份重建。

> **`EnumSet` 的坑（0.2.2 实机抓到）**：`EnumSet` 在**创建那一刻**就按当时的常量数建好了内部
> `universe` 数组。`Profession.DISABLED = EnumSet.noneOf(Profession.class)` 在类加载时执行，
> 当时只有核心 11 个职业 → `universe.length = 11`。DCR 的职业开关后来把某个 DLC 职业
> （例如序号 15）加进去，**任何对它的遍历 / toArray / size 都会**
> `Index 15 out of bounds for length 11`（0.2.1 及以前就是这么炸的）。
> 现在只读它的位掩码 `elements`（Unsafe 偏移，`RegularEnumSet` 用 `long`、`JumboEnumSet` 用 `long[]`），
> 用 `$VALUES` 按 ordinal 反查身份；0.2.5 起按身份创建新的 EnumSet，同时更新 universe、位图和成员数量，覆盖 Regular/Jumbo 两种情况。
第 4 步的数组来自两类持有者：核心的 4 个合成类（`Profession$1`、`ProfessionActive$1`、
`ProfessionActiveScreen$1`、`ProfessionClient$1`，二进制扫描 core jar 得到的全集），
以及 **DLC 自己**的 `$SwitchMap`（按「声明了 `immortal` 依赖」筛 jar 再扫，避免扫全整合包两百多个 mod）。

> 所有 `$SwitchMap` 必须在**改 ordinal 之前**读出。否则合成类若在改动之后才初始化，
> 它建出来的本来就是新表，再置换一次就全错。代码是 `snapshot(true)` → `plan` → `apply`。
>
> `ordinal` 与 `Class.enumConstants` 在 `java.base`，JDK 17 上 `setAccessible` 会抛
> `InaccessibleObjectException` —— 这两处**只能**走 `Unsafe` 偏移读写（自检抓到过这个坑，见 §9）。

---

## 6. 异常与缺失处理

| 情况 | 判定 | 处理 |
|---|---|---|
| 表读不到（核心结构变了） | `FAILED` | 不写回；ERROR + 报告；`degraded` |
| 表为空 | `SKIPPED` | 不写回，WARN |
| `$VALUES` 有 `null` 空洞 | 记录 `holes` | 压缩进新表，日志写明消除数量 |
| 同名元素出现两次 | `duplicates` | 写入前拒绝，身份键无法唯一解析；ERROR |
| 元素不在基线名单内 | `notes` 计数 | 视为扩展段，按键排序 |
| 基线里有、实际不存在 | 预检失败 | 核心段锁定时拒绝所有表写入和布局发布；不能靠删除基线项绕过 |
| 写回后顺序 ≠ 计划 | `FAILED` | ERROR 并指出第一个分叉位置（`下标 k 期望 X 实际 Y`） |
| 归一失败 | `degraded` | 不下发布局；服务端拒绝登录，避免采用失败状态 |
| DLC 在 commonSetup 后才注入职业 | `lateInjections`（strict） | ERROR + 报告；联机前核对该 DLC 的物品/方块是否注册齐全 |
| DLC 在 commonSetup 后才注入天赋/词条 | `lateInjections`（非 strict） | INFO + 报告；属常见懒注入，不告警 |
| 运行期表被改动 | 看门狗 | WARN + 报告；不自动重排 |
| 客机收到主机布局 | 登录载荷 | 就地重排；共同元素对齐，独有排表尾 |
| 客机某张表对齐失败 | `FAILED` | 写入失败时尝试恢复原始快照，标记失败并中止连接；不能报告已对齐 |
| 客机缺少主机有的元素 | `missingOnClient` | 所有表预检后、写入前拒绝连接；日志 + 报告 |
| 客机多出主机没有的元素 | `extraOnClient` | 排到表尾；日志 + 报告 + 进服提示 |
| 客机布局与主机指纹不同 | `aligned=false` | 仅允许额外元素位于尾部；缺失、重复或应用失败始终中止连接 |
| 主机未装序衡 | 无登录载荷 | 客机保持本地规范顺序（此时两端各自都是规范序，通常已经一致） |
| 客机未装序衡 | `isRemotePresent`=false | 专用服务端按 `requireClientOnDedicatedServer` 踢出（带原因）/ 提示 |
| 配置损坏 | 解析异常 | 改名 `.bad` + 默认值继续，不阻塞启动 |

### 缺口的诚实说明

`DebuffType` **只审计不重排**（默认 `mode: audit`）。它的派生数据在类初始化时就定型了：

- `MobMixin.IMMORTAL_DEBUFF_TYPES = DebuffType.values()`
- `MobMixin.IMMORTAL_DEBUFF_LEVEL_KEYS[ordinal]`（定长数组，按 ordinal 取）
- `ExtraMobNameTag.DEBUFFS` / `DEBUFF_TEXTURES`

`Mob` 类在本模组拿到控制权之前就已加载并初始化，此时改 ordinal 会让「图标/等级」对不上，
而这个 `Mask` 还走 `SynchedEntityData` 同步 —— 错位后客户端显示的是别人的 debuff。
要安全重排必须同时重建上面三张数组；当前仍只参与报告与告警，未在 0.3.0 加入重排。

---

## 7. 稳定与可复现：怎么证明

1. **指纹**：`SHA-256(每张表 "下标:身份键" 逐行)` 取前 16 位，形如 `og1[P15/T216/G13]-a1b2c3d4e5f60718`。
   两端指纹相同 = 布局逐位相同。
2. **跨启动对比**：每次启动把布局写到 `config/orderguard-last.json`，下次启动与它 diff，
   写进报告 `stableSinceLastRun` / `changedSinceLastRun`（指出第几位开始分叉）。
3. **报告**：`logs/orderguard-report.json` 含完整序号表、基线核心版本、侧别（CLIENT/SERVER）、
   加载的 DLC 清单；客机对齐后还多一段 `hostAdopt`（主机标签/指纹、缺失、多出）。
   两边各存一份，`diff` 即可定位。
4. **自检**：`tools/` 下两个不依赖游戏的验证程序（见 §9）。

---

## 8. 命令

| 命令 | 说明 |
|---|---|
| `/orderguard status` | 指纹 + 每张表状态/条数/移动数 + 迟到注入提示 |
| `/orderguard dump [table]` | 打印 `下标 → 身份键` 全表（联机排障时两边各贴一份） |
| `/orderguard verify` | 当前顺序是否仍等于冻结布局 |
| `/orderguard reorder` | 立即重新归一（会改写在线玩家的职业序号语义，**仅在无人游戏时**） |
| `/orderguard report` | 刷新 `logs/orderguard-report.json` |

均需 OP 2 级。

---

## 9. 自检（不需要启动游戏）

### 9.1 纯逻辑自检（20 项）

```bash
cd 工作区/开发/序衡DLC-开发工程
javac -encoding UTF-8 -d build/selftest \
  src/main/java/com/immortaladdon/orderguard/layout/{Entry,Snapshot,SwitchCache,Plan,LayoutPlanner,Fingerprint}.java \
  tools/ReorderSelfTest.java
java -cp build/selftest ReorderSelfTest
```

覆盖：基线段锁定、扩展段排序、**两种加载顺序得到同一结果同一指纹**、空洞、重复键、
`pins`（含指向基线段时被忽略）、**跟随主机（多装/少装/完全一致）**、switch 置换、switch 扩容、指纹格式与敏感性。

### 9.2 真机近似自检（对真实 `Profession` 枚举）

```bash
CORE="../mods/immortal-公测1.2-测试3.jar"
FORGE=".../forge-1.20.1-47.4.23-universal.jar"; SPI=".../forgespi-4.0.15-4.x.jar"
javac -encoding UTF-8 -cp "$CORE;build/classes/java/main" -d build/harness tools/ProfessionHarness.java
java -cp "$CORE;build/classes/java/main;build/harness;$FORGE;$SPI" ProfessionHarness A
java -cp "$CORE;build/classes/java/main;build/harness;$FORGE;$SPI" ProfessionHarness B
```

A/B 是两种不同的注入顺序。实测输出：

```
[A] 注入后 : ... 11=ZULU_DLC, 12=ALPHA_DLC, 13=MIKE_DLC
[B] 注入后 : ... 11=MIKE_DLC, 12=ZULU_DLC, 13=ALPHA_DLC
[A] 归一后 : ... 11=ALPHA_DLC, 12=MIKE_DLC, 13=ZULU_DLC
[B] 归一后 : ... 11=ALPHA_DLC, 12=MIKE_DLC, 13=ZULU_DLC   ← 完全一致
[A] 幂等   : 是
[switch] Profession$1 长度 14 / 需要 14  OK
[valueOf] ALPHA_DLC -> ordinal 11
```

### 9.3 Forge 接线自检（10 项）

```bash
LIB="D:/mc/.minecraft/libraries"
java -cp "build/apicheck;$LIB/net/minecraftforge/forge/1.20.1-47.4.23/forge-1.20.1-47.4.23-universal.jar;..." \
     ForgeApiCheck
```

校验序衡依赖的 10 个接线点：`EventNetworkChannel.instance`、`NetworkRegistry.instances`、
`NetworkInstance.addGatherListener`、`GatherLoginPayloadsEvent` 的继承关系与 `add(...)` 重载、
`NetworkEvent.getPayload()`、`Context#getNetworkManager()`，以及编译产物使用四参数登录载荷重载。实测 10/10 通过（Forge 47.4.23 与 47.4.28）。

**这轮自检抓到的真实 bug**：初版 `Reflect.setOrdinal` 对 `Enum.ordinal` 调了 `setAccessible`，
JDK 17 抛 `InaccessibleObjectException` 被吞，结果 `$VALUES` 顺序对了、ordinal 没写进去 ——
`byId` 正常但 `switch` 全错。现在这两处只用 Unsafe 偏移。

---

## 10. 构建与部署

```powershell
$env:JAVA_HOME = 'D:\java17'
$env:GRADLE_USER_HOME = 'D:\gradle-home'
.\gradlew.bat build --offline --no-daemon
python tools/run_checks.py
python tools/run_checks.py --java-home D:/java21
python tools/verify_release.py
python tools/record_content_verification.py
# 产物：build/libs/immortal-序衡.0.3.22.jar；当前1.3安装为 mods/immortal-DLC管理.0.3.22.jar。
```

构建脚本要点（与整合包其它 DLC 对齐）：

- 核心 jar 自动从 `../../../mods/immortal-*.jar` 挑名字含 `1.2` 的那个，`compileOnly`，不打包；
- `filteringCharset = 'UTF-8'`：Gradle 默认按平台编码（本机 GBK）读 `mods.toml` 模板，不设必乱码；
- `gradle.properties` **只放 ASCII**：Java `Properties` 按 ISO-8859-1 读，中文会乱码；
  中文显示名与简介直接写在 `mods.toml`（该文件本身 UTF-8）。

---

## 11. 验收清单

- [x] 双端 `mods.toml` 声明 `immortal ordering=AFTER`；核心 1.2 协议不变（职业 11 / 主 63）
- [x] 产物含 `META-INF/mods.toml`（中文正常）、`data/orderguard/baseline.json`、已启用的 8 个 Mixin
- [x] 0.3.1：每个 JDK 196 项显式断言、15 个已安装 JAR 注入签名、3 个旧探索 Mixin 优先级及 3 个枚举注入场景通过
- [x] 22 项纯逻辑自检全过；A/B 两种注入顺序归一结果一致
- [x] EnumSet 回归用例：`DISABLED` 含超 `universe` 长度的成员时，旧写法 `AIOOBE`、新写法正确识别
- [x] 10 项 Forge 接线自检全过（含「必须用 4 参数 add」的字节码断言）
- [x] 历史 0.2.3 日志：单人世界能正常进入；不视为 0.3.1 实机验收
- [ ] 实机：联机双端（主机/客机各一台机器）布局一致、都进得去
- [x] 真实 `Profession` 枚举：ordinal 写入成功、`byId`/`valueOf` 一致、4 张 switch 表扩容、二次归一幂等
- [ ] **实机①**：启动日志出现 `[序衡] commonSetup 阶段归一完成：og1[P../T../G../]-...`
- [ ] **实机②**：`logs/orderguard-report.json` 生成，连续两次启动 `stableSinceLastRun: true`
- [ ] **实机③（功能 2）**：客机进服，日志出现 `[序衡] 已按主机布局对齐：本端 X ← 主机 Y`，
      若两端 DLC 相同则 `本端 X == 主机 Y`；进服后聊天栏出现对齐提示
- [ ] **实机④（功能 2 反例）**：给客机停用某个 DLC 再进服，日志出现
      `主机有、本端没有的元素 N 条`，其余元素序号仍与主机一致
- [ ] **实机⑤**：`/orderguard dump profession` 两端输出逐行相同（DLC 相同时）

> 未做的验证：**没有实机启动**（需要整套整合包 + 4 个 DLC 同装）。
> 逻辑层（排序规则、跟随主机）与枚举层（ordinal/$VALUES/$SwitchMap）已验证，
> 剩下的是 Forge 生命周期与登录载荷接线的实机确认。

---

## 12. 兼容性：与已有 DLC 的关系

- **前置框架 `immortaldlc_lib`**（`ProfessionInjector` / `IdlProfessionKeys`）：它存的是
  `Profession` **枚举引用**而非 ordinal，登录时按 `namespace:id` 身份键自愈，重排对它透明。
  但它 `pickOrdinal` 会**复用 `$VALUES` 里的 null 空洞**，这是序号漂移的一部分 —— 序衡会把这些空洞压掉。
- **各 DLC 的 DCR（`DcrBus`）**：它做「写回前合并外部新增条目」。序衡在它之后（`loadComplete`）统一排序，
  两者不冲突；DCR 的合并警告会变少，因为表里不再有空洞。
- **核心升级**：`data/orderguard/core-profiles.json` 按四个原始类指纹选择完整基线；`baseline.json` 保留测试3，`profiles/modern.json` 对应1.2j/武器内测3。未知指纹拒绝排序，需核验后新增档案；不会从运行时缺项猜测版本。
  （不崩，但核心段序号会变）。抽取方式：`Profession` 常量、`Talent.add("id"`、`TalentRoller.TAGS`、`DebuffType`。

## 13. 版本历史

| 版本 | 日期 | 内容 |
|---|---|---|
| 0.3.11 | 2026-11-09 | 对接机械工程更新后的节点事件；修复先锋重编译的旧注入方法，补齐独立耗蓝回调与电流驱动团队／等级查询门禁。详见《机械工程事件适配-0.3.11.md》。 |
| 0.3.10 | 2026-11-09 | 接入疫使、凡人修仙的事件／天赋开关；补齐疫使物品掉落、初始发放、工具箱、卡牌消费与程序施放门禁，以及凡人修仙团队天赋和击杀成长；保留属性刷新和结算清理。当前 13 个 DLC 核验，详见《疫使与凡人修仙适配-0.3.10.md》。 |
| 0.3.9 | 2026-11-09 | 衡序自身兼容核验：天赋池无变化时不取消其他 DLC 回调；武器、装备、探索改为过滤现有池，保留 DCR 注入和核心抽取；空池保护限定为明确禁用产生的空池；未知 DCR 类别放行。实际 Mixin 0.8.5 变换核验 41 个目标类，详见《衡序与DLC交互核验-0.3.9.md》。 |
| 0.3.5 | 2026-11-07 | **天赋扩展段语义排序**：`Talent.ALL` 扩展段从 id 字典序改为「团队→品质升序（传说→神话）→id」（`OrderGuard.talentPins` 走 pins 机制，不改规划器核心）；语义 pins 优先于配置里的历史 talent pins（旧字典序清单会让语义序永不生效）。动机：字典序让所有 DLC 职业的天赋卡片在职业页"乱序"；三家 DLC 展示层只排自己，其余由序衡统一。配置 `semanticTalentOrder=false` 回退。注意：联机布局指纹随排序规则变化，双端需同为 0.3.5 |
| 0.3.1 | 2026-11-06 | 核心同款 DLC 管理界面、全部扩展职业内容开关入口、服务端权限与目标状态校验；复用 DCR 存档，统一多副本状态查询，修复已接入武器池的类别过滤与空池回退，补齐黎明等玩法门禁；保留既有内容及持续效果 |
| 0.3.0 | 2026-11-06 | DLC 职业／天赋实际排序菜单、当前→计划序号预览、暂存设置和专用服务端 order 命令；加强 ordinal 漂移与回滚内容校验，排序准备失败停止同步；热开关可行性复检 |
| 0.2.5 | 2026-11-06 | 框架核验修订：静态初始化、缺失身份预检、EnumSet 重建、JIT 字段 AT、主线程登录对齐、冻结基准保护和失败恢复；见独立核验报告 |
| 0.2.4 | 2026-11-06 | **实机修复（致命）**：登录载荷用了 `add(buf, channel, ctx)` 3 参数重载 → `needsResponse=true` → 服务端 `sentMessages` 永不清空 → 握手不结束 → 登录 30 秒超时；超时后集成服务器占着 `session.lock`，退回标题再点单人世界列表读锁失败 → 世界被跳过（被误认为「存档丢失」）。改用 4 参数 `needsResponse=false`。`ForgeApiCheck` 增加到 10 项并直接断言编译产物的方法描述符 |
| 0.2.2 | 2026-11-06 | 实机修复：`Profession.DISABLED`（EnumSet）遍历时 `Index 15 out of bounds for length 11`；改为位掩码读写（兼容 `RegularEnumSet` / `JumboEnumSet`）。另：对齐失败的表不再覆盖冻结布局；异常摘要带第一帧 |
| 0.2.0 | 2026-11-06 | 联机对齐：主机登录阶段下发布局，客机就地重排（共同元素逐位对齐、独有元素排表尾）；通道版本改为协议常量（原来用指纹会先拒连，客机没机会对齐）；新增 `sendLayoutOnLogin` / `adoptHostLayout` / `strictFullMatch`；报告增加 `hostAdopt` 段；进服聊天栏提示 |
| 0.1.0 | 2026-11-06 | 首版：启动时三段归一（Profession / Talent.ALL / TAGS），四步重排（ordinal / $VALUES / 枚举缓存 / $SwitchMap + EnumSet），指纹握手，报告与 `/orderguard` 命令 |

### 0.3.18 自检范围

先运行 `gradlew.bat build --offline --no-daemon`，再运行 `python tools/run_checks.py`。
`--framework-only` 可独立准备离线核心夹具并执行编排器/Forge API 组；
`--tests FrameworkHarness ContentHarness` 可仅重跑指定组（不代表完整套件通过）。
`--fixtures <目录>` 可提供额外 JAR 或 `.jar.disabled` 离线样本，不会安装或启用它们。
`--compare-baseline <旧版JAR>` 追加真实核心表的 16 组布局/指纹对照；测试结果写入 `build/audit-checks/layout-equivalence-*.json`。
`ArchitectureHarness` 直接注入测试表验证读写次数、失败阻断、回滚顺序和模块依赖，`DlcCatalogHarness` 验证真实核心的菜单与职业 0 号位约束。
`StabilityHarness` 覆盖快照失效后的重新规划、持续变化的重试上限、写前拦截和主机恢复范围（35 项断言）。
`BoundaryHarness` 在 5 个独立 JVM 中检查真实核心表的延迟增删、audit/off 模式和主机回滚；结果写入 `build/audit-checks/boundary/`。
本轮另直接运行最终发布 JAR，类加载日志与断言结果保存在 `compat-audit/orderguard-fixes-0.3.18-20261115/`。
未安装可选 DLC 的目标和机械框架事件集成会打印 `SKIP`；疫使/凡人适配器仍用生成身份跑行为回归，真实注册身份提取单独标记跳过。
已安装 DLC 缺少目标类、适配签名错误、编译失败及断言失败仍返回非零退出码。
