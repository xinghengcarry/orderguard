package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在太极门的会话识别入口执行事件类别门禁。
 *
 * <p>事件关闭时让服务端的 {@code inSession} 返回 false，调用方即可停止后续玩法；注入不改变职业枚举或客户端菜单状态。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.taiji.gameplay.TaijiGate", remap = false)
public abstract class TaijiEventMixin {
    @Inject(method = "inSession", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$event(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.disabled("TAIJI", ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
