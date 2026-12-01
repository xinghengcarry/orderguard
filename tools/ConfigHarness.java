import com.immortaladdon.orderguard.OrderGuardConfig;
import java.nio.file.*;
import java.util.*;

public final class ConfigHarness {
    private static int checks;
    public static void main(String[] args) throws Exception {
        Path directory=Path.of("build/audit-checks/config"); Files.createDirectories(directory);
        Path file=directory.resolve("orderguard.json");
        OrderGuardConfig config=OrderGuardConfig.defaults();
        config.dlcOrder=List.of("BETA","ALPHA"); config.watchdogTicks=123;
        config.pins.put("tags",List.of("保持词条")); config.strictFullMatch=true;
        config.saveChecked(file);
        OrderGuardConfig loaded=OrderGuardConfig.read(file);
        check(loaded.dlcOrder.equals(config.dlcOrder),"sort preference persists");
        check(loaded.watchdogTicks==123 && loaded.strictFullMatch,"unrelated settings retained");
        check(loaded.pins.get("tags").equals(List.of("保持词条")),"UTF8 and unrelated pins retained");
        OrderGuardConfig copy=loaded.copy(); copy.pins.put("tags",List.of());
        check(!copy.pins.get("tags").equals(loaded.pins.get("tags")),"configuration copy independent");
        try(var files=Files.list(directory)) { check(files.noneMatch(path->path.toString().endsWith(".tmp")),"atomic save leaves no temporary file"); }
        for(String invalid:List.of("{", "{\"dlcOrder\":[\"A\",\"A\"]}","{\"dlcOrder\":[1]}","{\"dlcOrder\":[\"\"]}")) {
            Files.writeString(file,invalid);
            try { OrderGuardConfig.read(file); throw new AssertionError("invalid config accepted"); }
            catch(IllegalStateException expected) { check(Files.readString(file).equals(invalid),"invalid config preserved"); }
        }
        config.saveChecked(file);
        check(OrderGuardConfig.read(file).dlcOrder.equals(config.dlcOrder),"valid config restored");
        String valid = Files.readString(file);
        for (List<String> invalid : List.of(java.util.stream.IntStream.range(0, 513).mapToObj(i -> "DLC_" + i).toList(), List.of("x".repeat(129)))) {
            OrderGuardConfig malformed = config.copy(); malformed.dlcOrder = invalid;
            try { malformed.saveChecked(file); throw new AssertionError("invalid config saved"); }
            catch (IllegalArgumentException expected) { check(Files.readString(file).equals(valid), "invalid save preserves original config"); }
        }
        for (String mode : List.of("audit ", " AUDIT", "auidt", "", "OFF ")) {
            Files.writeString(file, "{\"tables\":{\"talent\":\"" + mode + "\"}}");
            check(!OrderGuardConfig.read(file).modeOf("talent").equals("canonical"), "invalid/audit mode never enables writes: " + mode);
        }
        for (String mode : List.of("null", "true", "123", "{}", "[]")) {
            Files.writeString(file, "{\"tables\":{\"talent\":" + mode + "}}");
            check(OrderGuardConfig.read(file).modeOf("talent").equals("audit"), "non-string mode fails safe: " + mode);
        }
        Files.writeString(file, "{\"tables\":false}");
        check(OrderGuardConfig.read(file).modeOf("profession").equals("audit"), "malformed tables object fails safe");
        for (String value : List.of("4294967297", "2147483648", "-1", "1.5", "1e99999", "\"12\"", "true", "null", "{}")) {
            Files.writeString(file, "{\"watchdogTicks\":" + value + ",\"reorder\":false,\"tables\":{\"talent\":\"audit\"}}");
            loaded = OrderGuardConfig.read(file);
            check(loaded.watchdogTicks == 600 && !loaded.reorder && loaded.modeOf("talent").equals("audit"), "invalid interval preserves safe config: " + value);
        }
        for (int value : List.of(0, 1, 600, Integer.MAX_VALUE)) {
            Files.writeString(file, "{\"watchdogTicks\":" + value + "}");
            check(OrderGuardConfig.read(file).watchdogTicks == value, "exact watchdog boundary: " + value);
        }
        System.out.println("CONFIG PASS ("+checks+" checks)");
    }
    private static void check(boolean ok,String name){ checks++; if(!ok)throw new AssertionError(name); }
}
