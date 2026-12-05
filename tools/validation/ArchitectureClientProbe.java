package com.immortaladdon.orderguard.validation;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

/** Developer-only SRG client observer. Never include this mod in a release. */
@Mod(ArchitectureClientProbe.MOD_ID)
public final class ArchitectureClientProbe {
    public static final String MOD_ID = "orderguard_architecture_client";
    private static final String PREFIX = "orderguard.architecture.client.";
    private static final Gson JSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
    private final Path root;
    private final String expected;
    private final String server;
    private final int targetEntries;
    private final boolean requireAdopt;
    private final boolean requireContentAvailable;
    private final boolean requireReadonly;
    private final boolean requireDifferentLayout;
    private final String expectedHostFingerprint;
    private final Pattern rejectPattern;
    private final long startedNanos = System.nanoTime();
    private final long timeoutNanos;
    private final List<Map<String, Object>> entries = new ArrayList<>();
    private final List<Map<String, Object>> disconnects = new ArrayList<>();
    private final List<Map<String, Object>> loginEvents = new ArrayList<>();
    private final List<Map<String, Object>> firstEntries = new ArrayList<>();
    private Map<String, Object> localBeforeConnection;
    private Map<String, Object> entryObservedLayout;
    private int ticks, enteredTicks, disconnectedTicks, exitTicks;
    private boolean observedEntry, contentRequested, reconnecting, fallbackStarted, complete, failed;
    private String failure = "", rejectionReason = "";

    public ArchitectureClientProbe() throws Exception {
        if (FMLEnvironment.dist != Dist.CLIENT)
            throw new IllegalStateException("ArchitectureClientProbe may only be installed in the existing test client");
        if (!Boolean.getBoolean("orderguard.architecture.validation"))
            throw new IllegalStateException("Architecture validation flag is required");
        boolean lanGuest = Boolean.getBoolean("ogprobe.lanGuest");
        Path approved = Path.of("D:/mc/.minecraft/versions/永生公测1.3/validation-orderguard-0.3.22-" + (lanGuest ? "dedicated" : "client")).toRealPath();
        root = Path.of(System.getProperty("orderguard.architecture.validation.root", "")).toRealPath();
        if (!root.equals(approved) || !root.equals(FMLPaths.GAMEDIR.get().toRealPath())
                || !Files.isRegularFile(root.resolve(lanGuest ? "server-command.json" : "validation-launch.json"))
                || !Files.isRegularFile(root.resolve("options.txt")))
            throw new IllegalStateException("Only the explicitly approved existing client snapshot is supported");
        expected = System.getProperty(PREFIX + "expected", "connected");
        if (!expected.equals("connected") && !expected.equals("rejected"))
            throw new IllegalArgumentException("Expected must be connected or rejected");
        server = System.getProperty(PREFIX + "server", "");
        if (!server.matches("127\\.0\\.0\\.1:[0-9]{1,5}"))
            throw new IllegalArgumentException("Explicit loopback server address is required");
        int port = Integer.parseInt(server.substring(server.indexOf(':') + 1));
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Invalid loopback server port");
        targetEntries = Integer.getInteger(PREFIX + "entries", 2);
        if (targetEntries < 1 || targetEntries > 3) throw new IllegalArgumentException("Entries must be 1..3");
        requireAdopt = Boolean.parseBoolean(System.getProperty(PREFIX + "requireAdopt", "true"));
        requireContentAvailable = Boolean.parseBoolean(System.getProperty(PREFIX + "requireContentAvailable", "true"));
        requireReadonly = Boolean.parseBoolean(System.getProperty(PREFIX + "requireReadonly", "true"));
        requireDifferentLayout = Boolean.parseBoolean(System.getProperty(PREFIX + "requireDifferentLayout", "false"));
        expectedHostFingerprint = System.getProperty(PREFIX + "expectedHostFingerprint", "");
        if (requireDifferentLayout && (!requireAdopt || expectedHostFingerprint.isBlank()))
            throw new IllegalArgumentException("Different-layout challenge requires host fingerprint and adoption");
        rejectPattern = Pattern.compile(System.getProperty(PREFIX + "rejectPattern", "(?is).*(orderguard|序衡).*"));
        int timeout = Integer.getInteger(PREFIX + "timeoutSeconds", 180);
        if (timeout < 30 || timeout > 600) throw new IllegalArgumentException("Timeout must be 30..600 seconds");
        timeoutNanos = timeout * 1_000_000_000L;
        emit("probe-started", Map.of("targetEntries", targetEntries, "server", server,
                "requireAdopt", requireAdopt, "requireContentAvailable", requireContentAvailable,
                "requireReadonly", requireReadonly, "requireDifferentLayout", requireDifferentLayout,
                "expectedHostFingerprint", expectedHostFingerprint));
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void loggingIn(ClientPlayerNetworkEvent.LoggingIn event) throws Exception {
        if (complete) return;
        Map<String, Object> observation = snapshot();
        loginEvents.add(observation);
        emit("forge-logging-in-observed", Map.of("entry", loginEvents.size(), "layout", observation));
        try { checkAdoption(observation); }
        catch (AssertionError error) { finish(false, error.getMessage(), Map.of("loginLayout", observation)); }
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft minecraft = Minecraft.m_91087_();
        try {
            if (complete) {
                if (++exitTicks == 20) minecraft.m_91395_();
                return;
            }
            ticks++;
            if (System.nanoTime() - startedNanos > timeoutNanos) {
                finish(false, "Client observation timed out", Map.of("screen", screenState(minecraft.f_91080_)));
                return;
            }
            if (localBeforeConnection == null && installed() && entries.isEmpty() && !observedEntry && !reconnecting) {
                Map<String, Object> initial = snapshot();
                if (initial.get("lastAdopt") == null && "READY".equals(initial.get("layoutStatus"))) {
                    localBeforeConnection = initial;
                    if (requireDifferentLayout && expectedHostFingerprint.equals(initial.get("fingerprint")))
                        throw new AssertionError("Different-layout challenge started with the host fingerprint");
                    emit("local-before-connection", initial);
                }
            }
            if (reconnecting) {
                observeClearAndReconnect(minecraft);
                return;
            }
            if (minecraft.f_91074_ != null && minecraft.f_91073_ != null && minecraft.m_91403_() != null) {
                if (expected.equals("rejected")) {
                    finish(false, "A client expected to be rejected entered the world", snapshot());
                    return;
                }
                observeEntry(minecraft);
                return;
            }
            Map<String, Object> screen = screenState(minecraft.f_91080_);
            if (isDisconnectScreen(minecraft.f_91080_)) {
                if (++disconnectedTicks < 20) return;
                rejectionReason = String.valueOf(screen.get("text"));
                boolean namedRejection = rejectPattern.matcher(rejectionReason).matches();
                Map<String, Object> observation = new LinkedHashMap<>(screen);
                observation.put("rejectionMatches", namedRejection);
                observation.put("layout", snapshot());
                disconnects.add(observation);
                emit("rejected", observation);
                finish(expected.equals("rejected") && !observedEntry && entries.isEmpty() && namedRejection,
                        namedRejection ? "Observed named remote rejection" : "Rejection screen did not identify OrderGuard", observation);
                return;
            }
            disconnectedTicks = 0;
            if (observedEntry) {
                finish(false, "Connection disappeared before stable entry observation", screen);
                return;
            }
            // Installed launcher quick-play normally starts the connection. This only covers
            // an already-loaded title screen if that launcher feature did not run.
            if (ticks >= 100 && !fallbackStarted && minecraft.f_91080_ instanceof TitleScreen
                    && (!requireDifferentLayout || localBeforeConnection != null)) {
                fallbackStarted = true;
                emit("initial-connect-fallback", Map.of("server", server));
                connect(minecraft);
            }
        } catch (Throwable error) {
            Throwable cause = error instanceof InvocationTargetException && error.getCause() != null ? error.getCause() : error;
            cause.printStackTrace();
            try {
                finish(false, cause.getClass().getName() + ": " + cause.getMessage(), Map.of());
            } catch (Throwable outputFailure) {
                outputFailure.printStackTrace();
                failed = true;
                complete = true;
                minecraft.m_91395_();
            }
        }
    }

    private void observeEntry(Minecraft minecraft) throws Exception {
        if (!observedEntry) {
            observedEntry = true;
            enteredTicks = 0;
            contentRequested = false;
            entryObservedLayout = snapshot();
            checkAdoption(entryObservedLayout);
            if (requireAdopt && loginEvents.size() != entries.size() + 1)
                throw new AssertionError("Missing Forge LoggingIn observation before first world tick");
            firstEntries.add(entryObservedLayout);
            emit("entry-observed", Map.of("entry", entries.size() + 1, "layout", entryObservedLayout));
        }
        enteredTicks++;
        if (installed() && !contentRequested && enteredTicks >= 5) {
            Class.forName("com.immortaladdon.orderguard.content.ContentNet").getMethod("query").invoke(null);
            contentRequested = true;
            emit("content-query-sent", Map.of("entry", entries.size() + 1));
        }
        if (enteredTicks < 40) return;
        Map<String, Object> observation = snapshot();
        if (installed() && !Boolean.TRUE.equals(content(observation).get("loaded")) && enteredTicks < 200) return;
        checkHealthy(observation);
        if (installed() && (!entryObservedLayout.get("fingerprint").equals(observation.get("fingerprint"))
                || !entryObservedLayout.get("layoutGeneration").equals(observation.get("layoutGeneration"))
                || !entryObservedLayout.get("frozen").equals(observation.get("frozen"))
                || !java.util.Objects.equals(entryObservedLayout.get("actualTables"),observation.get("actualTables"))))
            throw new AssertionError("Layout generation or fingerprint changed after entering the remote world");
        observation.put("entry", entries.size() + 1);
        observation.put("stableTicks", enteredTicks);
        if (installed()) observation.put("generationStableAfterEntry", true);
        if (!entries.isEmpty() && installed() && !entries.get(0).get("fingerprint").equals(observation.get("fingerprint")))
            throw new AssertionError("Reconnect changed the host layout fingerprint");
        entries.add(observation);
        emit("entry-stable", observation);
        emit("disconnect-requested", Map.of("entry", entries.size(), "layout", observation));
        reconnecting = true;
        disconnectedTicks = 0;
        minecraft.f_91073_.m_7462_();
        minecraft.m_91320_(new TitleScreen());
        minecraft.m_91152_(new TitleScreen());
    }

    private void observeClearAndReconnect(Minecraft minecraft) throws Exception {
        if (minecraft.f_91074_ != null || minecraft.f_91073_ != null || minecraft.m_91403_() != null) {
            disconnectedTicks = 0;
            return;
        }
        if (++disconnectedTicks < 40) return;
        Map<String, Object> cleared = snapshot();
        if (installed()) {
            if(cleared.get("hudSession")!=null)throw new AssertionError("HUD dictionary survived disconnected connection");
            if (!("READY".equals(cleared.get("layoutStatus")) || !requireAdopt && "AUDIT_ONLY".equals(cleared.get("layoutStatus"))))
                throw new AssertionError("Local restoration is not READY");
            if (cleared.get("lastAdopt") != null) throw new AssertionError("Host adoption remains after disconnect");
            Map<String, Object> content = content(cleared);
            if (Boolean.TRUE.equals(content.get("loaded")) || Boolean.TRUE.equals(content.get("editable"))
                    || Boolean.TRUE.equals(content.get("available")))
                throw new AssertionError("Remote content state remains after disconnect");
            if (localBeforeConnection != null && !localBeforeConnection.get("fingerprint").equals(cleared.get("fingerprint")))
                throw new AssertionError("Disconnect did not restore the observed local layout fingerprint");
            if (localBeforeConnection != null && !localBeforeConnection.get("frozen").equals(cleared.get("frozen")))
                throw new AssertionError("Disconnect did not restore all frozen local tables");
            if (localBeforeConnection != null && !java.util.Objects.equals(localBeforeConnection.get("actualTables"),cleared.get("actualTables")))
                throw new AssertionError("Disconnect did not restore the actual local tables");
            if (requireDifferentLayout && (localBeforeConnection == null
                    || expectedHostFingerprint.equals(cleared.get("fingerprint"))))
                throw new AssertionError("Disconnect did not restore the distinct pre-connection layout");
        }
        disconnects.add(cleared);
        emit("clear-before-reconnect", cleared);
        if (entries.size() == targetEntries) {
            finish(true, "All expected entries and final local restoration were observed", Map.of());
            return;
        }
        reconnecting = false;
        observedEntry = false;
        entryObservedLayout = null;
        contentRequested = false;
        enteredTicks = disconnectedTicks = 0;
        emit("reconnect-started", Map.of("nextEntry", entries.size() + 1, "server", server));
        connect(minecraft);
    }

    private static void connect(Minecraft minecraft) {
        String server = System.getProperty(PREFIX + "server");
        ConnectScreen.m_278792_(new TitleScreen(), minecraft, ServerAddress.m_171864_(server),
                new ServerData("ArchitectureValidation", server, false), false);
    }

    private void checkHealthy(Map<String, Object> observation) {
        if (!installed()) {
            if (requireAdopt || requireContentAvailable)
                throw new AssertionError("OrderGuard is absent although layout/content observations are required");
            return;
        }
        String status = String.valueOf(observation.get("layoutStatus"));
        if (status.equals("FAILED") || status.equals("DRIFTED") || status.equals("PREPARING"))
            throw new AssertionError("Unhealthy client layout state: " + status);
        checkAdoption(observation);
        Map<String, Object> state = content(observation);
        if (!Boolean.TRUE.equals(state.get("loaded"))) throw new AssertionError("No content query reply was received");
        if (requireReadonly && Boolean.TRUE.equals(state.get("editable")))
            throw new AssertionError("Non-operator client unexpectedly has content edit permission");
        if (requireContentAvailable && !Boolean.TRUE.equals(state.get("available")))
            throw new AssertionError("Expected the real DCR backend to be available");
    }

    private void checkAdoption(Map<String, Object> observation) {
        if (requireAdopt) {
            if (!"READY".equals(observation.get("layoutStatus")))
                throw new AssertionError("Host adoption is not READY after checking the actual tables");
            Object raw = observation.get("lastAdopt");
            if (!(raw instanceof Map<?, ?> adoption) || !Boolean.TRUE.equals(adoption.get("aligned"))
                    || Boolean.TRUE.equals(adoption.get("failed")) || Boolean.TRUE.equals(adoption.get("skipped")))
                throw new AssertionError("Expected an aligned successful login adoption");
            if (!expectedHostFingerprint.isBlank() && !expectedHostFingerprint.equals(observation.get("fingerprint")))
                throw new AssertionError("Observed layout differs from the server fingerprint");
            if (requireDifferentLayout && (localBeforeConnection == null
                    || localBeforeConnection.get("fingerprint").equals(observation.get("fingerprint"))))
                throw new AssertionError("Login did not adopt a layout different from the captured local layout");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> content(Map<String, Object> observation) {
        return (Map<String, Object>) observation.getOrDefault("content", Map.of());
    }

    private static boolean installed() { return ModList.get().isLoaded("orderguard"); }

    private static Object call(Object object, String method) throws Exception {
        return object.getClass().getMethod(method).invoke(object);
    }

    private static Map<String, Object> snapshot() throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderguardInstalled", installed());
        if (!installed()) return result;
        try {
            Object hud=Class.forName("com.immortaladdon.orderguard.debuff.DebuffNetwork").getMethod("client").invoke(null);
            result.put("hudSession",hud==null?null:Map.of("token",call(hud,"token").toString(),"generation",call(hud,"generation").toString()));
        }catch(ClassNotFoundException olderRelease){ }
        // There is deliberately no static OrderGuard linkage: the same helper must run
        // with OrderGuard missing so a transport rejection can be observed honestly.
        Object state = Class.forName("com.immortaladdon.orderguard.OrderGuard").getMethod("checkedState").invoke(null);
        for (String key : List.of("layoutGeneration", "stateRevision", "operationId", "phase", "fingerprint", "label", "serverActive"))
            result.put(key, call(state, key));
        result.put("layoutStatus", String.valueOf(call(state, "status")));
        result.put("stateClass", state.getClass().getName());
        result.put("frozen", call(state, "frozen"));
        if ("READY".equals(result.get("layoutStatus"))) {
            Map<String, Object> actual = actualTables();
            Map<?, ?> frozen = (Map<?, ?>) result.get("frozen");
            for (var entry : frozen.entrySet())
                if (!entry.getValue().equals(actual.get(entry.getKey())))
                    throw new AssertionError("Published layout differs from actual table " + entry.getKey());
            result.put("actualTables", actual);
            result.put("actualTablesMatchPublished", true);
        }
        result.put("coreProfile", call(call(state, "coreProfile"), "id"));
        Object adoption = call(state, "lastAdopt");
        if (adoption == null) result.put("lastAdopt", null);
        else {
            Map<String, Object> values = new LinkedHashMap<>();
            for (Field field : adoption.getClass().getFields())
                if (!Modifier.isStatic(field.getModifiers())) values.put(field.getName(), field.get(adoption));
            result.put("lastAdopt", values);
        }
        Class<?> client = Class.forName("com.immortaladdon.orderguard.content.ContentClientState");
        Map<String, Object> content = new LinkedHashMap<>();
        for (String field : List.of("loaded", "editable", "available", "revision", "message"))
            content.put(field, client.getField(field).get(null));
        Object contentState = client.getField("state").get(null);
        Map<String, Integer> masks = new LinkedHashMap<>();
        for (String profession : List.of("LEIYU", "LEIHAI", "JITING", "XINGSHU", "MOJIAN"))
            masks.put(profession, (Integer) contentState.getClass().getMethod("mask", String.class).invoke(contentState, profession));
        content.put("masks", masks);
        content.put("readOnly", !Boolean.TRUE.equals(content.get("editable")));
        result.put("content", content);
        return result;
    }

    private static Map<String, Object> actualTables() throws Exception {
        Map<String, Object> actual = new LinkedHashMap<>();
        Class<?> managed = Class.forName("com.immortaladdon.orderguard.table.ManagedTable");
        Object tables = Class.forName("com.immortaladdon.orderguard.table.Tables").getMethod("all").invoke(null);
        for (Object table : (Iterable<?>) tables) {
            String id = (String) managed.getMethod("id").invoke(table);
            synchronized (managed.getMethod("monitor").invoke(table)) {
                Object snapshot = managed.getMethod("snapshot", boolean.class, List.class).invoke(table, false, new ArrayList<>());
                List<?> entries = (List<?>) snapshot.getClass().getField("entries").get(snapshot);
                if (snapshot.getClass().getField("rawSize").getInt(snapshot) != entries.size())
                    throw new AssertionError("Actual table has holes: " + id);
                for (int index = 0; index < entries.size(); index++) {
                    Object entry = entries.get(index);
                    Object element = entry.getClass().getField("element").get(entry);
                    if (entry.getClass().getField("index").getInt(entry) != index
                            || entry.getClass().getField("ordinal").getInt(entry) != index
                            || element instanceof Enum<?> value && value.ordinal() != index)
                        throw new AssertionError("Actual table index/ordinal mismatch: " + id + " at " + index);
                }
                actual.put(id, call(snapshot, "keys"));
            }
        }
        return actual;
    }

    private static boolean isDisconnectScreen(Screen screen) {
        if (screen == null) return false;
        String name = screen.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        return name.contains("disconnect") || name.contains("modmismatch");
    }

    private static Map<String, Object> screenState(Screen screen) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("class", screen == null ? "none" : screen.getClass().getName());
        List<String> text = new ArrayList<>();
        if (screen != null) {
            for (Class<?> type = screen.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || !Component.class.isAssignableFrom(field.getType())) continue;
                    try {
                        field.setAccessible(true);
                        Object value = field.get(screen);
                        if (value instanceof Component component && !component.getString().isBlank()) text.add(component.getString());
                    } catch (ReflectiveOperationException | RuntimeException inaccessible) {
                        text.add("[unreadable component " + field.getName() + "]");
                    }
                }
                // Forge renders individual missing/incompatible channels in a list;
                // its generic Component reason alone can omit the actual mod ID.
                // Read only that list, never all installed/present mod IDs, so an
                // unrelated failure cannot accidentally satisfy the rejection check.
                if (type.getName().equals("net.minecraftforge.client.gui.ModMismatchDisconnectedScreen")) {
                    Map<String, String> mismatch = new LinkedHashMap<>();
                    for (String name : List.of("missingModData", "mismatchedModData")) {
                        try {
                            Field field = type.getDeclaredField(name);
                            field.setAccessible(true);
                            String value = String.valueOf(field.get(screen));
                            mismatch.put(name, value);
                            text.add(name + "=" + value);
                        } catch (ReflectiveOperationException | RuntimeException inaccessible) {
                            mismatch.put(name, "unreadable");
                        }
                    }
                    result.put("forgeMismatch", mismatch);
                }
            }
        }
        result.put("text", String.join("\n", text));
        return result;
    }

    private void finish(boolean success, String message, Map<String, Object> detail) throws Exception {
        if (complete) return;
        if (!success) { failed = true; failure = message; }
        complete = true;
        Map<String, Object> result = new LinkedHashMap<>(detail);
        result.put("message", message);
        result.put("entryCount", entries.size());
        result.put("entries", entries);
        result.put("disconnects", disconnects);
        result.put("loginEvents", loginEvents);
        result.put("firstEntries", firstEntries);
        result.put("differentLayoutChallenge", requireDifferentLayout);
        result.put("expectedHostFingerprint", expectedHostFingerprint);
        result.put("rejectionReason", rejectionReason);
        if (localBeforeConnection != null) result.put("localBeforeConnection", localBeforeConnection);
        if (failed) result.put("error", failure);
        emit("result", result);
    }

    private void emit(String event, Map<String, Object> detail) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        result.putAll(detail);
        result.put("schemaVersion", 1);
        result.put("event", event);
        result.put("status", failed ? "FAIL" : "PASS");
        result.put("timestamp", Instant.now().toString());
        result.put("elapsedMillis", (System.nanoTime() - startedNanos) / 1_000_000L);
        result.put("expected", expected);
        result.put("runId", System.getProperty(PREFIX + "runId", ""));
        Files.writeString(root.resolve("architecture-client-events.jsonl"), JSON.toJson(result) + "\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        Path temporary = root.resolve("architecture-client-latest.json.tmp");
        Files.writeString(temporary, PRETTY.toJson(result) + "\n");
        Files.move(temporary, root.resolve("architecture-client-latest.json"), StandardCopyOption.REPLACE_EXISTING);
    }
}
