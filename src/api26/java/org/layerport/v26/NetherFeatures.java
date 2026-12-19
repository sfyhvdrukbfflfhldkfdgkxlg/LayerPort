package org.layerport.v26;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.IntProviders;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

/** Older Nether decorators include their own anchor, scatter and substrate
 * rules. Keep these inside the codec, including for direct and nested use. */
final class NetherFeatures {
    private NetherFeatures() {}
    private static final Direction[] FACES=Direction.values();

    private static void vine(WorldGenLevel level,RandomSource random,BlockPos.MutableBlockPos tip,int max,boolean hanging) {
        int count=max==1 ? 1 : 1+random.nextInt(max);
        if (random.nextInt(6)==0) count*=2;
        if (random.nextInt(5)==0) count=1;
        // Downward columns count the origin as segment zero, upward ones as one.
        Direction growth=hanging ? Direction.DOWN : Direction.UP;
        Block head=hanging ? Blocks.WEEPING_VINES : Blocks.TWISTING_VINES;
        Block stem=hanging ? Blocks.WEEPING_VINES_PLANT : Blocks.TWISTING_VINES_PLANT;
        for (int j=hanging?0:1;j<=count;j++) {
            if (level.isEmptyBlock(tip)) {
                if (j==count || !level.isEmptyBlock(tip.relative(growth))) {
                    level.setBlock(tip,head.defaultBlockState().setValue(GrowingPlantHeadBlock.AGE,
                            17+random.nextInt(9)),2);
                    break;
                }
                level.setBlock(tip,stem.defaultBlockState(),2);
            }
            tip.move(growth);
        }
    }

    private static boolean wartRoof(WorldGenLevel level,BlockPos pos) {
        var state=level.getBlockState(pos);
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.NETHER_WART_BLOCK);
    }

    private static void spread(WorldGenLevel level,RandomSource random,BlockPos origin,boolean wart) {
        var block=(wart ? Blocks.NETHER_WART_BLOCK : Blocks.GLOWSTONE).defaultBlockState();
        level.setBlock(origin,block,2);
        int attempts=wart?200:1500, radius=wart?6:8;
        var p=new BlockPos.MutableBlockPos();
        var neighbor=new BlockPos.MutableBlockPos();
        for (int i=0;i<attempts;i++) {
            p.set(origin).move(random.nextInt(radius)-random.nextInt(radius),
                    wart?random.nextInt(2)-random.nextInt(5):-random.nextInt(12),
                    random.nextInt(radius)-random.nextInt(radius));
            if (!level.isEmptyBlock(p)) continue;
            int touching=0;
            for (Direction face:FACES) {
                neighbor.set(p).move(face);
                boolean match=wart ? wartRoof(level,neighbor) : level.getBlockState(neighbor).is(Blocks.GLOWSTONE);
                if (match && ++touching>1) break;
            }
            if (touching==1) level.setBlock(p,block,2);
        }
    }

    record Vines(int radius,int vertical,int height) implements Feature {
        static final MapCodec<Vines> FORMAT=RecordCodecBuilder.mapCodec(r->r.group(
                Codec.intRange(1,16).fieldOf("spread_width").forGetter(Vines::radius),
                Codec.intRange(1,256).fieldOf("spread_height").forGetter(Vines::vertical),
                Codec.intRange(1,256).fieldOf("max_height").forGetter(Vines::height)
        ).apply(r,Vines::new));
        public MapCodec<Vines> codec() { return FORMAT; }

        private boolean base(WorldGenLevel level,BlockPos start) {
            if (!level.isEmptyBlock(start)) return false;
            var ground=level.getBlockState(start.below());
            return ground.is(Blocks.NETHERRACK) || ground.is(Blocks.WARPED_NYLIUM) ||
                    ground.is(Blocks.WARPED_WART_BLOCK);
        }

        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            if (!base(level,origin)) return false;
            var tip=new BlockPos.MutableBlockPos();
            for (int i=0;i<radius*radius;i++) {
                tip.set(origin).move(random.nextIntBetweenInclusive(-radius,radius),
                        random.nextIntBetweenInclusive(-vertical,vertical),
                        random.nextIntBetweenInclusive(-radius,radius));
                tip.move(Direction.DOWN);
                while (!level.isOutsideBuildHeight(tip) && level.isEmptyBlock(tip)) tip.move(Direction.DOWN);
                if (level.isOutsideBuildHeight(tip)) continue;
                tip.move(Direction.UP);
                if (!base(level,tip)) continue;
                vine(level,random,tip,height,false);
            }
            // The old feature reports a valid origin even if every scatter missed.
            return true;
        }
    }

    record Weeping() implements Feature {
        static final MapCodec<Weeping> FORMAT=MapCodec.unit((java.util.function.Supplier<Weeping>)Weeping::new);
        public MapCodec<Weeping> codec() { return FORMAT; }
        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            if (!level.isEmptyBlock(origin) || !wartRoof(level,origin.above())) return false;
            spread(level,random,origin,true);
            var tip=new BlockPos.MutableBlockPos();
            for (int i=0;i<100;i++) {
                tip.set(origin).move(random.nextInt(8)-random.nextInt(8),random.nextInt(2)-random.nextInt(7),
                        random.nextInt(8)-random.nextInt(8));
                if (level.isEmptyBlock(tip) && wartRoof(level,tip.above())) vine(level,random,tip,8,true);
            }
            return true;
        }
    }

    record Glowstone() implements Feature {
        // Distinct registered keys can both use this parameterless algorithm.
        // Registry values must have independent identities.
        static final MapCodec<Glowstone> FORMAT=MapCodec.unit((java.util.function.Supplier<Glowstone>)Glowstone::new);
        public MapCodec<Glowstone> codec() { return FORMAT; }

        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            if (!level.isEmptyBlock(origin)) return false;
            var roof=level.getBlockState(origin.above());
            if (!roof.is(Blocks.NETHERRACK) && !roof.is(Blocks.BASALT) && !roof.is(Blocks.BLACKSTONE)) return false;
            spread(level,random,origin,false);
            return true;
        }
    }

    record Columns(IntProvider reach,IntProvider height) implements Feature {
        static final MapCodec<Columns> FORMAT=RecordCodecBuilder.mapCodec(r->r.group(
                IntProviders.codec(0,3).fieldOf("reach").forGetter(Columns::reach),
                IntProviders.codec(1,10).fieldOf("height").forGetter(Columns::height)
        ).apply(r,Columns::new));
        // A feature type may be registered before block registries are populated.
        private static final class Substrate {
            static final Set<Block> EXCLUDED=Set.of(Blocks.LAVA,Blocks.BEDROCK,Blocks.MAGMA_BLOCK,
                    Blocks.SOUL_SAND,Blocks.NETHER_BRICKS,Blocks.NETHER_BRICK_FENCE,Blocks.NETHER_BRICK_STAIRS,
                    Blocks.NETHER_WART,Blocks.CHEST,Blocks.SPAWNER);
        }
        public MapCodec<Columns> codec() { return FORMAT; }

        private boolean replaceable(WorldGenLevel level,BlockPos p,int sea) {
            var block=level.getBlockState(p);
            return block.isAir() || (p.getY()<=sea && block.is(Blocks.LAVA));
        }

        private boolean supported(WorldGenLevel level,BlockPos p,int sea) {
            if (!replaceable(level,p,sea)) return false;
            var support=level.getBlockState(p.below());
            return !support.isAir() && !Substrate.EXCLUDED.contains(support.getBlock());
        }

        private boolean surface(WorldGenLevel level,BlockPos.MutableBlockPos p,int sea,int distance) {
            if (replaceable(level,p,sea)) {
                for (int i=0;i<distance && p.getY()>level.getMinY()+1;i++) {
                    if (supported(level,p,sea)) return true;
                    p.move(Direction.DOWN);
                }
            } else {
                for (int i=0;i<distance && p.getY()<=level.getMaxY();i++) {
                    var state=level.getBlockState(p);
                    if (Substrate.EXCLUDED.contains(state.getBlock())) return false;
                    if (state.isAir()) return true;
                    p.move(Direction.UP);
                }
            }
            return false;
        }

        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            int sea=generator.getSeaLevel();
            if (!supported(level,origin,sea)) return false;
            int rise=height.sample(random);
            boolean dense=random.nextFloat()<0.9f;
            int radius=Math.min(rise,dense ? 5 : 8);
            int x=origin.getX(), y=origin.getY(), z=origin.getZ();
            boolean changed=false;
            var cursor=new BlockPos.MutableBlockPos();
            for (var point:BlockPos.randomBetweenClosed(random,dense ? 50 : 15,
                    x-radius,y,z-radius,x+radius,y,z+radius)) {
                int remaining=rise-point.distManhattan(origin);
                if (remaining<0) continue;
                int width=reach.sample(random);
                var a=point.offset(-width,0,-width);
                var b=point.offset(width,0,width);
                for (var root:BlockPos.betweenClosed(a,b)) {
                    int distance=root.distManhattan(point);
                    if (!surface(level,cursor.set(root),sea,distance)) continue;
                    for (int row=remaining-distance/2;row>=0;row--) {
                        if (replaceable(level,cursor,sea)) {
                            setBlock(level,cursor,Blocks.BASALT.defaultBlockState());
                            changed=true;
                        } else if (!level.getBlockState(cursor).is(Blocks.BASALT)) break;
                        cursor.move(Direction.UP);
                    }
                }
            }
            return changed;
        }
    }
}
