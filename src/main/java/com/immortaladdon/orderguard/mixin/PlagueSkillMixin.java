package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 对瘟疫主动技能的施放和可施放判断增加事件类别门禁。
 *
 * <p>两个布尔入口都返回 false，避免界面判断与实际施放出现分叉；目标技能类可选，方法缺失由 {@code require=0} 忽略。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.PlagueActive", remap = false)
public abstract class PlagueSkillMixin {
    @Inject(method = {"cast", "canCast"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$cast(CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
