package com.immortaladdon.orderguard.compat;

import java.util.List;

/** 证据与修复状态分开保存，关联来源不等于责任认定。 */
public record CompatFinding(String code, Level level, String title, String detail, List<String> sources, boolean repaired) {
    public enum Level { ERROR, WARNING, INFO }
    public CompatFinding { sources = List.copyOf(sources); }
    public boolean needsReview() { return code.startsWith("REVIEW_"); }
    public boolean needsNotice() { return level != Level.INFO && !needsReview(); }
    public CompatFinding repaired(boolean value) { return new CompatFinding(code, level, title, detail, sources, value); }
}
