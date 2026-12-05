package com.immortaladdon.orderguard.debuff;

import com.immortaladdon.orderguard.OrderGuardMod;
import net.minecraft.server.MinecraftServer;
import java.util.UUID;

/** Separate logical server state, including in an integrated JVM. No dependency on sorting switches. */
public final class DebuffSafety {
    public record Sealed(MinecraftServer owner, UUID generation, DebuffSnapshot snapshot) {}
    private static volatile Sealed server;
    private static volatile String failure;
    private DebuffSafety() {}
    public static void validateLocal() {
        if(!HudAccess.class.isAssignableFrom(net.minecraft.world.entity.Mob.class))throw new IllegalStateException("Required HUD adapter was not applied");
        DebuffOrdinalRepair.prepare();
        DebuffSnapshot.capture();
    }
    public static boolean start(MinecraftServer owner) {
        try {
            DebuffSnapshot snapshot=DebuffSnapshot.capture();
            if(!HudAccess.class.isAssignableFrom(net.minecraft.world.entity.Mob.class)) throw new IllegalStateException("HUD producer adapter missing");
            if(!DebuffNetwork.registered())throw new IllegalStateException("HUD login channel unavailable");
            server=new Sealed(owner,UUID.randomUUID(),snapshot); failure=null;
            OrderGuardMod.LOG.info("[序衡] HUD 安全字典封存：{} 项，{}",snapshot.size(),snapshot.contract.digest());
            return true;
        }catch(RuntimeException error) {
            server=null; failure=error.toString();
            OrderGuardMod.LOG.error("[序衡] HUD 安全检查未通过，已阻止世界启动",error);return false;
        }
    }
    public static Sealed server() {
        Sealed state=server;
        if(state==null||failure!=null)throw new IllegalStateException("HUD safety not ready: "+failure);
        try {state.snapshot().assertCurrent();}
        catch(RuntimeException error){
            failure=error.toString();
            OrderGuardMod.LOG.error("[序衡] 运行期 HUD 字典失效，停止服务器以避免继续发布错误状态",error);
            state.owner().halt(false);
            throw error;
        }
        return state;
    }
    public static void stop(MinecraftServer owner) { Sealed state=server;if(state!=null&&state.owner()==owner){server=null;failure=null;} }
}
