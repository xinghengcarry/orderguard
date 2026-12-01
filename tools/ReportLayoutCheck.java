import com.google.gson.*;
import com.immortaladdon.orderguard.layout.*;
import java.nio.file.*;
import java.util.*;

/** 用真实计划器验证升级配置保留报告中的数字位置，不读取或修改存档。 */
public final class ReportLayoutCheck {
    private static List<String> strings(JsonArray array) {
        return java.util.stream.StreamSupport.stream(array.spliterator(), false).map(JsonElement::getAsString).toList();
    }
    public static void main(String[] args) throws Exception {
        JsonObject report = JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        JsonObject config = JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject();
        JsonObject baseline = JsonParser.parseString(Files.readString(Path.of(args[2]))).getAsJsonObject();
        if (!config.getAsJsonArray("dlcOrder").isEmpty() || !config.get("lockCoreSegment").getAsBoolean()) throw new AssertionError("pins must remain effective");
        int preserved = 0;
        for (JsonElement value : report.getAsJsonArray("tables")) {
            JsonObject table = value.getAsJsonObject();
            String id = table.get("id").getAsString();
            if (!Set.of("profession", "talent").contains(id)) continue;
            List<String> old = strings(table.getAsJsonArray("order"));
            List<Entry> entries = new ArrayList<>();
            for (int i = 0; i < old.size(); i++) entries.add(new Entry(old.get(i), "", old.get(i), i, i));
            if (id.equals("profession")) entries.add(new Entry("DUELIST", "", "DUELIST", -1, -1));
            Collections.shuffle(entries, new Random(320));
            Plan plan = LayoutPlanner.plan(new Snapshot(entries, entries.size(), List.of(), List.of()),
                    strings(baseline.getAsJsonArray(id)), strings(config.getAsJsonObject("pins").getAsJsonArray(id)), true);
            if (!plan.duplicates.isEmpty() || !plan.keys.subList(0, old.size()).equals(old)) throw new AssertionError("old indices moved: " + id);
            if (id.equals("profession") && !plan.keys.get(old.size()).equals("DUELIST")) throw new AssertionError("restored profession must append");
            preserved += old.size();
        }
        System.out.println("REPORT LAYOUT PASS (" + preserved + " preserved indices; DUELIST appended)");
    }
}
