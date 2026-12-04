import com.google.gson.*;
import com.immortaladdon.orderguard.compat.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraftforge.fml.loading.FMLPaths;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Executes unchanged compatibility/reply method bytecode with only command and lifecycle ports stubbed. */
public final class CompatCommandHarness {
    private static int checks;
    private static Method command;
    private static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    private static int invoke(CommandSourceStack source, int page) throws Exception {
        try { return (Integer) command.invoke(null, source, page); }
        catch (InvocationTargetException failure) { throw new AssertionError("command leaked failure", failure.getCause()); }
    }
    private static CompatResult publication(boolean ready, boolean enabled, boolean complete, String id) {
        return new CompatResult(ready, enabled, complete, id, List.of(), complete ? List.of()
                : List.of(new CompatFinding("MONITOR_FAILED", CompatFinding.Level.WARNING, "injected", "fixture", List.of(), false)));
    }
    private static void publish(CompatResult result) { CompatibilityMonitor.TEST = result; CompatibilityMonitor.READS = 0; }
    public static void main(String[] args) throws Exception {
        Path bytecode = Path.of(args[0]), root = Path.of(args[1]).toAbsolutePath(); Files.createDirectories(root);
        String name = "com/immortaladdon/orderguard/command/OrderGuardCommand";
        byte[] original;
        if (Files.isDirectory(bytecode)) original = Files.readAllBytes(bytecode.resolve(name + ".class"));
        else try (JarFile jar = new JarFile(bytecode.toFile()); var stream = jar.getInputStream(jar.getJarEntry(name + ".class"))) { original = stream.readAllBytes(); }
        ClassNode node = new ClassNode(); new ClassReader(original).accept(node, 0);
        List<String> retained = node.methods.stream().map(m -> m.name)
                .filter(n -> n.equals("compatibility") || n.equals("reply") || n.startsWith("lambda$compatibility$") || n.startsWith("lambda$reply$")).toList();
        node.methods.removeIf(m -> !retained.contains(m.name)); node.fields.clear();
        ClassWriter writer = new ClassWriter(0); node.accept(writer); byte[] scoped = writer.toByteArray();
        Class<?> actual = new ClassLoader(CompatCommandHarness.class.getClassLoader()) {
            Class<?> define() { return defineClass(name.replace('/', '.'), scoped, 0, scoped.length); }
        }.define();
        command = actual.getDeclaredMethod("compatibility", CommandSourceStack.class, int.class); command.setAccessible(true);
        FMLPaths.ROOT = root.resolve("normal"); Path report = CompatReport.path();
        CompatReport.writeCurrent(report, publication(true, true, true, "prior-run"));
        publish(publication(true, true, true, "current-complete")); CommandSourceStack full = new CommandSourceStack();
        check(invoke(full, 1) == 1, "complete returns success");
        check(JsonParser.parseString(Files.readString(report)).getAsJsonObject().get("generatedAtUtc").getAsString().equals("current-complete"), "complete command exports current publication instead of linking stale report");
        check(full.SUCCESS.stream().anyMatch(s -> s.contains("完整报告：") && s.contains(report.toAbsolutePath().toString())), "complete command returns actual full path");
        byte[] previous = Files.readAllBytes(report);
        publish(publication(true, true, false, "current-partial")); CommandSourceStack partial = new CommandSourceStack();
        check(invoke(partial, 1) == 1, "partial returns diagnostic export success");
        Path diagnostic = report.resolveSibling("orderguard-compatibility.incomplete.json");
        check(Files.exists(diagnostic) && Arrays.equals(previous, Files.readAllBytes(report)), "partial command preserves prior complete and creates separate diagnostic");
        check(partial.SUCCESS.stream().anyMatch(s -> s.contains("未完成检测的诊断报告：") && s.contains(diagnostic.toAbsolutePath().toString())), "partial command reports actual diagnostic path and label");
        for (CompatResult result : List.of(CompatResult.pending(), publication(true, false, true, "disabled"))) {
            publish(result); CommandSourceStack source = new CommandSourceStack();
            check(invoke(source, 1) == 1 && source.FAILURE.isEmpty(), "pending/disabled reports current status without write failure");
            check(source.SUCCESS.stream().noneMatch(s -> s.contains("报告：")), "pending/disabled cannot advertise previous report path");
            check(Arrays.equals(previous, Files.readAllBytes(report)), "pending/disabled retains prior complete bytes");
        }
        publish(publication(true, true, true, "captured-publication")); CommandSourceStack racing = new CommandSourceStack();
        racing.FIRST_SUCCESS = () -> CompatibilityMonitor.TEST = publication(true, true, false, "later-publication");
        check(invoke(racing, 1) == 1 && CompatibilityMonitor.READS == 1, "command consumes one immutable publication across lines and export");
        check(JsonParser.parseString(Files.readString(report)).getAsJsonObject().get("generatedAtUtc").getAsString().equals("captured-publication"), "export matches summary snapshot even if monitor publishes while lines are sent");
        Path blocked = root.resolve("blocked-parent"); Files.writeString(blocked, "a regular file"); FMLPaths.ROOT = blocked;
        publish(publication(true, true, false, "io-failure")); CommandSourceStack failed = new CommandSourceStack();
        check(invoke(failed, 1) == 0 && failed.FAILURE.stream().anyMatch(s -> s.contains("兼容报告保存失败")), "I/O failure is an explicit command failure");
        check(failed.SUCCESS.stream().noneMatch(s -> s.contains("报告：")), "I/O failure cannot claim a saved report path");
        JsonObject summary = new JsonObject(); summary.addProperty("status", "PASS"); summary.addProperty("checks", checks);
        summary.addProperty("classSha256", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(original)));
        summary.addProperty("scope", "Unchanged production command method bytecode plus real CompatReport/Presentation; Minecraft feedback and lifecycle ports stubbed; no live command dispatcher/game.");
        JsonArray methods = new JsonArray(); retained.forEach(methods::add); summary.add("executedMethods", methods);
        Files.writeString(root.resolve("command-summary.json"), new GsonBuilder().setPrettyPrinting().create().toJson(summary));
        System.out.println("COMPAT COMMAND PASS (" + checks + " checks)");
    }
}
