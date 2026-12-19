package org.layerport.tests.explore.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import static org.lwjgl.glfw.GLFW.*;

/** Isolate this instrumented game. Apply hints after the GPU backend sets defaults. */
@Mixin(value=Window.class,remap=false)
abstract class Hidden {
    @Inject(method="createGlfwWindow",at=@At(value="INVOKE",
            target="Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J"))
    private static void hide(CallbackInfoReturnable<Long> info) {
        if (!Boolean.getBoolean("layerport.exploreTrial")) throw new IllegalStateException("Test-only fixture");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_FOCUSED,GLFW_FALSE);
        System.out.println("LP_EXPLORE_WINDOW hidden");
    }
}
