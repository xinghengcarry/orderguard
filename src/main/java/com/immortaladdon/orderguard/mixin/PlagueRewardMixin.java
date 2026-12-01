package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在瘟疫奖励发放入口阻止关闭武器类别后的瘟疫物品奖励。
 *
 * <p>只按物品注册表的 {@code plague} 命名空间拦截，空栈和其他 DLC/核心奖励继续通过；注入位于 {@code give} 的 {@code HEAD}，
 * 因而不会先写入玩家库存。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.PlagueState", remap = false)
public abstract class PlagueRewardMixin {
    @Inject(method = "give", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$reward(ServerPlayer player, ItemStack stack, CallbackInfo result) {
        if (ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || stack == null || stack.isEmpty()) return;
        if ("plague".equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace())) result.cancel();
    }
}
