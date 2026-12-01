package com.immortaladdon.orderguard.report;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardConfig;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.table.Baseline;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * 现场报告：{@code logs/orderguard-report.json}。
 *
 * <p>排障时最有用的不是日志，而是这份能直接 diff 的结构化现场：
 * 序号表全序列、指纹、双端侧别、基线版本、加载了哪些 DLC。
 * 两份报告 {@code diff} 一下就知道是哪张表、哪一条开始分叉。</p>
 */
public final class OrderReport {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final String RUN_ID=LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            + "-" + java.util.UUID.randomUUID().toString().substring(0,8);
    private static int incidentSequence;
    /**
     * 上一次「启动」的布局快照，进程内只读一次。
     *
     * <p>必须是首次使用时就读进内存：一次启动里会归一三次，如果每次都读文件，
     * 第二、三次比的是「本次启动前一次归一」，{@code stable} 就失去意义了。</p>
     */
    private static volatile JsonObject previousLayout;
    private static volatile boolean previousLoaded;

    private OrderReport() {
    }

    public static Path reportPath() {
        return FMLPaths.GAMEDIR.get().resolve("logs").resolve("orderguard-report.json");
    }

    public static Path lastPath() {
        return FMLPaths.CONFIGDIR.get().resolve("orderguard-last.json");
    }

    public static void write(String pass, Map<String, TableResult> results, String label,
                             String hash, OrderGuardConfig config) {
        write(pass, results, label, hash, config, null);
    }

    /** 客机跟随主机后的报告：多带一段对齐结果，并跳过「与上次启动不同」的告警（换服本来就该不同）。 */
    public static void writeAdopt(Map<String, TableResult> results, String label, String hash,
                                  OrderGuardConfig config, OrderGuard.AdoptOutcome outcome) {
        JsonObject adopt = new JsonObject();
        adopt.addProperty("aligned", outcome.aligned);
        adopt.addProperty("skipped", outcome.skipped);
        adopt.addProperty("failed", outcome.failed);
        adopt.addProperty("hostLabel", outcome.hostLabel);
        adopt.addProperty("hostFingerprint", outcome.hostFingerprint);
        adopt.addProperty("localLabel", outcome.localLabel);
        adopt.addProperty("localFingerprint", outcome.localFingerprint);
        adopt.add("missingOnClient", arrayOf(outcome.missingOnClient));
        adopt.add("extraOnClient", arrayOf(outcome.extraOnClient));
        adopt.add("notes", arrayOf(outcome.notes));
        write("hostAdopt", results, label, hash, config, adopt);
    }

    private static void write(String pass, Map<String, TableResult> results, String label,
                              String hash, OrderGuardConfig config, JsonObject adopt) {
        publish(pass,results,label,hash,config,adopt,false);
    }

    public static String writeIncident(Map<String, TableResult> results, String label, String hash, OrderGuardConfig config) {
        return publish("incident",results,label,hash,config,null,true);
    }

    private static String publish(String pass, Map<String, TableResult> results, String label,
                                  String hash, OrderGuardConfig config, JsonObject adopt, boolean incident) {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("mod", "orderguard " + version());
            root.addProperty("generatedAt", LocalDateTime.now().format(TIME));
            root.addProperty("pass", pass);
            root.addProperty("side", FMLEnvironment.dist.name());
            root.addProperty("runId",RUN_ID);
            root.addProperty("logicalSide",OrderGuard.serverActive() ? adopt == null ? "SERVER" : "SHARED_CLIENT_SERVER"
                    : "serverStart".equals(pass) || FMLEnvironment.dist == net.minecraftforge.api.distmarker.Dist.DEDICATED_SERVER ? "SERVER" : "CLIENT");
            root.add("health",GSON.toJsonTree(OrderGuard.health()));
            root.addProperty("baselineCore", Baseline.coreVersion());
            root.addProperty("coreProfile", Baseline.profileId());
            root.addProperty("coreSource", Baseline.source());
            root.add("coreClassSha256", GSON.toJsonTree(Baseline.signatures()));
            if (Baseline.error() != null) root.addProperty("coreProfileError", Baseline.error());
            root.addProperty("fingerprint", hash);
            root.addProperty("label", label);
            root.addProperty("enabled", config.enabled);
            root.addProperty("reorder", config.reorder);
            root.addProperty("lockCoreSegment", config.lockCoreSegment);

            JsonArray tables = new JsonArray();
            for (TableResult result : results.values()) {
                tables.add(tableJson(result));
            }
            root.add("tables", tables);
            LinkedHashMap<String,List<String>> observed=new LinkedHashMap<>();
            results.values().stream().filter(r->r.rewritable && "canonical".equals(r.mode))
                    .forEach(r->observed.put(r.table,r.after));
            LayoutIssue finding=OrderGuard.issue();
            if(finding!=null && finding.code().startsWith("DRIFT_") && observed.containsKey(finding.table()))
                observed.put(finding.table(),finding.observed());
            if(!observed.isEmpty() && (finding==null || !"READ_FAILED".equals(finding.code())))root.addProperty("observedFingerprint",
                    com.immortaladdon.orderguard.layout.Fingerprint.hash(observed));
            // 迟到注入：进程内累计（每次 pass 都会覆盖写报告，落盘要能留住最早那次证据）。
            // 客机对齐（adopt）会整体换掉元素集合，那条路径不写这一节。
            if (adopt == null) {
                JsonArray late = new JsonArray();
                for (LateInjections.Record record : LateInjections.accumulated()) {
                    JsonObject item = new JsonObject();
                    item.addProperty("table", record.table);
                    item.addProperty("pass", record.pass);
                    item.addProperty("previousPass", record.previousPass);
                    item.addProperty("before", record.before);
                    item.addProperty("after", record.after);
                    item.addProperty("strict", record.strict);
                    item.add("added", arrayOf(record.added));
                    late.add(item);
                }
                root.add("lateInjections", late);
            }
            root.add("dlc", dlcJson());

            if (adopt != null) {
                root.add("hostAdopt", adopt);
            } else {
                Diff diff = compareLast(results);
                root.addProperty("stableSinceLastRun", diff.stable);
                if (!diff.changes.isEmpty()) {
                    JsonArray changes = new JsonArray();
                    for (String change : diff.changes) {
                        changes.add(change);
                    }
                    root.add("changedSinceLastRun", changes);
                }
                if (!diff.stable) {
                    OrderGuardMod.LOG.warn("[序衡] 与上次启动的布局不同（{} 处），若本次未增删 DLC 请排查", diff.changes.size());
                    for (String change : diff.changes) {
                        OrderGuardMod.LOG.warn("[序衡]   · {}", change);
                    }
                }
            }

            Path path = reportPath();
            String recorded="";
            if (incident) {
                String name="og-"+RUN_ID+"-"+String.format(java.util.Locale.ROOT,"%04d",++incidentSequence)+".json";
                Path saved=path.getParent().resolve("orderguard-incidents").resolve(name);
                recorded="logs/orderguard-incidents/"+name;
                root.addProperty("incident",recorded);
                atomicWrite(saved,GSON.toJson(root));
                retainIncidents(saved.getParent());
            }
            atomicWrite(path,GSON.toJson(root));
            // 主机对齐、断线恢复与只读报告不属于本地启动布局，不能污染下次启动的对照。
            if (!incident && adopt == null && Baseline.error() == null
                    && results.values().stream().noneMatch(result -> "FAILED".equals(result.status))
                    && ("loadComplete".equals(pass) || "serverStart".equals(pass))) {
                writeLast(label, hash, results);
            }
            return recorded;
        } catch (Throwable failure) {
            OrderGuardMod.LOG.error("[序衡] 报告写入失败：{}", failure.toString());
            return "";
        }
    }

    private static void atomicWrite(Path path,String text) throws java.io.IOException {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Path temporary=Files.createTempFile(path.toAbsolutePath().getParent(),"orderguard-",".tmp");
        try {
            Files.writeString(temporary,text,StandardCharsets.UTF_8);
            try { Files.move(temporary,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary,path,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    /** 仅清理本模块生成的故障文件，不处理其他日志。 */
    private static void retainIncidents(Path directory) throws java.io.IOException {
        try(var files=Files.list(directory)) {
            List<Path> own=files.filter(Files::isRegularFile)
                    .filter(p->p.getFileName().toString().matches("og-[0-9]{8}-[0-9]{6}-[a-f0-9]{8}-[0-9]{4,}\\.json"))
                    .sorted().toList();
            for(int i=0;i<own.size()-32;i++)Files.deleteIfExists(own.get(i));
        }
    }

    private static JsonObject tableJson(TableResult result) {
        JsonObject json = new JsonObject();
        json.addProperty("id", result.table);
        json.addProperty("mode", result.mode);
        json.addProperty("status", result.status);
        json.addProperty("rewritable", result.rewritable);
        json.addProperty("size", result.after.size());
        json.addProperty("moved", result.moved);
        json.addProperty("holes", result.holes);
        json.addProperty("contentIntact", result.contentIntact);
        json.addProperty("contentHash", result.contentAfter);
        if (result.error != null) {
            json.addProperty("error", result.error);
        }
        JsonArray duplicates = new JsonArray();
        for (String duplicate : result.duplicates) {
            duplicates.add(duplicate);
        }
        json.add("duplicates", duplicates);
        JsonArray notes = new JsonArray();
        for (String note : result.notes) {
            notes.add(note);
        }
        json.add("notes", notes);
        json.add("order", arrayOf(result.after));
        return json;
    }

    private static JsonArray arrayOf(List<String> values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static JsonArray dlcJson() {
        JsonArray array = new JsonArray();
        try {
            for (IModInfo info : ModList.get().getMods()) {
                if ("minecraft".equals(info.getModId()) || "forge".equals(info.getModId())
                        || OrderGuardMod.MODID.equals(info.getModId())) {
                    continue;
                }
                boolean core = "immortal".equals(info.getModId());
                boolean dependsOnCore = false;
                for (IModInfo.ModVersion dependency : info.getDependencies()) {
                    if ("immortal".equals(dependency.getModId())) {
                        dependsOnCore = true;
                        break;
                    }
                }
                if (!core && !dependsOnCore) {
                    continue;
                }
                JsonObject entry = new JsonObject();
                entry.addProperty("id", info.getModId());
                entry.addProperty("version", info.getVersion().toString());
                array.add(entry);
            }
        } catch (Throwable ignored) {
            // 报告不该因为 mod 列表读不到而失败
        }
        return array;
    }

    private static String version() {
        try {
            return ModList.get().getModContainerById(OrderGuardMod.MODID)
                    .map(container -> container.getModInfo().getVersion().toString())
                    .orElse("0.1.0");
        } catch (Throwable ignored) {
            return "0.1.0";
        }
    }

    private static void writeLast(String label, String hash, Map<String, TableResult> results) {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("label", label);
            root.addProperty("fingerprint", hash);
            root.addProperty("generatedAt", LocalDateTime.now().format(TIME));
            JsonObject tables = new JsonObject();
            for (TableResult result : results.values()) {
                tables.add(result.table, arrayOf(result.after));
            }
            root.add("tables", tables);
            Path path = lastPath();
            atomicWrite(path,GSON.toJson(root));
        } catch (Throwable failure) {
            OrderGuardMod.LOG.debug("[序衡] 上次布局快照写入失败：{}", failure.toString());
        }
    }

    /**
     * 与上次启动对比，作为「可复现」的实证。
     *
     * <p>首次启动没有对照文件，视为 stable。</p>
     */
    private static Diff compareLast(Map<String, TableResult> results) {
        Diff diff = new Diff();
        JsonObject root = previousSnapshot();
        if (root == null) {
            return diff;
        }
        try {
            if (!root.has("tables") || !root.get("tables").isJsonObject()) {
                return diff;
            }
            JsonObject tables = root.getAsJsonObject("tables");
            for (TableResult result : results.values()) {
                if (!tables.has(result.table)) {
                    diff.add(result.table + "：上次没有这张表");
                    continue;
                }
                List<String> previous = new ArrayList<>();
                for (JsonElement element : tables.getAsJsonArray(result.table)) {
                    previous.add(element.getAsString());
                }
                if (!previous.equals(result.after)) {
                    diff.add(result.table + "：" + describeDiff(previous, result.after));
                }
            }
        } catch (Throwable failure) {
            OrderGuardMod.LOG.debug("[序衡] 上次布局快照读取失败：{}", failure.toString());
        }
        return diff;
    }

    private static JsonObject previousSnapshot() {
        if (!previousLoaded) {
            previousLoaded = true;
            Path path = lastPath();
            if (!Files.exists(path)) {
                return null;
            }
            try {
                previousLayout = JsonParser.parseString(
                        Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Throwable failure) {
                OrderGuardMod.LOG.debug("[序衡] 上次布局快照读取失败：{}", failure.toString());
                previousLayout = null;
            }
        }
        return previousLayout;
    }

    private static String describeDiff(List<String> previous, List<String> current) {
        int common = Math.min(previous.size(), current.size());
        for (int i = 0; i < common; i++) {
            if (!previous.get(i).equals(current.get(i))) {
                return "第 " + i + " 位 " + previous.get(i) + " → " + current.get(i);
            }
        }
        return previous.size() == current.size()
                ? "顺序相同但内容不同"
                : "条数 " + previous.size() + " → " + current.size();
    }

    private static final class Diff {
        boolean stable = true;
        final List<String> changes = new ArrayList<>();

        void add(String change) {
            stable = false;
            changes.add(change);
        }
    }
}
