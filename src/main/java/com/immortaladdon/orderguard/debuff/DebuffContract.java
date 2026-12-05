package com.immortaladdon.orderguard.debuff;

import java.nio.charset.StandardCharsets;
import java.util.*;
import com.immortaladdon.orderguard.core.CoreProfiles;

/** Wire identities and budgets. Neither local ordinals nor presentation preferences enter the digest. */
public record DebuffContract(List<Entry> entries, String digest) {
    public static final String PROTOCOL = "oghud1";
    // 1024 * (256 UTF-8 bytes + metadata) fits the 512 KiB descriptor budget.
    public static final int MAX_TYPES = 1024, MAX_ID = 256, MAX_BYTES = 524288;
    public record Entry(String id, boolean leveled, boolean powerful, int maxLevel) {
        public Entry {
            if (id == null || id.getBytes(StandardCharsets.UTF_8).length > MAX_ID
                    || !id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || maxLevel < 1)
                throw new IllegalArgumentException("Invalid debuff identity/semantics: " + id);
        }
    }
    public DebuffContract(List<Entry> entries) { this(canonical(entries), ""); }
    public DebuffContract {
        entries = canonical(entries);
        StringBuilder text = new StringBuilder(PROTOCOL).append('\n');
        for (Entry e : entries) text.append(e.id()).append('|').append(e.leveled()).append('|')
                .append(e.powerful()).append('|').append(e.maxLevel()).append('\n');
        String computed = CoreProfiles.sha256(text.toString().getBytes(StandardCharsets.UTF_8));
        if (!digest.isEmpty() && !digest.equals(computed)) throw new IllegalArgumentException("Debuff digest mismatch");
        digest = computed;
    }
    private static List<Entry> canonical(List<Entry> input) {
        if (input.isEmpty() || input.size() > MAX_TYPES) throw new IllegalArgumentException("Debuff dictionary exceeds negotiated budget");
        List<Entry> copy = new ArrayList<>(input); copy.sort(Comparator.comparing(Entry::id));
        String previous = null;
        for (Entry entry : copy) {
            if (entry.id().equals(previous)) throw new IllegalArgumentException("Undeclared debuff alias: " + previous);
            previous = entry.id();
        }
        return List.copyOf(copy);
    }
    public int words() { return (entries.size() + 63) >>> 6; }
    public void validate(long[] bits, int[] levels) {
        if (bits.length != words() || levels.length != entries.size()) throw new IllegalArgumentException("HUD array size mismatch");
        int tail = entries.size() & 63;
        if (tail != 0 && (bits[bits.length - 1] >>> tail) != 0) throw new IllegalArgumentException("HUD unused bits set");
        for (int i=0;i<levels.length;i++) {
            if (levels[i] < 0 || ((bits[i >>> 6] & (1L << (i & 63))) != 0) != (levels[i] > 0))
                throw new IllegalArgumentException("HUD level/presence mismatch");
        }
    }
}
