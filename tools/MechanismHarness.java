import com.immortaladdon.orderguard.compat.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import com.google.gson.*;
import java.util.concurrent.atomic.AtomicReference;

/** Reproduce coverage gaps with generated JARs; never initialize DLC classes. */
public final class MechanismHarness {
    private static final Path OUT = Path.of("build/audit-checks/mechanism-fixtures");
    private static int checks, failures;
    private record Point(String kind, String target, int ordinal, String slice, int opcode, String method) { }
    private static Point point(int ordinal, String slice, int opcode) {
        return new Point("INVOKE", "Lexample/Factory;get()Ljava/util/List;", ordinal, slice, opcode, "run");
    }
    private static void check(boolean ok, String name) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL: " + name); }
    }
    public static void main(String[] args) throws Exception {
        Files.createDirectories(OUT);
        check(competes(point(-1, "", -1), point(0, "", -1)), "all ordinals overlap ordinal zero");
        check(competes(point(0, "", -1), point(-1, "", -1)), "ordinal overlap is symmetric");
        check(!competes(point(0, "", -1), point(1, "", -1)), "separate ordinals in the same slice stay separate");
        check(competes(point(0, "left", -1), point(0, "right", -1)), "different slice names cannot prove separate ranges");
        check(competes(point(0, "left", -1), point(1, "right", -1)), "ordinals in different slices use different origins");
        check(!competes(point(0, "", Opcodes.INVOKESTATIC), point(0, "", Opcodes.INVOKEVIRTUAL)), "explicit disjoint opcodes stay separate");
        check(competes(point(-1, "", -1), point(0, "", Opcodes.INVOKESTATIC)), "unspecified opcode overlaps an explicit opcode");
        check(competes(point(1, "", -1), point(0, "", Opcodes.INVOKESTATIC)), "opcode filtering changes ordinal origins");
        check(competes(point(0, "named", -1), point(1, "named", -1)), "equal slice ids in different mixins can have different bounds");
        check(!competes(point(0, "bound0", -1), point(1, "bound0", -1)), "resolved identical slice bounds share ordinal origin");
        check(competes(point(0, "bound0", -1), point(1, "bound1", -1)), "same slice id with different actual bounds cannot exclude overlap");
        Point field = new Point("FIELD", "Lexample/Factory;value:Ljava/util/List;", -1, "", -1, "run");
        check(!competes(point(-1, "", -1), field), "different injection kinds and targets stay separate");
        check(!competes(new Point("NEW", "", -1, "", -1, "run"), new Point("FIELD", "", -1, "", -1, "run")), "empty targets do not merge different At kinds");
        check(!competes(new Point("INVOKE", point(0,"",-1).target, -1, "", -1, "run()V"),
                new Point("INVOKE", point(0,"",-1).target, -1, "", -1, "run(I)V")), "different target method overloads stay separate");
        var unknown = scan(point(-1, "", -1), point(-1, "", -1), "unknown.Plugin");
        var result = new CompatResult(true, true, true, "fixture", List.of("left", "right"), unknown.findings);
        check(!result.summary().contains("待核验") && result.summary().contains("未发现冲突"), "unknown plugin overlap is excluded from the conflict summary");
        check(!result.needsNotice(), "unverified overlaps do not produce a startup notice");
        var slices = scan(point(0, "left", -1), point(1, "right", -1), "");
        check(slices.findings.stream().anyMatch(f -> f.title().contains("待核验")), "unknown slice ranges are labeled for review");
        // The target exists and one selector still matches: the second disappearance must be visible.
        ClassNode adapter = type("fixture/Adapter");
        AnnotationNode mixin = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        mixin.values = new ArrayList<>(List.of("targets", new ArrayList<>(List.of("shared.Helper"))));
        adapter.invisibleAnnotations = List.of(mixin);
        MethodNode handler = new MethodNode(Opcodes.ACC_STATIC, "hook", "(Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;)V", null, null);
        AnnotationNode inject = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;");
        inject.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of("run", "removed"))));
        handler.visibleAnnotations = List.of(inject); adapter.methods.add(handler);
        Path archive = fixture("Members", point(-1, "", -1), "");
        var members = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("members", archive)), true);
        BytecodeAudit.auditAdapters(members, List.of(bytes(adapter)), new BytecodeAudit.Archive("core", archive), Map.of(), Set.of());
        check(members.findings.stream().anyMatch(f -> f.code().startsWith("ADAPTER:") && f.detail().contains("removed")), "partial multi-method adapter loss is detected");
        if (!Arrays.asList(args).contains("--baseline")) {
            mixin.values = new ArrayList<>(List.of("targets", new ArrayList<>(List.of("shared.Helper", "shared.Other"))));
            ClassNode other = type("shared/Other");
            MethodNode owned = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "removed", "()V", null, null);
            owned.instructions.add(new InsnNode(Opcodes.RETURN)); other.methods.add(owned);
            Path union = OUT.resolve("Union.jar");
            try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(union)); JarFile original = new JarFile(archive.toFile())) {
                for (JarEntry item : Collections.list(original.entries())) try (var input = original.getInputStream(item)) { put(jar,item.getName(),input.readAllBytes()); }
                put(jar,"shared/Other.class",bytes(other));
            }
            var distributed = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("union", union)), true);
            BytecodeAudit.auditAdapters(distributed, List.of(bytes(adapter)), new BytecodeAudit.Archive("core", union), Map.of(), Set.of());
            check(distributed.findings.stream().noneMatch(f -> f.code().startsWith("ADAPTER:")) && distributed.adapterSignatures == 2, "methods distributed among shared targets do not create false warnings");
            inject.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of("run", "trulyGone"))));
            distributed = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("union", union)), true);
            BytecodeAudit.auditAdapters(distributed, List.of(bytes(adapter)), new BytecodeAudit.Archive("core", union), Map.of(), Set.of());
            check(distributed.findings.stream().anyMatch(f -> f.code().startsWith("ADAPTER:") && f.detail().contains("trulyGone")), "method missing from all shared targets is warned");
            mixin.values = new ArrayList<>(List.of("targets", new ArrayList<>(List.of("shared.Helper"))));
            inject.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of("run()V", "run(I)V"))));
            var overloads = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("members", archive)), true);
            BytecodeAudit.auditAdapters(overloads, List.of(bytes(adapter)), new BytecodeAudit.Archive("core", archive), Map.of(), Set.of());
            check(overloads.findings.stream().anyMatch(f -> f.code().startsWith("ADAPTER:") && f.detail().contains("run(I)V")), "loss of one explicit overload is warned");
        }
        if (!Arrays.asList(args).contains("--baseline")) {
            viewChecks(result);
        }
        verifiedGateChecks();
        System.out.println("MECHANISM " + (failures == 0 ? "PASS" : "FAILED") + " (" + checks + " checks; " + failures + " failures)");
        if (failures != 0) throw new AssertionError("Mechanism regression failures: " + failures);
    }
    private static void viewChecks(CompatResult review) throws Exception {
        check(review.pendingReview() == 1 && review.unresolved() == 0, "pending reviews are distinct from unresolved risks");
        var published = new AtomicReference<>(CompatResult.pending());
        var view = new CompatibilityView(published::get);
        check(!view.result().ready() && !view.refresh(), "early view starts pending and avoids unnecessary refresh");
        published.set(review);
        check(view.refresh() && view.result() == review, "already-open view receives completed detection");
        var newer = new CompatResult(true, true, true, "newest", List.of(), List.of());
        published.set(newer);
        Path report = OUT.resolve("view-report.json"); view.writeReport(report);
        JsonObject json = JsonParser.parseString(Files.readString(report)).getAsJsonObject();
        check(view.result() == newer && json.get("generatedAtUtc").getAsString().equals("newest"), "old view exports newest published evidence");
        published.set(CompatResult.pending());
        String original = Files.readString(report);
        try { view.writeReport(report); check(false, "pending view cannot overwrite completed report"); }
        catch (IllegalStateException expected) { check(Files.readString(report).equals(original), "pending view preserves completed report"); }
        published.set(new CompatResult(true, false, true, "disabled", List.of(), List.of()));
        try { view.writeReport(report); check(false, "disabled view cannot overwrite completed report"); }
        catch (IllegalStateException expected) { check(Files.readString(report).equals(original), "disabled view preserves completed report"); }
        CompatReport.write(report, review);
        json = JsonParser.parseString(Files.readString(report)).getAsJsonObject();
        check(json.get("pendingReview").getAsInt() == 1 && json.get("unresolved").getAsInt() == 0
                && json.getAsJsonArray("findings").get(0).getAsJsonObject().get("pendingReview").getAsBoolean(), "JSON preserves review classification and counts");
        var mixed = new CompatResult(true, true, true, "mixed", List.of(), List.of(review.findings().get(0),
                new CompatFinding("problem", CompatFinding.Level.WARNING, "risk", "risk", List.of(), false)));
        check(mixed.summary().contains("1 项问题／风险") && !mixed.summary().contains("待核验"), "mixed summary counts only confirmed findings");
    }
    private static void verifiedGateChecks() throws Exception {
        for (String owner : List.of("taiji", "stellaraxis")) {
            if (TestFixtures.containing("com/immortaladdon/" + owner + "/compat/CompatMixinPlugin.class") == null) {
                System.out.println("SKIP verified owner election integration: missing " + owner + " fixture");
                return;
            }
        }
        Path a = verifiedFixture("GateA", "taiji"), b = verifiedFixture("GateB", "taiji"), c = verifiedFixture("GateC", "stellaraxis");
        var same = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("A", a), new BytecodeAudit.Archive("B", b)), true);
        check(same.findings.stream().anyMatch(f -> f.code().startsWith("COMPETING_MIXIN:")), "copies claiming the same elected owner cannot be assumed exclusive");
        var distinct = BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("A", a), new BytecodeAudit.Archive("C", c)), true);
        check(distinct.findings.stream().anyMatch(f -> f.code().startsWith("COORDINATED_MIXIN:")) && distinct.findings.stream().noneMatch(CompatFinding::needsNotice), "verified distinct owners retain election coordination");
    }
    private static Path verifiedFixture(String name, String owner) throws Exception {
        String prefix = "com/immortaladdon/" + owner + "/compat/";
        Path base = fixture(name, point(-1,"",-1), prefix.replace('/', '.') + "CompatMixinPlugin");
        Map<String,byte[]> entries = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(base.toFile())) {
            for (JarEntry entry : Collections.list(jar.entries())) try (var input = jar.getInputStream(entry)) { entries.put(entry.getName(), input.readAllBytes()); }
        }
        boolean found = false;
        {
            for (Path path : TestFixtures.jars()) try (JarFile jar = new JarFile(path.toFile())) {
                if (jar.getJarEntry(prefix + "CompatMixinPlugin.class") == null) continue;
                for (String type : List.of("CompatMixinPlugin", "CompatOwner")) try (var input = jar.getInputStream(jar.getJarEntry(prefix + type + ".class"))) {
                    entries.put(prefix + type + ".class", input.readAllBytes());
                }
                found = true; break;
            }
        }
        if (!found) throw new IllegalStateException("Installed election fixture unavailable: " + owner);
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(base))) {
            for (var entry : entries.entrySet()) put(jar,entry.getKey(),entry.getValue());
        }
        return base;
    }
    private static boolean competes(Point a, Point b) throws Exception {
        return scan(a,b,"").findings.stream().anyMatch(f -> f.code().startsWith("COMPETING_MIXIN:") || f.code().startsWith("REVIEW_MIXIN:"));
    }
    private static BytecodeAudit.Scan scan(Point a, Point b, String plugin) throws Exception {
        return BytecodeAudit.scan(List.of(new BytecodeAudit.Archive("left", fixture("Left",a,plugin)),
                new BytecodeAudit.Archive("right", fixture("Right",b,plugin))), true);
    }
    private static ClassNode type(String name) {
        ClassNode node = new ClassNode(); node.version = Opcodes.V17; node.access = Opcodes.ACC_PUBLIC;
        node.name = name; node.superName = "java/lang/Object"; return node;
    }
    private static byte[] bytes(ClassNode node) { ClassWriter writer = new ClassWriter(0); node.accept(writer); return writer.toByteArray(); }
    private static Path fixture(String name, Point point, String plugin) throws Exception {
        ClassNode helper = type("shared/Helper");
        MethodNode run = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run", "()V", null, null);
        run.instructions.add(new InsnNode(Opcodes.RETURN)); helper.methods.add(run);
        ClassNode mixin = type("fixture/" + name);
        AnnotationNode declaration = new AnnotationNode("Lorg/spongepowered/asm/mixin/Mixin;");
        declaration.values = new ArrayList<>(List.of("targets", new ArrayList<>(List.of("shared.Helper"))));
        mixin.invisibleAnnotations = List.of(declaration);
        MethodNode hook = new MethodNode(Opcodes.ACC_STATIC, "hook", "()V", null, null);
        AnnotationNode redirect = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Redirect;");
        AnnotationNode at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        at.values = new ArrayList<>(List.of("value", point.kind, "target", point.target, "ordinal", point.ordinal, "slice", point.slice, "opcode", point.opcode));
        redirect.values = new ArrayList<>(List.of("method", new ArrayList<>(List.of(point.method)), "at", at));
        if (point.slice.startsWith("bound")) {
            at.values.set(at.values.indexOf("slice") + 1, "shared");
            AnnotationNode slice = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Slice;");
            AnnotationNode from = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
            from.values = new ArrayList<>(List.of("value", "INVOKE", "target", point.target, "ordinal", Integer.parseInt(point.slice.substring(5))));
            slice.values = new ArrayList<>(List.of("id", "shared", "from", from));
            redirect.values.addAll(List.of("slice", new ArrayList<>(List.of(slice))));
        }
        hook.visibleAnnotations = List.of(redirect); hook.instructions.add(new InsnNode(Opcodes.RETURN)); mixin.methods.add(hook);
        Path path = OUT.resolve(name + ".jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(path))) {
            put(jar,"shared/Helper.class",bytes(helper)); put(jar,"fixture/" + name + ".class",bytes(mixin));
            put(jar,name + ".mixins.json", ("{\"package\":\"fixture\",\"plugin\":\"" + plugin + "\",\"mixins\":[\"" + name + "\"]}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        return path;
    }
    private static void put(JarOutputStream jar, String name, byte[] bytes) throws Exception {
        jar.putNextEntry(new JarEntry(name)); jar.write(bytes); jar.closeEntry();
    }
}
