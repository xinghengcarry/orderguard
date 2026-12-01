package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 为临界行者的职业和替身技能事件回调增加可选门禁。
 *
 * <p>目标类属于可选 DLC，因此使用 {@code @Pseudo}、{@code remap=false} 和 {@code require=0}；目标类或某个版本特有方法缺失时不阻断启动。
 * 仅在事件类别关闭时于 {@code HEAD} 取消列出的事件，不移除职业注册，也不影响其他类别内容。</p>
 */
@Pseudo
@Mixin(targets = {"com.mydlc.CriticalProfession", "com.mydlc.StandInSkill"}, remap = false)
public abstract class CriticalForgeEventsMixin {
    @Inject(method = {"onOutgoingDamage", "onSummonDeath", "onHeal"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$events(CallbackInfo result) {
        if (!ContentGate.allowed("CRITICAL_WALKER", ContentCategory.EVENT)) result.cancel();
    }
}
