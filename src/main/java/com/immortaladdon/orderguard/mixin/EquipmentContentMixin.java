package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.item.custom.EquipmentItem;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

/**
 * 过滤战斗奖励中的装备池，并处理关闭某职业后池被完全清空的情况。
 *
 * <p>在 {@code randomEquipment} 保存池变量时按注册表归属过滤，让核心后续随机和其他注入继续运行；只有识别到过滤哨兵时，
 * 才在空池检查处返回 {@link ItemStack#EMPTY}。目标奖励类来自可选 DLC，方法缺失不应造成加载失败。</p>
 */
@Mixin(targets = "com.tearhpi.immortal.game.room.reward.CombatRewardTemplate", remap = false)
public abstract class EquipmentContentMixin {
    @ModifyVariable(method = "randomEquipment", at = @At("STORE"), ordinal = 0)
    private static List<EquipmentItem> orderguard$equipment(List<EquipmentItem> pool) {
        return ContentPools.filter(pool, DcrAccess.state(), item -> {
            var key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
    }
    @Inject(method = "randomEquipment", at = @At(value = "INVOKE", target = "Ljava/util/List;isEmpty()Z"), cancellable = true, locals = LocalCapture.CAPTURE_FAILHARD)
    private static void orderguard$empty(RandomSource random, int min, int max, CallbackInfoReturnable<ItemStack> result, List<EquipmentItem> pool) {
        if (ContentPools.removedAll(pool)) result.setReturnValue(ItemStack.EMPTY);
    }
}
