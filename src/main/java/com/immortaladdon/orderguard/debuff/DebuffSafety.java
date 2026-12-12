package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import net.minecraft.server.MinecraftServer;
import java.util.UUID;

/** Logical server owner and versioned, recoverable HUD publication boundary. */
public final class DebuffSafety {
    public record Sealed(MinecraftServer owner, UUID generation, DebuffSnapshot snapshot, long revision) {}
    private static volatile Sealed server;
    private static volatile DebuffSnapshot loaded;
    private static volatile String failure;
    private static int checkedTick=Integer.MIN_VALUE;
    private static long nextRetry, nextLog;
    private DebuffSafety() {}
    public static void validateLocal() {
        loaded=null;
        if(!HudAccess.class.isAssignableFrom(net.minecraft.world.entity.Mob.class))throw new IllegalStateException("Required HUD adapter was not applied");
        DebuffOrdinalRepair.prepare();
        loaded=DebuffSnapshot.capture();
        OrderGuardMod.LOG.info("[序衡] HUD loadComplete：{}，{}",loaded.contract.digest(),loaded.describe());
    }
    static DebuffSnapshot loaded(){return loaded;}
    public static synchronized boolean start(MinecraftServer owner) {
        try {
            DebuffOrdinalRepair.prepare();
            DebuffSnapshot snapshot=DebuffSnapshot.capture();
            if(!HudAccess.class.isAssignableFrom(net.minecraft.world.entity.Mob.class)) throw new IllegalStateException("HUD producer adapter missing");
            if(!DebuffNetwork.registered())throw new IllegalStateException("HUD login channel unavailable");
            server=new Sealed(owner,UUID.randomUUID(),snapshot,0); failure=null;checkedTick=Integer.MIN_VALUE;nextRetry=0;
            OrderGuardMod.LOG.info("[序衡] HUD 安全字典封存：{} 项，{}，{}",snapshot.size(),snapshot.contract.digest(),snapshot.describe());
            return true;
        }catch(RuntimeException error) {
            server=null; failure=error.toString();
            OrderGuardMod.LOG.error("[序衡] HUD 安全检查未通过，已阻止世界启动",error);return false;
        }
    }
    public static Sealed server() {
        Sealed state=server;
        if(state==null)throw new IllegalStateException("HUD safety not ready: "+failure);
        if(!state.owner().isSameThread()) { if(failure!=null)throw new IllegalStateException(failure);return state; }
        int tick=state.owner().getTickCount();
        if(tick==checkedTick){if(failure!=null)throw new IllegalStateException(failure);return state;}
        checkedTick=tick;
        if(failure!=null&&System.nanoTime()<nextRetry)throw new IllegalStateException(failure);
        try {
            synchronized(com.tearhpi.immortal.effect.DebuffType.class) {
                try {state.snapshot().assertCurrent();if(failure!=null)DebuffNetwork.dictionaryStatus(state,true,"");failure=null;return state;}
                catch(RuntimeException changed) {
                    // Repair gameplay ordinal caches transactionally before rebinding display identities.
                    DebuffOrdinalRepair.prepare();
                    DebuffSnapshot fresh=DebuffSnapshot.capture();
                    boolean changedWire=!fresh.contract.digest().equals(state.snapshot().contract.digest())||!fresh.marks().equals(state.snapshot().marks());
                    state=new Sealed(state.owner(),state.generation(),fresh,state.revision()+(changedWire?1:0));
                    server=state;boolean recovering=failure!=null;failure=null;
                    if(changedWire)DebuffNetwork.dictionaryChanged(state);
                    if(recovering)DebuffNetwork.dictionaryStatus(state,true,"");
                    OrderGuardMod.LOG.info("[序衡] HUD 字典已恢复绑定，revision={}，{} 项",state.revision(),fresh.size());
                    return state;
                }
            }
        } catch(RuntimeException error) {
            String previousFailure=failure;failure=error.toString();
            if(!failure.equals(previousFailure))DebuffNetwork.dictionaryStatus(state,false,failure);
            nextRetry=System.nanoTime()+1_000_000_000L;
            if(System.nanoTime()>=nextLog){nextLog=System.nanoTime()+10_000_000_000L;OrderGuardMod.LOG.error("[序衡] HUD 字典暂不能唯一恢复，保留已有显示并暂停该字典发布；将重试：{}",failure);}
            // No stop-server side effect: unrelated world simulation remains available.
            throw error;
        }
    }
    public static synchronized void stop(MinecraftServer owner) { Sealed state=server;if(state!=null&&state.owner()==owner){server=null;failure=null;checkedTick=Integer.MIN_VALUE;DebuffHud.reset();} }
}
