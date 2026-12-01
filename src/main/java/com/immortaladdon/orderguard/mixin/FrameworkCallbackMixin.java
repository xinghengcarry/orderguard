package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.ContentCallbacks;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 包装 DLC 框架返回的事件回调，让开关在回调实际执行时生效。
 *
 * <p>注入两个可能承载回调的框架入口的 {@code listener()} 返回值，不注销已注册回调，也不改写 PackState；
 * 包装器在调用时读取当前服务端状态，因此开关可热切换并覆盖已有回调。</p>
 */
@Pseudo
@Mixin(targets = {"com.immortaldlc.core.DlcEvents$Hook", "com.immortaldlc.core.ContentRegistry$ManaHook"}, remap = false)
public abstract class FrameworkCallbackMixin {
    @Inject(method = "listener", at = @At("RETURN"), cancellable = true, require = 0)
    private void orderguard$callback(CallbackInfoReturnable<Object> result) {
        Object original = result.getReturnValue(), wrapped = ContentCallbacks.wrap(original);
        if (wrapped != original) result.setReturnValue(wrapped);
    }
}
