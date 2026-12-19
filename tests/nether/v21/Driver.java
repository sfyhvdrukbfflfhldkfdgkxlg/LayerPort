package org.layerport.v26;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.*;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.*;

final class Driver {
    static BiomeSpecialEffects effects() {
        return new BiomeSpecialEffects.Builder().skyColor(0).waterColor(0).waterFogColor(0).fogColor(0).build();
    }
    static boolean place(String name,WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
        int spread=name.equals("vine8") ? 8 : name.equals("vine2") ? 2 : 1;
        int height=name.equals("vine2") ? 9 : name.equals("vine1") ? 1 : 8;
        boolean large=!name.equals("small");
        IntProvider reach=large ? UniformInt.of(2,3) : ConstantInt.of(1);
        IntProvider size=large ? UniformInt.of(5,10) : UniformInt.of(1,4);
        if (name.startsWith("vine")) return Feature.TWISTING_VINES.place(
                new TwistingVinesConfig(spread,4,height),level,generator,random,origin);
        if (name.equals("weeping")) return Feature.WEEPING_VINES.place(
                FeatureConfiguration.NONE,level,generator,random,origin);
        if (name.equals("lights")) return Feature.GLOWSTONE_BLOB.place(
                FeatureConfiguration.NONE,level,generator,random,origin);
        return Feature.BASALT_COLUMNS.place(new ColumnFeatureConfiguration(reach,size),level,generator,random,origin);
    }
}
