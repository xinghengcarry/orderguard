package com.immortaladdon.orderguard.compat;

import com.google.gson.*;
import com.immortaladdon.orderguard.*;
import com.immortaladdon.orderguard.table.*;
import java.io.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.forgespi.language.IModInfo;

/** commonSetup/loadComplete 修复前取证，loadComplete 后一次扫描与发布。 */
public final class CompatibilityMonitor {
    private static final List<TableEvidence> BEFORE = new ArrayList<>();
    private static final List<CompatFinding> CAPTURE_FAILURES = new ArrayList<>();
    private static volatile CompatResult result = CompatResult.pending();
    private static final Map<String, String> OWNERS = Map.ofEntries(
            Map.entry("com/immortaladdon/taiji/", "taiji"), Map.entry("com/immortaladdon/stellaraxis/", "stellaraxis"),
            // 雷狱合并发行 JAR 的 Forge modid 是 leiyu；Java 包仍保留 thunderwalker 以兼容已有类路径。
            Map.entry("com/immortaladdon/leiyu/", "leiyu"), Map.entry("com/immortaladdon/thunderwalker/", "leiyu"), Map.entry("com/immortaladdon/inventor/", "inventor"),
            Map.entry("com/immortaladdon/duelist/", "duelist"), Map.entry("com/immortaladdon/redeemer/", "redeemer"),
            Map.entry("com/mydlc/", "mydlc"), Map.entry("com/immortaldlc/machina/", "immortal_dlc_machina"),
            Map.entry("com/immortaladdon/plague/", "plague"), Map.entry("com/immortaldlc/fanren/", "immortal_dlc_fanren"),
            Map.entry("com/immortaldlc/api/", "immortal_dlc"), Map.entry("com/immortaldlc/core/", "immortal_dlc"),
            Map.entry("cn/blockforge/generated/radiantcultivator/", "radiant_cultivator"));
    private CompatibilityMonitor() { }
    public static CompatResult result() { return result; }
    private static boolean enabled() { return OrderGuardMod.config().enabled && OrderGuardMod.config().compatibilityMonitor; }
    public static synchronized void capture(String pass) {
        if (!enabled() || result.ready()) return;
        for (ManagedTable table : Tables.all()) {
            try { BEFORE.add(TableEvidence.inspect(table.id(), table.snapshot(false, new ArrayList<>()), table.baseline())); }
            catch (Exception | LinkageError failure) { CAPTURE_FAILURES.add(new CompatFinding("CAPTURE:" + table.id() + ":" + pass,
                    CompatFinding.Level.WARNING, "启动内容表检测未完成：" + table.id(), failure.toString(), List.of(), false)); }
        }
    }
    public static synchronized void finish() {
        if (result.ready()) return;
        if (!enabled()) { result = new CompatResult(true, false, true, Instant.now().toString(), List.of(), List.of()); return; }
        List<String> extensions = new ArrayList<>();
        List<CompatFinding> findings = new ArrayList<>(CAPTURE_FAILURES);
        boolean complete = CAPTURE_FAILURES.isEmpty();
        BytecodeAudit.Scan scan = null;
        try {
            ModList modList = Objects.requireNonNull(ModList.get(), "Forge mod list unavailable");
            List<IModInfo> mods = modList.getMods();
            Set<String> loaded = new HashSet<>(), related = new HashSet<>(Set.of("immortal"));
            mods.forEach(mod -> loaded.add(mod.getModId()));
            // 包括依赖核心的框架，以及通过该框架间接依赖核心的 DLC。
            boolean added;
            do {
                added = false;
                for (IModInfo mod : mods) if (!related.contains(mod.getModId())
                        && mod.getDependencies().stream().anyMatch(dep -> related.contains(dep.getModId()))) added |= related.add(mod.getModId());
            } while (added);
            Map<Path, List<String>> archives = new LinkedHashMap<>();
            BytecodeAudit.Archive core = null;
            Set<String> knownDlcSources = new HashSet<>();
            for (IModInfo mod : mods) {
                if (Set.of("minecraft", "forge", "orderguard").contains(mod.getModId())) continue;
                Path path = mod.getOwningFile().getFile().getFilePath();
                String source = mod.getDisplayName() + " (" + mod.getModId() + " " + mod.getVersion() + ") · " + path.getFileName();
                if (mod.getModId().equals("immortal")) { core = new BytecodeAudit.Archive(source, path); continue; }
                archives.computeIfAbsent(path, ignored -> new ArrayList<>()).add(source);
                if (related.contains(mod.getModId())) knownDlcSources.add(source);
            }
            List<BytecodeAudit.Archive> inputs = archives.entrySet().stream().map(e -> new BytecodeAudit.Archive(String.join(" / ", e.getValue()), e.getKey())).toList();
            Set<String> knownArchives = inputs.stream().map(BytecodeAudit.Archive::source)
                    .filter(s -> knownDlcSources.stream().anyMatch(s::contains)).collect(java.util.stream.Collectors.toSet());
            Set<String> activeConfigs = org.spongepowered.asm.mixin.Mixins.getConfigs().stream()
                    .map(org.spongepowered.asm.mixin.transformer.Config::getName).collect(java.util.stream.Collectors.toSet());
            scan = BytecodeAudit.scan(inputs, FMLEnvironment.dist == Dist.CLIENT, knownArchives, activeConfigs);
            extensions.addAll(scan.dlcSources);
            List<byte[]> adapters = new ArrayList<>();
            ClassLoader loader = CompatibilityMonitor.class.getClassLoader();
            try (InputStream stream = Objects.requireNonNull(loader.getResourceAsStream("orderguard.mixins.json"))) {
                JsonObject config = JsonParser.parseString(new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                for (JsonElement name : config.getAsJsonArray("mixins")) {
                    String path = config.get("package").getAsString().replace('.', '/') + "/" + name.getAsString() + ".class";
                    try (InputStream bytes = Objects.requireNonNull(loader.getResourceAsStream(path), path)) { adapters.add(bytes.readAllBytes()); }
                }
            }
            BytecodeAudit.auditAdapters(scan, adapters, Objects.requireNonNull(core, "Immortal core archive unavailable"), OWNERS, loaded);
            OrderGuardMod.LOG.info("[序衡] 兼容检测：{} 个加载文件，{} 个 DLC，{} 个注入点，{} 个适配目标签名",
                    scan.archivesScanned, scan.dlcSources.size(), scan.mixinHooks(), scan.adapterSignatures);
        } catch (Exception | LinkageError failure) {
            complete = false;
            findings.add(new CompatFinding("MONITOR_FAILED", CompatFinding.Level.WARNING, "兼容监测未完成", failure.toString(), List.of(), false));
            OrderGuardMod.LOG.warn("[序衡] 兼容监测失败", failure);
        }
        if (scan != null) { complete &= scan.complete; findings.addAll(scan.findings); }
        java.util.function.Function<String, List<String>> sources = scan == null ? key -> List.of() : scan::sources;
        // 字节码扫描失败也不能丢掉本次真实内容表的冲突证据。
        Map<String, TableEvidence> after = new HashMap<>();
        for (ManagedTable table : Tables.all()) {
            try { after.put(table.id(), TableEvidence.inspect(table.id(), table.snapshot(false, new ArrayList<>()), table.baseline())); }
            catch (Exception | LinkageError failure) {
                complete = false;
                findings.add(new CompatFinding("FINAL_CAPTURE:" + table.id(), CompatFinding.Level.WARNING,
                        "最终内容表检测未完成：" + table.id(), failure.toString(), List.of(), false));
            }
        }
        for (TableEvidence evidence : BEFORE) findings.addAll(evidence.findings(after.get(evidence.table()), sources));
        for (TableEvidence evidence : after.values()) findings.addAll(evidence.findings(evidence, sources).stream().map(f -> f.repaired(false)).toList());
        for (var table : OrderGuard.results()) if ("FAILED".equals(table.status) || !table.contentIntact) findings.add(new CompatFinding(
                "NORMALIZE_FAILED:" + table.table, CompatFinding.Level.ERROR, "排序／内容完整性核验失败：" + table.table,
                Objects.toString(table.error, table.summary()), List.of(), false));
        LinkedHashMap<String, CompatFinding> unique = new LinkedHashMap<>();
        for (CompatFinding finding : findings) unique.merge(finding.code(), finding, (a, b) -> a.repaired() && !b.repaired() ? b : a);
        result = new CompatResult(true, true, complete, Instant.now().toString(), extensions.stream().sorted().toList(),
                unique.values().stream().sorted(Comparator.comparing((CompatFinding finding) -> finding.repaired()).thenComparing(CompatFinding::level).thenComparing(CompatFinding::code)).toList());
        Path publishedReport = null;
        try { publishedReport = CompatReport.writeCurrent(CompatReport.path(), result); }
        catch (IOException | RuntimeException failure) {
            List<CompatFinding> errors = new ArrayList<>(result.findings());
            errors.add(new CompatFinding("REPORT_WRITE", CompatFinding.Level.WARNING, "兼容报告保存失败", failure.toString(), List.of(), false));
            result = new CompatResult(true, true, false, result.generatedAt(), result.extensions(), errors);
            OrderGuardMod.LOG.warn("[序衡] 兼容报告写入失败", failure);
        }
        if (publishedReport != null)
            OrderGuardMod.LOG.info("[序衡] 启动兼容检测：{}，报告路径 {}", CompatPresentation.summary(result), publishedReport);
        else OrderGuardMod.LOG.info("[序衡] 启动兼容检测：{}，本次报告未保存", CompatPresentation.summary(result));
        for (CompatPresentation.Card card : CompatPresentation.cards(result)) if (card.evidence().stream().anyMatch(CompatFinding::needsNotice)) {
            String text = "[序衡] [" + card.label() + "] " + card.title() + " · " + String.join("、", card.sources()) + " · " + card.impact() + card.advice();
            if (!card.repaired() && card.level() != CompatFinding.Level.INFO) OrderGuardMod.LOG.warn(text);
            else OrderGuardMod.LOG.info(text);
        }
        BEFORE.clear(); CAPTURE_FAILURES.clear();
    }
}
