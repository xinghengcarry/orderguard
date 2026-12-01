package com.immortaladdon.orderguard.content;

import java.util.*;

/** DCR 同步文本的不可变视图；未知类别不改变已有状态。 */
public final class ContentState {
    private final Map<String, Integer> masks;
    private ContentState(Map<String, Integer> masks) { this.masks = Map.copyOf(masks); }
    public static ContentState parse(String body) {
        Map<String, Integer> values = new HashMap<>();
        if (body != null) for (String line : body.split("\n")) {
            String[] parts = line.trim().split(":", -1);
            if (parts.length >= 2) parts[1] = ContentIdentity.canonical(parts[1]);
            if (parts.length == 2 && parts[0].equals("P") && !parts[1].isBlank()) values.put(parts[1], 7);
            else if (parts.length == 3 && parts[0].equals("C") && !parts[1].isBlank()) {
                try {
                    ContentCategory category = ContentCategory.valueOf(parts[2]);
                    if (category != ContentCategory.ALL) values.merge(parts[1], category.mask, (a, b) -> a | b);
                }
                catch (IllegalArgumentException unknown) { }
            }
        }
        return new ContentState(values);
    }
    public int mask(String profession) { return masks.getOrDefault(ContentIdentity.canonical(profession), 0); }
    public boolean anyDisabled(ContentCategory category) {
        return masks.values().stream().anyMatch(mask -> (mask & category.mask) == category.mask);
    }
    public boolean disabled(String profession, ContentCategory category) {
        return profession != null && (mask(profession) & category.mask) == category.mask;
    }
}
