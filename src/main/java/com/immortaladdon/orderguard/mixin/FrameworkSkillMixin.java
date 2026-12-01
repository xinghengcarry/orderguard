package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在 DLC 框架的统一技能施放入口按职业事件开关做服务端拦截。
 *
 * <p>高优先级 {@code HEAD} 注入保证关闭状态先于普通扩展逻辑返回；职业对象通过 {@code @Coerce} 接收，
 * 以兼容不同版本的描述类型，目标类缺失时由 {@code require=0} 安静跳过。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.core.SkillRuntime", remap = false, priority = 2000)
public abstract class FrameworkSkillMixin {
    @Inject(method = "cast", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$cast(ServerPlayer player, @Coerce Object profession, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.professionSpec(profession, ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
