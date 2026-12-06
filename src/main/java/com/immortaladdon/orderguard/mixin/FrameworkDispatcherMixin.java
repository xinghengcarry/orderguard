package com.immortaladdon.orderguard.mixin;

import org.spongepowered.asm.mixin.*;

/** Marker for verified per-listener dispatch boundaries installed by ContentAdapterPlugin. */
@Pseudo
@Mixin(targets={"com.immortaldlc.core.DlcEvents","com.immortaldlc.core.ContentRegistry"},remap=false)
public abstract class FrameworkDispatcherMixin { }
