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



/** Filters the actual generated list value. ContentAdapterPlugin installs the call and empty-result
 * return on the operand stack, independent of local slot layout and local-variable debug tables. */
@Mixin(targets = "com.tearhpi.immortal.game.room.reward.CombatRewardTemplate", remap = false, priority = 1)
public abstract class WeaponContentMixin {
    private static List<WeaponItem> orderguard$filter(List<WeaponItem> pool) {
        return ContentPools.filter(pool, DcrAccess.state(), item -> {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
    }
}
