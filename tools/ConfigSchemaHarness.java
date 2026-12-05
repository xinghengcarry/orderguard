import com.google.gson.JsonParser;
import com.immortaladdon.orderguard.OrderGuardConfig;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual configuration I/O in a temporary directory, never the instance config. */
public final class ConfigSchemaHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]).toAbsolutePath();
        Files.createDirectories(root);
        Path directory = Files.createTempDirectory(root, "run-");
        Path file = directory.resolve("legacy.json");
        String legacy = "{\"semanticTalentOrder\":false,\"dlcOrder\":[\"LEIYU\",\"STELLAR_AXIS\"],"
                + "\"pins\":{\"talent\":[\"符号\"],\"extension\":[\"retained\"]},\"tables\":{\"debuff\":\"audit\",\"talent\":\"off\"},"
                + "\"futurePlugin\":{\"enabled\":true,\"array\":[1,2,3]}}";
        Files.writeString(file, legacy, StandardCharsets.UTF_8);
        byte[] original = Files.readAllBytes(file);
        OrderGuardConfig menu = OrderGuardConfig.read(file);
        check(Arrays.equals(Files.readAllBytes(file), original), "menu read does not migrate");
        check(!Files.exists(directory.resolve("legacy.json.schema0.bak")), "menu read creates no backup");
        OrderGuardConfig loaded = OrderGuardConfig.load(file);
        check(Arrays.equals(Files.readAllBytes(directory.resolve("legacy.json.schema0.bak")), original), "migration backs up exact original bytes");
        check(JsonParser.parseString(Files.readString(file)).getAsJsonObject().get("schemaVersion").getAsInt() == OrderGuardConfig.SCHEMA_VERSION, "migration writes current schema");
        check(!loaded.semanticTalentOrder && loaded.dlcOrder.equals(List.of("LEIYU", "STELLAR_AXIS")), "sort semantics survive migration");
        check(loaded.pins.get("talent").equals(List.of("符号")) && loaded.pins.get("extension").equals(List.of("retained")), "known and extension pins survive");
        check(loaded.modeOf("talent").equals("off") && loaded.modeOf("debuff").equals("audit"), "table policies survive");
        check(loaded.toJson().getAsJsonObject("futurePlugin").getAsJsonArray("array").size() == 3, "unknown extension survives");
        byte[] migrated = Files.readAllBytes(file);
        OrderGuardConfig.load(file);
        check(Arrays.equals(migrated, Files.readAllBytes(file)), "current schema load is idempotent");
        try (var files = Files.list(directory)) {
            check(files.filter(path -> path.getFileName().toString().contains("schema0")).count() == 1, "backup created once");
        }
        check(!loaded.diagnostics().isEmpty(), "missing defaults and migration have diagnostics");
        Path schema1=directory.resolve("hud-schema1.json");
        String oldHud="{\"schemaVersion\":1,\"enabled\":false,\"reorder\":false,\"adoptHostLayout\":false}";
        Files.writeString(schema1,oldHud);
        var hud=OrderGuardConfig.load(schema1);
        check(!hud.enabled&&!hud.reorder&&!hud.adoptHostLayout&&hud.debuffDisplaySort,"schema1 management switches retained with independent HUD defaults");
        check(Files.readString(schema1.resolveSibling("hud-schema1.json.schema1.bak")).equals(oldHud),"schema1 exact backup");
        hud.debuffDisplayOrder=List.of("immortal:burning","leiyu:thunder");hud.debuffGroupOrder=List.of("leiyu","immortal");hud.saveChecked(schema1);
        check(OrderGuardConfig.read(schema1).debuffDisplayOrder.equals(hud.debuffDisplayOrder)&&OrderGuardConfig.read(schema1).debuffGroupOrder.equals(hud.debuffGroupOrder),"HUD display preferences survive read and write");
        OrderGuardConfig copy = loaded.copy();
        copy.toJson().getAsJsonObject("futurePlugin").addProperty("mutated", true);
        check(!loaded.toJson().getAsJsonObject("futurePlugin").has("mutated"), "extension query is an independent copy");
        Path future = directory.resolve("future.json");
        String futureText = "{\"schemaVersion\":99,\"reorder\":true,\"newMeaning\":[1,2]}";
        Files.writeString(future, futureText);
        OrderGuardConfig unknown = OrderGuardConfig.load(future);
        check(unknown.readOnly() && !unknown.enabled && !unknown.reorder, "future schema fails safe without assuming semantics");
        check(Files.readString(future).equals(futureText), "future schema is not rewritten");
        try { unknown.saveChecked(future); throw new AssertionError("future schema overwritten"); }
        catch (java.io.IOException expected) { check(Files.readString(future).equals(futureText), "future save explicitly refused"); }
        for (String invalid : List.of("\"true\"", "1", "null", "{}", "[]")) {
            Path bad = directory.resolve("boolean-" + checks + ".json");
            String text = "{\"schemaVersion\":1,\"reorder\":" + invalid + "}";
            Files.writeString(bad, text);
            try { OrderGuardConfig.read(bad); throw new AssertionError("invalid boolean accepted"); }
            catch (IllegalStateException expected) { check(Files.readString(bad).equals(text), "invalid menu read retains source: " + invalid); }
            OrderGuardConfig safe = OrderGuardConfig.load(bad);
            check(!safe.reorder && Files.readString(bad.resolveSibling(bad.getFileName() + ".bad")).equals(text), "invalid load keeps bad backup and disables writes");
        }
        for (String invalid : List.of("-1", "1.5", "\"1\"", "true", "null")) {
            Files.writeString(file, "{\"schemaVersion\":" + invalid + "}");
            try { OrderGuardConfig.read(file); throw new AssertionError("invalid schema accepted"); }
            catch (IllegalStateException expected) { check(true, "invalid schema refused: " + invalid); }
        }
        checkInvalidPins(directory);
        checkDegradationDiagnostics(directory);
        checkMigrationBackups(directory);
        checkFailedBackups(directory);
        checkInvalidUtf8(directory);
        checkConcurrentMigrationEdits(directory);
        checkCooperativeSaveSerialization(directory);
        checkSingleSourceRead(directory);
        Path missing = directory.resolve("new.json");
        OrderGuardConfig created = OrderGuardConfig.load(missing);
        check(!created.readOnly() && created.reorder && OrderGuardConfig.read(missing).reorder,
                "missing configuration creates readable current defaults");
        System.out.println("CONFIG SCHEMA PASS (" + checks + " checks)");
        System.out.println("Case directory: " + directory.getFileName());
    }

    private static void checkInvalidPins(Path directory) throws Exception {
        for (String invalid : List.of("null", "true", "1", "\"text\"", "[]"))
            rejectPins(directory, invalid, "pins");
        for (String invalid : List.of("null", "true", "1", "\"text\"", "{}"))
            rejectPins(directory, "{\"talent\":" + invalid + "}", "pins.talent");
        for (String invalid : List.of("null", "true", "1", "{}", "[]"))
            rejectPins(directory, "{\"talent\":[\"first\"," + invalid + ",\"last\"]}", "pins.talent[1]");
    }

    private static void rejectPins(Path directory, String pins, String field) throws Exception {
        Path file = directory.resolve("pins-" + checks + ".json");
        String text = "{\"schemaVersion\":1,\"pins\":" + pins + "}";
        Files.writeString(file, text);
        try { OrderGuardConfig.read(file); throw new AssertionError("invalid pins accepted: " + pins); }
        catch (IllegalStateException expected) {
            check(Files.readString(file).equals(text), "invalid pins menu query leaves source intact");
        }
        OrderGuardConfig safe = OrderGuardConfig.load(file);
        check(!safe.reorder, "invalid pins cannot silently enable an unpinned reorder");
        check(Files.readString(file.resolveSibling(file.getFileName() + ".bad")).equals(text),
                "invalid pins are backed up exactly");
        check(hasDiagnostic(safe, field), "invalid pins diagnostic identifies the rejected field");
    }

    private static void checkDegradationDiagnostics(Path directory) throws Exception {
        Path file = directory.resolve("degradation.json");
        for (String invalid : List.of("-1", "1.5", "\"20\"", "null")) {
            Files.writeString(file, "{\"schemaVersion\":1,\"watchdogTicks\":" + invalid + ",\"reorder\":false}");
            OrderGuardConfig config = OrderGuardConfig.read(file);
            check(config.watchdogTicks == 600 && !config.reorder && hasDiagnostic(config, "watchdogTicks 无效"),
                    "invalid watchdog is locally defaulted and diagnosed: " + invalid);
        }
        for (String invalid : List.of("null", "true", "1", "{}", "[]", "\"auidt\"")) {
            Files.writeString(file, "{\"schemaVersion\":1,\"tables\":{\"profession\":\"off\",\"talent\":" + invalid + "}}");
            OrderGuardConfig config = OrderGuardConfig.read(file);
            check(config.modeOf("talent").equals("audit") && config.modeOf("profession").equals("off")
                            && hasDiagnostic(config, "tables.talent"),
                    "invalid table mode preserves other table policies and has a diagnostic: " + invalid);
        }
        Files.writeString(file, "{\"schemaVersion\":1,\"tables\":false}");
        OrderGuardConfig config = OrderGuardConfig.read(file);
        check(config.tableModes.values().stream().allMatch("audit"::equals) && hasDiagnostic(config, "tables 格式无效"),
                "invalid table object audits all tables and reports why");
        check(config.copy().diagnostics().equals(config.diagnostics()), "copy retains degradation diagnostics");
        try { config.diagnostics().clear(); throw new AssertionError("diagnostics were mutable"); }
        catch (UnsupportedOperationException expected) { check(true, "diagnostic snapshot is immutable"); }
    }

    private static void checkMigrationBackups(Path directory) throws Exception {
        Path file = directory.resolve("migration-collision.json");
        Path first = file.resolveSibling(file.getFileName() + ".schema0.bak");
        byte[] older = "{\"reorder\":false,\"old\":true}".getBytes(StandardCharsets.UTF_8);
        byte[] current = "{\"semanticTalentOrder\":false,\"dlcOrder\":[\"LEIYU\"]}".getBytes(StandardCharsets.UTF_8);
        Files.write(first, older);
        Files.write(file, current);
        OrderGuardConfig config = OrderGuardConfig.load(file);
        check(Arrays.equals(Files.readAllBytes(first), older), "migration never overwrites an earlier schema0 backup");
        String hash = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(current));
        Path matching = file.resolveSibling(file.getFileName() + ".schema0-" + hash.substring(0, 16) + ".bak");
        check(Arrays.equals(Files.readAllBytes(matching), current), "changed legacy input gets its own exact backup");
        check(!config.readOnly() && !config.semanticTalentOrder && config.dlcOrder.equals(List.of("LEIYU")),
                "backup name collision does not lose valid legacy preferences");
        Files.write(file, current);
        OrderGuardConfig.load(file);
        try (var paths = Files.list(directory)) {
            check(paths.filter(path -> path.getFileName().toString().startsWith(file.getFileName() + ".schema0")).count() == 2,
                    "identical legacy input reuses its existing exact backup");
        }

        Path blocked = directory.resolve("migration-blocked.json");
        Files.write(blocked, current);
        Files.createDirectory(blocked.resolveSibling(blocked.getFileName() + ".schema0.bak"));
        config = OrderGuardConfig.load(blocked);
        check(Arrays.equals(Files.readAllBytes(blocked), current), "unreadable backup destination leaves legacy source intact");
        check(!config.reorder && config.readOnly() && hasDiagnostic(config, "迁移未确认完成"),
                "migration I/O failure is diagnosed and prohibits reorder and later writes");
        assertProtectedCopy(config, blocked, current);
        OrderGuardConfig reread = OrderGuardConfig.read(blocked);
        check(Arrays.equals(Files.readAllBytes(blocked), current), "menu reread after migration failure leaves legacy source intact");
        for (OrderGuardConfig pending : List.of(reread, reread.copy())) {
            try { pending.saveChecked(blocked); throw new AssertionError("unmigrated schema0 source was overwritten"); }
            catch (java.io.IOException expected) {
                check(Arrays.equals(Files.readAllBytes(blocked), current) && expected.getMessage().contains("迁移"),
                        "menu reread and copy cannot bypass required migration backup");
            }
        }

        Path denied = directory.resolve("migration-permission.json");
        Files.write(denied, current);
        Path deniedBackup = denied.resolveSibling(denied.getFileName() + ".schema0.bak");
        config = guardedLoad(denied, new IoGuard(deniedBackup, null, null));
        check(config.readOnly() && !config.reorder && Arrays.equals(Files.readAllBytes(denied), current)
                        && !Files.exists(denied.resolveSibling(denied.getFileName() + ".bad")),
                "migration permission failure remains a migration failure and preserves the source");

        Path failedWrite = directory.resolve("migration-write.json");
        Files.write(failedWrite, current);
        Path migrationBackup = failedWrite.resolveSibling(failedWrite.getFileName() + ".schema0.bak");
        config = guardedLoad(failedWrite, new IoGuard(failedWrite, migrationBackup, null));
        check(config.readOnly() && !config.reorder && Arrays.equals(Files.readAllBytes(failedWrite), current)
                        && Arrays.equals(Files.readAllBytes(migrationBackup), current),
                "migration write failure leaves exact legacy source and backup available");
    }

    private static void checkFailedBackups(Path directory) throws Exception {
        Path file = directory.resolve("bad-backup-denied.json");
        byte[] bad = "{broken original".getBytes(StandardCharsets.UTF_8);
        Files.write(file, bad);
        Path backup = file.resolveSibling(file.getFileName() + ".bad");
        OrderGuardConfig config = guardedLoad(file, new IoGuard(backup, null, null));
        check(Arrays.equals(Files.readAllBytes(file), bad) && !Files.exists(backup),
                "backup failure never replaces the only bad source with defaults");
        check(config.readOnly() && !config.reorder && hasDiagnostic(config, "坏配置备份失败"),
                "backup failure returns a diagnosed read-only safe configuration");
        assertProtectedCopy(config, file, bad);

        Path failedSave = directory.resolve("fallback-write.json");
        Files.write(failedSave, bad);
        Path saved = failedSave.resolveSibling(failedSave.getFileName() + ".bad");
        config = guardedLoad(failedSave, new IoGuard(failedSave, saved, null));
        check(config.readOnly() && !config.reorder && hasDiagnostic(config, "安全配置写入未确认完成")
                        && Arrays.equals(Files.readAllBytes(saved), bad),
                "fallback save failure retains bad backup and returns a read-only diagnostic result");
        try (var paths = Files.list(directory)) {
            check(paths.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")),
                    "failed atomic writes do not leave temporary files");
        }

        Path collision = directory.resolve("bad-collision.json");
        Path first = collision.resolveSibling(collision.getFileName() + ".bad");
        byte[] older = "first bad configuration".getBytes(StandardCharsets.UTF_8);
        Files.write(first, older);
        Files.write(collision, bad);
        config = OrderGuardConfig.load(collision);
        check(!config.reorder && Arrays.equals(Files.readAllBytes(first), older), "later bad input never overwrites an existing .bad file");
        try (var paths = Files.list(directory)) {
            List<Path> backups = paths.filter(path -> path.getFileName().toString().startsWith(collision.getFileName() + ".bad-")).toList();
            check(backups.size() == 1 && Arrays.equals(Files.readAllBytes(backups.get(0)), bad),
                    "later bad input has a separate exact backup");
        }
    }

    private static void assertProtectedCopy(OrderGuardConfig config, Path file, byte[] source) throws Exception {
        OrderGuardConfig copy = config.copy();
        check(copy.readOnly() && !copy.reorder && !copy.toJson().get("reorder").getAsBoolean()
                        && copy.diagnostics().equals(config.diagnostics()),
                "copy preserves protected source state, safe fields, and diagnostics");
        for (OrderGuardConfig protectedConfig : List.of(config, copy)) {
            try { protectedConfig.saveChecked(file); throw new AssertionError("protected source was overwritten"); }
            catch (java.io.IOException expected) {
                check(Arrays.equals(Files.readAllBytes(file), source), "protected source survives later save attempts");
            }
        }
    }

    private static void checkInvalidUtf8(Path directory) throws Exception {
        Path file = directory.resolve("invalid-utf8.json");
        byte[] bad = new byte[] { '{', '"', 'x', '"', ':', '"', (byte) 0xc3, '(', '"', '}' };
        Files.write(file, bad);
        OrderGuardConfig config = OrderGuardConfig.load(file);
        check(!config.reorder && hasDiagnostic(config, "MalformedInputException"),
                "invalid UTF8 is refused instead of silently replacing bytes");
        check(Arrays.equals(Files.readAllBytes(file.resolveSibling(file.getFileName() + ".bad")), bad),
                "invalid UTF8 backup retains the exact original bytes");
    }

    private static void checkSingleSourceRead(Path directory) throws Exception {
        Path file = directory.resolve("single-read.json");
        byte[] original = "{\"semanticTalentOrder\":false,\"marker\":\"same snapshot\"}".getBytes(StandardCharsets.UTF_8);
        Files.write(file, original);
        IoGuard guard = new IoGuard(null, null, file);
        OrderGuardConfig config = guardedLoad(file, guard);
        check(!config.readOnly() && !config.semanticTalentOrder && guard.sourceReads == 2,
                "parsing and backup share original bytes; one additional source read validates ownership before commit");
        check(Arrays.equals(Files.readAllBytes(file.resolveSibling(file.getFileName() + ".schema0.bak")), original),
                "migration backs up the exact bytes used by the parser");
    }

    @SuppressWarnings("removal")
    private static void checkConcurrentMigrationEdits(Path directory) throws Exception {
        String legacy = "{\"semanticTalentOrder\":false,\"marker\":\"old-value\"}";
        String current = "{\"schemaVersion\":1,\"enabled\":false,\"reorder\":false,\"marker\":\"new-editor-save\"}";
        String sameSizeLegacy = "{\"semanticTalentOrder\":true ,\"marker\":\"new-value\"}";
        check(legacy.getBytes(StandardCharsets.UTF_8).length == sameSizeLegacy.getBytes(StandardCharsets.UTF_8).length,
                "same-size edit fixture has identical byte length");
        for (boolean duringStaging : List.of(false, true)) {
            Path file = directory.resolve(duringStaging ? "migration-race-staging.json" : "migration-race-backup.json");
            Files.writeString(file, legacy, StandardCharsets.UTF_8);
            var modified = Files.getLastModifiedTime(file);
            String update = duringStaging ? sameSizeLegacy : current;
            Path backup = file.resolveSibling(file.getFileName() + ".schema0.bak");
            boolean[] injected = {false};
            SecurityManager guard = new SecurityManager() {
                @Override public void checkPermission(java.security.Permission permission) { }
                @Override public void checkWrite(String candidate) {
                    Path target = Path.of(candidate).toAbsolutePath().normalize();
                    boolean staging = target.getParent().equals(file.toAbsolutePath().getParent())
                            && target.getFileName().toString().startsWith("orderguard-")
                            && target.getFileName().toString().endsWith(".tmp")
                            && StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                            frame.getClassName().equals("java.nio.file.Files") && frame.getMethodName().equals("writeString")));
                    if (!injected[0] && (duringStaging ? staging : target.equals(backup.toAbsolutePath()))) {
                        injected[0] = true;
                        try {
                            Files.writeString(file, update, StandardCharsets.UTF_8);
                            Files.setLastModifiedTime(file, modified);
                        } catch (java.io.IOException failure) { throw new RuntimeException(failure); }
                    }
                }
            };
            OrderGuardConfig config = guardedLoad(file, guard);
            check(injected[0] && Files.readString(file).equals(update),
                    "migration preserves concurrent source edit at " + (duringStaging ? "staging" : "backup"));
            check(Files.getLastModifiedTime(file).equals(modified), "byte validation does not rely on source modification time");
            check(config.readOnly() && !config.reorder && hasDiagnostic(config, "源文件在迁移读取后已变化"),
                    "changed source returns diagnosed read-only configuration with reordering disabled");
            check(Files.readString(backup).equals(legacy) && !Files.exists(file.resolveSibling(file.getFileName() + ".bad")),
                    "migration retains originally parsed bytes and never reclassifies the new source as corrupt");
            assertProtectedCopy(config, file, update.getBytes(StandardCharsets.UTF_8));
            try (var paths = Files.list(directory)) {
                check(paths.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")),
                        "rejected migration removes its staged output");
            }
            OrderGuardConfig reread = OrderGuardConfig.load(file);
            check(!reread.readOnly() && (duringStaging ? reread.semanticTalentOrder : !reread.enabled && !reread.reorder),
                    "later lifecycle load honors the newer valid source");
        }
    }

    @SuppressWarnings("removal")
    private static void checkCooperativeSaveSerialization(Path directory) throws Exception {
        Path file = directory.resolve("migration-cooperative-save.json");
        Files.writeString(file, "{\"marker\":\"legacy\"}");
        Path backup = file.resolveSibling(file.getFileName() + ".schema0.bak");
        OrderGuardConfig editor = OrderGuardConfig.defaults(); editor.enabled = false; editor.reorder = false;
        java.util.concurrent.CountDownLatch attempted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Throwable> writerFailure = new java.util.concurrent.atomic.AtomicReference<>();
        Thread writer = new Thread(() -> {
            attempted.countDown();
            try { editor.saveChecked(file); } catch (Throwable failure) { writerFailure.set(failure); }
        }, "config-cooperative-writer");
        boolean[] blocked = {false}, injected = {false};
        SecurityManager guard = new SecurityManager() {
            @Override public void checkPermission(java.security.Permission permission) { }
            @Override public void checkWrite(String candidate) {
                if (!injected[0] && Path.of(candidate).toAbsolutePath().normalize().equals(backup.toAbsolutePath())) {
                    injected[0] = true; writer.start();
                    try {
                        if (!attempted.await(3, java.util.concurrent.TimeUnit.SECONDS)) throw new AssertionError("writer did not start");
                        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
                        while (writer.getState() != Thread.State.BLOCKED && writer.isAlive() && System.nanoTime() < deadline) Thread.yield();
                        blocked[0] = writer.getState() == Thread.State.BLOCKED;
                    } catch (InterruptedException failure) { throw new RuntimeException(failure); }
                }
            }
        };
        OrderGuardConfig migrated = guardedLoad(file, guard);
        writer.join(3000);
        check(injected[0] && blocked[0], "cooperative save waits for lifecycle migration's shared process-local lock");
        check(!writer.isAlive() && writerFailure.get() == null && !migrated.readOnly(),
                "migration and the queued cooperative save both finish successfully");
        OrderGuardConfig latest = OrderGuardConfig.read(file);
        check(!latest.enabled && !latest.reorder, "queued cooperative save wins after migration without a stale migration overwrite");
    }

    private static boolean hasDiagnostic(OrderGuardConfig config, String text) {
        return config.diagnostics().stream().anyMatch(detail -> detail.contains(text));
    }

    @SuppressWarnings("removal")
    private static OrderGuardConfig guardedLoad(Path file, SecurityManager guard) {
        SecurityManager previous = System.getSecurityManager();
        System.setSecurityManager(guard);
        try { return OrderGuardConfig.load(file); }
        finally { System.setSecurityManager(previous); }
    }

    /** Java 17-only process-local failure injection; it never changes filesystem permissions. */
    @SuppressWarnings("removal")
    private static final class IoGuard extends SecurityManager {
        private final Path deniedWrite;
        private final Path writeAfterExists;
        private final Path singleRead;
        private int sourceReads;

        private IoGuard(Path deniedWrite, Path writeAfterExists, Path singleRead) {
            this.deniedWrite = deniedWrite;
            this.writeAfterExists = writeAfterExists;
            this.singleRead = singleRead;
        }

        @Override public void checkPermission(java.security.Permission permission) { }

        @Override public void checkWrite(String file) {
            if (same(file, deniedWrite) && (writeAfterExists == null || Files.exists(writeAfterExists)))
                throw new SecurityException("injected configuration write failure");
        }

        @Override public void checkRead(String file) {
            if (same(file, singleRead) && StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                    frame.getClassName().equals("java.nio.file.Files") && frame.getMethodName().equals("readAllBytes")))) {
                if (++sourceReads > 2) throw new SecurityException("unexpected extra source read beyond parse and commit validation");
            }
        }

        private static boolean same(String candidate, Path expected) {
            return expected != null && Path.of(candidate).toAbsolutePath().normalize().equals(expected.toAbsolutePath().normalize());
        }
    }
    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
}
