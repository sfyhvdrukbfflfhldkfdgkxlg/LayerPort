package org.layerport.tests.explore;

import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.Screen;
import static org.lwjgl.sdl.SDLVideo.*;

final class Platform {
    static final int LEFT=org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT;
    static RenderTarget frame(Minecraft mc) { return mc.gameRenderer.mainRenderTarget(); }
    static boolean visible(AbstractButton button) { return button.isVisible(); }
    static Screen screen(Minecraft mc) { return mc.gui.screen(); }
    static boolean overlay(Minecraft mc) { return mc.gui.overlay()!=null; }
    static boolean hidden(Minecraft mc) { return (SDL_GetWindowFlags(mc.getWindow().handle())&SDL_WINDOW_HIDDEN)!=0; }
}
