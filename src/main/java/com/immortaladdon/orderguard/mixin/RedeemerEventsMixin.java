package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在救赎者主事件和虚空事件入口关闭新增玩法事件。
 *
 * <p>注入只覆盖事件效果，注销、停止、绑定物品保护等清理仍由目标实现继续处理；使用 {@code require=0} 兼容可选方法集合，
 * 避免把某个救赎版本缺少的事件当成启动错误。</p>
 */
@Pseudo
@Mixin(targets = {"com.immortaladdon.redeemer.RedeemerEvents", "com.immortaladdon.redeemer.RedeemerVoidEvents"}, remap = false)
public abstract class RedeemerEventsMixin {
    // 注销、停止、绑定物品保护继续执行；只拦截新的玩法事件。
    @Inject(method = {"onAscensionErase", "onDamagePre", "onThornsHurt", "onStigmataHurt", "onPlayerDeath", "onRedeemerHitBonuses", "onKill", "onEffectApplicable", "onPlayerTick", "onAscensionFlight", "onServerTick"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$events(CallbackInfo result) {
        if (!ContentGate.allowed("REDEEMER", ContentCategory.EVENT)) result.cancel();
    }
}
