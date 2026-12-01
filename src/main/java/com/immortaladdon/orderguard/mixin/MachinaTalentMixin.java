package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 统一机械工程和机械先驱的普通天赋查询。
 *
 * <p>天赋自身必须通过天赋类别门禁，所属职业的事件类别也必须开启；在 {@code has} 的 {@code HEAD} 返回 false，
 * 防止查询结果继续触发后续玩法。目标类是可选实现，使用 {@code require=0}。</p>
 */
@Pseudo
@Mixin(targets = {"com.immortaldlc.machina.MachinaTalents", "com.immortaldlc.machina.PioneerTalents"}, remap = false)
public abstract class MachinaTalentMixin {
    @Inject(method = "has", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$has(ServerPlayer player, Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.talent(talent) || talent != null && !ContentGate.allowed(talent.theme(), ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
