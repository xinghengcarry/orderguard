package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.*;
import java.util.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 在核心天赋池构建前过滤已关闭职业的天赋，同时保留新版救赎在 {@code available} 返回阶段的后续池规则。
 *
 * <p>此版本用 {@code Redirect} 替换 {@code Talent.all()} 调用，而不是短路 {@code available} 的返回值；这样祝福、反转等核心/救赎规则仍会继续执行，
 * 仅把已关闭内容从输入池中移除。</p>
 */
@Mixin(targets = "com.tearhpi.immortal.profession.TalentRoller", remap = false)
public abstract class TalentContentMixin {
    // 在核心构造可用池之前过滤 Talent.all()；新版救赎会在 available 的 RETURN
    // 处再执行祝福/反转等池规则，提前短路会跳过那些规则。
    @Redirect(method = "available", at = @At(value = "INVOKE",
            target = "Lcom/tearhpi/immortal/profession/Talent;all()Ljava/util/List;"))
    private static List<Talent> orderguard$availableTalents() {
        List<Talent> pool = Talent.all();
        return ContentPools.filter(pool, DcrAccess.state(),
                talent -> talent.theme() == null ? null : talent.theme().name(), ContentCategory.TALENT);
    }
}
