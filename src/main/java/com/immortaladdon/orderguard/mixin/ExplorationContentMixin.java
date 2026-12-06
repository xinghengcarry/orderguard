package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

/** Filters the actual list construction result before storage and before DCR RETURN callbacks. */
@Mixin(targets = "com.tearhpi.immortal.unknownarea.exploration.ExplorationEffects", remap = false, priority = 1)
public abstract class ExplorationContentMixin {
    private static List<? extends Item> orderguard$filter(List<? extends Item> pool) {
        List<? extends Item> kept = ContentPools.filter(pool, DcrAccess.state(), item -> {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
        // 核心调用者会按 size 随机取元素，空池使用空气空奖励，绝不恢复禁用武器。
        return kept != pool && kept.isEmpty() ? List.of(Items.AIR) : kept;
    }
}
