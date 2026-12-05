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
        if(DebuffNetwork.client()==null){activeCount=0;ci.cancel();return;}
        var view=DebuffHud.view(mob);
        var snapshot=view.snapshot();
        int[] order=DebuffPresentation.order(snapshot);
        int length=snapshot.size()+HudMarks.count();
        DebuffPresentation.textures(snapshot);
        if(active.length!=length){active=new int[length];levels=new int[length];levelText=new String[length];levelWidth=new int[length];}
        activeCount=0;
        // Refresh on every draw: correctness for same-tick local effects and resource/font reloads.
        for(int wire:order) {
            DebuffType type=snapshot.type(wire);if(type==DebuffType.FROZEN)continue;
            var local=mob.getEffect(type.effect());
            int level=Math.max(view.levels()[wire],local==null?0:(int)Math.min(Integer.MAX_VALUE,(long)local.getAmplifier()+1));
            if(level<=0)continue;
            active[activeCount++]=wire;
            levels[wire]=type.isLeveled()?level:0;
            levelText[wire]=levels[wire]>0?Integer.toString(levels[wire]):null;
            levelWidth[wire]=levelText[wire]==null?0:font.width(levelText[wire]);
        }
        int marks=synced.immortal$getSyncedMarkMask();
        for(int i=0;i<HudMarks.count();i++)if((marks&(1<<i))!=0||mob.hasEffect(HudMarks.effect(i))) {
            int icon=snapshot.size()+i;active[activeCount++]=icon;levels[icon]=0;levelText[icon]=null;levelWidth[icon]=0;
        }
        ci.cancel();
    }
}
