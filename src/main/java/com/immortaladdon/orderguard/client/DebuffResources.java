package com.immortaladdon.orderguard.client;
import com.immortaladdon.orderguard.debuff.DebuffPresentation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
@Mod.EventBusSubscriber(modid="orderguard",bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class DebuffResources {
    @SubscribeEvent public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener)manager->DebuffPresentation.reset());
    }
}
