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
 * <p>配置在 mod 构造期读取，早于任何表归一；读失败回退为禁止重排的默认配置并把坏文件改名保留，
 * 绝不让一个手滑的逗号导致游戏起不来。</p>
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
    /** 专用服务端是否要求客户端也装本模组（否则登录时踢出）。 */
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
        try {
            if (Files.notExists(file)) {
                OrderGuardConfig created = defaults();
                created.saveChecked(file);
                OrderGuardMod.LOG.info("[序衡] 已生成默认配置：{}", file);
                return created;
            }
            byte[] original = Files.readAllBytes(file);
            String text = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(original)).toString();
            OrderGuardConfig config = parse(text);
            if (config.legacySchema && !config.readOnly) {
                try {
                    Path saved = migrationBackup(file, original, config.sourceSchema);
                    config.legacySchema = false;
                    config.saveCheckedLocked(file, original);
                    config.diagnostics.add("配置 schema 已迁移到 2；HUD 安全保护独立于 enabled/reorder，原文件保留于 " + saved.getFileName());
                } catch (IOException | RuntimeException failure) {
                    config.legacySchema = true;
                    config.reorder = false;
                    config.protectSource("配置迁移未确认完成，禁止覆盖现存文件");
                    config.diagnostics.add("配置迁移未确认完成；已停用重排，现存文件和备份保留：" + failureDetail(failure));
                }
            }
            for (String detail : config.diagnostics) OrderGuardMod.LOG.warn("[序衡] {}", detail);
            return config;
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 配置读取失败，已停用重排：{}", failure.toString());
            OrderGuardConfig fallback = defaults();
            fallback.reorder = false;
            fallback.diagnostics.add("配置不可用，已使用安全默认值并停用重排：" + failureDetail(failure));
            try {
                Path saved = backup(file);
                if (saved != null) fallback.diagnostics.add("坏配置已备份为 " + saved.getFileName());
            } catch (IOException | RuntimeException backupFailure) {
                fallback.protectSource("坏配置备份失败，禁止覆盖原文件");
                fallback.diagnostics.add("坏配置备份失败；已保留原文件并禁止配置写入：" + failureDetail(backupFailure));
                for (String detail : fallback.diagnostics) OrderGuardMod.LOG.warn("[序衡] {}", detail);
                return fallback;
            }
            try { fallback.saveChecked(file); }
            catch (IOException | RuntimeException saveFailure) {
                fallback.protectSource("安全配置写入未确认完成，禁止覆盖现存文件");
                fallback.diagnostics.add("安全配置写入未确认完成；现存文件和备份保留：" + failureDetail(saveFailure));
            }
            for (String detail : fallback.diagnostics) OrderGuardMod.LOG.warn("[序衡] {}", detail);
            return fallback;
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

    private static Path backup(Path file) throws IOException {
        if (Files.notExists(file)) return null;
        Path bad = file.resolveSibling(file.getFileName() + ".bad");
        if (Files.exists(bad)) bad = file.resolveSibling(file.getFileName() + ".bad-" + java.util.UUID.randomUUID());
        Files.move(file, bad);
        return bad;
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
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        OrderGuardConfig config = defaults();
        config.extensions = root.deepCopy();
        int schema = 0;
        if (root.has("schemaVersion")) {
            JsonElement value = root.get("schemaVersion");
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
                throw new IllegalArgumentException("schemaVersion 必须为非负整数");
            schema = value.getAsBigDecimal().intValueExact();
            if (schema < 0) throw new IllegalArgumentException("schemaVersion 不得为负数");
        }
        if (schema > SCHEMA_VERSION) {
            config.enabled = false;
            config.reorder = false;
            config.readOnly = true;
            config.readOnlyReason = "配置 schema 高于支持版本，禁止降级覆盖";
            config.diagnostics.add("配置 schema " + schema + " 高于支持版本 " + SCHEMA_VERSION + "；保持文件原样并停用序衡");
            return config;
        }
        config.sourceSchema = schema;
        config.legacySchema = schema < SCHEMA_VERSION;
        List<String> missing = new ArrayList<>();
        for (String key : List.of("enabled", "reorder", "lockCoreSegment", "semanticTalentOrder", "requireClientOnDedicatedServer",
                "writeReport", "compatibilityMonitor", "showCompatibilityPopup", "watchdogTicks", "scanDlcSwitchMaps",
                "sendLayoutOnLogin", "adoptHostLayout", "strictFullMatch", "dlcOrder", "tables", "pins"))
            if (!root.has(key)) missing.add(key);
        if (!missing.isEmpty()) config.diagnostics.add("缺失配置字段采用版本 2 默认值：" + String.join(", ", missing));
        config.enabled = bool(root, "enabled", config.enabled);
        config.reorder = bool(root, "reorder", config.reorder);
        config.lockCoreSegment = bool(root, "lockCoreSegment", config.lockCoreSegment);
        config.requireClientOnDedicatedServer = bool(root, "requireClientOnDedicatedServer",
                config.requireClientOnDedicatedServer);
        config.writeReport = bool(root, "writeReport", config.writeReport);
        config.compatibilityMonitor = bool(root, "compatibilityMonitor", config.compatibilityMonitor);
        config.showCompatibilityPopup = bool(root, "showCompatibilityPopup", config.showCompatibilityPopup);
        config.scanDlcSwitchMaps = bool(root, "scanDlcSwitchMaps", config.scanDlcSwitchMaps);
        config.sendLayoutOnLogin = bool(root, "sendLayoutOnLogin", config.sendLayoutOnLogin);
        config.adoptHostLayout = bool(root, "adoptHostLayout", config.adoptHostLayout);
        config.semanticTalentOrder = bool(root, "semanticTalentOrder", config.semanticTalentOrder);
        config.strictFullMatch = bool(root, "strictFullMatch", config.strictFullMatch);
        config.debuffDisplaySort = bool(root,"debuffDisplaySort",true);
        config.debuffDisplayOrder = displayIds(root,"debuffDisplayOrder",true);
        config.debuffGroupOrder = displayIds(root,"debuffGroupOrder",false);
        if (root.has("dlcOrder")) {
            JsonArray array = root.getAsJsonArray("dlcOrder");
            if (array.size() > 512) throw new IllegalArgumentException("DLC 排序条目过多");
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
            for (JsonElement element : array) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                    throw new IllegalArgumentException("DLC 排序身份必须为字符串");
                String id = element.getAsString();
                if (id.isBlank() || id.length() > 128 || !ids.add(id))
                    throw new IllegalArgumentException("DLC 排序身份无效或重复：" + id);
            }
            config.dlcOrder = List.copyOf(ids);
        }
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
                        ? entry.getValue().getAsString() : null;
                String normalized = normalizeMode(mode);
                config.tableModes.put(entry.getKey(), normalized);
                if (normalized.equals("audit") && (mode == null || !mode.trim().equalsIgnoreCase("audit")))
                    config.diagnostics.add("tables." + entry.getKey() + " 模式无效，安全回退为 audit");
            }
        } else if (root.has("tables")) {
            config.tableModes.replaceAll((key, mode) -> "audit");
            config.diagnostics.add("tables 格式无效，所有表改为 audit");
        }
        if (root.has("pins")) {
            if (!root.get("pins").isJsonObject()) throw new IllegalArgumentException("pins 必须为对象");
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("pins").entrySet()) {
                if (!entry.getValue().isJsonArray())
                    throw new IllegalArgumentException("pins." + entry.getKey() + " 必须为字符串数组");
                JsonArray array = entry.getValue().getAsJsonArray();
                List<String> list = new ArrayList<>(array.size());
                for (JsonElement element : array) {
                    if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
                        throw new IllegalArgumentException("pins." + entry.getKey() + "[" + list.size() + "] 必须为字符串");
                    list.add(element.getAsString());
                }
                config.pins.put(entry.getKey(), List.copyOf(list));
            }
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

    private static boolean bool(JsonObject root, String key, boolean fallback) {
        if (!root.has(key)) return fallback;
        JsonElement value = root.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException(key + " 必须为布尔值");
        return value.getAsBoolean();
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

    public static OrderGuardConfig read(Path file) {
        try {
            return Files.notExists(file) ? defaults() : parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("无法读取排序设置，请检查 " + FILE_NAME, failure);
        }
    }

    public OrderGuardConfig copy() {
        OrderGuardConfig copy = parse(GSON.toJson(toJson()));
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
        parse(serialized); // 保存后的文件也必须能被读取；超限合并偏好不得覆盖有效配置。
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
        JsonObject root = extensions.deepCopy();
        root.addProperty("schemaVersion", SCHEMA_VERSION);
        root.addProperty("_doc", "序衡：DLC 枚举排序管理。mode=canonical 重排 / audit 只报告 / off 跳过。");
        root.addProperty("_hudSafety", "HUD 容量安全与联机字典确认始终启用，独立于 enabled/reorder/adoptHostLayout；双端需要 oghud1。仅 debuffDisplaySort 控制显示排序。");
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

    private static List<String> displayIds(JsonObject root,String key,boolean effect) {
        if(!root.has(key))return List.of();
        var array=root.getAsJsonArray(key);
        if(array.size()>1024)throw new IllegalArgumentException("HUD 偏好条目过多");
        var result=new java.util.LinkedHashSet<String>();
        for(var value:array) {
            if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isString())throw new IllegalArgumentException("HUD 偏好身份必须为字符串");
            String id=value.getAsString();
            if(id.length()>256||!id.matches(effect?"[a-z0-9_.-]+:[a-z0-9_./-]+":"[a-z0-9_.-]+")||!result.add(id))
                throw new IllegalArgumentException("HUD 偏好身份无效或重复");
        }
        return List.copyOf(result);
    }

    public String modeOf(String table) {
        return normalizeMode(tableModes.getOrDefault(table, "canonical"));
    }

    public List<String> pinsOf(String table) {
        List<String> list = pins.get(table);
        return list == null ? List.of() : list;
    }
}
