package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

/**
 * 在探索效果生成武器或护甲池后按职业归属过滤内容。
 *
 * <p>高优先级的 {@code STORE} 注入只替换局部池，不提前结束核心方法；过滤后为空时放入 {@link Items#AIR}，
 * 因为下游按池大小取随机项，不能把已关闭内容恢复成有效奖励。</p>
 */
// 在池构建后过滤；旧 DCR 的 RETURN 回调仍可继续执行。
@Mixin(targets = "com.tearhpi.immortal.unknownarea.exploration.ExplorationEffects", remap = false, priority = 2000)
public abstract class ExplorationContentMixin {
    @ModifyVariable(method = {"weaponPool", "armorPool"}, at = @At("STORE"), ordinal = 0)
    private static List<? extends Item> orderguard$filter(List<? extends Item> pool) {
        List<? extends Item> kept = ContentPools.filter(pool, DcrAccess.state(), item -> {
            ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
            return ContentOwners.professionOf(key.getNamespace(), key.getPath());
        }, ContentCategory.WEAPON);
        // 核心调用者会按 size 随机取元素，空池使用空气空奖励，绝不恢复禁用武器。
        return kept != pool && kept.isEmpty() ? List.of(Items.AIR) : kept;
    }
}
