package com.immortaladdon.orderguard.compat;

import com.google.gson.*;
import java.io.IOException;
import java.nio.file.*;
import net.minecraftforge.fml.loading.FMLPaths;

/**
 * 将一次兼容扫描的发布结果写成可复核的 JSON 报告。
 *
 * <p>报告同时保存扫描范围、面向玩家的卡片和逐项证据；先写同目录临时文件，再原子替换目标，
 * 避免游戏退出或磁盘异常留下半份报告。</p>
 */
public final class CompatReport {
    private CompatReport() { }
    public static Path path() { return FMLPaths.GAMEDIR.get().resolve("logs/orderguard-compatibility.json"); }
    /** Retained binary facade; callers needing the actual destination use writeCurrent. */
    public static void write(Path target, CompatResult result) throws IOException {
        writeCurrent(target, result);
    }
    /** Incomplete diagnostics never replace the last complete report. */
    public static Path destination(Path target, CompatResult result) {
        if (!result.ready() || !result.enabled()) throw new IllegalStateException("兼容监测尚未完成或已关闭");
        Path absolute = target.toAbsolutePath().normalize();
        if (result.complete()) return absolute;
        String filename = absolute.getFileName().toString();
        if (filename.endsWith(".incomplete.json")) return absolute;
        String stem = filename.endsWith(".json") ? filename.substring(0, filename.length() - 5) : filename;
        return absolute.resolveSibling(stem + ".incomplete.json");
    }
    public static Path writeCurrent(Path target, CompatResult result) throws IOException {
        target = destination(target, result);
        JsonObject root = new JsonObject();
        root.addProperty("schema", 2);
        root.addProperty("monitor", "orderguard");
        root.addProperty("generatedAtUtc", result.generatedAt());
        root.addProperty("ready", result.ready());
        root.addProperty("scanStatus", result.status().name());
        root.addProperty("reportKind", result.complete() ? "complete" : "diagnostic");
        root.addProperty("complete", result.complete());
        root.addProperty("enabled", result.enabled());
        root.addProperty("summary", result.summary());
        root.addProperty("displaySummary", CompatPresentation.summary(result));
        root.addProperty("unresolved", result.unresolved());
        root.addProperty("repaired", result.repaired());
        root.addProperty("pendingReview", result.pendingReview());
        root.addProperty("scope", "Only identified Immortal DLC archives enter compatibility scanning; only DLC-to-DLC injection competition is checked. Shader/performance mods and their nested libraries are excluded. Checks include live content table integrity, divergent DLC class definitions, definite Redirect/Overwrite/unconditional-HEAD competition and DLC manager adapter signatures. Uncertain plugin/slice/selector overlaps and chainable modifiers are diagnostic evidence only: no popup, UI card, command item, log notice or notice count. Plugins are never executed. Static analysis cannot prove all gameplay compatibility or show fatal loader failures after failed startup.");
        JsonArray cards = new JsonArray();
        for (CompatPresentation.Card card : CompatPresentation.cards(result)) {
            JsonObject item = new JsonObject(); item.addProperty("status", card.label()); item.addProperty("title", card.title());
            item.addProperty("impact", card.impact()); item.addProperty("advice", card.advice());
            JsonArray sources = new JsonArray(); card.sources().forEach(sources::add); item.add("sources", sources);
            JsonArray codes = new JsonArray(); card.evidence().forEach(f -> codes.add(f.code())); item.add("evidenceCodes", codes); cards.add(item);
        }
        root.add("cards", cards);
        JsonArray mods = new JsonArray(); result.extensions().forEach(mods::add); root.add("extensions", mods);
        JsonArray findings = new JsonArray();
        for (CompatFinding finding : result.findings()) {
            JsonObject item = new JsonObject();
            item.addProperty("code", finding.code()); item.addProperty("level", finding.level().name());
            item.addProperty("title", finding.title()); item.addProperty("detail", finding.detail());
            item.addProperty("repaired", finding.repaired());
            item.addProperty("pendingReview", finding.needsReview());
            item.addProperty("notice", finding.needsNotice());
            JsonArray sources = new JsonArray(); finding.sources().forEach(sources::add); item.add("sources", sources);
            findings.add(item);
        }
        root.add("findings", findings);
        Path absolute = target.toAbsolutePath(); Files.createDirectories(absolute.getParent());
        Path temporary = Files.createTempFile(absolute.getParent(), "orderguard-compat-", ".tmp");
        try {
            Files.writeString(temporary, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n");
            try { Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
        return absolute;
    }
}
