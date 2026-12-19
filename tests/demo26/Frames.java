package org.layerport.tests.explore.mixin;

import net.minecraft.client.Minecraft;
import org.layerport.tests.explore.Explore;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=Minecraft.class,remap=false)
abstract class Frames {
    @Inject(method="runTick",at=@At("RETURN"))
    private void inspectFrame(boolean tick,CallbackInfo info) {
        Explore.afterFrame((Minecraft)(Object)this);
    }
}
