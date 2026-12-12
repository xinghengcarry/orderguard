package com.immortaladdon.orderguard.content;

import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.BiFunction;
import java.util.Optional;
import java.util.stream.Collectors;

/** Validate one explicit target, apply through DCR, then publish a single final authority view. */
public final class ContentChangeService {
    private final ContentStatePort states;
    private final DcrCommandPort commands;
    private final Consumer<Outcome> publish;
    private final BiFunction<String,Integer,Optional<String>> capability;
    public record Actor(boolean configured, boolean permitted, Set<String> loadedProfessions) {
        public Actor { loadedProfessions = loadedProfessions.stream().map(ContentIdentity::canonical).collect(Collectors.toUnmodifiableSet()); }
    }
    public record Request(String profession, ContentCategory category, boolean enabled) { }
    public record Outcome(boolean success, boolean broadcast, boolean changed, ContentStatePort.View view,
                          String message, RuntimeException failure) { }
    public ContentChangeService(ContentStatePort states, DcrCommandPort commands, Consumer<Outcome> publish) {
        this(states, commands, publish, ignored -> Optional.empty());
    }
    public ContentChangeService(ContentStatePort states, DcrCommandPort commands, Consumer<Outcome> publish,
                                Function<String, Optional<String>> capability) {
        this(states,commands,publish,(profession,mask)->capability.apply(profession));
    }
    public ContentChangeService(ContentStatePort states, DcrCommandPort commands, Consumer<Outcome> publish,
                                BiFunction<String,Integer,Optional<String>> capability) {
        this.states = states; this.commands = commands; this.publish = publish;
        this.capability = capability;
    }
    public Outcome change(Actor actor, Request request) {
        boolean attempted = false;
        Outcome outcome;
        try {
            if (!actor.configured()) throw new IllegalStateException("序衡已在配置中停用");
            if (!actor.permitted()) throw new IllegalArgumentException("需要主机或管理员权限");
            String profession = ContentIdentity.canonical(request.profession());
            if (profession == null || !actor.loadedProfessions().contains(profession))
                throw new IllegalArgumentException("只允许修改已加载的 DLC 职业");
            if (request.category() == null || !ContentOwners.supported(profession, request.category()))
                throw new IllegalArgumentException("该 DLC 的类别门禁尚未接入");
            ContentStatePort.View before = states.read();
            if (!before.available()) throw new IllegalStateException("主机缺少 DCR 内容开关：" + before.backendStatus());
            int original = before.state().mask(profession);
            int desired = desired(original, request.category(), request.enabled());
            // Restoring all content needs no gameplay gate and must remain possible when an adapter is missing.
            // A partial enable still promises enforcement of the remaining disabled categories.
            if (desired != 0) {
                Optional<String> unsupported = capability.apply(profession,desired);
                if (unsupported.isPresent()) throw new IllegalStateException("内容适配能力不足：" + unsupported.get());
            }
            attempted = original != desired;
            // The adapter also verifies the existing save plan for an idempotent request, without toggling.
            ContentStatePort.View after = commands.apply(profession, request.category(), request.enabled());
            if (!after.available() || after.state().mask(profession) != desired)
                throw new IllegalStateException("DCR 未能确认目标开关状态");
            outcome = new Outcome(true, true, original != desired, after,
                    "当前世界已更新：" + request.category().title + (request.enabled() ? "已启用" : "已关闭"), null);
        } catch (RuntimeException failure) {
            ContentStatePort.View after;
            try { after = states.read(); }
            catch (RuntimeException readFailure) { failure.addSuppressed(readFailure); after = ContentStatePort.View.unavailable("READ_FAILED"); }
            outcome = new Outcome(false, attempted, false, after, "操作失败：" + failure.getMessage(), failure);
        }
        publish.accept(outcome);
        return outcome;
    }
    static int desired(int original, ContentCategory category, boolean enabled) {
        return category == ContentCategory.ALL ? (enabled ? 0 : 7)
                : enabled ? original & ~category.mask : original | category.mask;
    }
}
