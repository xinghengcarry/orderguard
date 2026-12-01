package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/** 保留属性刷新和 onRunEnd 清理；关闭玩法时其职业／天赋判断返回 false。 */
@Pseudo
@Mixin(targets = "com.immortaldlc.fanren.FanrenCore", remap = false)
public abstract class FanrenContentMixin {
    @Inject(method = "isFanren", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$profession(CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.EVENT)) result.setReturnValue(false);
    }
    @Inject(method = "has", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$talent(ServerPlayer player, Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.EVENT) || !ContentGate.talent(talent)) result.setReturnValue(false);
    }
    @Inject(method = "teamTalent", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$team(CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.EVENT) || !ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.TALENT)) result.setReturnValue(false);
    }
    @Inject(method = "handleKill", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$kill(CallbackInfo result) {
        if (!ContentGate.allowed("FANREN_CULTIVATOR", ContentCategory.EVENT)) result.cancel();
    }
}
