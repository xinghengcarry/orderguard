import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import sun.misc.Unsafe;

/** 离线测试边界：使用真实 ModList API，给 immortal 提供唯一、显式的原始核心文件。
 * 只替代加载器的文件登记，不替代 Baseline/ForgeCoreSource，也不进入发布 JAR。 */
public final class ForgeFixtureLauncher {
    public static void main(String[] args) throws Throwable {
        Path raw = Path.of(System.getProperty("orderguard.coreFixture")).toAbsolutePath();
        try (FileSystem zip = FileSystems.newFileSystem(raw)) {
            IModFile file = (IModFile) Proxy.newProxyInstance(ForgeFixtureLauncher.class.getClassLoader(),
                    new Class<?>[]{IModFile.class}, (proxy, method, values) -> switch (method.getName()) {
                        case "findResource" -> zip.getPath("/", (String[]) values[0]);
                        case "getFilePath" -> raw;
                        case "getFileName" -> raw.getFileName().toString();
                        case "toString" -> "Explicit core fixture " + raw;
                        default -> throw new UnsupportedOperationException(method.toString());
                    });
            IModFileInfo info = (IModFileInfo) Proxy.newProxyInstance(ForgeFixtureLauncher.class.getClassLoader(),
                    new Class<?>[]{IModFileInfo.class}, (proxy, method, values) -> switch (method.getName()) {
                        case "getFile" -> file;
                        case "getMods" -> List.of();
                        case "toString" -> "Explicit immortal fixture";
                        default -> throw new UnsupportedOperationException(method.toString());
                    });
            Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe"); unsafeField.setAccessible(true);
            Unsafe unsafe = (Unsafe) unsafeField.get(null);
            Class<?> environment = Class.forName("net.minecraftforge.fml.loading.FMLEnvironment");
            Field dist = environment.getDeclaredField("dist");
            unsafe.putObject(unsafe.staticFieldBase(dist), unsafe.staticFieldOffset(dist), net.minecraftforge.api.distmarker.Dist.DEDICATED_SERVER);
            ModList mods = (ModList) unsafe.allocateInstance(ModList.class);
            put(mods, "fileById", Map.of("immortal", info));
            put(mods, "modFiles", List.of(info));
            put(mods, "sortedList", List.of());
            put(mods, "indexedMods", Map.of());
            put(mods, "mods", List.of());
            Field singleton = ModList.class.getDeclaredField("INSTANCE"); singleton.setAccessible(true); singleton.set(null, mods);
            try { Class.forName(args[0]).getMethod("main", String[].class).invoke(null, (Object) Arrays.copyOfRange(args, 1, args.length)); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
    }
    private static void put(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name); field.setAccessible(true); field.set(target, value);
    }
}
