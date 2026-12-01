package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.ContentGate;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 覆盖自选包、替换池和扩展 API 等绕过核心 available 的获取入口。 */
@Mixin(targets = "com.tearhpi.immortal.profession.ProfessionService", remap = false, priority = 2000)
public abstract class TalentGrantMixin {
    @Inject(method = "grantTalent(Lnet/minecraft/server/level/ServerPlayer;Lcom/tearhpi/immortal/profession/Talent;)Z", at = @At("HEAD"), cancellable = true)
    private static void orderguard$grant(ServerPlayer player, Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.talent(talent)) result.setReturnValue(false);
    }
}
