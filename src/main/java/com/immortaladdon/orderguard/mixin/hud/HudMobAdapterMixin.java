package com.immortaladdon.orderguard.mixin.hud;
import org.spongepowered.asm.mixin.Mixin;
/** Marker for the checked post-merge adapter. Lower priority than the core's 1000. */
@Mixin(targets="net.minecraft.world.entity.Mob", priority=1)
public abstract class HudMobAdapterMixin { }
