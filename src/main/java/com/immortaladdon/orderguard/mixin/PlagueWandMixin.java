package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 关闭瘟疫武器类别时阻止法杖重新应用加成，并先清理玩家已有的瘟疫加成。
 *
 * <p>清理发生在取消 {@code applyBonuses} 之前，避免热切换后旧状态继续留在玩家身上；未关闭时完全交回目标实现。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.plague.PlagueWand", remap = false)
public abstract class PlagueWandMixin {
    @Shadow public static void clearBonuses(Player player) { throw new AssertionError(); }
    @Inject(method = "applyBonuses", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$bonuses(Player player, ItemStack stack, CallbackInfo result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON)) {
            if (player != null) clearBonuses(player);
            result.cancel();
        }
    }
}
