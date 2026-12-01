package com.immortaladdon.orderguard.sort;

import com.immortaladdon.orderguard.OrderGuardConfig;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** 保存偏好只写磁盘，绝不在运行中的世界改动表或活动配置。 */
public final class DlcOrdering {
    private DlcOrdering() { }
    public static OrderGuardConfig editableConfig() {
        return OrderGuardConfig.readOrDefault();
    }
    public static synchronized OrderGuardConfig save(List<DlcGroup> groups, List<String> previous, boolean reset) throws IOException {
        return save(OrderGuardConfig.path(), groups, previous, reset);
    }
    public static synchronized OrderGuardConfig save(Path file, List<DlcGroup> groups, List<String> previous, boolean reset) throws IOException {
        OrderGuardConfig next = pending(OrderGuardConfig.read(file), groups, previous, reset);
        next.saveChecked(file);
        return next;
    }
    /** 构造与保存完全一致的待应用配置，供预览使用。 */
    public static OrderGuardConfig pending(OrderGuardConfig source, List<DlcGroup> groups, List<String> previous, boolean reset) {
        OrderGuardConfig next = source.copy();
        next.dlcOrder = reset ? List.of() : DlcOrder.savedIds(groups, previous);
        next.lockCoreSegment = true;
        if (reset) {
            next.pins.put("profession", List.of());
            next.pins.put("talent", List.of());
        }
        return next;
    }
    public static boolean canApply(OrderGuardConfig config) {
        return config.enabled && config.reorder && "canonical".equals(config.modeOf("profession"))
                && "canonical".equals(config.modeOf("talent"));
    }
}
