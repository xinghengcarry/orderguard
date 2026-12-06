package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.item.custom.EquipmentItem;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;



/** Filters the actual generated list value. ContentAdapterPlugin installs the call and empty-result
 * return on the operand stack, independent of local slot layout and local-variable debug tables. */
@Mixin(targets = "com.tearhpi.immortal.game.room.reward.CombatRewardTemplate", remap = false, priority = 1)
public abstract class EquipmentContentMixin {
    private static List<EquipmentItem> orderguard$equipment(List<EquipmentItem> pool) {
        return ContentPools.filter(pool, DcrAccess.state(), item -> {
            var key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
    }
}
