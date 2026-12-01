package com.immortaladdon.orderguard.mixin;

import com.immortaladdon.orderguard.content.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 旧 DLC 的非 leader 副本也从权威 body 读取，避免各自静态集合不一致。 */
@Pseudo
@Mixin(targets = {"com.immortaladdon.taiji.dcr.DcrProfessionSwitch", "com.immortaladdon.stellaraxis.dcr.DcrProfessionSwitch", "com.immortaladdon.leiyu.dcr.DcrProfessionSwitch", "com.immortaladdon.thunderwalker.dcr.DcrProfessionSwitch"}, remap = false)
public abstract class DcrStateMixin {
    @Inject(method = "isDisabled(Ljava/lang/String;)Z", at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$whole(String name, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.available()) {
            boolean disabled = DcrAccess.disabled(name, ContentCategory.ALL);
            if (disabled != result.getReturnValueZ()) result.setReturnValue(disabled);
        }
    }
    @Inject(method = {"isDisabled(Ljava/lang/String;Lcom/immortaladdon/taiji/dcr/DcrProfessionSwitch$Category;)Z", "isDisabled(Ljava/lang/String;Lcom/immortaladdon/stellaraxis/dcr/DcrProfessionSwitch$Category;)Z", "isDisabled(Ljava/lang/String;Lcom/immortaladdon/leiyu/dcr/DcrProfessionSwitch$Category;)Z", "isDisabled(Ljava/lang/String;Lcom/immortaladdon/thunderwalker/dcr/DcrProfessionSwitch$Category;)Z"}, at = @At("RETURN"), cancellable = true, require = 0)
    private static void orderguard$category(String name, @Coerce Object category, CallbackInfoReturnable<Boolean> result) {
        if (DcrAccess.available() && category instanceof Enum<?> value) {
            ContentCategory kind;
            try { kind = ContentCategory.valueOf(value.name()); }
            catch (IllegalArgumentException unknown) { return; }
            boolean disabled = DcrAccess.disabled(name, kind);
            if (disabled != result.getReturnValueZ()) result.setReturnValue(disabled);
        }
    }
}
