package org.layerport.v26;

import net.minecraft.world.level.chunk.CarvingMask;

/** Use the exact early 26.x implementation. Verify that selecting a liquid mask
 * cannot accidentally mark a dry cavern in this chunk or another dimension. */
public final class PhaseTest {
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Unexpected mask sharing");
    }
    public static void main(String[] args) {
        CarvingMask first=new CarvingMask(384,-64);
        CarvingMask second=new CarvingMask(384,-64);
        CarvingMask dry=LegacyFeatures.phase(first,false,384,-64);
        CarvingMask wet=LegacyFeatures.phase(first,true,384,-64);
        CarvingMask remote=LegacyFeatures.phase(second,true,384,-64);
        check(dry==first && wet!=first && wet!=second && wet!=remote);
        check(LegacyFeatures.phase(first,true,384,-64)==wet);
        dry.set(0,-64,0);
        wet.set(15,319,15);
        wet.set(15,319,15);
        dry.set(2,45,10); wet.set(2,45,10);
        wet.set(10,45,2); dry.set(10,45,2);
        remote.set(7,0,7);
        int positions=0;
        for (int x=0;x<16;x++) for (int z=0;z<16;z++) for (int y=-64;y<=319;y++) {
            boolean shared=y==45 && ((x==2 && z==10) || (x==10 && z==2));
            check(dry.get(x,y,z)==(shared || (x==0 && z==0 && y==-64)));
            check(wet.get(x,y,z)==(shared || (x==15 && z==15 && y==319)));
            check(remote.get(x,y,z)==(x==7 && z==7 && y==0));
            check(!second.get(x,y,z));
            positions++;
        }
        check(positions==98304);
        System.out.println("26.1.2 carving masks verified across 98,304 positions");
    }
}
