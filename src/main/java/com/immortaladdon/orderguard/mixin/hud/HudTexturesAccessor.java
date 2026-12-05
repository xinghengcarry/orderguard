package com.immortaladdon.orderguard.mixin.hud;
import com.tearhpi.immortal.effect.DebuffType;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.gen.Accessor;
@Mixin(targets="com.tearhpi.immortal.event.mob_name.ExtraMobNameTag",remap=false)
public interface HudTexturesAccessor {
    @Accessor("DEBUFFS") static DebuffType[] orderguard$types(){throw new AssertionError();}
    @Accessor("DEBUFF_TEXTURES") static ResourceLocation[] orderguard$textures(){throw new AssertionError();}
    @Mutable @Accessor("DEBUFF_TEXTURES") static void orderguard$textures(ResourceLocation[] textures){throw new AssertionError();}
}
