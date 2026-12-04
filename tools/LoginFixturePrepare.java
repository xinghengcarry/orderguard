import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import net.minecraftforge.eventbus.EventSubclassTransformer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Apply the actual Forge event transformer to the offline network event classes only. */
public final class LoginFixturePrepare {
    public static void main(String[] args) throws Exception {
        EventSubclassTransformer transformer = new EventSubclassTransformer();
        Field loader = EventSubclassTransformer.class.getDeclaredField("gameClassLoader"); loader.setAccessible(true);
        loader.set(transformer, Optional.of(LoginFixturePrepare.class.getClassLoader()));
        int count = 0;
        try (JarFile archive = new JarFile(args[0])) {
            for (JarEntry entry : Collections.list(archive.entries())) {
                boolean relevant = entry.getName().startsWith("net/minecraftforge/network/NetworkEvent")
                        || entry.getName().startsWith("net/minecraftforge/client/event/ClientPlayerNetworkEvent");
                if (!relevant || !entry.getName().endsWith(".class")) continue;
                ClassNode node = new ClassNode(); new ClassReader(archive.getInputStream(entry)).accept(node, 0);
                if (transformer.transform(node, org.objectweb.asm.Type.getObjectType(node.name)).isEmpty()) continue;
                ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); node.accept(writer);
                Path file = Path.of(args[1]).resolve(entry.getName()); Files.createDirectories(file.getParent()); Files.write(file, writer.toByteArray()); count++;
            }
        }
        System.out.println("ACTUAL FORGE EVENT TRANSFORM PASS (" + count + " network/lifecycle event classes)");
    }
}
