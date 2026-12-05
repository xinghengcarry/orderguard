package com.immortaladdon.orderguard.validation.hud.mixin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.immortaladdon.orderguard.debuff.DebuffSnapshot;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

/** Fault injection exists ONLY in the developer probe JAR. */
@Mixin(targets="com.immortaladdon.orderguard.debuff.DebuffNetwork",remap=false)
public abstract class HudHandshakeProbeMixin {
    @Inject(method="register",at=@At("HEAD"),cancellable=true,require=1)
    private static void omitCapability(CallbackInfo ci){
        if("missing_capability".equals(System.getProperty("ogprobe.mode")))ci.cancel();
    }
    @Inject(method="receive",at=@At("HEAD"),cancellable=true,require=1)
    private static void drop(@Coerce Object descriptor,Supplier<NetworkEvent.Context> context,CallbackInfo ci){
        if("missing_ack".equals(System.getProperty("ogprobe.mode"))){context.get().setPacketHandled(true);ci.cancel();}
    }
    @Inject(method="acknowledge",at=@At("HEAD"),require=1)
    private static void corrupt(@Coerce Object ack,Supplier<NetworkEvent.Context> context,CallbackInfo ci)throws Exception{
        if("bad_ack".equals(System.getProperty("ogprobe.mode"))){var f=ack.getClass().getDeclaredField("digest");f.setAccessible(true);f.set(ack,"0".repeat(64));}
    }
}
