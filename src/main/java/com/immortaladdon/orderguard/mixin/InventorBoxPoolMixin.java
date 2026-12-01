package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 控制发明家的武器/装备箱选项，并在池生成后移除已关闭职业的物品。
 *
 * <p>入口在 {@code HEAD} 时可直接返回空列表，返回后则按注册表归属再次过滤；两层门禁覆盖“禁止打开”和“池已提前生成”两种路径，
 * {@code require=0} 允许目标 DLC 调整方法集合而不让兼容补丁变成硬依赖。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.inventor.InventorItems", remap = false)
public abstract class InventorBoxPoolMixin {
    @Inject(method = {"weaponOffers", "equipmentOffers"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$boxes(int tier, CallbackInfoReturnable<List<ItemStack>> result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.WEAPON)) result.setReturnValue(List.of());
    }
    @Inject(method = {"weaponOffers", "equipmentOffers"}, at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$pool(int tier, CallbackInfoReturnable<List<ItemStack>> result) {
        var pool = result.getReturnValue();
        var kept = ContentPools.filter(pool, DcrAccess.state(), stack -> {
            var key = BuiltInRegistries.ITEM.getKey(stack.getItem());
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
        if (kept != pool) result.setReturnValue(kept);
    }
}
