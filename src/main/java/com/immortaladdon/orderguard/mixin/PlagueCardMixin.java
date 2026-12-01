package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 在卡牌消费前拒绝操作；保留菜单数据和已持有物品。 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.menu.PlagueCardOffers", remap = false)
public abstract class PlagueCardMixin {
    @Inject(method = {"handle", "pickAffix"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$card(CallbackInfo result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || !ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) result.cancel();
    }
}
