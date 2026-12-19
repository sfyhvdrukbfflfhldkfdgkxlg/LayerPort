package org.layerport.tests.menu;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import net.neoforged.fml.ModList;

/** Only observe the active renderers and the final pixels. No writes to the framebuffer. */
public final class RenderChecks {
    private static final AtomicInteger HEADS=new AtomicInteger();
    static final boolean SHADERS=Boolean.getBoolean("layerport.testShaders");
    private RenderChecks() {}

    public static void headDrawn() { HEADS.incrementAndGet(); }
    static int heads() { return HEADS.get(); }

    private static int marker(NativeImage frame) {
        int matches=0;
        // Screenshot flips the OpenGL image vertically. Ignore two pixels
        // around every boundary, and leave the central scene untouched.
        int[] rgb={0xff0000,0x00ff00,0x0000ff,0xff00ff};
        for (int i=0;i<4;i++) for (int x=50+i*8;x<54+i*8;x++) for (int dy=58;dy<70;dy++) {
            int abgr=frame.getPixelRGBA(x,frame.getHeight()-1-dy);
            int color=Integer.reverseBytes(abgr)>>>8;
            boolean ok=true;
            for (int shift=0;shift<24;shift+=8) {
                if (Math.abs(((color>>>shift)&255)-((rgb[i]>>>shift)&255))>10) ok=false;
            }
            if (ok) matches++;
        }
        return matches;
    }

    static void frame(NativeImage frame,String phase) throws Exception {
        ModList modules=ModList.get();
        if (!modules.isLoaded("sodium") && !modules.isLoaded("iris") && !SHADERS) return;
        Class<?> renderer=Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
        Object world=renderer.getMethod("instance").invoke(null);
        int chunks=(Integer)renderer.getMethod("getVisibleChunkCount").invoke(world);
        boolean iris=modules.isLoaded("iris");
        boolean active=false;
        if (iris) {
            Class<?> type=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            active=(Boolean)type.getMethod("isShaderPackInUse").invoke(type.getMethod("getInstance").invoke(null));
            if (active && !"LayerPortProbe".equals(Class.forName("net.irisshaders.iris.Iris")
                    .getMethod("getCurrentPackName").invoke(null))) throw new AssertionError("Unexpected shader pack");
        }
        int marked=marker(frame);
        System.out.printf(Locale.ROOT,"LP_LIVE_RENDER %s chunks=%d iris=%b shader=%b marks=%d heads=%d%n",
                phase,chunks,iris,active,marked,heads());
        if (SHADERS!=active || (active ? marked!=192 : marked>=185))
            throw new AssertionError("Shader state mismatch in "+phase);
        if (!phase.equals("world") && chunks<=0) throw new AssertionError("No visible Sodium chunks");
    }
}
