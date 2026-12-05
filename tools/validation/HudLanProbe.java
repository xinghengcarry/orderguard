package com.immortaladdon.orderguard.validation.hud;

import com.immortaladdon.orderguard.debuff.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import java.nio.file.*;
import java.util.*;

/** Opens only the existing leased test world, publishes LAN, then checks logical-side cleanup. */
public final class HudLanProbe {
    private boolean opened, published, disconnecting, finished;
    private int stableTicks, clearTicks;
    private final long started=System.nanoTime();
    private UUID generation;
    private net.minecraft.server.MinecraftServer owner;
    private final Path output=Path.of(System.getProperty("ogprobe.output"));

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event)throws Exception {
        if(event.phase!=TickEvent.Phase.END||finished)return;
        var mc=Minecraft.m_91087_();
        try {
            HudRuntimeProbe.check(System.nanoTime()-started<480_000_000_000L,"LAN run deadline");
            if(!opened&&mc.f_91080_ instanceof TitleScreen){
                String world="永生·零";
                Path existing=net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get().resolve("saves").resolve(world);
                HudRuntimeProbe.check(Files.isRegularFile(existing.resolve("level.dat")),"reuse existing world only");
                opened=true;
                mc.m_231466_().m_233133_(new TitleScreen(),world);
                return;
            }
            if(disconnecting){
                if(mc.f_91073_!=null||mc.m_91092_()!=null)return;
                if(++clearTicks<40)return;
                HudRuntimeProbe.check(DebuffNetwork.client()==null,"integrated client dictionary cleared");
                boolean stopped=false;
                try {DebuffSafety.server();}catch(IllegalStateException expected){stopped=true;}
                HudRuntimeProbe.check(stopped,"integrated server dictionary cleared");
                HudRuntimeProbe.write("lan-host",Map.of("status","PASS","generation",generation.toString(),
                        "logicalSidesIsolated",true,"localEntry",true,"publishedLan",true,"savedAndStopped",true));
                finished=true;mc.m_91395_();return;
            }
            if(mc.f_91073_==null||mc.f_91074_==null)return;
            if(++stableTicks<40)return;
            var server=DebuffSafety.server();var client=DebuffNetwork.client();
            HudRuntimeProbe.check(client!=null,"integrated host installed dictionary");
            HudRuntimeProbe.check(server.owner()==mc.m_91092_(),"integrated safety owner");
            HudRuntimeProbe.check(client.generation().equals(server.generation()),"local generation agrees");
            HudRuntimeProbe.check(client.snapshot()!=server.snapshot(),"logical side snapshots are distinct");
            if(!published){
                generation=server.generation();owner=server.owner();
                int port=Integer.getInteger("ogprobe.lanPort");
                // Offline test identities; the probe mixin confines this listener to loopback.
                mc.m_91092_().m_129985_(false);
                HudRuntimeProbe.check(mc.m_91092_().m_7386_(GameType.CREATIVE,false,port),"LAN published");
                published=true;
                HudRuntimeProbe.write("lan-ready",Map.of("status","PASS","port",port,"generation",generation.toString(),
                        "count",server.snapshot().size(),"digest",server.snapshot().contract.digest()));
            }
            HudRuntimeProbe.check(server.owner()==owner&&server.generation().equals(generation),"guest reconnect preserves host generation");
            if(Files.isRegularFile(output.resolve("finish.request"))){
                disconnecting=true;
                mc.f_91073_.m_7462_();mc.m_91320_(new TitleScreen());mc.m_91152_(new TitleScreen());
            }
        }catch(Throwable failure){
            HudRuntimeProbe.write("lan-host",Map.of("status","FAIL","error",failure.toString()));
            failure.printStackTrace();finished=true;mc.m_91395_();
        }
    }
}
