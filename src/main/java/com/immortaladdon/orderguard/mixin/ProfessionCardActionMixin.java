package com.immortaladdon.orderguard.mixin;

import com.tearhpi.immortal.profession.ProfessionService;
import com.tearhpi.immortal.profession.TalentRoller;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 天赋卡的确认与词条按钮被职业枚举数量挤掉时，按卡片模式分流。
 *
 * <h3>核心的分支顺序有计数耦合</h3>
 * <p>{@code ProfessionMenu.clickMenuButton} 的判断顺序是：</p>
 * <ol>
 *   <li>{@code card() && action in [60, 63)} → 刷新；</li>
 *   <li>{@code action > 0 && action < Profession.values().length} → 选职业；</li>
 *   <li>其余才进 {@code default}，其中 {@code card() && action in [20, 24]} → 确认/全选/放弃。</li>
 * </ol>
 * <p>天赋卡界面发的是 {@code 20 + slot}（左/中/右）、{@code 23} 全选、{@code 24} 放弃，
 * 而核心自身只有 11 个职业，所以 20~24 永远落到 default。装够 DLC 之后职业枚举会涨到 20 以上，
 * 第 2 条就把 20、21 当成「选职业」吞掉——{@code selection()} 在 mode 3 为 false，
 * 于是直接返回 false，既不确认也不提示，玩家看到的就是「左边的确认选择点了没反应」。
 * 22 个职业时只有右侧那一张（action=22）幸免；涨到 23 个以上时三张全废，
 * 再往上还会吃掉 {@code 30..30+TAGS} 的词条按钮。</p>
 *
 * <h3>为什么在 HEAD 截胡而不是改判断条件</h3>
 * <p>职业分支和天赋卡分支共用同一个 action 空间，是核心的设计缺陷，只能按 mode 分流：
 * {@code card()}（mode 3）为真时，20~24 按定义就是天赋卡按钮，与职业 id 无关。
 * 词条动作 30 起也在刷新保留区 60 之前按实际 TAGS 长度分流；其余 action 走核心原逻辑，
 * 行为与「职业数没超限」时完全一致。</p>
 *
 * <p><b>客户端也会加载本 mixin</b>：客户端构造的 {@code ProfessionMenu} 里 {@code owner} 恒为 null
 * （只有 {@code ServerPlayer} 才会被记录），{@code player != owner} 直接返回，不会误伤。</p>
 */
@Mixin(targets = "com.tearhpi.immortal.profession.ProfessionMenu", remap = false, priority = 2000)
public abstract class ProfessionCardActionMixin {
    /** 天赋卡「确认选择」的起始 buttonId（槽位 0/1/2 依次为 20/21/22）。 */
    private static final int CARD_CONFIRM = 20;
    /** 「放弃；天赋能量+1」的 buttonId。 */
    private static final int CARD_ABANDON = 24;
    private static final int TAG_START = 30;
    private static final int REFRESH_START = 60;

    @Shadow
    private ServerPlayer owner;

    @Shadow
    public abstract boolean card();

    @Shadow
    public abstract boolean m_6875_(Player player);

    @Inject(method = "m_6366_(Lnet/minecraft/world/entity/player/Player;I)Z", at = @At("HEAD"), cancellable = true)
    private void orderguard$cardAction(Player player, int action, CallbackInfoReturnable<Boolean> cir) {
        if (!this.card()) return;
        boolean confirm = action >= CARD_CONFIRM && action <= CARD_ABANDON;
        boolean tag = action >= TAG_START && action < REFRESH_START
                && action - TAG_START < TalentRoller.TAGS.size();
        if (!confirm && !tag) return;
        if (this.owner == null || player != this.owner) {
            return;
        }
        if (!this.m_6875_(player)) {
            cir.setReturnValue(false);
            return;
        }
        // 保留核心的菜单有效性、领取资格、费用、卡片消耗和刷新优先级。
        boolean changed = confirm
                ? ProfessionService.confirm(this.owner, action - CARD_CONFIRM)
                : ProfessionService.roll(this.owner, TalentRoller.TAGS.get(action - TAG_START));
        if (changed) {
            ProfessionService.sync(this.owner);
        }
        cir.setReturnValue(changed);
    }
}
