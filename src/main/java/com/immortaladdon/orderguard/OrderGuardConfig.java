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
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    /** 总开关：关掉等于本模组不存在（仍会写报告）。 */
    public boolean enabled = true;
    /** 是否真的重排；false = 全表只审计。 */
    public boolean reorder = true;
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

    public static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    public static OrderGuardConfig load() {
        Path file = path();
        try {
            if (!Files.exists(file)) {
                OrderGuardConfig created = defaults();
                created.save();
                OrderGuardMod.LOG.info("[序衡] 已生成默认配置：{}", file);
                return created;
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            return parse(text);
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 配置读取失败，已停用重排并保留坏配置：{}", failure.toString());
            backup(file);
            OrderGuardConfig fallback = defaults();
            fallback.reorder = false;
            fallback.save();
            return fallback;
        }
    }

    private static void backup(Path file) {
        try {
            if (Files.exists(file)) {
                Path bad = file.resolveSibling(FILE_NAME + ".bad");
                Files.move(file, bad, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                OrderGuardMod.LOG.warn("[序衡] 坏配置已备份为 {}", bad.getFileName());
            }
        } catch (Throwable ignored) {
            // 备份失败不影响继续
        }
    }

    private static OrderGuardConfig parse(String text) {
        JsonObject root = JsonParser.parseString(text).getAsJsonObject();
        OrderGuardConfig config = defaults();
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
                OrderGuardMod.LOG.warn("[序衡] watchdogTicks 无效，使用默认间隔 {} tick", config.watchdogTicks);
            }
        }
        if (root.has("tables") && root.get("tables").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("tables").entrySet()) {
                String mode = entry.getValue().isJsonPrimitive()
                        && entry.getValue().getAsJsonPrimitive().isString()
                        ? entry.getValue().getAsString() : null;
                config.tableModes.put(entry.getKey(), normalizeMode(mode));
            }
        } else if (root.has("tables")) {
            config.tableModes.replaceAll((key, mode) -> "audit");
            OrderGuardMod.LOG.warn("[序衡] tables 格式无效，所有表改为 audit");
        }
        if (root.has("pins") && root.get("pins").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("pins").entrySet()) {
                if (!entry.getValue().isJsonArray()) {
                    continue;
                }
                JsonArray array = entry.getValue().getAsJsonArray();
                List<String> list = new ArrayList<>(array.size());
                for (JsonElement element : array) {
                    if (element.isJsonPrimitive()) {
                        list.add(element.getAsString());
                    }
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
            default -> {
                OrderGuardMod.LOG.warn("[序衡] 未知表模式 {}，安全回退为 audit", mode);
                yield "audit";
            }
        };
    }

    private static boolean bool(JsonObject root, String key, boolean fallback) {
        if (!root.has(key) || !root.get(key).isJsonPrimitive()) {
            return fallback;
        }
        try {
            return root.get(key).getAsBoolean();
        } catch (Throwable ignored) {
            return fallback;
        }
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
            return Files.exists(file) ? parse(Files.readString(file, StandardCharsets.UTF_8)) : defaults();
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("无法读取排序设置，请检查 " + FILE_NAME, failure);
        }
    }

    public OrderGuardConfig copy() {
        return parse(GSON.toJson(toJson()));
    }

    public void saveChecked(Path file) throws IOException {
        String serialized = GSON.toJson(toJson());
        parse(serialized); // 保存后的文件也必须能被读取；超限合并偏好不得覆盖有效配置。
        Path absolute = file.toAbsolutePath();
        Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "orderguard-", ".tmp");
        try {
            Files.writeString(temporary, serialized, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public JsonObject toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("_doc", "序衡：DLC 枚举排序管理。mode=canonical 重排 / audit 只报告 / off 跳过。");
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
