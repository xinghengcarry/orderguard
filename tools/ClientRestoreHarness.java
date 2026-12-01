import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.client.ClientHint;
import com.immortaladdon.orderguard.content.ContentClientState;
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
        reset();
        MC.connection=new net.minecraft.client.multiplayer.ClientPacketListener(); MC.screen=new Screen();
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut());
        check(OrderGuardMod.restores==0,"logout waits for the live connection to clear");
        MC.connection=null; show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==1,"normal remote disconnect restores at the server list");
        tick(); check(OrderGuardMod.restores==1,"next tick does not repeat restoration");

        reset(); show(new DisconnectedScreen());
        check(OrderGuardMod.restores==1 && OrderGuard.lastAdopt()==null,"failed login restores without a LoggingOut event");

        reset(); MC.screen=new TitleScreen(); MC.server=new net.minecraft.client.server.IntegratedServer(); OrderGuard.active=true;
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut());
        check(OrderGuardMod.restores==0,"integrated world cannot restore while active");
        OrderGuard.active=false; ClientHint.afterServerStopped(); MC.drain();
        check(OrderGuardMod.restores==0,"stopped event waits for the client server reference to clear");
        MC.server=null; tick();
        check(OrderGuardMod.restores==1,"integrated shutdown eventually restores on the client tick");

        reset(); MC.screen=new TitleScreen(); ClientHint.afterServerStopped();
        OrderGuard.gen++; OrderGuard.adopt=new OrderGuard.AdoptOutcome("new host");
        MC.drain();
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null && ContentClientState.clears==0,
                "queued old-generation stop cannot restore or clear new host state");

        reset(); MC.connection=new net.minecraft.client.multiplayer.ClientPacketListener(); show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==0,"server-list screen cannot restore over a live connection");
        MC.connection=null; MC.screen=new Screen(); tick();
        check(OrderGuardMod.restores==0,"pending restoration cannot run on a connecting or gameplay screen");
        OrderGuard.gen++; tick();
        show(new Screen());
        check(OrderGuardMod.restores==0 && OrderGuard.lastAdopt()!=null,"stale pending generation is discarded without clearing host state");
        ClientHint.loggedOut(new ClientPlayerNetworkEvent.LoggingOut()); show(new JoinMultiplayerScreen());
        check(OrderGuardMod.restores==1,"a later disconnect obtains a fresh restoration ticket");
        System.out.println("CLIENT RESTORE PASS ("+checks+" checks)");
    }
    private static void reset() throws Exception {
        var pending=ClientHint.class.getDeclaredField("restorePending");pending.setAccessible(true);pending.setBoolean(null,false);
        OrderGuard.gen=1;OrderGuard.active=false;OrderGuard.adopt=new OrderGuard.AdoptOutcome("host");
        OrderGuardMod.restores=0;ContentClientState.clears=0;MC.connection=null;MC.server=null;MC.screen=null;MC.tasks.clear();
    }
    private static void show(Screen screen){MC.screen=screen;ClientHint.screenInit(new ScreenEvent.Init.Post(screen));}
    private static void tick(){ClientHint.clientTick(new TickEvent.ClientTickEvent());}
    private static void check(boolean value,String label){checks++;if(!value)throw new AssertionError(label);}
}
