package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import java.util.function.Supplier;
import net.minecraftforge.network.NetworkEvent;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在瘟疫网络动作的服务端处理入口阻止已关闭的卡牌和事件操作。
 *
 * <p>关闭时先把 Forge 包标记为已处理，再取消回调，避免客户端重试或留下未处理包；武器和事件两个类别任一关闭即可拒绝。
 * 目标网络类按版本可选，使用 {@code require=0}。</p>
 */
@Pseudo
@Mixin(targets = {"com.immortaladdon.plague.network.PlagueNetwork$Action", "com.immortaladdon.plague.network.PlagueNetwork$ChooseEvolution", "com.immortaladdon.plague.network.PlagueNetwork$CardAction", "com.immortaladdon.plague.network.PlagueNetwork$PickAffix"}, remap = false)
public abstract class PlagueActionMixin {
    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, require = 0)
    private void orderguard$action(Supplier<NetworkEvent.Context> context, CallbackInfo result) {
        if (!ContentGate.allowed("PLAGUE", ContentCategory.WEAPON) || !ContentGate.allowed("PLAGUE", ContentCategory.EVENT)) {
            context.get().setPacketHandled(true);
            result.cancel();
        }
    }
}
