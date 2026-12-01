package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 统一瘟疫普通天赋和团队天赋的查询结果。
 *
 * <p>事件类别关闭或具体天赋类别关闭时都返回 false；在查询入口拦截可避免后续效果只依赖缓存状态继续执行，
 * 目标类和重载按版本可选。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.PlagueTalents", remap = false)
public abstract class PlagueTalentMixin {
    @Inject(method = {"has", "hasTeam"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$talent(ServerPlayer player, Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.EVENT) || !ContentGate.talent(talent)) result.setReturnValue(false);
    }
}
