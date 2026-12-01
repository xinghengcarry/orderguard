package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 团队天赋通过独立的队伍／升级查询生效，不经过普通 has(Talent)。 */
@Pseudo
@Mixin(targets = "com.immortaldlc.machina.MachinaTalents", remap = false)
public abstract class MachinaTeamTalentMixin {
    @Inject(method = "hasCurrentDriver", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$team(CallbackInfoReturnable<Boolean> result) {
        if (disabled()) result.setReturnValue(false);
    }
    @Inject(method = "currentDriverLevel", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$level(CallbackInfoReturnable<Integer> result) {
        if (disabled()) result.setReturnValue(0);
    }
    private static boolean disabled() {
        return !ContentGate.allowed("SENIOR_ENGINEER", ContentCategory.EVENT)
                || !ContentGate.allowed("SENIOR_ENGINEER", ContentCategory.TALENT);
    }
}
