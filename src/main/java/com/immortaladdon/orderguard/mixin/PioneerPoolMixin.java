package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/**
 * 关闭机械先驱的武器池抽取、节点卡牌和编译入口。
 *
 * <p>{@code draw} 以 {@code null} 表示没有可抽内容，节点启动直接取消，重新编译只在武器类别关闭时返回 false；
 * 事件类别和武器类别分别检查，避免只关闭其中一类时仍从另一条路径启动玩法。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.machina.PioneerPool", remap = false)
public abstract class PioneerPoolMixin {
    @Inject(method = "draw", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$draw(ServerPlayer player, CallbackInfoReturnable<Object> result) {
        if (!ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.WEAPON) || !ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.EVENT)) result.setReturnValue(null);
    }
    @Inject(method = "onNodeStart", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$card(CallbackInfo result) {
        if (!ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.WEAPON) || !ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.EVENT)) result.cancel();
    }
    @Inject(method = "tryRecompile", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$recompile(ServerPlayer player, ItemStack stack, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("MECHANICAL_PIONEER", ContentCategory.WEAPON)) result.setReturnValue(false);
    }
}
