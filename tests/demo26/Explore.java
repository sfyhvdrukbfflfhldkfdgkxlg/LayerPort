package org.layerport.tests.explore;

import java.util.*;
import java.util.concurrent.*;
import java.nio.*;
import java.security.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.contents.TranslatableContents;
import com.mojang.blaze3d.systems.RenderSystem;
import static org.lwjgl.sdl.SDLVideo.*;

/** Isolated observer. Open the official demo from its actual button. Do not
 * grant permissions, change the world or supply an authentication profile. */
public final class Explore {
    private static volatile String frame;
    private static volatile Throwable failed;
    private static final long started=System.nanoTime();
    private static int stage,age;
    private static String last="";
    private static long first=-1;
    private static final Set<String> digests=new HashSet<>();

    private static void read(Minecraft mc,String id) {
        stage++;
        Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(),image->{
            try (image) {
                int[] pixels=image.getPixels();
                int w=image.getWidth(),h=image.getHeight();
                if (w<320 || h<240 || pixels.length!=w*h) throw new AssertionError("Render target");
                long colors=Arrays.stream(pixels).distinct().limit(4096).count();
                byte[] raw=new byte[pixels.length*4];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(pixels);
                String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
                if (colors<100 || !digests.add(digest)) throw new AssertionError("Blank or repeated frame "+id);
                System.out.printf(Locale.ROOT,"LP_EXPLORE_FRAME %s %dx%d colors=%d sha256=%s%n",id,w,h,colors,digest);
                frame=id;
            } catch (Throwable problem) { failed=problem; }
        });
    }

    private static boolean click(Screen screen,String... keys) {
        for (var child:screen.children()) if (child instanceof AbstractButton button &&
                button.isActive() && button.isVisible() &&
                button.getMessage().getContents() instanceof TranslatableContents text &&
                Arrays.asList(keys).contains(text.getKey())) {
            MouseButtonEvent event=new MouseButtonEvent(button.getX()+button.getWidth()/2.0,
                    button.getY()+button.getHeight()/2.0,new MouseButtonInfo(org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LEFT,0));
            if (!button.mouseClicked(event,false)) throw new AssertionError("Button rejected click");
            button.mouseReleased(event);
            System.out.println("LP_EXPLORE_CLICK "+text.getKey());
            return true;
        }
        return false;
    }

    public static void afterFrame(Minecraft mc) {
        if (failed!=null) throw new AssertionError("Framebuffer extraction",failed);
        if (!Boolean.getBoolean("layerport.exploreTrial") || !mc.isDemo() || !mc.isOfflineDeveloperMode() || mc.allowsMultiplayer() ||
                (SDL_GetWindowFlags(mc.getWindow().handle())&SDL_WINDOW_HIDDEN)==0)
            throw new IllegalStateException("Expected hidden, isolated, multiplayer-disabled demo");
        if (System.nanoTime()-started>TimeUnit.SECONDS.toNanos(360))
            throw new AssertionError("Demo stalled at "+stage+" "+last);
        Screen screen=mc.gui.screen();
        String id=screen==null?"world":screen.getClass().getName();
        if (!id.equals(last)) {
            age=0;
            last=id;
            System.out.println("LP_EXPLORE_SCREEN "+id);
        }
        if (mc.gui.overlay()!=null || !mc.isGameLoadFinished() || ++age<16) return;
        if (stage==0 && screen instanceof TitleScreen) {
            System.out.println("LP_EXPLORE_BACKEND "+RenderSystem.getDevice().getClass().getName());
            read(mc,"title");
        } else if (stage==1 && "title".equals(frame) && screen instanceof TitleScreen) {
            if (!click(screen,"menu.playdemo")) throw new AssertionError("Missing demo button");
            stage++;
        } else if (stage>=2 && stage<5 && mc.level!=null && mc.player!=null) {
            if (screen!=null) {
                if (age==16) {
                    for (var w:screen.children()) if (w instanceof AbstractButton b)
                        System.out.println("LP_EXPLORE_BUTTON "+b.getMessage().getContents());
                }
                if (age==20) click(screen,"demo.help.later");
                return;
            }
            if (!mc.isLocalServer() || mc.getSingleplayerServer()==null || mc.getSingleplayerServer().isPublished())
                throw new AssertionError("Not a private integrated instance");
            long t=mc.level.getGameTime();
            if (first<0) first=t;
            if (stage==2 && t-first>=50) read(mc,"world");
            else if (stage==3 && "world".equals(frame) && t-first>=100) read(mc,"later");
            else if (stage==4 && "later".equals(frame)) {
                if (!mc.level.hasChunkAt(mc.player.blockPosition())) throw new AssertionError("No client chunk");
                System.out.println("LP_EXPLORE_PACKS "+String.join("|",mc.getSingleplayerServer()
                        .getPackRepository().getSelectedIds()));
                var registry=mc.getSingleplayerServer().registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
                var towns=registry.getValue(Identifier.parse("towns_and_towers:towns"));
                if (towns!=null) {
                    var placement=(RandomSpreadStructurePlacement)towns.placement();
                    boolean forest=towns.structures().stream().anyMatch(x->
                            x.structure().is(Identifier.parse("towns_and_towers:village_forest")));
                    System.out.printf(Locale.ROOT,"LP_EXPLORE_TOWNS spacing=%d separation=%d entries=%d forest=%s%n",
                            placement.spacing(),placement.separation(),towns.structures().size(),forest);
                }
                System.out.printf(Locale.ROOT,"LP_EXPLORE_WORLD start=%d end=%d player=%d,%d,%d%n",first,t,
                        mc.player.getBlockX(),mc.player.getBlockY(),mc.player.getBlockZ());
                stage++;
                // Request the same loop exit as a window close. Main owns the
                // disconnect and renderer teardown after the final render tick.
                mc.stop();
            }
        }
    }
}
