package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** 本地归一与主机对齐的写入日志；不能用旧快照覆盖事务外的新增、替换或缓存变化。 */
final class TableTransaction {
    private final List<Attempt> attempted = new ArrayList<>();

    private static final class Attempt {
        final ManagedTable table;
        final Snapshot before;
        final ManagedTable.Undo undo;
        final TableResult result;
        final Plan plan;
        Snapshot receipt;
        Attempt(ManagedTable table, Snapshot before, ManagedTable.Undo undo, TableResult result, Plan plan) {
            this.table = table; this.before = before; this.undo = undo; this.result = result; this.plan = plan;
        }
    }

    void apply(ManagedTable table, Snapshot before, Plan plan, TableResult result) throws Exception {
        synchronized (table.monitor()) {
            SnapshotChecks.verify(table, before, true);
            if (!table.needsWrite(before, plan.ordered)) {
                result.status = "UNCHANGED";
                return;
            }
            Attempt attempt = new Attempt(table, before, table.checkpoint(before), result, plan);
            attempted.add(attempt);
            try {
                TableOperations.apply(table, before, plan, result);
            } finally {
                try { attempt.receipt = table.snapshot(true, new ArrayList<>()); }
                catch (Throwable unreadable) {
                    result.notes.add("写入后的撤销凭据不可读，恢复将保持保守：" + TableOperations.describe(unreadable));
                }
            }
        }
    }

    void rollback(List<String> notes) {
        for (int i = attempted.size() - 1; i >= 0; i--) {
            Attempt attempt = attempted.get(i);
            synchronized (attempt.table.monitor()) {
                try {
                    if (!owned(attempt.before, attempt.receipt, attempt.plan))
                        throw new IllegalStateException("撤销凭据含外部内容或不可读，保留现场而不覆盖 DLC 数据");
                    SnapshotChecks.verify(attempt.table, attempt.receipt, true);
                    attempt.undo.restore(attempt.result.notes);
                    Snapshot restored = attempt.table.snapshot(true, new ArrayList<>());
                    TableOperations.restored(attempt.before, restored, attempt.result);
                } catch (Throwable failure) {
                    String message = attempt.table.id() + " 恢复失败：" + TableOperations.describe(failure);
                    notes.add(message);
                    attempt.result.notes.add(message);
                    attempt.result.error = (attempt.result.error == null ? "" : attempt.result.error + "；") + message;
                    TableOperations.failed(attempt.table, attempt.result,
                            new IllegalStateException(attempt.result.error, failure), FailureCode.ROLLBACK_CONFLICT, "rollback");
                }
            }
        }
    }

    private static boolean owned(Snapshot before, Snapshot after, Plan plan) {
        if (after == null || before.caches.size() != after.caches.size()
                || !new HashSet<>(before.enumSetMembers).equals(new HashSet<>(after.enumSetMembers))) return false;
        IdentityHashMap<Object, Entry> originals = new IdentityHashMap<>();
        before.entries.forEach(entry -> originals.put(entry.element, entry));
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entry entry : after.entries) {
            Entry original = originals.get(entry.element);
            if (original == null || !seen.add(entry.element) || !original.key.equals(entry.key)
                    || !original.tieBreak.equals(entry.tieBreak)) return false;
        }
        IdentityHashMap<Object, Integer> target = new IdentityHashMap<>();
        for (int i = 0; i < plan.ordered.size(); i++) target.put(plan.ordered.get(i).element, i);
        for (SwitchCache cache : after.caches) {
            SwitchCache original = before.caches.stream().filter(old -> old.holder == cache.holder
                    && old.fieldName.equals(cache.fieldName)).findFirst().orElse(null);
            if (original == null || !Arrays.equals(original.values, cache.values)
                    && !Arrays.equals(original.permute(before, target, plan.ordered.size()), cache.values)) return false;
        }
        return true;
    }
}
