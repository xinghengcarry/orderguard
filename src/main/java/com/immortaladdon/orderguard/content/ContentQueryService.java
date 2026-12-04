package com.immortaladdon.orderguard.content;

/** Management query; Mixins use ContentGate and never enter this use case. */
public final class ContentQueryService {
    private final ContentStatePort states;
    public ContentQueryService(ContentStatePort states) { this.states = states; }
    public record Reply(ContentStatePort.View view, boolean editable, String message) { }
    public Reply query(boolean enabled, boolean permitted, String message) {
        if (!enabled) return new Reply(ContentStatePort.View.unavailable("DISABLED"), false, "序衡已在配置中停用");
        ContentStatePort.View view = states.read();
        return new Reply(view, permitted, message);
    }
}
