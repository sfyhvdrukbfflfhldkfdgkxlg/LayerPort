package org.layerport.tests.explore.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static org.lwjgl.sdl.SDLVideo.*;

/** The real SDL window is created with HIDDEN. Leave it that way for this test. */
@Mixin(value=Window.class,remap=false)
abstract class Hidden {
    @Inject(method="show",at=@At("HEAD"),cancellable=true)
    private void keepHidden(CallbackInfo info) {
        long handle=((Window)(Object)this).handle();
        if (!Boolean.getBoolean("layerport.exploreTrial") || (SDL_GetWindowFlags(handle)&SDL_WINDOW_HIDDEN)==0)
            throw new IllegalStateException("Expected test-only hidden SDL window");
        System.out.println("LP_EXPLORE_WINDOW hidden");
        info.cancel();
    }
}
