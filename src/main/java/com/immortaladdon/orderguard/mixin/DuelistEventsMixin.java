package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在决斗者的服务端事件入口统一执行事件类别门禁。
 *
 * <p>注入点在各回调 {@code HEAD}，关闭时直接取消本次事件；{@code require=0} 用于兼容目标 DLC 缺少或改名的可选钩子，
 * 不改变职业登记和菜单识别。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.duelist.DuelistEvents", remap = false)
public abstract class DuelistEventsMixin {
    @Inject(method = {"onServerTick", "onPre", "onCalculate", "onLivingHurt", "onLivingDamage", "afterBattle"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$events(CallbackInfo result) {
        if (!ContentGate.allowed("DUELIST", ContentCategory.EVENT)) result.cancel();
    }
}
