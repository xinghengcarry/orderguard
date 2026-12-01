import com.immortaladdon.orderguard.compat.BytecodeAudit;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public final class AdapterAliasChecks {
    private static int checks;
    private static final String OLD = "com/immortaladdon/thunderwalker/", NEXT = "com/immortaladdon/leiyu/";
    private static List<byte[]> adapters;
    private static Path core, output;
    private static Map<String, String> owners = Map.of(OLD, "leiyu", NEXT, "leiyu", "com/immortaladdon/stellaraxis/", "stellaraxis", "com/immortaladdon/taiji/", "taiji");
    private static void check(boolean value, String label) { if (!value) throw new AssertionError(label); checks++; System.out.println("PASS " + label); }
    private static byte[] entry(Path jar, String name) throws Exception {
        try (JarFile file = new JarFile(jar.toFile())) { return file.getInputStream(Objects.requireNonNull(file.getJarEntry(name))).readAllBytes(); }
    }
    private static Map<String, byte[]> targets(Path jar, String prefix, String profession) throws Exception {
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String name : List.of(prefix + profession + ".class", prefix + "dcr/DcrProfessionSwitch.class")) out.put(name, entry(jar, name));
        return out;
    }
    private static BytecodeAudit.Scan scan(String label, Map<String, byte[]> definitions, Set<String> loaded, List<byte[]> hooks) throws Exception {
        Path fixture = output.resolve(label + ".jar");
        try (JarOutputStream stream = new JarOutputStream(Files.newOutputStream(fixture))) {
            for (var item : definitions.entrySet()) { stream.putNextEntry(new JarEntry(item.getKey())); stream.write(item.getValue()); stream.closeEntry(); }
        }
        var archive = new BytecodeAudit.Archive("leiyu-fixture", fixture);
        var result = BytecodeAudit.scan(List.of(archive), false, Set.of("leiyu-fixture"));
        BytecodeAudit.auditAdapters(result, hooks, new BytecodeAudit.Archive("immortal", core), owners, loaded);
        check(result.complete, label + " scan completes");
        return result;
    }
    private static long warnings(BytecodeAudit.Scan result) { return result.findings.stream().filter(f -> f.code().startsWith("ADAPTER:")).count(); }
    public static void main(String[] args) throws Exception {
        Path manager = Path.of(args[0]), currentJar = Path.of(args[1]), priorJar = Path.of(args[2]); core = Path.of(args[3]); output = Path.of(args[4]); Files.createDirectories(output);
        adapters = List.of(entry(manager, "com/immortaladdon/orderguard/mixin/DcrStateMixin.class"), entry(manager, "com/immortaladdon/orderguard/mixin/ThunderEventMixin.class"));
        var current = targets(currentJar, NEXT, "LeiyuProfession");
        var prior = targets(priorJar, OLD, "ThunderWalkerProfession");
        var canonical = scan("canonical", current, Set.of("leiyu"), adapters);
        check(warnings(canonical) == 0 && canonical.adapterSignatures > 0, "canonical targets are audited without warnings for absent legacy alternatives");
        check(warnings(scan("old-modid", prior, Set.of("thunderwalker"), adapters)) == 0, "standalone legacy modid remains supported");
        check(warnings(scan("old-package", prior, Set.of("leiyu"), adapters)) == 0, "old package with the current Forge modid remains supported");
        check(warnings(scan("not-installed", Map.of(), Set.of(), adapters)) == 0, "uninstalled optional DLC remains optional");
        for (String missing : current.keySet()) {
            Map<String, byte[]> broken = new LinkedHashMap<>(current); broken.remove(missing);
            check(warnings(scan("missing-" + checks, broken, Set.of("leiyu"), adapters)) > 0, "real missing target still raises a warning: " + missing);
        }
        Map<String, byte[]> brokenMethod = new LinkedHashMap<>(current);
        String key = NEXT + "LeiyuProfession.class"; ClassNode type = new ClassNode(); new ClassReader(current.get(key)).accept(type, 0); type.methods.removeIf(method -> method.name.equals("is")); ClassWriter writer = new ClassWriter(0); type.accept(writer); brokenMethod.put(key, writer.toByteArray());
        check(warnings(scan("missing-method", brokenMethod, Set.of("leiyu"), adapters)) > 0, "real missing adapter methods are never hidden");
        List<byte[]> required = new ArrayList<>();
        for (byte[] adapter : adapters) {
            ClassNode node = new ClassNode(); new ClassReader(adapter).accept(node, 0);
            if (node.visibleAnnotations != null) node.visibleAnnotations.removeIf(a -> a.desc.endsWith("/Pseudo;"));
            if (node.invisibleAnnotations != null) node.invisibleAnnotations.removeIf(a -> a.desc.endsWith("/Pseudo;"));
            ClassWriter out = new ClassWriter(0); node.accept(out); required.add(out.toByteArray());
        }
        check(warnings(scan("required-targets", current, Set.of("leiyu"), required)) == 2, "required non-Pseudo target failures remain visible");
        Map<String, byte[]> both = new LinkedHashMap<>(current); both.putAll(prior);
        check(warnings(scan("both-names", both, Set.of("leiyu", "thunderwalker"), adapters)) == 0, "both target versions are still audited when both actually exist");
        System.out.println("AdapterAliasChecks: " + checks + " checks passed");
    }
}
