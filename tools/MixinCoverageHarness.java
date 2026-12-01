import com.immortaladdon.orderguard.compat.*;
import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** 真实字节码/JAR 回归，覆盖新增检测与可共存的反例。 */
public final class MixinCoverageHarness {
    static final Path OUT = Path.of("build/audit-checks/mixin-coverage");
    static int checks;
    record Spec(String kind, String method, String at, String target, int index, int ordinal, boolean cancel, String constant, String slice) { }
    static Spec spec(String kind) { return new Spec(kind, "run", "INVOKE", "Lexample/Factory;get()I", -1, -1, false, "", ""); }
    static void check(boolean ok, String name) { checks++; if (!ok) throw new AssertionError(name); }
    static boolean has(BytecodeAudit.Scan scan, String code) { return scan.findings.stream().anyMatch(f -> f.code().startsWith(code)); }
    static BytecodeAudit.Scan pair(Spec a, Spec b) throws Exception {
        return BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("A", fixture("A", a, false, false, false)), new BytecodeAudit.Archive("B", fixture("B", b, false, false, false))), true);
    }
    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUT);
        check(has(pair(spec("Redirect"), spec("Redirect")), "COMPETING_MIXIN:"), "exclusive redirects detected");
        check(!has(pair(spec("Inject"), spec("Inject")), "REVIEW_MIXIN:"), "ordinary shared Inject is safe");
        Spec cancel = new Spec("Inject", "run", "HEAD", "", -1, -1, true, "", "");
        var cancellation = pair(cancel, cancel);
        check(has(cancellation, "REVIEW_MIXIN:") && !has(cancellation, "COMPETING_MIXIN:"), "conditional cancellation is review, not proven conflict");
        check(has(pair(spec("Overwrite"), new Spec("Inject", "run()V", "HEAD", "", -1, -1, false, "", "")), "COMPETING_MIXIN:"), "overwrite can replace another DLC hook");
        check(has(pair(cancel, new Spec("Inject", "run", "RETURN", "", -1, -1, false, "", "")), "REVIEW_MIXIN:"), "HEAD cancellation may skip later hooks");
        check(has(pair(spec("WrapMethod"), new Spec("ModifyReturnValue", "run", "RETURN", "", -1, -1, false, "", "")), "REVIEW_MIXIN:"), "whole-method wrapping overlaps return modification");
        Path always = fixture("Always", cancel, false, false, false, true);
        Path later = fixture("Later", new Spec("Inject", "run", "RETURN", "", -1, -1, false, "", ""), false, false, false);
        check(has(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("always", always), new BytecodeAudit.Archive("later", later)), true), "COMPETING_MIXIN:"), "unconditional HEAD cancellation is a concrete skip risk");
        for (String kind : List.of("ModifyArg", "ModifyArgs", "ModifyVariable", "ModifyConstant", "ModifyExpressionValue", "ModifyReturnValue", "WrapOperation", "WrapMethod", "WrapWithCondition")) {
            var scan = pair(spec(kind), spec(kind));
            check(has(scan, "REVIEW_MIXIN:") && !has(scan, "COMPETING_MIXIN:"), kind + " shared modifiers are review only");
        }
        Spec arg0 = new Spec("ModifyArg", "run", "INVOKE", spec("Redirect").target, 0, -1, false, "", "");
        Spec arg1 = new Spec("ModifyArg", "run", "INVOKE", spec("Redirect").target, 1, -1, false, "", "");
        check(!has(pair(arg0, arg1), "REVIEW_MIXIN:"), "different argument indexes are independent");
        Spec var0 = new Spec("ModifyVariable", "run", "LOAD", "", 0, -1, false, "", "");
        Spec var1 = new Spec("ModifyVariable", "run", "LOAD", "", 1, -1, false, "", "");
        check(!has(pair(var0, var1), "REVIEW_MIXIN:"), "different local slots are independent");
        Spec c1 = new Spec("ModifyConstant", "run", "", "", -1, -1, false, "1", "");
        Spec c2 = new Spec("ModifyConstant", "run", "", "", -1, -1, false, "2", "");
        check(!has(pair(c1, c2), "REVIEW_MIXIN:"), "different constants are independent");
        check(has(pair(c1, c1), "REVIEW_MIXIN:"), "same constant modification detected");
        check(!has(pair(new Spec("Redirect", "run", "INVOKE", spec("Redirect").target, -1, 0, false, "", ""),
                new Spec("Redirect", "run", "INVOKE", spec("Redirect").target, -1, 1, false, "", "")), "COMPETING_MIXIN:"), "different invocation ordinals are independent");
        check(has(pair(new Spec("Redirect", "run", "INVOKE", spec("Redirect").target, -1, 0, false, "", "left"),
                new Spec("Redirect", "run", "INVOKE", spec("Redirect").target, -1, 1, false, "", "right")), "REVIEW_MIXIN:"), "slice ordinals cannot prove independence");
        check(!has(pair(new Spec("Redirect", "run()V", "INVOKE", spec("Redirect").target, -1, -1, false, "", ""),
                new Spec("Redirect", "run(I)V", "INVOKE", spec("Redirect").target, -1, -1, false, "", "")), "COMPETING_MIXIN:"), "different method overloads are independent");
        check(has(pair(new Spec("Redirect", "r*", "INVOKE", spec("Redirect").target, -1, -1, false, "", ""), spec("Redirect")), "REVIEW_MIXIN:"), "wildcard selectors detected conservatively");
        check(has(pair(new Spec("Redirect", "on*Tick", "INVOKE", spec("Redirect").target, -1, -1, false, "", ""),
                new Spec("Redirect", "*Event*", "INVOKE", spec("Redirect").target, -1, -1, false, "", "")), "REVIEW_MIXIN:"), "intersecting wildcard patterns are not missed");
        Path mapped = fixture("Mapped", new Spec("Redirect", "named", "INVOKE", spec("Redirect").target, -1, -1, false, "", ""), true, false, false);
        Path runtime = fixture("Runtime", new Spec("Redirect", "m_123_()V", "INVOKE", spec("Redirect").target, -1, -1, false, "", ""), false, false, false);
        var refmap = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("M", mapped), new BytecodeAudit.Archive("R", runtime)), true);
        check(has(refmap, "COMPETING_MIXIN:"), "refmap aligns named and runtime selectors");
        check(refmap.findings.stream().anyMatch(f -> f.detail().contains("priority=1200")), "priorities preserved in evidence");
        Path hidden = fixture("Hidden", spec("Redirect"), false, true, false);
        var discover = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("Hidden", hidden), new BytecodeAudit.Archive("R", fixture("Other", spec("Redirect"), false, false, false))), true, Set.of());
        check(discover.dlcSources.contains("Hidden") && !discover.dlcSources.contains("R"), "undeclared DLC found by core bytecode reference");
        check(!has(discover, "COMPETING_MIXIN:") && discover.archivesScanned == 1, "DLC overlap with unrelated mod is excluded before scanning");
        Path hidden2 = fixture("Hidden2", spec("Redirect"), false, true, false);
        check(has(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("Hidden", hidden), new BytecodeAudit.Archive("Hidden2", hidden2)), true, Set.of()), "COMPETING_MIXIN:"), "competition between two undeclared DLCs is still detected");
        Path unrelatedBad = OUT.resolve("not-a-file.jar"); Files.createDirectories(unrelatedBad);
        var outsideScope = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("Hidden", hidden), new BytecodeAudit.Archive("Oculus", unrelatedBad),
                new BytecodeAudit.Archive("MixinExtras", OUT.resolve("missing-nested-library.jar"))), true, Set.of());
        check(outsideScope.complete && outsideScope.archivesScanned == 1 && outsideScope.findings.isEmpty(), "shader and nested-library read failures do not pollute DLC compatibility");
        var unrelated = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("A", fixture("A", spec("Redirect"), false, false, false)), new BytecodeAudit.Archive("B", fixture("B", spec("Redirect"), false, false, false))), true, Set.of());
        check(unrelated.findings.isEmpty(), "unrelated mod pairs excluded");
        Path client = fixture("Client", spec("Redirect"), false, false, true);
        check(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("C", client)), false).mixinHooks() == 0, "server excludes client-only hooks");
        check(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("C", client)), true).mixinHooks() == 1, "client includes client-only hooks");
        Path corrupt = OUT.resolve("Corrupt.jar");
        Manifest manifest = manifest(); manifest.getMainAttributes().putValue("MixinConfigs", "missing.json");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(corrupt), manifest)) { }
        var broken = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("broken", corrupt)), true);
        check(!broken.complete && has(broken, "MIXIN_CONFIG:"), "declared missing config never reports clean");
        Path dormant = OUT.resolve("Dormant.jar");
        Manifest active = manifest(); active.getMainAttributes().putValue("MixinConfigs", "active.json");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(dormant), active)) {
            put(jar, "active.json", "{\"mixins\":[]}".getBytes());
            put(jar, "other-loader.json", "{\"package\":\"absent\",\"mixins\":[\"Other\"]}".getBytes());
        }
        check(BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("dormant", dormant)), true).complete, "unregistered other-loader configs do not produce false missing-class warnings");
        check(!BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("dormant", dormant)), true, Set.of("dormant"), Set.of("other-loader.json")).complete, "runtime registration includes dynamically activated config");
        CompatResult uncertainty = new CompatResult(true, true, true, "uncertain", List.of("A", "B"), cancellation.findings);
        check(CompatPresentation.cards(uncertainty).isEmpty() && !uncertainty.needsNotice(), "conditional cancellation never appears in the UI or automatic popup");
        check(!CompatPresentation.summary(uncertainty).contains("待核验") && CompatPresentation.commandLines(uncertainty, 1).size() == 1, "uncertain items are absent from summary and command output");
        StartupNotice popup = new StartupNotice();
        check(!popup.claim(uncertainty, true, true), "uncertain finding does not consume the startup notice");
        CompatFinding f1 = pair(spec("Redirect"), spec("Redirect")).findings.get(0), f2 = new CompatFinding("COMPETING_MIXIN:other", f1.level(), f1.title(), "other", f1.sources(), false);
        CompatResult result = new CompatResult(true, true, true, "fixture", List.of("A", "B"), List.of(f1, f2));
        var cards = CompatPresentation.cards(result);
        check(cards.size() == 1 && cards.get(0).evidence().size() == 2, "repeated pair grouped without losing evidence");
        check(cards.get(0).title().contains("2 处") && cards.get(0).label().equals("风险"), "confirmed competition retains its card and count");
        check(CompatPresentation.summary(result).contains("1 组问题／风险"), "summary counts confirmed grouped notices");
        check(CompatPresentation.commandLines(result, 1).stream().anyMatch(line -> line.startsWith("[风险]")), "command reports confirmed competition");
        check(popup.claim(result, true, true), "confirmed competition still triggers a popup after uncertain findings");
        List<CompatFinding> mixed = new ArrayList<>(cancellation.findings); mixed.addAll(result.findings());
        var mixedResult = new CompatResult(true, true, true, "mixed", result.extensions(), mixed);
        check(CompatPresentation.cards(mixedResult).size() == 1 && mixedResult.unresolved() == 2 && !mixedResult.summary().contains("待核验"), "mixed results show and count confirmed competition only");
        var defensive = new CompatFinding("REVIEW_MIXIN:warning", CompatFinding.Level.WARNING, "uncertain", "details", List.of(), false);
        check(!defensive.needsNotice(), "uncertain warning cannot leak through notice filtering");
        List<CompatFinding> many = new ArrayList<>();
        for (int i = 0; i < 9; i++) many.add(new CompatFinding("ADAPTER:" + i, CompatFinding.Level.WARNING, "adapter", "details", List.of("DLC" + i), false));
        var paged = new CompatResult(true, true, true, "paged", List.of(), many);
        check(CompatPresentation.commandLines(paged, 1).size() == 10 && CompatPresentation.commandLines(paged, 1).stream().anyMatch(line -> line.contains("/orderguard compat 2")), "command output is bounded and provides pagination");
        check(CompatPresentation.commandLines(paged, 3).size() == 4 && CompatPresentation.commandLines(paged, 3).stream().anyMatch(line -> line.startsWith("[风险]")), "last command page uses risk labels");
        try { CompatPresentation.commandLines(paged, 4); throw new AssertionError("invalid page accepted"); }
        catch (IllegalArgumentException expected) { check(true, "invalid page is rejected"); }
        check(!cards.get(0).impact().contains("fixture.") && cards.get(0).advice().contains("重启"), "short player-facing impact and action");
        check(CompatPresentation.sourceName("thunder-walker (thunderwalker 1.7.86) · file.jar").equals("雷狱"), "friendly source names");
        Path report = OUT.resolve("report.json"); CompatReport.write(report, result);
        JsonObject json = JsonParser.parseString(Files.readString(report)).getAsJsonObject();
        check(json.getAsJsonArray("cards").size() == 1 && json.getAsJsonArray("findings").size() == 2, "report contains concise cards and full evidence");
        installed();
        System.out.println("MIXIN COVERAGE PASS (" + checks + " checks)");
    }
    static Manifest manifest() { Manifest m = new Manifest(); m.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0"); return m; }
    static Path fixture(String name, Spec spec, boolean refmap, boolean coreReference, boolean client) throws Exception {
        return fixture(name, spec, refmap, coreReference, client, false);
    }
    static Path fixture(String name, Spec spec, boolean refmap, boolean coreReference, boolean client, boolean unconditional) throws Exception {
        ClassNode type = new ClassNode(); type.version = Opcodes.V17; type.access = Opcodes.ACC_PUBLIC; type.name = "fixture/" + name; type.superName = "java/lang/Object";
        AnnotationNode mixin = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;"); mixin.values = new ArrayList<>(List.of("targets", new ArrayList<>(List.of("shared.Helper")), "priority", 1200)); type.invisibleAnnotations = List.of(mixin);
        if (coreReference) type.fields.add(new FieldNode(Opcodes.ACC_STATIC, "CORE", "Ljava/lang/String;", null, "com/tearhpi/immortal/profession/Profession"));
        MethodNode handler = new MethodNode(Opcodes.ACC_STATIC, spec.kind.equals("Overwrite") ? "run" : "hook", spec.cancel ? "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V" : "()V", null, null);
        String prefix = spec.kind.startsWith("Wrap") || spec.kind.equals("ModifyExpressionValue") || spec.kind.equals("ModifyReturnValue") ? "com/llamalad7/mixinextras/injector/" : "org/spongepowered/asm/mixin/" + (spec.kind.equals("Overwrite") ? "" : "injection/");
        AnnotationNode hook = new AnnotationNode("L" + prefix + spec.kind + ";"); hook.values = new ArrayList<>();
        if (!spec.kind.equals("Overwrite")) {
            hook.values.addAll(List.of("method", new ArrayList<>(List.of(spec.method)), "index", spec.index));
            if (spec.cancel) hook.values.addAll(List.of("cancellable", true));
            if (!spec.at.isEmpty()) {
                AnnotationNode at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;"); at.values = new ArrayList<>(List.of("value", spec.at, "target", spec.target, "ordinal", spec.ordinal, "slice", spec.slice));
                hook.values.addAll(List.of("at", new ArrayList<>(List.of(at))));
            }
            if (!spec.constant.isEmpty()) {
                AnnotationNode constant = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Constant;"); constant.values = new ArrayList<>(List.of("intValue", Integer.parseInt(spec.constant)));
                hook.values.addAll(List.of("constant", new ArrayList<>(List.of(constant))));
            }
        }
        handler.visibleAnnotations = List.of(hook);
        if (spec.cancel) {
            LabelNode end = new LabelNode();
            if (!unconditional) { handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0)); handler.instructions.add(new JumpInsnNode(Opcodes.IFNULL, end)); }
            handler.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
            handler.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "org/spongepowered/asm/mixin/injection/callback/CallbackInfo", "cancel", "()V", false));
            handler.instructions.add(end); handler.maxStack = 1; handler.maxLocals = 1;
        }
        handler.instructions.add(new InsnNode(Opcodes.RETURN)); type.methods.add(handler);
        ClassWriter writer = new ClassWriter(0); type.accept(writer);
        Path path = OUT.resolve(name + ".jar"); Manifest manifest = manifest(); manifest.getMainAttributes().putValue("MixinConfigs", "hooks.json");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(path), manifest)) {
            put(jar, type.name + ".class", writer.toByteArray());
            String config = "{\"" + (client ? "client" : "mixins") + "\":[\"fixture." + name + "\"]" + (refmap ? ",\"refmap\":\"refs.json\"" : "") + "}";
            put(jar, "hooks.json", config.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            if (refmap) put(jar, "refs.json", ("{\"data\":{\"searge\":{\"fixture." + name + "\":{\"named\":\"m_123_()V\"}}}}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }
    static void put(JarOutputStream jar, String name, byte[] bytes) throws Exception { jar.putNextEntry(new JarEntry(name)); jar.write(bytes); jar.closeEntry(); }
    static void installed() throws Exception {
        List<BytecodeAudit.Archive> archives = new ArrayList<>();
        try (var files = Files.list(Path.of("../../../mods"))) {
            for (Path path : files.filter(p -> p.toString().endsWith(".jar")).toList()) try (JarFile jar = new JarFile(path.toFile())) {
                JarEntry meta = jar.getJarEntry("META-INF/mods.toml"); if (meta == null) continue;
                String text; try (var input = jar.getInputStream(meta)) { text = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
                if (text.contains("modId=\"immortal\"") && text.contains("displayName=\"Immortal\"") || path.getFileName().toString().contains("公测1.2")) continue;
                if (text.contains("modId=\"orderguard\"")) continue;
                archives.add(new BytecodeAudit.Archive(path.getFileName().toString(), path));
            }
        }
        long start = System.nanoTime(); var scan = BytecodeAudit.scan(archives, true, Set.of());
        CompatResult result = new CompatResult(true, true, scan.complete, java.time.Instant.now().toString(), new ArrayList<>(scan.dlcSources), scan.findings);
        CompatReport.write(OUT.resolve("installed.json"), result);
        check(scan.complete, "all installed archives fully scanned");
        check(scan.archivesScanned == scan.dlcSources.size(), "only DLC archives receive full compatibility scanning");
        check(CompatPresentation.cards(result).isEmpty() && !result.needsNotice() && result.unresolved() == 0, "current installed DLC combination has no uncertain or graphics-mod popup");
        System.out.println("ALL INSTALLED: " + scan.archivesScanned + " archives, " + scan.dlcSources.size() + " DLC, " + scan.mixinHooks() + " hooks, " + result.unresolved() + " risks, " + result.pendingReview() + " reviews, " + CompatPresentation.cards(result).size() + " cards, " + (System.nanoTime() - start) / 1_000_000 + "ms");
        for (CompatFinding f : scan.findings) if (f.level() != CompatFinding.Level.INFO) System.out.println("INSTALLED RISK: " + f.code() + " " + f.detail());
    }
}
