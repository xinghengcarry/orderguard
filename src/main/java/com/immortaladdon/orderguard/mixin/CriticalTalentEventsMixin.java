package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 控制临界行者天赋事件的执行入口。
 *
 * <p>事件和天赋两个类别都关闭时才取消对应回调；目标方法按版本可选，{@code require=0} 允许同一适配器覆盖不同 DLC 版本。
 * 召唤物掉落、换维度和服务端 tick 等清理收尾由原实现保留。</p>
 */
@Pseudo
@Mixin(targets = {"com.mydlc.EchoTalent", "com.mydlc.LineTalent", "com.mydlc.RecordTalent", "com.mydlc.RevenantTalent", "com.mydlc.SecondChance", "com.mydlc.ShieldGuardTalent", "com.mydlc.SpilloverTalent", "com.mydlc.SynergyTalent", "com.mydlc.TalentHooks", "com.mydlc.VanguardTalent"}, remap = false)
public abstract class CriticalTalentEventsMixin {
    // 保留 onDrops、换维度和 ServerTick 的既有召唤物／复活收尾。
    @Inject(method = {"onDeath", "onDamage", "onDamagePre", "onSummonHurt", "onSummonDeath", "onEchoHurt", "onKill", "onEffectApplicable"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$talents(CallbackInfo result) {
        if (!ContentGate.allowed("CRITICAL_WALKER", ContentCategory.EVENT) || !ContentGate.allowed("CRITICAL_WALKER", ContentCategory.TALENT)) result.cancel();
    }
}
