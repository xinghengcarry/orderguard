package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Talent;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

/**
 * 为发明家的事件、天赋查询、箱子发放和战斗经验倍率提供分类门禁。
 *
 * <p>事件回调在 {@code HEAD} 取消，天赋查询返回 false，箱子发放停止；关闭事件时经验倍率回到 {@code 1d}，
 * 避免停用一个 DLC 反而改变核心经验计算。可选方法使用 {@code require=0}。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.inventor.InventorEvents", remap = false)
public abstract class InventorEventsMixin {
    @Inject(method = {"onTick", "onAttributeNode", "onEnterNode", "onExplorationNode", "onNodeComplete", "onVoidMove", "grantRoomEntry", "onRoomCompleted", "afterVoidMove"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$events(CallbackInfo result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.EVENT)) result.cancel();
    }
    @Inject(method = "has", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$talent(ServerPlayer player, Talent talent, CallbackInfoReturnable<Boolean> result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.TALENT)) result.setReturnValue(false);
    }
    @Inject(method = "giveBox", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$box(CallbackInfo result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.WEAPON)) result.cancel();
    }
    @Inject(method = "combatExperienceMultiplier", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$experience(ServerPlayer player, CallbackInfoReturnable<Double> result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.EVENT)) result.setReturnValue(1d);
    }
}
