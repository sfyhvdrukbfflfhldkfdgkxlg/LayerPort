package org.layerport.tests.menu;

import com.mojang.blaze3d.platform.NativeImage;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DemoIntroScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import static org.lwjgl.glfw.GLFW.*;

/** Observe Create's own scripted tutorial. No commands, changes to demo rules or synthesized scene state. */
final class PonderTrial {
    private static final String UI="net.createmod.ponder.foundation.ui.PonderUI";
    private static final BlockPos PRESS=new BlockPos(2,3,2), DEPOT=new BlockPos(2,1,1);
    private final long begun=System.nanoTime();
    private final Set<String> digests=new HashSet<>();
    private Screen current;
    private int[] previous;
    private int stage,frames,sceneFrames,changes,cycles,last;
    private long started,finished;
    private boolean extended;
    private double maxStroke;
    private Object scene;
    private final LivePress live=Boolean.getBoolean("layerport.livePress") ? new LivePress(this) : null;

    static void click(Screen screen,String translation) {
        Button button=screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().getString().equals(I18n.get(translation))).findFirst().orElseThrow();
        if (!button.visible || !button.active || !screen.mouseClicked(button.getX()+3,button.getY()+3,0))
            throw new AssertionError("Could not click "+translation);
        System.out.println("LP_PONDER_CLICK "+translation);
    }

    void capture(Minecraft client,String phase,int tick) throws Exception {
        try (NativeImage image=Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            if (live!=null) RenderChecks.frame(image,phase);
            int[] pixels=image.getPixelsRGBA();
            int colors=(int)Arrays.stream(pixels).distinct().limit(4096).count();
            ByteBuffer data=ByteBuffer.allocate(pixels.length*4);
            data.asIntBuffer().put(pixels);
            String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.array()));
            if (pixels.length<640*360 || colors<64 || !digests.add(sha))
                throw new AssertionError("Blank or duplicate Ponder frame "+sha+" colors="+colors);
            int w=image.getWidth(),h=image.getHeight(),delta=0;
            if (previous!=null) {
                for (int y=h/4;y<3*h/4;y++) for (int x=w/4;x<3*w/4;x++)
                    if (pixels[y*w+x]!=previous[y*w+x]) delta++;
                if (delta<50) throw new AssertionError("Unchanged central region in "+phase);
                changes++;
            }
            previous=pixels;
            System.out.printf(Locale.ROOT,"LP_%s_FRAME %s tick=%d %dx%d colors=%d delta=%d sha256=%s%n",
                    live==null?"PONDER":"LIVE",phase,tick,w,h,colors,delta,sha);
        }
    }

    private static Object read(Object object,String method) throws ReflectiveOperationException {
        return object.getClass().getMethod(method).invoke(object);
    }

    void advance(Minecraft client) throws Exception {
        if (!client.isDemo() || glfwGetWindowAttrib(client.getWindow().getWindow(),GLFW_VISIBLE)!=GLFW_FALSE)
            throw new AssertionError("This fixture must use a hidden demo client");
        if (stage==6) return;
        if (stage==7) {
            if (live.finished()) { stage=6; return; }
            live.advance(client);
            return;
        }
        if (System.nanoTime()-begun>330_000_000_000L)
            throw new AssertionError("Timed out in Ponder trial stage "+stage+" at "+client.screen);
        if (client.getConnection()!=null && !client.getConnection().getConnection().isMemoryConnection())
            throw new AssertionError("Unexpected external game connection");
        Screen screen=client.screen;
        if (screen!=current) {
            System.out.println("LP_PONDER_SCREEN "+(screen==null ? "game" : screen.getClass().getName()));
            current=screen;
            frames=0;
            started=System.nanoTime();
        }
        if (client.getOverlay()!=null) return;
        ++frames;
        if (stage==0 && screen instanceof TitleScreen && frames>=10 && System.nanoTime()-started>2_000_000_000L) {
            if (client.level!=null || client.getConnection()!=null) throw new AssertionError("Expected demo title");
            stage=1;
            click(screen,"menu.playdemo");
            return;
        }
        if (stage==1 && screen instanceof DemoIntroScreen && frames>=10) {
            click(screen,"demo.help.later");
            return;
        }
        if (stage==1 && screen==null && client.level!=null && client.player!=null && client.player.tickCount>=45) {
            if (client.getSingleplayerServer()==null || !client.getSingleplayerServer().isDemo() ||
                client.getConnection()==null) throw new AssertionError("Demo server required");
            System.out.println("LP_PONDER_DEMO local ticks="+client.player.tickCount);
            capture(client,"world",0);
            if (live!=null) {
                stage=7;
                live.advance(client);
                return;
            }
            stage=2;
            ResourceLocation id=ResourceLocation.parse("create:mechanical_press");
            Screen tutorial=(Screen)Class.forName(UI).getMethod("of",ResourceLocation.class).invoke(null,id);
            client.setScreen(tutorial);
            return;
        }
        if (stage<2 || screen==null || !screen.getClass().getName().equals(UI)) return;
        Object active=read(screen,"getActiveScene");
        if (active==null) return;
        if (scene==null) {
            scene=active;
            System.out.printf(Locale.ROOT,"LP_PONDER_SCENE id=%s location=%s total=%s keys=%s%n",
                    read(scene,"getId"),read(scene,"getLocation"),read(scene,"getTotalTime"),read(scene,"getKeyframeCount"));
        }
        if (scene!=active) throw new AssertionError("Unexpected tutorial scene change");
        int tick=(Integer)read(scene,"getCurrentTime");
        if (tick<last) throw new AssertionError("Tutorial restarted prematurely");
        last=tick;
        sceneFrames++;
        Level level=(Level)read(scene,"getWorld");
        Object press=level.getBlockEntity(PRESS),depot=level.getBlockEntity(DEPOT);
        if (press==null) return;
        Object behaviour=read(press,"getPressingBehaviour");
        // The client-side virtual press never clears running at the end of a stroke.
        // Count completed down/up motion, with hysteresis for partial render ticks.
        double stroke=((Number)behaviour.getClass().getMethod("getRenderedHeadOffset",float.class)
                .invoke(behaviour,0.5f)).doubleValue();
        if (!Double.isFinite(stroke) || stroke<0 || stroke>1.1) throw new AssertionError("Invalid stroke "+stroke);
        if (!extended && stroke>=0.7) {
            extended=true;
            System.out.printf(Locale.ROOT,"LP_PONDER_DOWN tick=%d offset=%.3f%n",tick,stroke);
        } else if (extended && stroke<=0.05) {
            extended=false;
            cycles++;
            System.out.printf(Locale.ROOT,"LP_PONDER_UP tick=%d offset=%.3f%n",tick,stroke);
        }
        maxStroke=Math.max(maxStroke,stroke);
        String held=depot==null ? "missing" :
                BuiltInRegistries.ITEM.getKey(((ItemStack)read(depot,"getHeldItem")).getItem()).toString();
        if (stage==2 && held.equals("minecraft:copper_ingot")) {
            capture(client,"ingot",tick);
            stage++;
        } else if (stage==3 && stroke>0.4) {
            capture(client,"stroke",tick);
            stage++;
        } else if (stage==4 && held.equals("create:copper_sheet")) {
            capture(client,"sheet",tick);
            stage++;
        } else if (stage==5 && (Boolean)read(scene,"isFinished")) {
            // Scene time is capped at the last instruction. PonderLevel continues ticking
            // afterwards, including the return stroke from the final belt operation.
            if (finished==0) finished=System.nanoTime();
            if (cycles<3 && System.nanoTime()-finished<6_000_000_000L) return;
            capture(client,"belts",tick);
            if (cycles!=3 || extended || changes!=4 || sceneFrames<40 || maxStroke<0.7)
                throw new AssertionError("Incomplete animation, observed "+cycles+" cycles in "+sceneFrames+" frames");
            stage++;
            System.out.printf(Locale.ROOT,"LP_PONDER_RESULT rendered ticks=%d frames=%d cycles=%d maxStroke=%.3f%n",
                    tick,sceneFrames,cycles,maxStroke);
            client.stop();
        }
        if (frames%100==0) System.out.printf(Locale.ROOT,"LP_PONDER_SAMPLE %d tick=%d held=%s stroke=%.3f cycles=%d%n",
                stage,tick,held,stroke,cycles);
    }
}
