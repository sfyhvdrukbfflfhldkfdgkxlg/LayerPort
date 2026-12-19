package org.layerport.tests.explore;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.Screen;
import static org.lwjgl.glfw.GLFW.*;

final class Platform {
    static final int LEFT=GLFW_MOUSE_BUTTON_LEFT;
    static RenderTarget frame(Minecraft mc) { return mc.getMainRenderTarget(); }
    static boolean visible(AbstractButton button) { return button.visible; }
    static Screen screen(Minecraft mc) { return mc.screen; }
    static boolean overlay(Minecraft mc) { return mc.getOverlay()!=null; }
    static boolean hidden(Minecraft mc) {
        return glfwGetWindowAttrib(mc.getWindow().handle(),GLFW_VISIBLE)==GLFW_FALSE;
    }
}
