package org.layerport.tests.explore;

import java.util.Locale;

/** No rendering calls here. The optional probe checks counters from Sodium,
 * the active Iris API, and read-only ARGB pixels from Minecraft's screenshot. */
final class Rendering {
    private static int marker(int[] data,int width,int height) {
        int matches=0;
        int[] rgb={0xff0000,0x00ff00,0x0000ff,0xff00ff};
        for (int i=0;i<4;i++) for (int x=50+i*8;x<54+i*8;x++) for (int dy=58;dy<70;dy++) {
            int pixel=data[(height-1-dy)*width+x];
            boolean match=true;
            for (int shift=0;shift<=16;shift+=8)
                if (Math.abs(((pixel>>>shift)&255)-((rgb[i]>>>shift)&255))>10) match=false;
            if (match) matches++;
        }
        return matches;
    }

    static void verify(String phase,int[] pixels,int width,int height) throws Exception {
        if ("title".equals(phase) || !Boolean.getBoolean("layerport.testSodium")) return;
        var renderer=Class.forName("net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer");
        var instance=renderer.getMethod("instance").invoke(null);
        int chunks=(int)renderer.getMethod("getVisibleChunkCount").invoke(instance);
        boolean iris=Boolean.getBoolean("layerport.testIris");
        boolean expected=Boolean.getBoolean("layerport.testShaders"),active=false;
        if (iris) {
            var api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            active=(boolean)api.getMethod("isShaderPackInUse").invoke(api.getMethod("getInstance").invoke(null));
            if (active && !"LayerPortProbe".equals(Class.forName("net.irisshaders.iris.Iris")
                    .getMethod("getCurrentPackName").invoke(null))) throw new AssertionError("Wrong shader pack");
        }
        int marks=marker(pixels,width,height);
        System.out.printf(Locale.ROOT,"LP_EXPLORE_RENDER %s chunks=%d iris=%b shader=%b marks=%d%n",
                phase,chunks,iris,active,marks);
        if ("later".equals(phase) && chunks<=0) throw new AssertionError("No visible Sodium terrain");
        if (active!=expected || (expected?marks<185:marks>=185)) throw new AssertionError("Shader state mismatch");
    }
}
