package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拦截 DLC 框架物品的发放入口，防止关闭职业后仍通过 API 获得其武器或装备。
 *
 * <p>归属由 {@code DlcItem.path()} 解析，注入在 {@code give} 的 {@code HEAD}；只拒绝这次发放，不处理玩家已持有的物品。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.api.DlcItem", remap = false)
public abstract class FrameworkItemMixin {
    @Shadow public abstract String path();
    @Inject(method = "give(Lnet/minecraft/server/level/ServerPlayer;I)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private void orderguard$give(ServerPlayer player, int count, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed(ContentOwners.professionOf("immortal_dlc", path()), ContentCategory.WEAPON)) result.setReturnValue(false);
    }
}
