package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 适配黎明使者生成的天赋池，在字符串和天赋对象两种 {@code has} 重载上执行天赋门禁。
 *
 * <p>{@code @Coerce} 让两版参数表示都能进入同一判断；仅在对应类别关闭时返回 false，目标方法缺失由 {@code require=0} 忽略。</p>
 */
@Pseudo
@Mixin(targets = "cn.blockforge.generated.radiantcultivator.compat.RadiantTalentPool", remap = false)
public abstract class RadiantTalentMixin {
    @Inject(method = {"has(Lnet/minecraft/server/level/ServerPlayer;Ljava/lang/String;)Z", "has(Lnet/minecraft/server/level/ServerPlayer;Lcom/tearhpi/immortal/profession/Talent;)Z"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$talent(ServerPlayer player, @Coerce Object talent, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.disabled("RADIANT", ContentCategory.TALENT)) result.setReturnValue(false);
    }
}
