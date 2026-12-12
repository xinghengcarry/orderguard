package com.immortaladdon.orderguard.mixin.hud;

import com.immortaladdon.orderguard.debuff.*;
import com.tearhpi.immortal.effect.*;
import com.tearhpi.immortal.entity.mob._ImmortalMob;
import net.minecraft.client.gui.Font;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets="com.tearhpi.immortal.event.mob_name.ExtraMobNameTag$HudCache",remap=false)
public abstract class HudCacheMixin {
    @Shadow @Final @Mutable private int[] active;
    @Shadow @Final @Mutable private int[] levels;
    @Shadow @Final @Mutable private String[] levelText;
    @Shadow @Final @Mutable private int[] levelWidth;
    @Shadow private int activeCount;
    @Inject(method="refreshDebuffs",at=@At("HEAD"),cancellable=true,require=1)
    private void orderguard$refresh(Mob mob,_ImmortalMob synced,Font font,CallbackInfo ci) {
        ci.cancel();
        try {
        var view=DebuffHud.view(mob);
        DebuffClientStatus.show(view);
        var snapshot=view.snapshot();
        var order=DebuffPresentation.orderedSlots(snapshot);
        var additions = MobHudAddons.icons();
        int addonStart = snapshot.size() + snapshot.markCount();
        int length = addonStart + additions.size();
        DebuffPresentation.textures(snapshot, additions);
        if(active.length!=length){active=new int[length];levels=new int[length];levelText=new String[length];levelWidth=new int[length];}
        activeCount=0;
        // Refresh on every draw: correctness for same-tick local effects and resource/font reloads.
        for(int wire:order) {
            DebuffType type=snapshot.type(wire);if(type==DebuffType.FROZEN)continue;
            var local=mob.getEffect(type.effect());
            int level=Math.max(view.levels()[wire],local==null?0:DebuffHud.displayLevel(local.getAmplifier()));
            if(level<=0)continue;
            active[activeCount++]=wire;
            levels[wire]=snapshot.contract.entries().get(wire).leveled()?level:0;
            levelText[wire]=levels[wire]>0?Integer.toString(levels[wire]):null;
            levelWidth[wire]=levelText[wire]==null?0:font.width(levelText[wire]);
        }
        int marks=view.marks();
        for(int i=0;i<snapshot.markCount();i++)if((marks&(1<<i))!=0||mob.hasEffect(snapshot.markEffect(i))) {
            int icon=snapshot.size()+i;active[activeCount++]=icon;levels[icon]=0;levelText[icon]=null;levelWidth[icon]=0;
        }
        for (int i = 0; i < additions.size(); i++) {
            var effect = mob.getEffect(additions.get(i).effect());
            if (effect == null) continue;
            int level = DebuffHud.displayLevel(effect.getAmplifier());
            if (level == 0) continue;
            int icon = addonStart + i;
            active[activeCount++] = icon;
            levels[icon] = level;
            levelText[icon] = Integer.toString(level);
            levelWidth[icon] = font.width(levelText[icon]);
        }
        }
        catch(RuntimeException unavailable){
            activeCount=0;
            DebuffClientStatus.show("本地 HUD 暂不能安全更新，正在重试："+unavailable.getMessage());
            DebuffNetwork.failClient(unavailable);return;
        }
    }
}
