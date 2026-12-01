package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Profession;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 适配黎明使者生成的职业兼容类，在玩家识别和职业识别两个入口执行事件门禁。
 *
 * <p>目标类来自生成代码，故使用 {@code @Pseudo}、显式描述符和 {@code require=0}；只改变识别结果，
 * 不触碰生成类的注册或客户端展示。</p>
 */
@Pseudo
@Mixin(targets = "cn.blockforge.generated.radiantcultivator.compat.RadiantProfessions", remap = false)
public abstract class RadiantContentMixin {
    @Inject(method = "isPlayer", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$player(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.disabled("RADIANT", ContentCategory.EVENT)) result.setReturnValue(false);
    }
    @Inject(method = "is(Lcom/tearhpi/immortal/profession/Profession;)Z", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$profession(Profession profession, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.disabled("RADIANT", ContentCategory.EVENT)) result.setReturnValue(false);
    }
}
