import com.immortaladdon.orderguard.compat.CompatibilityMonitor;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.regex.*;

/** 可选安装验证按类入口发现；额外夹具目录仅用于离线检查，不改变 mods。 */
public final class TestFixtures {
    private TestFixtures() { }
    public static List<Path> jars() throws Exception {
        List<Path> result = new ArrayList<>();
        List<Path> dirs = new ArrayList<>(List.of(Path.of("../../../mods")));
        String extra = System.getProperty("orderguard.fixtures", "");
        if (!extra.isBlank()) dirs.add(Path.of(extra));
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) throw new IllegalStateException("Fixture directory absent: " + dir);
            try (var files = Files.list(dir)) {
                result.addAll(files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".jar")
                        || !dir.equals(dirs.get(0)) && p.toString().endsWith(".jar.disabled")).sorted().toList());
            }
        }
        String core = System.getProperty("orderguard.coreFixture", "");
        if (!core.isBlank()) {
            // 不能把多个版本同名核心类合并后当作一次核心验证。
            List<Path> filtered = new ArrayList<>();
            for (Path path : result) try (JarFile jar = new JarFile(path.toFile())) {
                if (jar.getJarEntry("com/tearhpi/immortal/profession/Profession.class") == null) filtered.add(path);
            }
            filtered.add(Path.of(core));
            result = filtered;
        }
        return List.copyOf(result);
    }
    public static Path containing(String entry) throws Exception {
        for (Path path : jars()) try (JarFile jar = new JarFile(path.toFile())) {
            if (jar.getJarEntry(entry) != null) return path;
        }
        return null;
    }
    @SuppressWarnings("unchecked")
    public static Map<String, String> owners() throws Exception {
        var field = CompatibilityMonitor.class.getDeclaredField("OWNERS"); field.setAccessible(true);
        return (Map<String, String>) field.get(null);
    }
    public static Set<String> installedIds() throws Exception {
        Set<String> ids = new HashSet<>();
        Pattern mod = Pattern.compile("(?m)^\\s*modId\\s*=\\s*\"([^\"]+)\"");
        for (Path path : jars()) try (JarFile jar = new JarFile(path.toFile())) {
            var metadata = jar.getJarEntry("META-INF/mods.toml");
            if (metadata == null) continue;
            String text;
            try (var stream = jar.getInputStream(metadata)) { text = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8); }
            for (String section : text.split("\\[\\[mods\\]\\]")) {
                int end = section.indexOf("\n[");
                Matcher matcher = mod.matcher(end < 0 ? section : section.substring(0, end));
                if (matcher.find()) ids.add(matcher.group(1));
            }
        }
        return ids;
    }
}
