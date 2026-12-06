package com.immortaladdon.orderguard.validation.content;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.immortaladdon.orderguard.LayoutState;
import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.compat.ContentAdapterPlugin;
import com.immortaladdon.orderguard.content.ContentCategory;
import com.immortaladdon.orderguard.content.ContentChangeService;
import com.immortaladdon.orderguard.content.ContentIdentity;
import com.immortaladdon.orderguard.content.ContentManagementCapabilities;
import com.immortaladdon.orderguard.content.ContentRuntimeCapabilities;
import com.immortaladdon.orderguard.content.ContentState;
import com.immortaladdon.orderguard.content.ContentStatePort;
import com.immortaladdon.orderguard.content.DcrAccess;
import com.immortaladdon.orderguard.table.Baseline;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;

/** Developer-only SRG probe. Its normal DCR writes are restricted to the existing validation world. */
@Mod("orderguard_content_validation")
public final class ContentArchitectureProbe {
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private static final Gson LINE_JSON = new GsonBuilder().disableHtmlEscaping().create();
    private final String bootId = UUID.randomUUID().toString();
    private final String candidateSha256 = System.getProperty("orderguard.validation.candidateSha256", "");
    private final Path gameRoot;
    private final Path output;
    private MinecraftServer starting;
    private long sequence;

    public ContentArchitectureProbe() throws Exception {
        if (!Boolean.getBoolean("orderguard.validation"))
            throw new IllegalStateException("Content probe requires -Dorderguard.validation=true");
        String selected = System.getProperty("orderguard.validation.existingRoot", "");
        if (selected.isBlank()) throw new IllegalStateException("Content probe requires an explicit existingRoot");
        gameRoot = FMLPaths.GAMEDIR.get().toRealPath();
        Path requested = Path.of(selected).toRealPath();
        if (!gameRoot.equals(requested)
                || !gameRoot.getFileName().toString().equals("validation-orderguard-0.3.22-dedicated"))
            throw new IllegalStateException("Content probe is limited to the existing dedicated validation instance");
        if (!Files.isRegularFile(gameRoot.resolve("world/level.dat")))
            throw new IllegalStateException("The existing validation world must already exist");
        output = gameRoot.resolve("orderguard-content-probe");
        Files.createDirectories(output);
        if (!output.toRealPath().startsWith(gameRoot)) throw new IllegalStateException("Probe output escaped instance");
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void started(ServerStartedEvent event) { starting = event.getServer(); }
    @SubscribeEvent public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || starting == null) return;
        MinecraftServer server = starting;
        starting = null;
        execute("startup", server, null, this::status);
    }
    @SubscribeEvent public void commands(RegisterCommandsEvent event) {
        var root = LiteralArgumentBuilder.<CommandSourceStack>literal("ogcontentprobe")
                .requires(source -> source.m_6761_(4));
        root.then(LiteralArgumentBuilder.<CommandSourceStack>literal("status")
                .executes(context -> execute("status", context.getSource().m_81377_(), context.getSource(), this::status)));
        root.then(LiteralArgumentBuilder.<CommandSourceStack>literal("exercise")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("profession", StringArgumentType.word())
                        .executes(context -> execute("exercise", context.getSource().m_81377_(), context.getSource(),
                                run -> exercise(run, StringArgumentType.getString(context, "profession"))))));
        root.then(LiteralArgumentBuilder.<CommandSourceStack>literal("arm")
                .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("profession", StringArgumentType.word())
                        .then(RequiredArgumentBuilder.<CommandSourceStack, String>argument("category", StringArgumentType.word())
                                .executes(context -> execute("arm", context.getSource().m_81377_(), context.getSource(),
                                        run -> arm(run, StringArgumentType.getString(context, "profession"),
                                                ContentCategory.valueOf(StringArgumentType.getString(context, "category"))))))));
        root.then(LiteralArgumentBuilder.<CommandSourceStack>literal("verify-restart")
                .executes(context -> execute("verify-restart", context.getSource().m_81377_(), context.getSource(), this::verifyRestart)));
        root.then(LiteralArgumentBuilder.<CommandSourceStack>literal("restore")
                .executes(context -> execute("restore", context.getSource().m_81377_(), context.getSource(), this::restore)));
        event.getDispatcher().register(root);
    }

    @FunctionalInterface private interface Action { void apply(Run run) throws Exception; }
    private static final class Run {
        final MinecraftServer server;
        final List<String> checks = new ArrayList<>();
        final Map<String, Object> details = new LinkedHashMap<>();
        Run(MinecraftServer server) { this.server = server; }
        void check(boolean condition, String name) {
            if (!condition) throw new AssertionError(name);
            checks.add(name);
        }
    }
    private int execute(String action, MinecraftServer server, CommandSourceStack source, Action work) {
        Run run = new Run(server);
        Throwable failure = null;
        try {
            validateWorld(run);
            work.apply(run);
        } catch (Throwable error) { failure = error; error.printStackTrace(); }
        try { record(action, run, failure); }
        catch (Exception error) { error.printStackTrace(); failure = error; }
        String message = "ogcontentprobe " + action + " " + (failure == null ? "PASS" : "FAIL");
        System.out.println(message);
        if (source != null) source.m_288197_(() -> Component.m_237113_(message), false);
        return failure == null ? 1 : 0;
    }
    private void validateWorld(Run run) throws Exception {
        run.check(run.server.m_18695_(), "command runs on the owning server thread");
        Path world = run.server.m_129843_(LevelResource.f_78182_).toRealPath();
        run.check(world.equals(gameRoot.resolve("world").toRealPath()), "world is the existing dedicated world");
        run.details.put("worldRoot", world.toString());
        run.details.put("candidateSha256", candidateSha256);
    }
    private void status(Run run) throws Exception {
        var config = OrderGuardMod.config();
        boolean enabled = config.enabled, reorder = config.reorder;
        run.details.put("config", Map.of("enabled", enabled, "reorder", reorder));
        SavedData before = optionalData(run.server);
        String savedBefore = before == null ? "" : savedBody(before);
        boolean dirtyBefore = before != null && before.m_77764_();
        run.details.put("savedDataPresentBeforeQuery", before != null);
        run.details.put("savedAuthorityBeforeQuery", states(savedBefore));
        run.details.put("savedBodyBeforeQuery", savedBefore);
        run.details.put("dirtyBeforeQuery", dirtyBefore);
        ContentStatePort.View view;
        if (enabled) view = observe(run, "status");
        else {
            run.check(!config.enabled, "disabled manager configuration is explicitly disabled");
            int attempts = DcrAccess.diagnostic().attempts();
            view = DcrAccess.queries(run.server).read();
            run.check(!view.available() && view.backendStatus().equals("DISABLED"), "disabled manager exposes an unavailable DISABLED view");
            run.check(view.body().isEmpty() && !DcrAccess.available(), "disabled manager exposes no editable authority body");
            SavedData after = optionalData(run.server);
            run.check(before == after, "disabled query does not create or replace cached world data");
            run.check(after == null || savedBefore.equals(savedBody(after)) && dirtyBefore == after.m_77764_(),
                    "disabled query preserves authoritative save plan and dirty state");
            run.check(DcrAccess.diagnostic().attempts() == attempts, "disabled query performs no backend resolution scan");
            run.check(OrderGuard.state().status().name().equals("AUDIT_ONLY"), "disabled manager retains audit-only layout status");
        }
        SavedData after = optionalData(run.server);
        String savedAfter = after == null ? "" : savedBody(after);
        boolean dirtyAfter = after != null && after.m_77764_();
        run.details.put("savedDataPresent", after != null);
        run.details.put("savedDataSameObjectAcrossQuery", before == after);
        run.details.put("savedAuthority", states(savedAfter));
        run.details.put("savedBody", savedAfter);
        run.details.put("dirtyAfterQuery", dirtyAfter);
        run.details.put("savePlanDirty", dirtyAfter);
        run.check(before == after, "status query preserves the existing cached SavedData object");
        run.check(savedBefore.equals(savedAfter), "status query preserves the authoritative save-plan body");
        // This comparison spans only this synchronous query on the owning thread.
        // A runner comparing separate commands must allow normal autosave to clear dirty.
        run.check(dirtyBefore == dirtyAfter, "status query preserves the authoritative save-plan dirty flag");
        run.check(!OrderGuard.degraded() && !OrderGuard.drifted(), "layout remains healthy");
        LayoutState layout = OrderGuard.state();
        run.details.put("layoutStatus", layout.status().name());
        run.details.put("layoutGeneration", layout.layoutGeneration());
        run.details.put("stateRevision", layout.stateRevision());
        run.details.put("operationId", layout.operationId());
        run.details.put("frozen", layout.frozen());
        run.details.put("tableOutcomes", layout.tables());
        run.details.put("outcome", layout.outcome());
        if (enabled && !reorder) {
            run.check(config.enabled && !config.reorder, "audit manager configuration is enabled with reorder disabled");
            run.check(layout.status() == LayoutState.Status.AUDIT_ONLY, "audit manager retains AUDIT_ONLY layout status");
            run.check(layout.layoutGeneration() == 0, "audit manager never publishes a successful layout generation");
            run.check(layout.frozen().isEmpty(), "audit manager publishes no frozen table layout");
            run.check(layout.tables().keySet().equals(Set.of("profession", "talent", "tags", "debuff")),
                    "audit manager reports all four managed table outcomes");
            run.check(layout.outcome() != null && layout.outcome().tables().keySet().equals(layout.tables().keySet()),
                    "audit operation outcome contains the same managed tables");
            for (String table : List.of("profession", "talent", "tags", "debuff")) {
                run.check("AUDIT".equals(layout.tables().get(table).status()), table + ": published table outcome is AUDIT");
                run.check("AUDIT".equals(layout.outcome().tables().get(table).status()), table + ": operation table outcome is AUDIT");
            }
        }
        run.details.put("profile", Baseline.profileId());
        run.details.put("fingerprint", layout.fingerprint());
        run.details.put("authority", states(view.body()));
        run.details.put("diagnostic", DcrAccess.diagnostic());
        run.details.put("markerState", Files.isRegularFile(markerPath()) ? readMarker().get("state").getAsString() : "NONE");
        run.details.put("launchUnsupportedAdapters", ContentAdapterPlugin.unsupportedAdapters());
        run.details.put("runtimeUnsupportedAdapters", ContentRuntimeCapabilities.unsupportedAdapters());
        run.details.put("persistenceScope", "cached authoritative SavedData save plan; disk reload is verified only by verify-restart");
    }
    private ContentStatePort.View observe(Run run, String phase) throws Exception {
        ContentStatePort.View view = DcrAccess.queries(run.server).read();
        run.check(view.available() && view.backendStatus().equals("RESOLVED"), phase + ": actual DCR leader is resolved");
        SavedData saved = existingData(run.server);
        run.check(states(view.body()).equals(states(savedBody(saved))), phase + ": body equals existing authoritative save plan");
        run.details.put("backend", view.backendId());
        run.details.put("worldGeneration", view.worldGeneration());
        run.details.put("backendGeneration", view.backendGeneration());
        run.details.put("savePlanDirty", saved.m_77764_());
        return view;
    }
    private void exercise(Run run, String requested) throws Exception {
        String profession = ContentIdentity.canonical(requested);
        Set<String> loaded = loaded();
        run.check(loaded.contains(profession), "exercise profession is actually loaded");
        run.check(ContentManagementCapabilities.disabledReason(profession).isEmpty(),
                "real launch/runtime capability checks permit this profession: " + profession);
        ensureNoPendingMarker();
        ContentStatePort.View initial = observe(run, "before exercise");
        Map<String, Integer> originalState = states(initial.body());
        int original = initial.state().mask(profession);
        JsonObject marker = newMarker(run, "EXERCISING", profession, ContentCategory.ALL, original, original, originalState);
        writeMarker(marker);
        Throwable failure = null;
        try {
            for (ContentCategory category : ContentCategory.values()) {
                for (boolean enabled : List.of(false, true)) {
                    int before = DcrAccess.queries(run.server).read().state().mask(profession);
                    int desired = target(before, category, enabled);
                    var outcome = change(run, actor(true, loaded), profession, category, enabled);
                    run.check(outcome.success(), category + " " + enabled + ": explicit target succeeds: " + outcome.message());
                    run.check(outcome.changed() == (before != desired), category + " " + enabled + ": changed reflects real authority delta");
                    ContentStatePort.View after = observe(run, category + " " + enabled);
                    run.check(after.state().mask(profession) == desired, category + " " + enabled + ": target mask confirmed");
                    checkOthers(run, originalState, states(after.body()), profession, category + " " + enabled);
                    if (before != desired) run.check(existingData(run.server).m_77764_(), category + " " + enabled + ": normal save plan is dirty");
                    var repeated = change(run, actor(true, loaded), profession, category, enabled);
                    run.check(repeated.success() && !repeated.changed(), category + " " + enabled + ": repeated target is idempotent");
                    run.check(DcrAccess.state().mask(profession) == desired, category + " " + enabled + ": gameplay cache observes committed target");
                }
            }
            Map<String, Integer> beforeReject = states(DcrAccess.queries(run.server).read().body());
            run.check(!change(run, actor(false, loaded), profession, ContentCategory.TALENT, false).success(), "unauthorized actor is rejected");
            run.check(!change(run, actor(true, loaded), "UNLOADED_VALIDATION_PROFESSION", ContentCategory.TALENT, false).success(), "unloaded identity is rejected");
            run.check(loaded.contains("mojian"), "mojian identity is actually loaded for unsupported-category checks");
            for (ContentCategory unsupported : List.of(ContentCategory.EVENT, ContentCategory.WEAPON))
                run.check(!change(run, actor(true, loaded), "mojian", unsupported, false).success(), "mojian " + unsupported + " remains unsupported");
            run.check(states(DcrAccess.queries(run.server).read().body()).equals(beforeReject), "rejected requests preserve all authority masks");
            threadBoundary(run, profession, beforeReject);
            int attempts = DcrAccess.diagnostic().attempts();
            long generation = DcrAccess.diagnostic().backendGeneration();
            for (int index = 0; index < 64; index++) DcrAccess.state();
            run.check(DcrAccess.diagnostic().attempts() == attempts, "64 gameplay reads do not rescan backend reflection");
            run.check(DcrAccess.diagnostic().backendGeneration() == generation, "gameplay reads keep backend generation stable");
        } catch (Throwable error) { failure = error; }
        finally {
            try { restoreMarker(run, marker); }
            catch (Throwable restoration) { if (failure == null) failure = restoration; else failure.addSuppressed(restoration); }
        }
        if (failure != null) rethrow(failure);
        run.details.put("profession", profession);
        run.details.put("originalMask", original);
        run.details.put("restored", true);
    }
    private void threadBoundary(Run run, String profession, Map<String, Integer> before) throws Exception {
        AtomicReference<Throwable> queryFailure = new AtomicReference<>(), writeFailure = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try { DcrAccess.queries(run.server).read(); } catch (Throwable failure) { queryFailure.set(failure); }
            try { DcrAccess.commands(run.server).apply(profession, ContentCategory.TALENT, false); }
            catch (Throwable failure) { writeFailure.set(failure); }
        }, "orderguard-content-thread-boundary");
        worker.setDaemon(true);
        worker.start();
        worker.join(5000);
        run.check(!worker.isAlive(), "off-thread boundary check completes without scheduling server work");
        run.check(queryFailure.get() instanceof IllegalStateException, "off-thread query is rejected");
        run.check(writeFailure.get() instanceof IllegalStateException, "off-thread command is rejected");
        run.check(states(DcrAccess.queries(run.server).read().body()).equals(before), "off-thread attempts preserve authority");
    }
    private ContentChangeService.Outcome change(Run run, ContentChangeService.Actor actor, String profession,
                                                ContentCategory category, boolean enabled) {
        List<ContentChangeService.Outcome> published = new ArrayList<>();
        var service = new ContentChangeService(DcrAccess.queries(run.server), DcrAccess.commands(run.server), published::add,
                ContentManagementCapabilities::disabledReason);
        var outcome = service.change(actor, new ContentChangeService.Request(profession, category, enabled));
        run.check(published.size() == 1 && published.get(0) == outcome, "service publishes exactly its final outcome");
        return outcome;
    }
    private static ContentChangeService.Actor actor(boolean permitted, Set<String> loaded) {
        return new ContentChangeService.Actor(OrderGuardMod.config().enabled, permitted, loaded);
    }
    private static Set<String> loaded() {
        return OrderGuard.catalog().stream().flatMap(group -> group.professions().stream())
                .map(ContentIdentity::canonical).collect(Collectors.toUnmodifiableSet());
    }
    private void arm(Run run, String requested, ContentCategory category) throws Exception {
        ensureNoPendingMarker();
        String profession = ContentIdentity.canonical(requested);
        run.check(loaded().contains(profession), "persistence profession is actually loaded");
        run.check(category != ContentCategory.ALL, "persistence arm selects one explicit category");
        ContentStatePort.View before = observe(run, "before arm");
        int original = before.state().mask(profession);
        boolean enabled = (original & category.mask) != 0;
        int desired = target(original, category, enabled);
        JsonObject marker = newMarker(run, "APPLYING", profession, category, original, desired, states(before.body()));
        writeMarker(marker); // Recovery information exists before the first normal authoritative write.
        try {
            var outcome = change(run, actor(true, loaded()), profession, category, enabled);
            run.check(outcome.success() && outcome.changed(), "arm commits a different explicit target");
            ContentStatePort.View after = observe(run, "after arm");
            run.check(after.state().mask(profession) == desired, "armed target is authoritative");
            run.check(existingData(run.server).m_77764_(), "armed target is scheduled for the normal world save");
            checkOthers(run, states(before.body()), states(after.body()), profession, "arm");
            marker.addProperty("state", "ARMED");
            writeMarker(marker);
        } catch (Throwable failure) {
            try { restoreMarker(run, marker); } catch (Throwable restoreFailure) { failure.addSuppressed(restoreFailure); }
            rethrow(failure);
        }
        run.details.put("profession", profession);
        run.details.put("originalMask", original);
        run.details.put("targetMask", desired);
        run.details.put("requiresExternalSaveFlushAndRestart", true);
    }
    private void verifyRestart(Run run) throws Exception {
        JsonObject marker = validatedMarker(run);
        Throwable failure = null;
        try {
            run.check("ARMED".equals(marker.get("state").getAsString()), "marker was armed successfully");
            run.check(!bootId.equals(marker.get("bootId").getAsString()), "verification runs in a different JVM boot");
            String profession = marker.get("profession").getAsString();
            int desired = marker.get("targetMask").getAsInt();
            ContentStatePort.View after = observe(run, "after actual restart");
            run.check(after.state().mask(profession) == desired, "normal DCR load restored the flushed target mask");
            Map<String, Integer> expected = markerState(marker);
            if (desired == 0) expected.remove(profession); else expected.put(profession, desired);
            run.check(states(after.body()).equals(expected), "restart preserves all other profession masks");
            run.details.put("persistenceScope", "normal save-all flush, process restart, authoritative DCR load and cached SavedData agreement");
            run.details.put("armedBootId", marker.get("bootId").getAsString());
        } catch (Throwable error) { failure = error; }
        finally {
            try { restoreMarker(run, marker); }
            catch (Throwable restoration) { if (failure == null) failure = restoration; else failure.addSuppressed(restoration); }
        }
        if (failure != null) rethrow(failure);
    }
    private void restore(Run run) throws Exception {
        if (!Files.isRegularFile(markerPath())) {
            run.check(true, "no staged marker; nothing to restore");
            run.details.put("restored", true);
            return;
        }
        restoreMarker(run, validatedMarker(run));
    }
    private void restoreMarker(Run run, JsonObject marker) throws Exception {
        String profession = marker.get("profession").getAsString();
        int original = marker.get("originalMask").getAsInt();
        for (ContentCategory category : List.of(ContentCategory.TALENT, ContentCategory.EVENT, ContentCategory.WEAPON))
            DcrAccess.commands(run.server).apply(profession, category, (original & category.mask) == 0);
        ContentStatePort.View restored = observe(run, "restore original mask");
        run.check(restored.state().mask(profession) == original, "original mask restored through normal DCR commands");
        run.check(states(restored.body()).equals(markerState(marker)), "complete original authority state restored");
        marker.addProperty("state", "RESTORED");
        marker.addProperty("restoredBootId", bootId);
        marker.addProperty("restoredAt", Instant.now().toString());
        writeMarker(marker);
        run.details.put("restored", true);
        run.details.put("requiresExternalRestoreFlush", true);
    }
    private JsonObject newMarker(Run run, String state, String profession, ContentCategory category,
                                 int original, int target, Map<String, Integer> originalState) {
        JsonObject marker = new JsonObject();
        marker.addProperty("schemaVersion", 1);
        marker.addProperty("state", state);
        marker.addProperty("bootId", bootId);
        marker.addProperty("candidateSha256", candidateSha256);
        marker.addProperty("gameRoot", gameRoot.toString());
        marker.addProperty("worldRoot", (String) run.details.get("worldRoot"));
        marker.addProperty("profession", profession);
        marker.addProperty("category", category.name());
        marker.addProperty("originalMask", original);
        marker.addProperty("targetMask", target);
        marker.addProperty("createdAt", Instant.now().toString());
        marker.add("originalState", JSON.toJsonTree(originalState));
        return marker;
    }
    private void ensureNoPendingMarker() throws Exception {
        if (Files.isRegularFile(markerPath()) && !"RESTORED".equals(readMarker().get("state").getAsString()))
            throw new IllegalStateException("A pending marker exists; use restore before another content exercise");
    }
    private JsonObject validatedMarker(Run run) throws Exception {
        JsonObject marker = readMarker();
        run.check(marker.get("schemaVersion").getAsInt() == 1, "marker schema is supported");
        run.check(gameRoot.toString().equals(marker.get("gameRoot").getAsString()), "marker belongs to this existing instance");
        run.check(run.details.get("worldRoot").equals(marker.get("worldRoot").getAsString()), "marker belongs to this same world");
        run.check(candidateSha256.equals(marker.get("candidateSha256").getAsString()), "marker belongs to this candidate");
        return marker;
    }
    private Path markerPath() { return output.resolve("marker.json"); }
    private JsonObject readMarker() throws Exception { return JsonParser.parseString(Files.readString(markerPath())).getAsJsonObject(); }
    private void writeMarker(JsonObject marker) throws Exception { atomic(markerPath(), JSON.toJson(marker) + "\n"); }
    private static Map<String, Integer> markerState(JsonObject marker) {
        Map<String, Integer> result = new TreeMap<>();
        marker.getAsJsonObject("originalState").entrySet().forEach(entry -> result.put(entry.getKey(), entry.getValue().getAsInt()));
        return result;
    }
    private static int target(int current, ContentCategory category, boolean enabled) {
        return category == ContentCategory.ALL ? (enabled ? 0 : 7) : enabled ? current & ~category.mask : current | category.mask;
    }
    private static void checkOthers(Run run, Map<String, Integer> before, Map<String, Integer> after,
                                    String profession, String phase) {
        Map<String, Integer> expected = new TreeMap<>(before), actual = new TreeMap<>(after);
        expected.remove(profession); actual.remove(profession);
        run.check(expected.equals(actual), phase + ": other profession masks are unchanged");
    }
    private static Map<String, Integer> states(String body) {
        ContentState state = ContentState.parse(body);
        Set<String> identities = new TreeSet<>();
        for (String line : body.split("\n")) {
            String[] parts = line.trim().split(":", -1);
            if (parts.length >= 2 && !parts[1].isBlank()) identities.add(ContentIdentity.canonical(parts[1]));
        }
        Map<String, Integer> result = new TreeMap<>();
        for (String identity : identities) if (state.mask(identity) != 0) result.put(identity, state.mask(identity));
        return result;
    }
    private static SavedData existingData(MinecraftServer server) throws Exception {
        SavedData data = optionalData(server);
        if (data == null) throw new IllegalStateException("Existing authoritative DCR SavedData is not cached");
        return data;
    }
    private static SavedData optionalData(MinecraftServer server) throws Exception {
        DimensionDataStorage storage = server.m_129783_().m_8895_();
        Field cache = DimensionDataStorage.class.getDeclaredField("f_78144_");
        cache.setAccessible(true);
        Object saved = ((Map<?, ?>) cache.get(storage)).get("immortal_dlc_switch");
        if (saved == null) return null;
        if (!(saved instanceof SavedData data)) throw new IllegalStateException("Cached DCR entry has an unsupported type");
        return data;
    }
    private static String savedBody(SavedData data) {
        CompoundTag tag = data.m_7176_(new CompoundTag());
        StringBuilder body = new StringBuilder();
        ListTag whole = tag.m_128437_("Disabled", 8), categories = tag.m_128437_("Categories", 8);
        for (int index = 0; index < whole.size(); index++) body.append("P:").append(whole.m_128778_(index)).append('\n');
        for (int index = 0; index < categories.size(); index++) body.append("C:").append(categories.m_128778_(index)).append('\n');
        return body.toString();
    }
    private void record(String action, Run run, Throwable failure) throws Exception {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("schemaVersion", 1);
        record.put("action", action);
        record.put("status", failure == null ? "PASS" : "FAIL");
        record.put("bootId", bootId);
        record.put("sequence", ++sequence);
        record.put("time", Instant.now().toString());
        record.put("checkCount", run.checks.size());
        record.put("checks", run.checks);
        record.put("details", run.details);
        if (failure != null) {
            record.put("error", failure.toString());
            record.put("suppressed", java.util.Arrays.stream(failure.getSuppressed()).map(Throwable::toString).toList());
        }
        Files.writeString(output.resolve("events.jsonl"), LINE_JSON.toJson(record) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        atomic(output.resolve("latest.json"), JSON.toJson(record) + "\n");
    }
    private static void atomic(Path path, String text) throws Exception {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temporary, text, StandardCharsets.UTF_8);
        try { Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException ignored) { Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING); }
    }
    private static void rethrow(Throwable failure) throws Exception {
        if (failure instanceof Exception checked) throw checked;
        if (failure instanceof Error error) throw error;
        throw new IllegalStateException(failure);
    }
}
