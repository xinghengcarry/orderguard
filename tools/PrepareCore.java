import java.nio.file.*;
import java.util.jar.*;
import net.minecraftforge.accesstransformer.AccessTransformerEngine;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** 使用 Forge 的实际 AT 引擎生成测试用核心，验证生产配置确实去掉 final。 */
public final class PrepareCore {
    public static void main(String[] args) throws Exception {
        AccessTransformerEngine engine = AccessTransformerEngine.INSTANCE;
        engine.addResource(Path.of(args[2]), "orderguard");
        int fields = 0;
        try (JarFile input = new JarFile(args[0]); JarOutputStream output = new JarOutputStream(Files.newOutputStream(Path.of(args[1])))) {
            var entries = input.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                byte[] bytes = input.getInputStream(entry).readAllBytes();
                if (entry.getName().endsWith(".class")) {
                    String name = entry.getName().substring(0, entry.getName().length() - 6);
                    Type type = Type.getObjectType(name);
                    if (engine.handlesClass(type)) {
                        ClassNode node = new ClassNode(); new ClassReader(bytes).accept(node, 0);
                        engine.transform(node, type);
                        for (FieldNode field : node.fields) {
                            if (field.name.equals("$VALUES") || field.name.equals("DISABLED") || field.name.equals("TAGS")) {
                                if ((field.access & Opcodes.ACC_FINAL) != 0) throw new AssertionError("AT did not remove final: " + name + "." + field.name);
                                fields++;
                            }
                        }
                        ClassWriter writer = new ClassWriter(0); node.accept(writer); bytes = writer.toByteArray();
                    }
                }
                output.putNextEntry(new JarEntry(entry.getName())); output.write(bytes); output.closeEntry();
            }
        }
        if (fields != 3) throw new AssertionError("expected 3 transformed fields, got " + fields);
        System.out.println("FORGE AT PASS (3 fields)");
    }
}
