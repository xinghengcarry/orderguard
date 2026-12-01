import com.immortaladdon.orderguard.compat.*;
import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.OrderGuardConfig;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.*;
import org.objectweb.asm.*;

/** 真实 JAR/字节码扫描、修复前证据和提示消费测试；不启动 Minecraft。 */
public final class CompatibilityHarness {
    private static int checks;
    private static final Path OUT = Path.of("build/audit-checks/mechanism-compat-fixtures");
    private static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
    private static boolean has(BytecodeAudit.Scan scan, String code) { return scan.findings.stream().anyMatch(f -> f.code().startsWith(code)); }
    private static Snapshot snapshot(Entry... entries) { return new Snapshot(List.of(entries), entries.length, List.of(), List.of()); }
    private static Entry entry(String key, int index, int ordinal) { return new Entry(key, "", key, index, ordinal); }
    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUT);
        TableEvidence normal = TableEvidence.inspect("profession", snapshot(entry("CORE", 0, 0), entry("B", 1, 1), entry("A", 2, 2)), List.of("CORE"));
        check(normal.findings(normal, key -> List.of()).isEmpty(), "ordinary sort movement is not a conflict");
        TableEvidence bad = TableEvidence.inspect("profession", new Snapshot(List.of(entry("CORE", 0, 0), entry("DLC", 1, 1), entry("LOST", -1, 1)), 2, List.of(), List.of()), List.of("CORE"));
        TableEvidence fixed = TableEvidence.inspect("profession", snapshot(entry("CORE", 0, 0), entry("DLC", 1, 1), entry("LOST", 2, 2)), List.of("CORE"));
        var repaired = bad.findings(fixed, key -> List.of("candidate.jar"));
        check(repaired.stream().anyMatch(f -> f.code().startsWith("ORPHAN") && f.repaired()), "orphan survives as repaired startup evidence");
        check(repaired.stream().anyMatch(f -> f.code().startsWith("ORDINAL") && f.repaired()), "ordinal collision repaired separately");
        check(bad.findings(bad, key -> List.of()).stream().noneMatch(CompatFinding::repaired), "unresolved not reported repaired");
        for (String[] pair : List.of(new String[]{"11", "1"}, new String[]{"1", "11"}, new String[]{"10", "100"})) {
            TableEvidence before = new TableEvidence("profession", List.of(), List.of(), List.of(), List.of(pair[0] + ": A / B"), 0);
            TableEvidence after = new TableEvidence("profession", List.of(), List.of(), List.of(), List.of(pair[1] + ": C / D"), 0);
            check(before.findings(after, key -> List.of()).get(0).repaired(), "ordinal prefix is not same collision " + Arrays.toString(pair));
            after = new TableEvidence("profession", List.of(), List.of(), List.of(), List.of(pair[0] + ": C / D"), 0);
            check(!before.findings(after, key -> List.of()).get(0).repaired(), "same ordinal new members still unresolved");
        }
        TableEvidence duplicate = TableEvidence.inspect("talent", snapshot(entry("same", 0, 0), entry("same", 1, 1)), List.of());
        check(duplicate.findings(duplicate, key -> List.of("A", "B")).get(0).level() == CompatFinding.Level.ERROR, "duplicate talent identity is an error");
        TableEvidence missing = TableEvidence.inspect("talent", snapshot(entry("DLC", 0, 0)), List.of("CORE"));
        check(missing.findings(missing, key -> List.of()).get(0).code().startsWith("MISSING_CORE"), "missing baseline detected");
        TableEvidence holes = TableEvidence.inspect("profession", new Snapshot(List.of(entry("CORE", 0, 0), entry("LOST", -1, 1)), 2, List.of(), List.of()), List.of("CORE"));
        check(holes.holes() == 1, "orphan cannot conceal an actual null slot");
        check(!fixed.orphanKeys().contains("SWORD_GLADIATOR"), "removed profession not created by monitor");
        Path a = fixture("A", "A", "Redirect", "mixins"), b = fixture("B", "B", "Redirect", "mixins");
        var competing = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("A", a), new BytecodeAudit.Archive("B", b)), true);
        check(competing.complete, "valid archives completely scanned");
        check(has(competing, "DUPLICATE_CLASS"), "different same-name class definitions detected");
        check(has(competing, "COMPETING_MIXIN"), "same invocation redirect competition detected");
        check(competing.sources("A").equals(List.of("A")), "reference source gathered without class loading");
        Path c = fixture("C", "SAME", "Inject", "mixins"), d = fixture("D", "SAME", "Inject", "mixins");
        var harmless = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("C", c), new BytecodeAudit.Archive("D", d)), true);
        check(!has(harmless, "DUPLICATE_CLASS"), "identical helper copies do not raise class conflict");
        check(!has(harmless, "COMPETING_MIXIN"), "shared cancellable HEAD injection alone is not a conflict");
        Path e = fixture("E", "SAME", "Overwrite", "mixins"), f = fixture("F", "SAME", "Overwrite", "mixins");
        check(has(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("E", e), new BytecodeAudit.Archive("F", f)), true), "COMPETING_MIXIN"), "overwrite competition detected");
        Path g = fixture("G", "SAME", "Redirect", "client"), h = fixture("H", "SAME", "Redirect", "client");
        check(!has(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("G", g), new BytecodeAudit.Archive("H", h)), false), "COMPETING_MIXIN"), "dedicated server skips client mixins");
        check(has(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("G", g), new BytecodeAudit.Archive("H", h)), true), "COMPETING_MIXIN"), "client includes client mixins");
        Path gatedA = fixture("GatedA", "SAME", "Redirect", "mixins", "custom.Plugin");
        Path gatedB = fixture("GatedB", "SAME", "Redirect", "mixins", "custom.Plugin");
        var conditional = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("GatedA", gatedA), new BytecodeAudit.Archive("GatedB", gatedB)), true);
        check(has(conditional, "REVIEW_MIXIN") && conditional.findings.stream().allMatch(finding -> finding.level() == CompatFinding.Level.INFO)
                && conditional.findings.stream().noneMatch(CompatFinding::needsNotice), "unknown plugin overlap is diagnostic only, without a player notice");
        var incomplete = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("missing", OUT.resolve("missing.jar"))), true);
        check(!incomplete.complete && has(incomplete, "ARCHIVE_SCAN"), "scan failure does not claim clean compatibility");
        // 未安装可选 DLC 与已安装但接口消失须区别。
        byte[] adapter = adapter("gone.Target", List.of("run"), "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V");
        var absent = BytecodeAudit.scan(List.of(), true);
        BytecodeAudit.auditAdapters(absent, List.of(adapter), new BytecodeAudit.Archive("core", c), Map.of("gone/", "gone"), Set.of());
        check(!has(absent, "ADAPTER"), "optional missing DLC is normal");
        BytecodeAudit.auditAdapters(absent, List.of(adapter), new BytecodeAudit.Archive("core", c), Map.of("gone/", "gone"), Set.of("gone"));
        check(has(absent, "ADAPTER"), "loaded DLC with missing adapter target warned");
        var mergedAlias = BytecodeAudit.scan(List.of(), true);
        BytecodeAudit.auditAdapters(mergedAlias, List.of(adapter), new BytecodeAudit.Archive("core", c), Map.of("gone/", "leiyu"), Set.of("thunderwalker"));
        check(has(mergedAlias, "ADAPTER"), "legacy Thunderwalker modid activates leiyu package ownership");
        var legacyAlias = BytecodeAudit.scan(List.of(), true);
        BytecodeAudit.auditAdapters(legacyAlias, List.of(adapter), new BytecodeAudit.Archive("core", c), Map.of("gone/", "thunderwalker"), Set.of("leiyu"));
        check(has(legacyAlias, "ADAPTER"), "merged leiyu modid activates legacy Thunderwalker package ownership");
        byte[] valid = adapter("shared.Helper", List.of("run", "run()V"), "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V");
        var signatures = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("C", c)), true);
        BytecodeAudit.auditAdapters(signatures, List.of(valid), new BytecodeAudit.Archive("core", c), Map.of("shared/", "C"), Set.of("C"));
        check(!has(signatures, "ADAPTER") && signatures.adapterSignatures == 1, "equivalent multi-target selectors accepted");
        byte[] invalid = adapter("shared.Helper", List.of("run"), "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;)V");
        BytecodeAudit.auditAdapters(signatures, List.of(invalid), new BytecodeAudit.Archive("core", c), Map.of("shared/", "C"), Set.of("C"));
        check(has(signatures, "ADAPTER"), "wrong callback return type detected");
        CompatResult result = new CompatResult(true, true, true, "test", List.of("A", "B"), repaired);
        check(result.needsNotice() && result.repaired() == 2 && result.unresolved() == 0, "repaired conflicts still produce startup notice");
        StartupNotice notice = new StartupNotice();
        check(!notice.claim(CompatResult.pending(), true, true), "early title screen does not consume notice");
        check(!notice.claim(result, true, false), "loading overlay delays notice");
        check(!notice.claim(result, false, true), "popup setting respected without consuming notice");
        check(notice.claim(result, true, true), "first suitable screen displays notice");
        check(!notice.claim(result, true, true), "returning to title cannot repeat popup");
        check(!new CompatResult(true, true, true, "test", List.of(), List.of()).needsNotice(), "clean scan has no automatic popup");
        check(!new CompatResult(true, false, true, "test", List.of(), repaired).needsNotice(), "disabled monitor has no popup");
        Path report = OUT.resolve("report.json"); CompatReport.write(report, result);
        JsonObject json = JsonParser.parseString(Files.readString(report)).getAsJsonObject();
        check(json.get("repaired").getAsInt() == 2 && json.getAsJsonArray("findings").size() == 2, "JSON retains repaired evidence and counts");
        try (var files = Files.list(OUT)) { check(files.noneMatch(path -> path.toString().endsWith(".tmp")), "report atomic write cleans temporary files"); }
        Path blocked = OUT.resolve("directory"); Files.createDirectories(blocked);
        try { CompatReport.write(blocked, result); throw new AssertionError("directory overwritten"); }
        catch (java.io.IOException expected) { check(Files.isDirectory(blocked), "report IO failure propagated and original preserved"); }
        OrderGuardConfig config = OrderGuardConfig.defaults(); config.compatibilityMonitor = false; config.showCompatibilityPopup = false;
        config.pins.put("profession", List.of("UNCHANGED")); config.saveChecked(OUT.resolve("config.json"));
        OrderGuardConfig loaded = OrderGuardConfig.read(OUT.resolve("config.json"));
        check(!loaded.compatibilityMonitor && !loaded.showCompatibilityPopup && loaded.pinsOf("profession").equals(List.of("UNCHANGED")), "monitor preferences persist without altering layout pins");
        Files.writeString(OUT.resolve("old-config.json"), "{}");
        loaded = OrderGuardConfig.read(OUT.resolve("old-config.json"));
        check(loaded.compatibilityMonitor && loaded.showCompatibilityPopup, "old config automatically enables monitoring");
        check(Class.forName("com.immortaladdon.orderguard.client.DlcCompatibilityScreen", false, CompatibilityHarness.class.getClassLoader()).getSuperclass().getName().endsWith("OrderGuardScreen"), "notice reuses core UI framework");
        installedScan();
        System.out.println("COMPATIBILITY PASS (" + checks + " checks)");
    }
    private static byte[] helper(String key) {
        ClassWriter writer = new ClassWriter(0); writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "shared/Helper", null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "KEY", "Ljava/lang/String;", null, key).visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run", "()V", null, null);
        method.visitCode(); method.visitInsn(Opcodes.RETURN); method.visitMaxs(0, 0); method.visitEnd(); writer.visitEnd(); return writer.toByteArray();
    }
    private static byte[] mixin(String name, String kind) {
        ClassWriter writer = new ClassWriter(0); writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/" + name, null, "java/lang/Object", null);
        AnnotationVisitor declaration = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor targets = declaration.visitArray("targets"); targets.visit(null, "shared.Helper"); targets.visitEnd(); declaration.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, kind.equals("Overwrite") ? "run" : "hook", "()V", null, null);
        AnnotationVisitor annotation = method.visitAnnotation("Lorg/spongepowered/asm/mixin/" + (kind.equals("Overwrite") ? "" : "injection/") + kind + ";", true);
        if (!kind.equals("Overwrite")) {
            AnnotationVisitor selectors = annotation.visitArray("method"); selectors.visit(null, "run"); selectors.visitEnd();
            if (kind.equals("Inject")) annotation.visit("cancellable", true);
            AnnotationVisitor at = annotation.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
            at.visit("value", kind.equals("Redirect") ? "INVOKE" : "HEAD");
            if (kind.equals("Redirect")) at.visit("target", "Lexample/Factory;get()Ljava/util/List;");
            at.visitEnd();
        }
        annotation.visitEnd(); method.visitCode(); method.visitInsn(Opcodes.RETURN); method.visitMaxs(0, 0); method.visitEnd(); writer.visitEnd(); return writer.toByteArray();
    }
    private static byte[] adapter(String target, List<String> selectors, String descriptor) {
        ClassWriter writer = new ClassWriter(0); writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "fixture/Adapter", null, "java/lang/Object", null);
        AnnotationVisitor declaration = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", false);
        AnnotationVisitor targets = declaration.visitArray("targets"); targets.visit(null, target); targets.visitEnd(); declaration.visitEnd();
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_STATIC, "hook", descriptor, null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        AnnotationVisitor array = inject.visitArray("method"); selectors.forEach(value -> array.visit(null, value)); array.visitEnd(); inject.visitEnd();
        method.visitCode(); method.visitInsn(Opcodes.RETURN); method.visitMaxs(0, 1); method.visitEnd(); writer.visitEnd(); return writer.toByteArray();
    }
    private static Path fixture(String name, String key, String kind, String side) throws Exception {
        return fixture(name, key, kind, side, "");
    }
    private static Path fixture(String name, String key, String kind, String side, String plugin) throws Exception {
        Path path = OUT.resolve(name + ".jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(path))) {
            put(jar, "shared/Helper.class", helper(key)); put(jar, "fixture/" + name + ".class", mixin(name, kind));
            put(jar, name + ".mixins.json", ("{\"package\":\"fixture\",\"plugin\":\"" + plugin + "\",\"" + side + "\":[\"" + name + "\"]}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }
    private static void put(JarOutputStream jar, String name, byte[] bytes) throws Exception { jar.putNextEntry(new JarEntry(name)); jar.write(bytes); jar.closeEntry(); }
    private static void installedScan() throws Exception {
        // 当前 Redeemer 1.9.22 已不再提供 RedeemerPools；其池处理迁入核心 TalentRoller。
        Path redeemer = TestFixtures.containing("com/immortaladdon/redeemer/mixin/TalentRollerMixin.class");
        if (redeemer == null) {
            check(!TestFixtures.installedIds().contains("redeemer"), "已安装救赎必须提供天赋池接入");
            System.out.println("SKIP optional Redeemer pool checks: DLC is not installed");
        } else try (JarFile jar = new JarFile(redeemer.toFile())) {
            check(jar.getEntry("com/immortaladdon/redeemer/RedeemerPools.class") == null, "新版救赎不再依赖旧 RedeemerPools 目标");
        }
        JsonObject projectMixins = JsonParser.parseString(Files.readString(Path.of("src/main/resources/orderguard.mixins.json"))).getAsJsonObject();
        List<String> configured = new ArrayList<>();
        for (JsonElement name : projectMixins.getAsJsonArray("mixins")) configured.add(name.getAsString());
        check(configured.contains("TalentContentMixin") && !configured.contains("RedeemerReplacementMixin"),
                "救赎天赋开关经核心天赋池适配，旧目标不再注册");
        Map<String, String> adapterOwners = TestFixtures.owners();
        check("leiyu".equals(adapterOwners.get("com/immortaladdon/thunderwalker/")),
                "雷狱保留 Java 包路径并按合并发行 modid 归属扫描");
        List<BytecodeAudit.Archive> archives = new ArrayList<>(); BytecodeAudit.Archive core = null;
        Set<String> loaded = new HashSet<>();
        Pattern ids = Pattern.compile("(?m)^\\s*modId\\s*=\\s*\"([^\"]+)\"");
        for (Path path : TestFixtures.jars()) {
            try (JarFile jar = new JarFile(path.toFile())) {
                JarEntry meta = jar.getJarEntry("META-INF/mods.toml"); if (meta == null) continue;
                String text = new String(jar.getInputStream(meta).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                int first = text.indexOf("[[mods]]"); if (first < 0) continue;
                int next = text.indexOf("\n[", first + 10); String section = next < 0 ? text.substring(first) : text.substring(first, next);
                Matcher matcher = ids.matcher(section); if (!matcher.find()) continue; String id = matcher.group(1); loaded.add(id);
                if (id.equals("immortal")) { core = new BytecodeAudit.Archive("immortal", path); continue; }
                if (id.equals("orderguard") || !text.contains("modId=\"immortal\"") && !text.contains("modId = \"immortal\"")
                        && !Set.of("immortal_dlc", "immortal_dlc_machina", "mydlc").contains(id)) continue;
                archives.add(new BytecodeAudit.Archive(id + " · " + path.getFileName(), path));
            }
        }
        var scan = BytecodeAudit.scan(archives, true);
        JsonObject config = JsonParser.parseString(Files.readString(Path.of("src/main/resources/orderguard.mixins.json"))).getAsJsonObject();
        List<byte[]> adapters = new ArrayList<>();
        String version = Files.readAllLines(Path.of("gradle.properties")).stream().filter(line -> line.startsWith("mod_version=")).findFirst().orElseThrow().substring("mod_version=".length());
        try (JarFile release = new JarFile("build/libs/immortal-序衡." + version + ".jar")) {
            check(release.getJarEntry("com/immortaladdon/orderguard/mixin/TalentContentMixin.class") != null,"release contains upstream talent pool gate");
            check(release.getJarEntry("com/immortaladdon/orderguard/mixin/RedeemerReplacementMixin.class") == null,"release omits obsolete RedeemerPools adapter");
            for (JsonElement name : config.getAsJsonArray("mixins")) {
                JarEntry entry = release.getJarEntry("com/immortaladdon/orderguard/mixin/" + name.getAsString() + ".class");
                try (var stream = release.getInputStream(entry)) { adapters.add(stream.readAllBytes()); }
            }
        }
        BytecodeAudit.auditAdapters(scan, adapters, core, TestFixtures.owners(), loaded);
        CompatResult observed = new CompatResult(true, true, scan.complete, java.time.Instant.now().toString(),
                archives.stream().map(BytecodeAudit.Archive::source).toList(), scan.findings);
        CompatReport.write(Path.of("build/audit-checks/mechanism-installed-static.json"), observed);
        check(scan.complete, "installed extension bytecode scan completed");
        for (CompatFinding finding : scan.findings) if (finding.code().startsWith("ADAPTER")) System.out.println("ADAPTER EVIDENCE: " + finding.detail());
        check(!has(scan, "ADAPTER"), "installed adapters match actual JARs");
        check(scan.adapterSignatures > 0, "installed core/optional adapter signatures were exercised");
        check(scan.findings.stream().noneMatch(f -> f.level() != CompatFinding.Level.INFO), "installed combination has no confirmed conflict; generated fixtures test coordination independently");
        CompatResult result = new CompatResult(true, true, scan.complete, java.time.Instant.now().toString(),
                archives.stream().map(BytecodeAudit.Archive::source).toList(), scan.findings);
        CompatReport.write(Path.of("build/audit-checks/mechanism-installed-static.json"), result);
        System.out.println("INSTALLED COMPAT SCAN PASS (" + archives.size() + " archives, " + scan.findings.size() + " static findings, " + scan.adapterSignatures + " signatures)");
    }
}
