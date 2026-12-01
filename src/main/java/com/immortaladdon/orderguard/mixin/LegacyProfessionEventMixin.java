package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 保留 matches 的身份识别和 UI；只拦截服务端玩法判断。 */
@Pseudo
@Mixin(targets = {"com.immortaladdon.inventor.InventorProfession", "com.immortaladdon.duelist.DuelistProfession", "com.immortaladdon.redeemer.RedeemerProfession", "com.immortaladdon.plague.PlagueProfession"}, remap = false)
public abstract class LegacyProfessionEventMixin {
    @Inject(method = "is(Lnet/minecraft/server/level/ServerPlayer;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$is(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.current(player, ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
