package org.layerport.tests.menu.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static org.lwjgl.glfw.GLFW.*;

/** Test fixture only. Set visibility after GLFW defaults and before the real window handoff. */
@Mixin(value=Window.class, remap=false)
abstract class InvisibleWindow {
    @Inject(method="<init>",at=@At(value="INVOKE",
        target="Lnet/neoforged/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J"))
    private void isolate(CallbackInfo ci) {
        if (!Boolean.getBoolean("layerport.menuTest")) throw new IllegalStateException("Test-only fixture");
        glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
        glfwWindowHint(GLFW_FOCUSED,GLFW_FALSE);
        System.out.println("LP_MENU_WINDOW hidden");
    }
}
