package com.immortaladdon.orderguard.validation.hud.mixin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import com.immortaladdon.orderguard.debuff.DebuffSnapshot;
import java.nio.file.*;
@Mixin(value=DebuffSnapshot.class,remap=false)
public abstract class HudDelayProbeMixin {
    @Inject(method="capture",at=@At("HEAD"),require=1)
    private static void delay(CallbackInfoReturnable<DebuffSnapshot> ci)throws Exception {
        if(!"delayed".equals(System.getProperty("ogprobe.mode")))return;
        boolean install=java.util.Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(e->e.getClassName().endsWith("DebuffNetwork")&&e.getMethodName().startsWith("lambda$receive"));
        if(install){
            Path out=Path.of(System.getProperty("ogprobe.output"));Files.createDirectories(out);
            Files.writeString(out.resolve("installation-delay-start.txt"),Long.toString(System.currentTimeMillis()));
            Thread.sleep(2500);
            Files.writeString(out.resolve("installation-delay-end.txt"),Long.toString(System.currentTimeMillis()));
        }
    }
}
