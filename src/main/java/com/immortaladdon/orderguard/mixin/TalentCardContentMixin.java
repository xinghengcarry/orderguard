package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.ContentGate;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 已生成的卡片也必须遵守当前内容开关；confirm 直接写天赋，不经过 grantTalent。 */
@Mixin(targets = "com.tearhpi.immortal.profession.TalentCardState", remap = false, priority = 2000)
public abstract class TalentCardContentMixin {
    @Inject(method = "claimable(Lcom/tearhpi/immortal/profession/Talent;Lnet/minecraft/nbt/CompoundTag;)Z",
            at = @At("HEAD"), cancellable = true)
    private static void orderguard$claimable(Talent talent, CompoundTag data, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.talent(talent)) result.setReturnValue(false);
    }
}
