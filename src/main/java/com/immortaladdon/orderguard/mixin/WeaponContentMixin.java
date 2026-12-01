package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.client.tooltip.ImmortalRarity;
import com.tearhpi.immortal.item.custom.WeaponItem;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * 过滤核心战斗奖励的武器池，并区分“原本为空”和“被开关全部移除”的结果。
 *
 * <p>池变量在 {@code STORE} 处按注册表归属过滤，正常情况下继续走其他 DLC 注入和核心随机；只有过滤哨兵在空池检查处返回空物品栈，
 * 避免后续逻辑重新选出已关闭武器。</p>
 */
@Mixin(targets = "com.tearhpi.immortal.game.room.reward.CombatRewardTemplate", remap = false)
public abstract class WeaponContentMixin {
    @ModifyVariable(method = "randomWeapon(Lnet/minecraft/util/RandomSource;Lcom/tearhpi/immortal/client/tooltip/ImmortalRarity;)Lnet/minecraft/world/item/ItemStack;", at = @At("STORE"), ordinal = 0)
    private static List<WeaponItem> orderguard$filter(List<WeaponItem> pool) {
        return ContentPools.filter(pool, DcrAccess.state(), item -> {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
    }
    // 仅空池提前返回；正常池继续经过其他 DLC 注入和核心 RunSeeds.pick。
    @Inject(method = "randomWeapon(Lnet/minecraft/util/RandomSource;Lcom/tearhpi/immortal/client/tooltip/ImmortalRarity;)Lnet/minecraft/world/item/ItemStack;",
            at = @At(value = "INVOKE", target = "Ljava/util/List;isEmpty()Z"), cancellable = true, locals = LocalCapture.CAPTURE_FAILHARD)
    private static void orderguard$empty(RandomSource random, ImmortalRarity rarity, CallbackInfoReturnable<ItemStack> result, List<WeaponItem> pool) {
        if (ContentPools.removedAll(pool)) result.setReturnValue(ItemStack.EMPTY);
    }
}
