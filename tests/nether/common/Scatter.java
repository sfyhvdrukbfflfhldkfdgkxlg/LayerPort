package org.layerport.v26;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorSettings;

/** Deterministic unit fixture. The two processes run their own game's blocks,
 * PRNG, coordinates and providers on identical bounded in-memory samples.
 * Any unimplemented world operation fails the test. This is separate from
 * tests which generate full chunks and inspect the saved world. */
public final class Scatter {
    private static final int LOW=-128,HIGH=127;
    private static final String[] CASES={"vine8","vine2","vine1","lights","small","large","lava","weeping"};
    private final Map<BlockPos,BlockState> writes=new HashMap<>();
    private final String name;
    private final int variant,plane;
    private final StringBuilder trace=new StringBuilder();

    private Scatter(String name,int variant,int sea) {
        this.name=name;
        this.variant=variant;
        plane=name.equals("lava") ? sea : 0;
    }

    private BlockState read(BlockPos p) {
        var changed=writes.get(p);
        if (changed!=null) return changed;
        int x=p.getX(), y=p.getY()-plane, z=p.getZ();
        if (Math.abs(x)>16 || Math.abs(z)>16) throw new AssertionError("Scatter outside fixture "+p);
        boolean center=x==0 && z==0;
        if (name.equals("lights") || name.equals("weeping")) {
            if (variant==5 && center && y==0) return Blocks.GLASS.defaultBlockState();
            if (name.equals("weeping") && variant==1 && y==1) return Blocks.NETHER_WART_BLOCK.defaultBlockState();
            if (name.equals("weeping") && variant==4 && !center && y==-4 && x%2==0) return Blocks.NETHERRACK.defaultBlockState();
            if (y==1) return switch (variant) {
                case 1 -> Blocks.BASALT.defaultBlockState();
                case 2 -> Blocks.BLACKSTONE.defaultBlockState();
                case 3 -> Blocks.STONE.defaultBlockState();
                default -> Blocks.NETHERRACK.defaultBlockState();
            };
            if (variant==4 && x==1 && y==-2) return Blocks.GLOWSTONE.defaultBlockState();
            return Blocks.AIR.defaultBlockState();
        }
        if (center && variant==5 && y==-1) return Blocks.BEDROCK.defaultBlockState();
        int shape=Math.floorMod(3*x+7*z,11);
        int floor=variant<2 || center ? -1 : (shape%5)-3;
        if (variant==4 && y==4 && x*z!=0) return Blocks.BLACKSTONE.defaultBlockState();
        if (y>floor) return (name.equals("lava") && y<=0 ? Blocks.LAVA : Blocks.AIR).defaultBlockState();
        if (variant==1) return Blocks.WARPED_NYLIUM.defaultBlockState();
        if (variant==2) return Blocks.WARPED_WART_BLOCK.defaultBlockState();
        if (variant==3 && !center && shape<2) return Blocks.SOUL_SAND.defaultBlockState();
        if (variant==4 && !center && shape>8) return Blocks.CHEST.defaultBlockState();
        return Blocks.NETHERRACK.defaultBlockState();
    }

    private WorldGenLevel world() {
        return (WorldGenLevel)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{WorldGenLevel.class},
                (proxy,method,args)->switch(method.getName()) {
                    case "getMinY","getMinBuildHeight" -> LOW;
                    case "getMaxY" -> HIGH;
                    case "getMaxBuildHeight" -> HIGH+1;
                    case "isOutsideBuildHeight" -> {
                        int y=args[0] instanceof BlockPos p ? p.getY() : (int)args[0];
                        yield y<LOW || y>HIGH;
                    }
                    case "ensureCanWrite" -> {
                        BlockPos p=(BlockPos)args[0];
                        yield p.getY()>=LOW && p.getY()<=HIGH;
                    }
                    case "getBlockState" -> read((BlockPos)args[0]);
                    case "isEmptyBlock" -> read((BlockPos)args[0]).isAir();
                    case "setBlockAndUpdate" -> java.lang.reflect.InvocationHandler.invokeDefault(proxy,method,args);
                    case "setBlock" -> {
                        var p=((BlockPos)args[0]).immutable();
                        var state=(BlockState)args[1];
                        if (p.getY()<LOW || p.getY()>HIGH || Math.abs(p.getX())>16 || Math.abs(p.getZ())>16)
                            throw new AssertionError("Placement outside fixture "+p);
                        var previous=read(p);
                        writes.put(p,state);
                        trace.append(p.asLong()).append('=').append(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
                        if (state.is(Blocks.TWISTING_VINES) || state.is(Blocks.WEEPING_VINES))
                            trace.append('/').append(state.getValue(GrowingPlantHeadBlock.AGE));
                        if (state.is(Blocks.BASALT)) trace.append('/').append(state.getValue(
                                net.minecraft.world.level.block.RotatedPillarBlock.AXIS));
                        trace.append('/').append(args[2]).append('\n');
                        yield !previous.equals(state);
                    }
                    default -> throw new AssertionError("Unexpected world call "+method);
                });
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biome=new Biome.BiomeBuilder().temperature(.6f).downfall(.4f).specialEffects(Driver.effects())
                .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build();
        var settings=new FlatLevelGeneratorSettings(Optional.empty(),Holder.direct(biome),List.of());
        var generator=new FlatLevelSource(settings);
        var hash=MessageDigest.getInstance("SHA-256");
        for (String name:CASES) for (int variant=0;variant<6;variant++) for (int number=0;number<16;number++) {
            var sample=new Scatter(name,variant,generator.getSeaLevel());
            var random=new LegacyRandomSource(20261219L + number*1000000007L);
            boolean valid=Driver.place(name,sample.world(),generator,random,new BlockPos(0,sample.plane,0));
            String digest=HexFormat.of().formatHex(hash.digest(sample.trace.toString().getBytes(StandardCharsets.UTF_8)));
            System.out.printf(Locale.ROOT,"LP_SCATTER %s %d %d %s %d %d %s%n",name,variant,number,valid,
                    sample.writes.size(),random.nextLong(),digest);
        }
    }
}
