package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在 DLC 框架的统一内容入口执行职业、天赋和物品门禁。
 *
 * <p>返回值检查在 {@code RETURN} 覆盖框架的启用判断，发放职业在 {@code HEAD} 直接拒绝，物品按注册表归属解析；
 * {@code require=0} 允许框架版本缺少某个重载。已注册对象和玩家已有物品不在这里删除。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaldlc.core.ContentRegistry", remap = false)
public abstract class FrameworkContentMixin {
    @Inject(method = "professionEnabled", at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$profession(Profession profession, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed(profession, ContentCategory.ALL)) result.setReturnValue(false);
    }
    @Inject(method = "talentEnabled", at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$talent(Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.talent(talent)) result.setReturnValue(false);
    }
    @Inject(method = "grantProfession", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$grant(ServerPlayer player, @Coerce Object profession, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.professionSpec(profession, ContentCategory.ALL)) result.setReturnValue(false);
    }
    @Inject(method = "itemEnabled(Lnet/minecraft/resources/ResourceLocation;)Z", at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$itemKey(ResourceLocation key, CallbackInfoReturnable<Boolean> result) {
        if (key != null && !ContentGate.allowed(ContentOwners.professionOf(key.getNamespace(), key.getPath()), ContentCategory.WEAPON)) result.setReturnValue(false);
    }
    @Inject(method = "itemEnabled(Lnet/minecraft/world/item/Item;)Z", at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$item(Item item, CallbackInfoReturnable<Boolean> result) {
        if (item != null) orderguard$itemKey(BuiltInRegistries.ITEM.getKey(item), result);
    }
}
