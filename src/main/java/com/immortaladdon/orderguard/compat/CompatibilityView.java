package com.immortaladdon.orderguard.compat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Supplier;

/** Client-thread view: refresh on publication and export the current published result. */
public final class CompatibilityView {
    private final Supplier<CompatResult> source;
    private CompatResult result;
    public CompatibilityView(Supplier<CompatResult> source) {
        this.source = Objects.requireNonNull(source); result = Objects.requireNonNull(source.get());
    }
    public CompatResult result() { return result; }
    public boolean refresh() {
        CompatResult next = Objects.requireNonNull(source.get());
        if (next == result) return false;
        result = next; return true;
    }
    public void writeReport(Path path) throws IOException { exportReport(path); }
    /** Export the newest publication and return its complete/diagnostic destination. */
    public Path exportReport(Path path) throws IOException {
        refresh();
        return CompatReport.writeCurrent(path, result);
    }
}
