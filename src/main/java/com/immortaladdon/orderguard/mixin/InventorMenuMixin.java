package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import com.tearhpi.immortal.profession.Talent;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在发明家菜单的服务端操作边界阻止已关闭的箱子、天赋和具体物品被打开或选择。
 *
 * <p>打开入口按类别提前取消，天赋报价在构建时过滤；实际点击使用第三方 JAR 的 SRG 方法名并校验展示槽位与物品归属，
 * 防止客户端持有旧菜单数据时绕过前两层检查。{@code @Shadow} 字段只读用于校验，不修改菜单状态。</p>
 */
@Pseudo
@Mixin(targets = "com.immortaladdon.inventor.InventorMenu", remap = false)
public abstract class InventorMenuMixin {
    @Shadow @Final private int kind;
    @Shadow @Final private List<ItemStack> displayOffers;
    @Inject(method = {"open", "openEquipment"}, at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$openBox(ServerPlayer player, int tier, CallbackInfo result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.WEAPON)) result.cancel();
    }
    @Inject(method = "openTalent", at = @At("HEAD"), cancellable = true, require = 0)
    private static void orderguard$openTalent(ServerPlayer player, int tier, CallbackInfo result) {
        if (!ContentGate.allowed("INVENTOR", ContentCategory.TALENT)) result.cancel();
    }
    @Redirect(method = "buildTalentOffers", at = @At(value = "INVOKE", target = "Lcom/tearhpi/immortal/profession/Talent;all()Ljava/util/List;"), require = 0)
    private List<Talent> orderguard$talents() {
        return ContentPools.filter(Talent.all(), DcrAccess.state(), talent -> talent.theme() == null ? null : talent.theme().name(), ContentCategory.TALENT);
    }
    // 方法是第三方 JAR 的实际 SRG 覆盖；remap=false 不依赖 refmap。
    @Inject(method = "m_150399_", at = @At("HEAD"), cancellable = true, require = 0)
    private void orderguard$choose(int slot, int button, ClickType click, Player player, CallbackInfo result) {
        if (slot < 0 || slot >= displayOffers.size() || !(player instanceof ServerPlayer)) return;
        if (!ContentGate.allowed("INVENTOR", kind == 1 ? ContentCategory.TALENT : ContentCategory.WEAPON)) { result.cancel(); return; }
        if (kind != 1) {
            var key = BuiltInRegistries.ITEM.getKey(displayOffers.get(slot).getItem());
            if (!ContentGate.allowed(ContentOwners.professionOf(key.getNamespace(), key.getPath()), ContentCategory.WEAPON)) result.cancel();
        }
    }
}
