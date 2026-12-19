package org.layerport.v26;

import static org.layerport.v26.LegacyFeatures.PhasedMask;

public final class MaskTest {
    private static void test(boolean flag) {
        if (!flag) throw new AssertionError("Unexpected projection");
    }
    public static void main(String[] args) {
        PhasedMask mask=new PhasedMask(-64,319);
        test(mask.isEmpty());
        test(!mask.selected(0,0,0,true) && !mask.selected(0,0,0,false));
        mask.carve(0,-64,0);
        mask.carveLiquid(15,319,15);
        mask.carveLiquid(15,319,15);
        mask.carve(5,16,13); mask.carveLiquid(5,16,13);
        mask.carveLiquid(13,16,5); mask.carve(13,16,5);
        test(!mask.isEmpty());
        int count=0,wet=0,air=0;
        for (int x=0;x<16;x++) for (int z=0;z<16;z++) for (int y=mask.minY();y<=mask.maxY();y++) {
            boolean a=mask.selected(x,y,z,false),b=mask.selected(x,y,z,true);
            test(mask.getColumn(x,z).isCarved(y)==(a||b));
            if (a) air++;
            if (b) wet++;
            if (a&&b) count++;
        }
        test(count==2 && wet==3 && air==3);
        test(mask.selected(0,-64,0,false) && !mask.selected(0,-64,0,true));
        test(!mask.selected(15,319,15,false) && mask.selected(15,319,15,true));
        test(mask.selected(13,16,5,true) && mask.selected(13,16,5,false));
        test(mask.selected(5,16,13,true) && mask.selected(5,16,13,false));
        System.out.println("26.4 carving mask verified across 98,304 positions");
    }
}
