package com.immortaladdon.orderguard.compat;

/** 只有加载完成且显示条件合适时才消费；自动提示每次启动至多一次。 */
public final class StartupNotice {
    private boolean consumed;
    public boolean claim(CompatResult result, boolean popupEnabled, boolean suitableScreen) {
        if (consumed || !popupEnabled || !suitableScreen || !result.needsNotice()) return false;
        consumed = true;
        return true;
    }
}
