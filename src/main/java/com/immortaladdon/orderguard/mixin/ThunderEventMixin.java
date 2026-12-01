package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在雷狱职业的服务端身份判断入口执行事件类别门禁。
 *
 * <p>关闭时让带玩家参数的职业判断返回 false，避免事件处理把玩家重新识别为雷狱职业；目标类可选，方法缺失由 {@code require=0} 兼容。</p>
 */
@Pseudo
@Mixin(targets = {"com.immortaladdon.leiyu.LeiyuProfession", "com.immortaladdon.thunderwalker.ThunderWalkerProfession"}, remap = false)
public abstract class ThunderEventMixin {
    @Inject(method = "is(Lnet/minecraft/server/level/ServerPlayer;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$event(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.disabled("LEIYU", ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
