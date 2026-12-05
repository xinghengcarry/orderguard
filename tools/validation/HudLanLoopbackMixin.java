package com.immortaladdon.orderguard.validation.hud.mixin;
import java.net.InetAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
@Mixin(value=net.minecraft.server.network.ServerConnectionListener.class,remap=false)
public abstract class HudLanLoopbackMixin {
    @ModifyVariable(method="m_9711_",at=@At("HEAD"),argsOnly=true,ordinal=0,require=1)
    private InetAddress local(InetAddress address)throws java.net.UnknownHostException {
        return Boolean.getBoolean("ogprobe.lanHost")?InetAddress.getByAddress(new byte[]{127,0,0,1}):address;
    }
}
