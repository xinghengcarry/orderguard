package diagnostics045;

import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.compat.*;
import com.immortaladdon.orderguard.report.*;
import java.util.*;

/** Isolated production diagnostic checks; no Forge lifecycle or game launch. */
public final class Diagnostics045Harness {
    private static int checks;
    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) throw new AssertionError(message);
    }
    private static TableResult table(String status, String... keys) {
        TableResult result = new TableResult("profession", "canonical");
        result.status = status;
        result.after = List.of(keys);
        return result;
    }
    private static List<LateInjections.Record> inspect(String phase, TableResult table) {
        return LateInjections.inspect(phase, Map.of(table.table, table));
    }
    private static void start() {
        LateInjections.reset();
        OrderGuardMod.LOG.lines.clear();
        inspect("commonSetup", table("AUDIT", "NONE", "CORE"));
    }
    public static void main(String[] args) {
        start();
        check(inspect("commonSetup", table("AUDIT", "NONE", "CORE")).isEmpty(), "stable table");
        var loaded = inspect("loadComplete", table("OK", "NONE", "CORE", "IMPERIAL2"));
        check(loaded.size() == 1, "added profession retained");
        var record = loaded.get(0);
        check(record.collected && !record.strict, "validated loadComplete is informational");
        check(record.previousPass.equals("commonSetup") && record.pass.equals("loadComplete"), "actual phases retained");
        check(record.added.equals(List.of("IMPERIAL2")), "exact observed added identity");
        check(OrderGuardMod.LOG.lines.size() == 1 && OrderGuardMod.LOG.lines.get(0).startsWith("INFO"), "no loadComplete warning/error");
        check(record.message().contains("已收录"), "successful collection explained");
        check(!record.message().contains("联机") && !record.message().contains("注册表"), "no unobserved outcome");
        try { record.added.add("bad"); throw new AssertionError("mutable evidence"); }
        catch (UnsupportedOperationException expected) { checks++; }
        check(LateInjections.accumulated().size() == 1, "cumulative evidence");
        var runtime = inspect("serverStart", table("UNCHANGED", "NONE", "CORE", "IMPERIAL2", "LATE"));
        check(runtime.get(0).strict && runtime.get(0).collected, "post-load observation warns without failure claim");
        check(OrderGuardMod.LOG.lines.get(1).startsWith("WARN"), "post-load warning");
        start();
        var failed = inspect("loadComplete", table("FAILED", "NONE", "CORE", "BROKEN")).get(0);
        check(failed.strict && !failed.collected, "failed collection not announced successful");
        check(failed.message().contains("未通过") && !failed.message().contains("已收录"), "failed diagnostic precise");
        start();
        TableResult damaged = table("OK", "NONE", "CORE", "DAMAGED");
        damaged.contentIntact = false;
        check(!inspect("loadComplete", damaged).get(0).collected, "content loss cannot be called collected");
        start();
        inspect("loadComplete", table("UNCHANGED", "NONE"));
        check(OrderGuardMod.LOG.lines.get(0).startsWith("WARN"), "shrink observed");
        check(!OrderGuardMod.LOG.lines.get(0).contains("对端 DLC 缺失"), "shrink cause not invented");
        start();
        check(inspect("loadComplete", table("OFF", "NONE", "CORE", "HIDDEN")).isEmpty(), "disabled tables ignored");
        check(inspect("loadComplete", table("SKIPPED", "NONE", "CORE", "HIDDEN")).isEmpty(), "skipped tables ignored");
        LateInjections.reset();
        check(LateInjections.accumulated().isEmpty(), "session reset clears evidence");
        var warning = new CompatFinding("ARCHIVE_SCAN:one", CompatFinding.Level.WARNING, "未完成", "details", List.of(), false);
        var repaired = new CompatFinding("ORDINAL:profession", CompatFinding.Level.ERROR, "已修复", "details", List.of(), true);
        var partial = new CompatResult(true, true, false, "test", List.of(), List.of(warning, repaired));
        check(partial.status() == CompatResult.Status.PARTIAL, "partial status retained");
        check(partial.summary().startsWith("部分 DLC 检测未完成；"), "partial warning summary never hides coverage");
        var onlyRepaired = new CompatResult(true, true, false, "test", List.of(), List.of(repaired));
        check(onlyRepaired.summary().startsWith("部分 DLC 检测未完成；"), "partial repaired summary never claims complete");
        check(CompatPresentation.summary(onlyRepaired).contains("部分检测未完成"), "player summary coverage");
        var complete = new CompatResult(true, true, true, "test", List.of(), List.of());
        check(complete.summary().equals("DLC 检测范围内未发现冲突"), "complete summary preserved");
        var historical = new CompatFinding("REVIEW_PLUGIN:sample", CompatFinding.Level.INFO, "待核验", "hash diagnostic", List.of(), false);
        var info = new CompatResult(true, true, true, "test", List.of(), List.of(historical));
        check(historical.needsReview() && !historical.needsNotice(), "historical hash classification retained");
        check(CompatPresentation.cards(info).isEmpty() && !info.needsNotice(), "diagnostic-only findings stay quiet");
        check(CompatResult.pending().status() == CompatResult.Status.PENDING, "pending status retained");
        System.out.println("PASS diagnostics045 checks=" + checks);
    }
}
