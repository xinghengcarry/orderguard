# 0.4.5 减益缓存迁移专项

2026-12-06。生产入口保持 `DebuffOrdinalRepair.prepare()`；每次读取当前枚举重新计划，无 ordinal 修复需求时不扫描资源。实际写入前校验注册表、对象身份与所有迁移状态，写后验证快照及 Class 枚举缓存，失败回滚本次尝试。

当前实现支持静态持有者中的 EnumMap、Regular/Jumbo EnumSet，以及 Debuff switch 数组。非空集合必须由原 universe 与唯一旧 ordinal 共同证明成员身份；重号非空槽不会猜测。switch 若能从实际 `<clinit>` 的常量名称和赋值顺序完整重建当前数组，则可恢复覆盖后的碰撞槽；不支持的写法退回唯一旧 ordinal 迁移，仍有歧义则具体拒绝。

Forge 资源从已挂载 NIO 根读取，包括多层内嵌 jij；不关闭 Forge 的文件系统。扫描读取类字段、`Class.forName(..., false, ...)` 和 `Reflect.peekStatic` 不执行持有者初始化；未初始化的 Mob 缓存交给它自身在修复后的正常初始化生成。模块元信息、包元信息和非活动多版本目录不作为缓存候选。

接力复核另修复了原始类型字段的漏扫：直接声明 EnumMap/EnumSet 的持有者即使没有 DebuffType 常量池标记，也进入字段候选，再以实际对象的 keyType/elementType 确认关联。测试夹具对无标记条件做字节断言，覆盖外部工厂赋值后的安全迁移及重号歧义拒绝。

损坏 class 资源先以实际持有者复核。已证明无关或无法拥有已加载状态的不存在类可跳过；已加载的相关集合仍迁移，无法解释的 switch 槽或集合身份仍拒绝。无法枚举的整个资源根没有足够证据证明无关，继续拒绝并报告来源 URI、provider 和条目位置。

## 已保存证据

- `build/debuff-cache-045/actual-integration/summary.json`：24 个通过步骤，Java 17/21，真实核心、发明家字节码、真实灾变 Mixin 和多层 Forge jij 资源；游戏生命周期为夹具。包含新增的无 DebuffType 字节标记字段场景。
- 同目录 `malformed-unrelated`、`malformed-related`、`malformed-absent`：分别 5 个通过步骤，包含编译及 Java 17/21 上原生集合可恢复、相关重号集合仍拒绝的对照。相关坏 class 不被直接放过。
- `build/debuff-cache-045/unit-summary.json`：接力收尾的定向 Java 17/21 验证。每个 JDK 的 OrdinalHarness 有 3,043 项断言与 125 组扩展序号组合；CacheHarness 有 26 项断言，覆盖集合原对象迁移、null 值身份、歧义拒绝、switch 原位别名及回滚、跨 64 位集合和强制失败回滚。

重跑定向 JVM 断言使用 `python tools/run_debuff_cache_checks.py --unit-only`。该模式生成 `unit-classes`、`unit-cache-overlay.jar` 和 `unit-summary.json`，保留已有集成结果；完整专项仍使用不带参数的入口。

这些是局部源码覆盖包验证，不是最终统一发行包或原生 Forge 启动验证。生产字段筛选修复后完整重跑了本局部专项，当前 actual-integration 与三个 malformed 摘要均绑定同一个新 `cache-overlay.jar` SHA。正式交付应引用统一构建后的固定候选和其对应验证。

## 能力边界

RegularEnumSet 对象不能原位变成 JumboEnumSet。跨 64 项时会把扫描到的所有同对象静态集合字段重绑至同一个 Jumbo，对已证实的成员身份与回滚保持一致；已有 Jumbo 保留集合对象身份。这里审计的是静态集合持有者，不遍历整个 Java 堆。实例字段、局部变量、隐藏在其他容器里的集合引用或自定义非标准 ordinal 缓存不应被声称已完整迁移。该情形仍需要持有者专用适配或更早的缓存创建时机。

本专项没有启动游戏、操作存档或修改正式 mods/config，也没有创建测试快照。
