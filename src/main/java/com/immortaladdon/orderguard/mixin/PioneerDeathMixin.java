package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在机械先驱死亡钩子的最前端关闭其事件类复活或死亡后处理。
 *
 * <p>只取消 {@code onDeath} 这条玩法入口，目标类缺失或方法签名变化时由 {@code @Pseudo} 和 {@code require=0} 跳过，
 * 不影响职业登记和已有状态。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.machina.PioneerDeathHook", remap = false)
public abstract class PioneerDeathMixin {
    @Inject(method = "onDeath", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$revive(CallbackInfo result) {
        if (!ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.EVENT)) result.cancel();
    }
}
