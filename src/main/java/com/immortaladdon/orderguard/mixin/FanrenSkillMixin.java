package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在凡人修仙技能的直接施放入口执行事件门禁。
 *
 * <p>只改变 {@code cast} 的可执行结果；目标技能类和方法都是可选实现，{@code @Pseudo} 与 {@code require=0} 使未安装或版本变体安全跳过。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.fanren.FanrenSkill", remap = false)
public abstract class FanrenSkillMixin {
    @Inject(method = "cast", at = @At("HEAD"), cancellable = true, require = 0)
    private void orderguard$cast(CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
