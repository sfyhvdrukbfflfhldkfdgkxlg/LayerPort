package org.layerport.tests.menu;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.ByteBuffer;
import java.security.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.language.I18n;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import static org.lwjgl.glfw.GLFW.*;

/** Test-only local client. The optional Ponder run is isolated from the menu-only test. */
@Mod("layerport_menutest")
public final class MenuTest {
    private static final String MENU = "com.simibubi.create.infrastructure.gui.CreateMainMenuScreen";
    private static final String CONFIG = "net.createmod.catnip.config.ui.BaseConfigScreen";
    private final Set<String> digests = new HashSet<>();
    private boolean setup,complete;
    private int stage,frames;
    private long started = System.nanoTime();
    private Screen current;
    private final PonderTrial trial=Boolean.getBoolean("layerport.ponderTrial") ? new PonderTrial() : null;

    public MenuTest(IEventBus modBus) {
        if (!Boolean.getBoolean("layerport.menuTest")) throw new IllegalStateException("Isolated fixture only");
        modBus.addListener(FMLClientSetupEvent.class,event -> setup=true);
        modBus.addListener(FMLLoadCompleteEvent.class,event -> complete=true);
        NeoForge.EVENT_BUS.addListener(RenderFrameEvent.Post.class,this::afterFrame);
    }

    private void capture(Minecraft client,Screen screen) throws Exception {
        try (NativeImage image=Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            int[] pixels=image.getPixelsRGBA();
            int colors=(int)Arrays.stream(pixels).distinct().limit(2048).count();
            ByteBuffer data=ByteBuffer.allocate(pixels.length*4);
            data.asIntBuffer().put(pixels);
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.array()));
            if (pixels.length<640*360 || colors<64 || !digests.add(sha))
                throw new AssertionError("Blank or duplicate framebuffer "+sha+" colors="+colors);
            System.out.printf(Locale.ROOT,"LP_MENU_FRAME %s %dx%d colors=%d buttons=%d sha256=%s%n",
                screen.getClass().getName(), image.getWidth(),image.getHeight(),colors,
                screen.children().stream().filter(Button.class::isInstance).count(),sha);
        }
    }

    private void afterFrame(RenderFrameEvent.Post event) {
        Minecraft client=Minecraft.getInstance();
        if (trial!=null) {
            if (!setup || !complete) return;
            try { trial.advance(client); }
            catch (Exception ex) { throw new IllegalStateException("Ponder trial failed",ex); }
            return;
        }
        if (!client.isDemo() || client.level!=null || client.getConnection()!=null ||
            glfwGetWindowAttrib(client.getWindow().getWindow(),GLFW_VISIBLE)!=GLFW_FALSE)
            throw new IllegalStateException("Expected a hidden demo menu without a world or connection");
        if (stage>=3) return;
        if (System.nanoTime()-started>180_000_000_000L)
            throw new AssertionError("Timed out waiting for stage "+stage+" at "+client.screen);
        Screen screen=client.screen;
        if (screen==null || client.getOverlay()!=null) return;
        if (screen!=current) {
            System.out.println("LP_MENU_OPEN "+screen.getClass().getName());
            current=screen;
            frames=0;
            started=System.nanoTime();
        }
        if (++frames<8 || System.nanoTime()-started<1_500_000_000L) return;
        try {
            if (!setup || !complete) throw new AssertionError("Missing client lifecycle event");
            if (stage==0 && screen instanceof TitleScreen) {
                capture(client,screen);
                stage++;
                Screen next=(Screen) Class.forName(MENU).getConstructor(Screen.class).newInstance(screen);
                client.setScreen(next);
            } else if (stage==1 && screen.getClass().getName().equals(MENU)) {
                capture(client,screen);
                Button button=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                    .filter(b -> b.getMessage().getString().equals(I18n.get("create.menu.configure")))
                    .findFirst().orElseThrow();
                if (!button.visible || !button.active || !screen.mouseClicked(button.getX()+3,button.getY()+3,0))
                    throw new AssertionError("Create configure action did not accept the click");
                System.out.println("LP_MENU_CLICK create.menu.configure");
                stage++;
            } else if (stage==2 && screen.getClass().getName().equals(CONFIG)) {
                capture(client,screen);
                stage++;
                System.out.println("LP_MENU_RESULT rendered");
                client.stop();
            } else throw new AssertionError("Unexpected menu "+screen+" stage "+stage);
        } catch (Exception ex) { throw new IllegalStateException("Menu test failed",ex); }
    }
}
