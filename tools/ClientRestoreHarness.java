import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.client.ClientHint;
import com.immortaladdon.orderguard.content.ContentClientState;
import com.immortaladdon.orderguard.net.LayoutSync;
import net.minecraft.network.Connection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;

/** Executes ClientHint itself; only the Minecraft/Forge event boundary is simulated. */
public final class ClientRestoreHarness {
    private static int checks;
    private static final Minecraft MC=Minecraft.getInstance();
    public static void main(String[] args) throws Exception {
        if(args.length==2 && args[0].equals("--expect-artifact")) {
            var expected=java.nio.file.Path.of(args[1]).toRealPath();
            var actual=java.nio.file.Path.of(ClientHint.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
            check(expected.equals(actual),"final candidate owns ClientHint runtime class");
        }
        reset();
        connection(new net.minecraft.client.multiplayer.ClientPacketListener(LayoutSync.current)); screen(new Screen());
        logout();
        check(OrderGuardMod.restores==0,"logout waits for the live connection to clear");
        connection(null); show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==1,"normal remote disconnect restores at the server list");
        tick(); check(OrderGuardMod.restores==1,"next tick does not repeat restoration");

        reset(); show(new DisconnectedScreen());
        check(OrderGuardMod.restores==1 && OrderGuard.lastAdopt()==null,"failed login restores without a LoggingOut event");

        reset(); screen(new TitleScreen()); server(new net.minecraft.client.server.IntegratedServer()); OrderGuard.active=true;
        logout();
        check(OrderGuardMod.restores==0,"integrated world cannot restore while active");
        OrderGuard.active=false; ClientHint.afterServerStopped(); MC.drain();
        check(OrderGuardMod.restores==0,"stopped event waits for the client server reference to clear");
        server(null); tick();
        check(OrderGuardMod.restores==1,"integrated shutdown eventually restores on the client tick");

        reset(); screen(new TitleScreen()); ClientHint.afterServerStopped();
        OrderGuard.gen++; OrderGuard.adopt=new OrderGuard.AdoptOutcome("new host");
        MC.drain();
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "queued old-generation stop cannot restore or clear new host state");

        reset(); connection(new net.minecraft.client.multiplayer.ClientPacketListener(LayoutSync.current)); show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==0,"server-list screen cannot restore over a live connection");
        connection(null); screen(new Screen()); tick();
        check(OrderGuardMod.restores==0,"pending restoration cannot run on a connecting or gameplay screen");
        OrderGuard.gen++; tick();
        show(new Screen());
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null,"stale pending generation is discarded without clearing host state");
        logout(); show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==1,"a later disconnect obtains a fresh restoration ticket");

        reset(); screen(new TitleScreen()); ClientHint.afterServerStopped();
        OrderGuard.op++; LayoutSync.current=new Connection(true); MC.drain();
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "old stopped callback cannot clear B after operation changes without a layout generation change");

        reset(); screen(new Screen()); logout();
        OrderGuard.op++; OrderGuard.adopt=new OrderGuard.AdoptOutcome("B queued");
        LayoutSync.current=new Connection(true); screen(new TitleScreen()); tick();
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==1,
                "pending A restoration token is cancelled when B begins before table apply");

        reset(); Connection old=LayoutSync.current; LayoutSync.current=new Connection(true); OrderGuard.op++;
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(old));
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "connection ownership rejection skips global adopt and content cleanup");

        reset(); Connection detached=LayoutSync.current;
        connection(new net.minecraft.client.multiplayer.ClientPacketListener(new Connection(true)));
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(detached));
        check(OrderGuard.lastAdopt()!=null && ContentClientState.clears==0 && LayoutSync.current==detached,
                "live Minecraft connection mismatch preserves state before transport cleanup");

        reset(); ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(null));
        check(OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "connectionless logout cannot fabricate restoration ownership");

        reset(); LayoutSync.current=new Connection(true); show(new DisconnectedScreen());
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "disconnected screen cannot clear a still-live login transport");
        LayoutSync.current.connected=false; tick();
        check(OrderGuardMod.restores==1 && OrderGuard.lastAdopt()==null,
                "same current token restores after failed-login transport closes");
        System.out.println("CLIENT RESTORE PASS ("+checks+" checks)");
    }
    private static void reset() throws Exception {
        var pending=ClientHint.class.getDeclaredField("restorePending");pending.setAccessible(true);pending.setBoolean(null,false);
        OrderGuard.gen=1;OrderGuard.op=1;OrderGuard.active=false;OrderGuard.adopt=new OrderGuard.AdoptOutcome("host");
        LayoutSync.current=new Connection(false);
        OrderGuardMod.restores=0;ContentClientState.clears=0;connection(null);server(null);screen(null);MC.tasks.clear();
    }
    private static void connection(net.minecraft.client.multiplayer.ClientPacketListener value){MC.connection=value;}
    private static void server(net.minecraft.client.server.IntegratedServer value){MC.server=value;}
    private static void screen(Screen value){MC.screen=value;MC.f_91080_=value;}
    private static void show(Screen value){screen(value);ClientHint.screenInit(new ScreenEvent.Init.Post(value));}
    private static void logout(){ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut(LayoutSync.current));}
    private static void tick(){ClientHint.clientTick(new TickEvent.ClientTickEvent());}
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);System.out.println("PASS "+label);}
}
