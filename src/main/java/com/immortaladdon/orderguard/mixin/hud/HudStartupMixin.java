package com.immortaladdon.orderguard.mixin.hud;
import com.immortaladdon.orderguard.debuff.DebuffSafety;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
/** Forge consumes this boolean before levels start ticking; the event itself is not cancellable. */
@Mixin(targets="net.minecraftforge.server.ServerLifecycleHooks",remap=false)
public abstract class HudStartupMixin {
    @Inject(method="handleServerAboutToStart",at=@At("RETURN"),cancellable=true,require=1)
    private static void orderguard$gate(MinecraftServer server, CallbackInfoReturnable<Boolean> result) {
        if(result.getReturnValue() && !DebuffSafety.start(server)) result.setReturnValue(false);
    }
}
