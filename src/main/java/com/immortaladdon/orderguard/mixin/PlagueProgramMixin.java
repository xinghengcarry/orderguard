package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/**
 * 在瘟疫程序施放和步骤解析入口切断已关闭的武器/事件玩法。
 *
 * <p>对象返回值用 {@code null} 表示没有程序可执行，过程回调直接取消；两个入口同时覆盖“开始施放”和“继续解析”两条路径，
 * 目标类或方法缺失时由 {@code require=0} 兼容不同版本。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.noita.NoitaRuntime", remap = false)
public abstract class PlagueProgramMixin {
    @Inject(method = "cast", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$program(CallbackInfoReturnable<Object> result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || !ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) result.setReturnValue(null);
    }
    @Inject(method = "resolveStep", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$step(CallbackInfo result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || !ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) result.cancel();
    }
}
