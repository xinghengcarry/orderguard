package com.immortaladdon.orderguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * {@code config/orderguard.json} 的读写。
 *
 * <p>配置在 mod 构造期读取，早于任何表归一。字段错误就地恢复，文件错误优先采用同路径的
 * 上次有效配置；备份和写盘失败不改变已解析的排序行为。用户明确的 false/off 始终保留。</p>
 */
public final class OrderGuardConfig {
    public static final String FILE_NAME = "orderguard.json";
    public static final int SCHEMA_VERSION = 2;
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private JsonObject extensions = new JsonObject();
    private boolean legacySchema;
    private int sourceSchema;
    private boolean readOnly;
    private String readOnlyReason;
    private final List<String> diagnostics = new ArrayList<>();
    /** Bounded and keyed by absolute source path: never borrow preferences from another instance. */
    private static final Map<Path, OrderGuardConfig> LAST_GOOD = new LinkedHashMap<>();

    public List<String> diagnostics() { return List.copyOf(diagnostics); }
    public boolean readOnly() { return readOnly; }

    /** 职业/内容管理开关；HUD 容量保护与必需握手独立且始终启用。 */
    public boolean enabled = true;
    /** 是否真的重排；false = 全表只审计。 */
    public boolean reorder = true;
    /** 纯 HUD 显示偏好，不参与玩法字典摘要。 */
    public boolean debuffDisplaySort = true;
    public List<String> debuffDisplayOrder = List.of();
    public List<String> debuffGroupOrder = List.of();
    /** 基线段（核心自带常量）顺序是否钉死。 */
    public boolean lockCoreSegment = true;
    /** 专用服务端布局通道是否要求客户端安装；HUD 的 oghud2 确认独立启用。 */
    public boolean requireClientOnDedicatedServer = true;
    /** 是否写 logs/orderguard-report.json。 */
    public boolean writeReport = true;
    /** 启动时监测 DLC 内容表、类定义与注入竞争。 */
    public boolean compatibilityMonitor = true;
    /** 加载完成后自动提示本次启动发现的问题；手动报告入口始终保留。 */
    public boolean showCompatibilityPopup = true;
    /** 运行期看门狗间隔（tick）；0 = 关闭。 */
    public int watchdogTicks = 600;
    /** 是否扫描 DLC jar 里自己的 switch 映射表。 */
    public boolean scanDlcSwitchMaps = true;
    /** 主机：是否在登录阶段把布局下发给客机。 */
    public boolean sendLayoutOnLogin = true;
    /** 客机：是否按主机下发的布局重排自己（联机一致性靠它）。 */
    public boolean adoptHostLayout = true;
    /** 客机：是否同时拒绝本端多出的元素；缺少主机元素始终拒绝，无法保证绝对序号。 */
    public boolean strictFullMatch = false;

    /**
     * 天赋扩展段语义排序（0.3.5）：把「团队 → 品质升序（传说→神话）→ id」的顺序作为 pins
     * 提供给布局规划器，取代字典序。与三家 DLC 展示层的排序规则一致（幂等）。
     * 菜单分组顺序优先；关闭后尊重配置 pins，其余按身份键字典序。
     */
    public boolean semanticTalentOrder = true;
    /** 每张表的模式：canonical / audit / off。 */
    public final Map<String, String> tableModes = new LinkedHashMap<>();
    /** 扩展段的强制先后（按列出顺序排在最前，其余按键排序）。 */
    public final Map<String, List<String>> pins = new LinkedHashMap<>();
    /** 菜单保存的 DLC 职业身份顺序；空列表使用原有 pins/规范字典序。 */
    public List<String> dlcOrder = List.of();

    private OrderGuardConfig() {
    }

    public static OrderGuardConfig defaults() {
        OrderGuardConfig config = new OrderGuardConfig();
        config.tableModes.put("profession", "canonical");
        config.tableModes.put("talent", "canonical");
        config.tableModes.put("tags", "canonical");
        config.tableModes.put("debuff", "audit");
        config.pins.put("profession", List.of());
        config.pins.put("talent", List.of());
        config.pins.put("tags", List.of());
        config.pins.put("debuff", List.of());
        return config;
    }

    public com.immortaladdon.orderguard.sort.LayoutOrdering.Options sortOptions() {
        return new com.immortaladdon.orderguard.sort.LayoutOrdering.Options(
                enabled, reorder, semanticTalentOrder, lockCoreSegment, dlcOrder, pins);
    }

    public static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    public static OrderGuardConfig load() {
        return load(path());
    }

    /** Lifecycle migration and all cooperative saves share this process-local lock. */
    public static synchronized OrderGuardConfig load(Path file) {
        OrderGuardConfig previous = knownGood(file);
        try {
            if (Files.notExists(file)) {
                OrderGuardConfig created = previous == null ? defaults() : previous.copy();
                try { created.saveChecked(file); }
                catch (IOException | RuntimeException failure) {
                    created.diagnostics.add("默认配置尚未保存，内存配置继续生效：" + failureDetail(failure));
                }
                logDiagnostics(created);
                return created;
            }
            byte[] original = Files.readAllBytes(file);
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(original)).toString();
            OrderGuardConfig config = parse(text, previous);
            if (config.legacySchema && !config.readOnly) {
                try {
                    Path saved = migrationBackup(file, original, config.sourceSchema);
                    config.legacySchema = false;
                    config.saveCheckedLocked(file, original);
                    config.diagnostics.add("配置 schema 已迁移到 2；HUD 安全保护独立于 enabled/reorder，原文件保留于 " + saved.getFileName());
                } catch (IOException | RuntimeException failure) {
                    // A concurrent editor may have explicitly disabled a feature after the first read.
                    // Honor its readable fields before protecting the newly saved source.
                    try {
                        byte[] latest = Files.readAllBytes(file);
                        if (!java.util.Arrays.equals(original, latest))
                            config = parse(StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(latest)).toString(), config);
                    } catch (IOException | RuntimeException rereadFailure) {
                        config.diagnostics.add("迁移失败后无法复核新源文件，暂用已解析配置：" + failureDetail(rereadFailure));
                    }
                    config.legacySchema = true;
                    config.protectSource("配置迁移未确认完成，禁止覆盖现存文件");
                    config.diagnostics.add("配置迁移未确认完成；有效内存配置继续生效，现存文件和备份保留：" + failureDetail(failure));
                }
            }
            remember(file, config);
            logDiagnostics(config);
            return config;
        } catch (IOException | RuntimeException failure) {
            OrderGuardConfig fallback = recover(previous, failure);
            logDiagnostics(fallback);
            return fallback;
        }
    }

    private static void logDiagnostics(OrderGuardConfig config) {
        for (String detail : config.diagnostics) OrderGuardMod.LOG.warn("[序衡] {}", detail);
    }

    private static OrderGuardConfig recover(OrderGuardConfig previous, Exception failure) {
        OrderGuardConfig fallback = previous == null ? defaults() : previous.copy();
        fallback.protectSource("原配置无法读取，保留源文件；请修复 JSON 后再保存");
        fallback.diagnostics.add("配置不可用，原文件保持原样；" + (previous == null ? "使用默认配置" : "恢复同路径上次有效配置")
                + "，排序仍按有效开关执行：" + failureDetail(failure));
        return fallback;
    }

    private static Path sourceKey(Path file) { return file.toAbsolutePath().normalize(); }
    private static Path recoveryPath(Path file) { return file.resolveSibling(file.getFileName() + ".last-good"); }

    /** Recovery snapshots contain only a complete known schema, never an unknown future document. */
    private static OrderGuardConfig knownGood(Path file) {
        OrderGuardConfig memory = LAST_GOOD.get(sourceKey(file));
        if (memory != null) return memory.copy();
        try {
            OrderGuardConfig saved = parse(Files.readString(recoveryPath(file), StandardCharsets.UTF_8));
            if (!saved.readOnly && !saved.legacySchema && saved.diagnostics.isEmpty()) return saved;
        } catch (IOException | RuntimeException ignored) {
            // The original source is still parsed independently; an unavailable optional snapshot cannot disable it.
        }
        return null;
    }

    private static void remember(Path file, OrderGuardConfig config) {
        OrderGuardConfig snapshot = parse(GSON.toJson(config.effectiveJson()));
        LAST_GOOD.put(sourceKey(file), snapshot);
        while (LAST_GOOD.size() > 64) LAST_GOOD.remove(LAST_GOOD.keySet().iterator().next());
        try { atomicWrite(recoveryPath(file), GSON.toJson(snapshot.effectiveJson()), null); }
        catch (IOException | RuntimeException failure) {
            config.diagnostics.add("上次有效配置快照尚未保存；当前内存配置和原文件不受影响：" + failureDetail(failure));
        }
    }

    private static Path migrationBackup(Path file, byte[] bytes, int schema) throws IOException {
        Path saved = file.resolveSibling(file.getFileName() + ".schema" + schema + ".bak");
        if (Files.exists(saved) && !java.util.Arrays.equals(bytes, Files.readAllBytes(saved))) {
            String hash;
            try { hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
            catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
            saved = file.resolveSibling(file.getFileName() + ".schema" + schema + "-" + hash.substring(0, 16) + ".bak");
        }
        if (!Files.exists(saved)) Files.write(saved, bytes, java.nio.file.StandardOpenOption.CREATE_NEW);
        if (!java.util.Arrays.equals(bytes, Files.readAllBytes(saved))) throw new IOException("迁移备份冲突");
        return saved;
    }

    private static String failureDetail(Throwable failure) {
        return failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
    }

    /** Preserve a readable safe snapshot while refusing later menu or lifecycle writes to the source. */
    private void protectSource(String reason) {
        extensions = toJson();
        readOnly = true;
        readOnlyReason = reason;
    }

    private static OrderGuardConfig parse(String text) {
        return parse(text, null);
    }

    private static OrderGuardConfig parse(String text, OrderGuardConfig previous) {
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        OrderGuardConfig config = previous == null ? defaults() : previous.copy();
        config.diagnostics.clear();
        config.readOnly = false;
        config.readOnlyReason = null;
        config.extensions = root.deepCopy();
        int schema = 0;
        if (root.has("schemaVersion")) {
            try {
                JsonElement value = root.get("schemaVersion");
                if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
                    throw new IllegalArgumentException("必须为非负整数");
                schema = value.getAsBigDecimal().intValueExact();
                if (schema < 0) throw new IllegalArgumentException("不得为负数");
            } catch (RuntimeException invalid) {
                schema = SCHEMA_VERSION;
                config.readOnly = true;
                config.readOnlyReason = "schemaVersion 无效，保留文件并禁止自动迁移";
                config.diagnostics.add("schemaVersion 无效，使用可理解字段且保留原文件：" + failureDetail(invalid));
            }
        }
        if (schema > SCHEMA_VERSION) {
            config.readOnly = true;
            config.readOnlyReason = "配置 schema 高于支持版本，禁止降级覆盖";
            config.diagnostics.add("配置 schema " + schema + " 高于支持版本 " + SCHEMA_VERSION
                    + "；保留文件，已知字段采用有效值，其余沿用同路径有效配置或默认值");
        }
        config.sourceSchema = schema;
        config.legacySchema = schema < SCHEMA_VERSION;
        List<String> missing = new ArrayList<>();
        for (String key : List.of("enabled", "reorder", "lockCoreSegment", "semanticTalentOrder", "requireClientOnDedicatedServer",
                "writeReport", "compatibilityMonitor", "showCompatibilityPopup", "watchdogTicks", "scanDlcSwitchMaps",
                "sendLayoutOnLogin", "adoptHostLayout", "strictFullMatch", "dlcOrder", "tables", "pins"))
            if (!root.has(key)) missing.add(key);
        if (!missing.isEmpty()) config.diagnostics.add("缺失配置字段沿用同路径有效值或版本 2 默认值：" + String.join(", ", missing));
        config.enabled = config.bool(root, "enabled", config.enabled);
        config.reorder = config.bool(root, "reorder", config.reorder);
        config.lockCoreSegment = config.bool(root, "lockCoreSegment", config.lockCoreSegment);
        config.requireClientOnDedicatedServer = config.bool(root, "requireClientOnDedicatedServer",
                config.requireClientOnDedicatedServer);
        config.writeReport = config.bool(root, "writeReport", config.writeReport);
        config.compatibilityMonitor = config.bool(root, "compatibilityMonitor", config.compatibilityMonitor);
        config.showCompatibilityPopup = config.bool(root, "showCompatibilityPopup", config.showCompatibilityPopup);
        config.scanDlcSwitchMaps = config.bool(root, "scanDlcSwitchMaps", config.scanDlcSwitchMaps);
        config.sendLayoutOnLogin = config.bool(root, "sendLayoutOnLogin", config.sendLayoutOnLogin);
        config.adoptHostLayout = config.bool(root, "adoptHostLayout", config.adoptHostLayout);
        config.semanticTalentOrder = config.bool(root, "semanticTalentOrder", config.semanticTalentOrder);
        config.strictFullMatch = config.bool(root, "strictFullMatch", config.strictFullMatch);
        config.debuffDisplaySort = config.bool(root,"debuffDisplaySort",config.debuffDisplaySort);
        config.debuffDisplayOrder = config.ids(root, "debuffDisplayOrder", config.debuffDisplayOrder, 1024, 256,
                "[a-z0-9_.-]+:[a-z0-9_./-]+");
        config.debuffGroupOrder = config.ids(root, "debuffGroupOrder", config.debuffGroupOrder, 1024, 256, "[a-z0-9_.-]+");
        config.dlcOrder = config.ids(root, "dlcOrder", config.dlcOrder, 512, 128, null);
        if (root.has("watchdogTicks")) {
            try {
                JsonElement ticks = root.get("watchdogTicks");
                if (!ticks.isJsonPrimitive() || !ticks.getAsJsonPrimitive().isNumber())
                    throw new IllegalArgumentException("必须为整数");
                int value = ticks.getAsBigDecimal().intValueExact();
                if (value < 0) throw new IllegalArgumentException("不得为负数");
                config.watchdogTicks = value;
            } catch (RuntimeException invalid) {
                config.diagnostics.add("watchdogTicks 无效，使用默认间隔 " + config.watchdogTicks + " tick：" + failureDetail(invalid));
            }
        }
        if (root.has("tables") && root.get("tables").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("tables").entrySet()) {
                String mode = entry.getValue().isJsonPrimitive()
                        && entry.getValue().getAsJsonPrimitive().isString()
                        ? entry.getValue().getAsString().trim().toLowerCase(java.util.Locale.ROOT) : "";
                if (List.of("off", "audit", "canonical").contains(mode)) config.tableModes.put(entry.getKey(), mode);
                else config.diagnostics.add("tables." + entry.getKey() + " 模式无效，沿用有效值 " + config.modeOf(entry.getKey()));
            }
        } else if (root.has("tables")) {
            config.diagnostics.add("tables 格式无效，逐表沿用同路径有效值或默认模式");
        }
        if (root.has("pins") && root.get("pins").isJsonObject()) {
            JsonObject pinObject = root.getAsJsonObject("pins");
            for (String key : pinObject.keySet())
                config.pins.put(key, config.ids(pinObject, key, config.pinsOf(key), 4096, 256, null, "pins." + key));
        } else if (root.has("pins")) {
            config.diagnostics.add("pins 格式无效，沿用同路径有效偏好或默认值");
        }
        return config;
    }

    private static String normalizeMode(String mode) {
        String value = mode == null ? "" : mode.trim().toLowerCase(java.util.Locale.ROOT);
        return switch (value) {
            case "off", "audit", "canonical" -> value;
            default -> "audit";
        };
    }

    private boolean bool(JsonObject root, String key, boolean fallback) {
        if (!root.has(key)) return fallback;
        JsonElement value = root.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            diagnostics.add(key + " 必须为布尔值，沿用有效值 " + fallback);
            return fallback;
        }
        return value.getAsBoolean();
    }

    private List<String> ids(JsonObject root, String key, List<String> fallback, int limit, int maxLength, String pattern) {
        return ids(root, key, fallback, limit, maxLength, pattern, key);
    }

    private List<String> ids(JsonObject root, String key, List<String> fallback, int limit, int maxLength,
                             String pattern, String field) {
        if (!root.has(key)) return fallback;
        JsonElement value = root.get(key);
        if (!value.isJsonArray()) {
            diagnostics.add(field + " 必须为字符串数组，沿用有效偏好");
            return fallback;
        }
        JsonArray array = value.getAsJsonArray();
        if (array.size() > limit) {
            diagnostics.add(field + " 条目超过 " + limit + "，沿用有效偏好");
            return fallback;
        }
        var result = new java.util.LinkedHashSet<String>();
        int index = 0;
        for (JsonElement element : array) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                diagnostics.add(field + "[" + index++ + "] 必须为字符串，已跳过坏条目");
                continue;
            }
            String id = element.getAsString();
            if (id.isBlank() || id.length() > maxLength || (pattern != null && !id.matches(pattern)))
                diagnostics.add(field + "[" + index + "] 身份无效，已跳过坏条目");
            else if (!result.add(id)) diagnostics.add(field + "[" + index + "] 重复偏好已去重：" + id);
            index++;
        }
        // A nonempty array consisting entirely of corrupt items must not erase a valid preference.
        return result.isEmpty() && !array.isEmpty() ? fallback : List.copyOf(result);
    }

    public void save() {
        try {
            saveChecked(path());
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 配置写入失败：{}", failure.toString());
        }
    }

    /** 菜单读取配置不得备份或重置坏文件，也不得用运行中的旧配置覆盖已保存的偏好。 */
    public static OrderGuardConfig readOrDefault() {
        return read(path());
    }

    public static synchronized OrderGuardConfig read(Path file) {
        OrderGuardConfig previous = knownGood(file);
        try {
            OrderGuardConfig config = Files.notExists(file) ? (previous == null ? defaults() : previous.copy())
                    : parse(Files.readString(file, StandardCharsets.UTF_8), previous);
            // Menu reads are intentionally read-only at the filesystem level; cache only in memory.
            LAST_GOOD.put(sourceKey(file), parse(GSON.toJson(config.effectiveJson())));
            while (LAST_GOOD.size() > 64) LAST_GOOD.remove(LAST_GOOD.keySet().iterator().next());
            return config;
        } catch (IOException | RuntimeException failure) {
            return recover(previous, failure);
        }
    }

    public OrderGuardConfig copy() {
        OrderGuardConfig copy = parse(GSON.toJson(effectiveJson()));
        copy.extensions = extensions.deepCopy();
        copy.sourceSchema = sourceSchema;
        copy.legacySchema = legacySchema;
        copy.readOnly = readOnly;
        copy.readOnlyReason = readOnlyReason;
        copy.diagnostics.clear();
        copy.diagnostics.addAll(diagnostics);
        return copy;
    }

    public void saveChecked(Path file) throws IOException {
        synchronized (OrderGuardConfig.class) {
            saveCheckedLocked(file, null);
        }
    }

    /** Caller holds the shared I/O lock; expectedSource is only required for schema migration. */
    private void saveCheckedLocked(Path file, byte[] expectedSource) throws IOException {
        if (readOnly) throw new IOException(readOnlyReason);
        if (legacySchema) throw new IOException("旧版配置尚未完成备份迁移，请重新加载配置后再保存");
        String serialized = GSON.toJson(toJson());
        OrderGuardConfig checked = parse(serialized);
        if (!checked.diagnostics.isEmpty()) throw new IllegalArgumentException("待保存配置存在无效字段：" + checked.diagnostics);
        atomicWrite(file, serialized, expectedSource);
        remember(file, this);
    }

    private static void atomicWrite(Path file, String serialized, byte[] expectedSource) throws IOException {
        Path absolute = file.toAbsolutePath();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "orderguard-", ".tmp");
        try {
            Files.writeString(temporary, serialized, StandardCharsets.UTF_8);
            requireMigrationSource(absolute, expectedSource);
            try {
                Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                requireMigrationSource(absolute, expectedSource);
                Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Detect external edits before replacement; this read plus move is not cross-process compare-and-swap. */
    private static void requireMigrationSource(Path file, byte[] expectedSource) throws IOException {
        if (expectedSource != null && !java.util.Arrays.equals(expectedSource, Files.readAllBytes(file)))
            throw new IOException("配置源文件在迁移读取后已变化，保留新文件并停止迁移");
    }

    public JsonObject toJson() {
        if (readOnly) return extensions.deepCopy();
        return effectiveJson();
    }

    /** Serialize the usable in-memory fields even when the source document is protected. */
    private JsonObject effectiveJson() {
        JsonObject root = extensions.deepCopy();
        root.addProperty("schemaVersion", SCHEMA_VERSION);
        root.addProperty("_doc", "序衡：DLC 枚举排序管理。mode=canonical 重排 / audit 只报告 / off 跳过。");
        root.addProperty("_hudSafety", "HUD 容量安全与联机字典确认始终启用，独立于 enabled/reorder/adoptHostLayout；双端需要 oghud2，布局通道为 og2。仅 debuffDisplaySort 控制显示排序。");
        root.addProperty("debuffDisplaySort",debuffDisplaySort);
        JsonArray hudOrder=new JsonArray();debuffDisplayOrder.forEach(hudOrder::add);root.add("debuffDisplayOrder",hudOrder);
        JsonArray hudGroups=new JsonArray();debuffGroupOrder.forEach(hudGroups::add);root.add("debuffGroupOrder",hudGroups);
        root.addProperty("enabled", enabled);
        root.addProperty("reorder", reorder);
        root.addProperty("lockCoreSegment", lockCoreSegment);
        // 必须写回：菜单保存走 toJson→saveChecked，漏掉它会让用户设的 false 在下次保存后消失。
        root.addProperty("semanticTalentOrder", semanticTalentOrder);
        root.addProperty("requireClientOnDedicatedServer", requireClientOnDedicatedServer);
        root.addProperty("writeReport", writeReport);
        root.addProperty("compatibilityMonitor", compatibilityMonitor);
        root.addProperty("showCompatibilityPopup", showCompatibilityPopup);
        root.addProperty("watchdogTicks", watchdogTicks);
        root.addProperty("scanDlcSwitchMaps", scanDlcSwitchMaps);
        root.addProperty("sendLayoutOnLogin", sendLayoutOnLogin);
        root.addProperty("adoptHostLayout", adoptHostLayout);
        root.addProperty("strictFullMatch", strictFullMatch);
        JsonArray order = new JsonArray();
        dlcOrder.forEach(order::add);
        root.add("dlcOrder", order);
        JsonObject tables = new JsonObject();
        for (Map.Entry<String, String> entry : tableModes.entrySet()) {
            tables.addProperty(entry.getKey(), entry.getValue());
        }
        root.add("tables", tables);
        JsonObject pinsJson = new JsonObject();
        for (Map.Entry<String, List<String>> entry : pins.entrySet()) {
            JsonArray array = new JsonArray();
            for (String key : entry.getValue()) {
                array.add(key);
            }
            pinsJson.add(entry.getKey(), array);
        }
        root.add("pins", pinsJson);
        return root;
    }

    public String modeOf(String table) {
        return normalizeMode(tableModes.getOrDefault(table, "canonical"));
    }

    public List<String> pinsOf(String table) {
        List<String> list = pins.get(table);
        return list == null ? List.of() : list;
    }
}
