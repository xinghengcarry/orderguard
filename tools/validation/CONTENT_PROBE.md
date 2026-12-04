# 内容架构专服探针

`ContentArchitectureProbe.java` 使用独立 mod ID `orderguard_content_validation`，只作为开发验证工具。生产 Gradle 源集不包含 `tools/validation`。本轮内容验证使用该探针；旧 `OrderGuardRuntimeProbe.java` 与 `build_runtime_probe.py` 保留其历史验证用途，不用于阶段 2 内容后端。

构建时必须显式选择最终候选 JAR：

```powershell
python tools/build_content_architecture_probe.py --api <最终候选JAR绝对路径> --output-dir build/content-runtime-probe --summary build/content-runtime-probe/summary.json
```

构建器使用 `D:/java17` 和现有 Forge 47.4.23 / MC 1.20.1 SRG 运行库，直接编译运行时名称；不运行 Gradle、不部署或启动实例。`--api` 可重复指定开发类目录做编译检查；此类输出不等于候选 JAR 的运行验收输入。源文件与 API 的 SHA-256 在编译前后核对，成功后原子替换探针 JAR，失败保留原 JAR并写 `FAIL` 摘要。

探针只允许现有 `validation-orderguard-0.3.22-dedicated`，且其 `world/level.dat` 必须已经存在。启动参数须同时设置：

```text
-Dorderguard.validation=true
-Dorderguard.validation.existingRoot=<现有专服绝对路径>
-Dorderguard.validation.candidateSha256=<最终候选SHA-256>
```

探针实际世界路径必须等于该实例的已有 `world`。构建产物声明 `displayTest="IGNORE_ALL_VERSION"`；专服单独安装探针时不要求客户端安装同一工具。测试实例占用和部署、参数复用、恢复由 `run_architecture_runtime.py` 编排；探针不会创建世界、占用额外快照、读取未缓存的 SavedData 或写入正式实例。

可用命令需要命令权限 4：

| 命令 | 实际作用 |
| --- | --- |
| `ogcontentprobe status` | 读取真实后端、布局及既有 SavedData 保存计划；停用场景验证 unavailable / DISABLED、AUDIT_ONLY 和无写入 |
| `ogcontentprobe exercise LEIYU` | 使用真实内容服务检查四类别明确目标、重复请求、权限、墨剑未接入类别、线程边界和缓存；`finally` 恢复初始状态 |
| `ogcontentprobe arm LEIYU TALENT` | 写恢复标记后改变 TALENT 位，确认真实权威与正常保存计划；等待外部正常 flush / stop / restart |
| `ogcontentprobe verify-restart` | 要求不同 JVM boot、同一世界与候选，验证目标已由正常 DCR load 恢复，并在 `finally` 恢复原始状态 |
| `ogcontentprobe restore` | 根据恢复标记，通过正常 DCR 命令恢复初始 mask；可幂等重试 |

持久化操作顺序为 `arm` → 外部 `save-all flush` → `stop` → 同世界重启 → `verify-restart` → 外部 `save-all flush`。保存计划与 dirty 检查本身只证明已纳入正常世界保存；跨进程实际重载结果由 `verify-restart` 单独记录。

实例下 `orderguard-content-probe/` 保存：

- `latest.json`：最近动作，包含 `schemaVersion`、`action`、`status`、`bootId`、`sequence`、`checkCount`、`checks`、`details`，失败增加 `error` 和 `suppressed`。
- `events.jsonl`：逐次动作证据。`startup` 在 ServerStarted 后第一个服务端 tick 执行，避免与同优先级监听器竞争。
- `marker.json`：包括原始完整状态、原 mask、目标 mask、世界、候选及 boot ID。状态为 `EXERCISING`、`APPLYING`、`ARMED` 或 `RESTORED`。探针保留恢复标记作为证据，不静默删除未恢复标记。

`exercise` 也在首次改动前写恢复标记；若 JVM 在 `finally` 前退出，运行编排必须启动同一候选恢复、flush、停止，才能宣布世界已恢复。探针仅控制已授权的验证世界内容开关，不证明每个职业的所有玩法适配均已实测。
