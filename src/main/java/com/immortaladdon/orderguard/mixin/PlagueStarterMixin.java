package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 阻止瘟疫职业在开局事件或武器类别关闭时发放初始病毒。
 *
 * <p>初始内容同时属于玩法事件和武器池，两个类别任一关闭就取消 {@code grantStartingVirus}；可选目标使用 {@code require=0}。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.PlagueEvents", remap = false)
public abstract class PlagueStarterMixin {
    @Inject(method = "grantStartingVirus", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$starter(CallbackInfo result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || !ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) result.cancel();
    }
}
