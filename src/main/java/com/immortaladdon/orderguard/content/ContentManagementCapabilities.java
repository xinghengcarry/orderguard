package com.immortaladdon.orderguard.content;

import com.immortaladdon.orderguard.compat.ContentAdapterPlugin;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** A manager must never advertise a successful disable when its gameplay adapter is missing. */
public final class ContentManagementCapabilities {
    private ContentManagementCapabilities() { }
    public static Optional<String> disabledReason(String profession) {
        return disabledForMask(profession,ContentCategory.ALL.mask);
    }
    public static Optional<String> disabledForMask(String profession, int mask) {
        Optional<String> launch = ContentAdapterPlugin.disabledReason(profession, mask);
        return launch.isPresent() ? launch : ContentRuntimeCapabilities.disabledReason(profession,mask);
    }
    public static String statusMessage() {
        Map<String, String> issues = new LinkedHashMap<>(ContentAdapterPlugin.unsupportedAdapters());
        issues.putAll(ContentRuntimeCapabilities.unsupportedAdapters());
        if (issues.isEmpty()) return "";
        return "部分内容适配不可用，相关开关请求将拒绝：" + issues.values().iterator().next();
    }
    /** Explicit lifecycle check; caller can reject entering only the affected unsupported world. */
    public static Map<String, String> validateDisabled(ContentState state) {
        Map<String, String> violations = new LinkedHashMap<>();
        state.masks().forEach((profession, mask) -> {
            if (profession.equals("*")) violations.put("*", "本世界 DCR 权威开关尚未确认，不能按全部启用进入玩法");
            else if (mask != 0) disabledForMask(profession,mask).ifPresent(reason -> violations.put(profession,reason));
        });
        return Map.copyOf(violations);
    }
}
