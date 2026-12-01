package com.immortaladdon.orderguard.runtime;

import com.immortaladdon.orderguard.layout.*;
import com.immortaladdon.orderguard.table.ManagedTable;
import java.util.*;

/** 写入前的乐观一致性检查；门面锁不能约束第三方直接写表。 */
final class SnapshotChecks {
    static final int MAX_ATTEMPTS = 3;

    private SnapshotChecks() { }

    static final class Changed extends IllegalStateException {
        final String table;
        Changed(String table) {
            super(table + " 在预检后发生变化，拒绝使用过期快照写回");
            this.table = table;
        }
    }

    static void verify(ManagedTable table, Snapshot expected, boolean caches) {
        Snapshot actual = table.snapshot(caches, new ArrayList<>());
        if (!same(expected, actual)) throw new Changed(table.id());
    }

    static boolean same(Snapshot before, Snapshot after) {
        if (before.rawSize != after.rawSize || before.entries.size() != after.entries.size()
                || before.containerIdentity != after.containerIdentity
                || !new HashSet<>(before.enumSetMembers).equals(new HashSet<>(after.enumSetMembers))
                || before.caches.size() != after.caches.size()) return false;
        for (int i = 0; i < before.entries.size(); i++) {
            Entry left = before.entries.get(i), right = after.entries.get(i);
            if (!left.key.equals(right.key) || !left.tieBreak.equals(right.tieBreak)
                    || left.element != right.element || left.index != right.index || left.ordinal != right.ordinal)
                return false;
        }
        for (SwitchCache left : before.caches) {
            SwitchCache right = after.caches.stream()
                    .filter(cache -> cache.holder == left.holder && cache.fieldName.equals(left.fieldName))
                    .findFirst().orElse(null);
            if (right == null || left.arrayIdentity != right.arrayIdentity || !Arrays.equals(left.values, right.values)) return false;
        }
        return true;
    }
}
