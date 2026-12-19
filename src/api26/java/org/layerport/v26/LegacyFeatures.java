package org.layerport.v26;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.lang.invoke.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.core.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.NoiseBiomeResolver;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.WorldCarver;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.placement.*;

/** Target-native codecs for old placement algorithms which have no 1:1 JSON equivalent. */
public final class LegacyFeatures {
    private LegacyFeatures() {}

    public static void features(WritableRegistry<MapCodec<? extends Feature>> target) {
        Registry.register(target,Identifier.parse("layerport:patch"),Patch.FORMAT);
        Registry.register(target,Identifier.parse("layerport:nether_vegetation"),Nether.FORMAT);
        Registry.register(target,Identifier.parse("layerport:twisting_vines"),NetherFeatures.Vines.FORMAT);
        Registry.register(target,Identifier.parse("layerport:weeping_vines"),NetherFeatures.Weeping.FORMAT);
        Registry.register(target,Identifier.parse("layerport:glowstone_blob"),NetherFeatures.Glowstone.FORMAT);
        Registry.register(target,Identifier.parse("layerport:basalt_columns"),NetherFeatures.Columns.FORMAT);
    }
    public static void modifiers(WritableRegistry<MapCodec<? extends PlacementModifier>> target) {
        Registry.register(target,Identifier.parse("layerport:carved"),Carved.FORMAT);
    }
    public static void carvers(WritableRegistry<MapCodec<? extends WorldCarver>> target) {
        Registry.register(target,Identifier.parse("layerport:liquid_pass"),LiquidPass.FORMAT);
    }

    private static int triangular(RandomSource random,int bound) {
        return random.nextInt(bound)-random.nextInt(bound);
    }

    public record Patch(int tries,int horizontal,int vertical,Holder<PlacedFeature> feature) implements Feature {
        static final MapCodec<Patch> FORMAT=RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.intRange(1,65536).optionalFieldOf("tries",128).forGetter(Patch::tries),
                Codec.intRange(0,16).optionalFieldOf("xz_spread",7).forGetter(Patch::horizontal),
                Codec.intRange(0,256).optionalFieldOf("y_spread",3).forGetter(Patch::vertical),
                PlacedFeature.CODEC.fieldOf("feature").forGetter(Patch::feature)
        ).apply(instance,Patch::new));
        public MapCodec<Patch> codec() { return FORMAT; }
        public Stream<Holder<Feature>> getSubFeatures() { return feature.value().getFeatures(); }
        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            boolean placed=false;
            for (int i=0;i<tries;i++) {
                BlockPos pos=origin.offset(triangular(random,horizontal+1),triangular(random,vertical+1),
                        triangular(random,horizontal+1));
                placed|=feature.value().place(level,generator,random,pos);
            }
            return placed;
        }
    }

    public record Nether(int width,int height,Holder<BlockStateProvider> provider) implements Feature {
        static final MapCodec<Nether> FORMAT=RecordCodecBuilder.mapCodec(instance -> instance.group(
                Codec.intRange(1,16).fieldOf("spread_width").forGetter(Nether::width),
                Codec.intRange(1,256).fieldOf("spread_height").forGetter(Nether::height),
                BlockStateProvider.CODEC.fieldOf("state_provider").forGetter(Nether::provider)
        ).apply(instance,Nether::new));
        public MapCodec<Nether> codec() { return FORMAT; }
        public boolean place(WorldGenLevel level,ChunkGenerator generator,RandomSource random,BlockPos origin) {
            if (!level.getBlockState(origin.below()).is(BlockTags.NYLIUM) ||
                    origin.getY()<=level.getMinY() || origin.getY()>=level.getMaxY()) return false;
            boolean placed=false;
            for (int i=0;i<width*width;i++) {
                BlockPos pos=origin.offset(triangular(random,width),triangular(random,height),triangular(random,width));
                var state=provider.value().getState(level,random,pos);
                if (level.isEmptyBlock(pos) && pos.getY()>level.getMinY() && state.canSurvive(level,pos))
                    placed|=level.setBlock(pos,state,2);
            }
            return placed;
        }
    }

    // ChunkTerrainBuilder normally discards its carving mask before feature
    // decoration. Retain the real mask only for as long as that protochunk lives.
    private static final Map<ChunkAccess,Optional<CarvingMask>> masks=Collections.synchronizedMap(new WeakHashMap<>());
    public static void remember(ChunkAccess chunk,CarvingMask mask) {
        // generateCarvingMask returns null for an empty mask, which is not an absent calculation.
        masks.put(chunk,Optional.ofNullable(mask));
    }

    /** One mask for terrain, two projections for old decorations. A coordinate
     * can be in both projections, regardless of iteration order. Filters on
     * the aggregate mask (for blending) remain authoritative. */
    public static final class PhasedMask extends CarvingMask {
        private BitSet water,shared;
        public PhasedMask(int bottom,int top) { super(bottom,top); }
        private int index(int x,int y,int z) { return ((y-minY())<<8)|(z<<4)|x; }
        public void carve(int x,int y,int z) {
            if (water!=null && water.get(index(x,y,z))) shared.set(index(x,y,z));
            super.carve(x,y,z);
        }
        public void carveLiquid(int x,int y,int z) {
            if (water==null) { water=new BitSet();shared=new BitSet(); }
            int i=index(x,y,z);
            if (!water.get(i) && getColumn(x,z).isCarved(y)) shared.set(i);
            water.set(i);
            super.carve(x,y,z);
        }
        public boolean selected(int x,int y,int z,boolean liquid) {
            if (!getColumn(x,z).isCarved(y)) return false;
            boolean wet=water!=null && water.get(index(x,y,z));
            return liquid ? wet : !wet || shared.get(index(x,y,z));
        }
    }

    public record LiquidPass(Holder<WorldCarver> source) implements WorldCarver {
        static final MapCodec<LiquidPass> FORMAT=WorldCarver.CODEC.fieldOf("source").xmap(LiquidPass::new,LiquidPass::source);
        public int getRange() { return source.value().getRange(); }
        public boolean isStartChunk(RandomSource random) { return source.value().isStartChunk(random); }
        public MapCodec<LiquidPass> codec() { return FORMAT; }
        public boolean carve(VerticalAnchor.Context anchors,RandomSource random,ChunkPos target,
                             ChunkPos origin,CarverOutput output) {
            if (!(output instanceof PhasedMask mask))
                throw new IllegalStateException("A legacy liquid carver requires a phased mask");
            return source.value().carve(anchors,random,target,origin,new CarverOutput() {
                public int minY() { return mask.minY(); }
                public int maxY() { return mask.maxY(); }
                public void carve(int x,int y,int z) { mask.carveLiquid(x,y,z); }
            });
        }
    }

    /** Incomplete chunks can cross a restart between carving and decoration.
     * Ask the target generator to repeat its own deterministic mask calculation. */
    private static CarvingMask recover(PlacementContext context,ChunkAccess chunk) {
        if (!(context.generator() instanceof NoiseBasedChunkGenerator noise)
                || !(context.level() instanceof WorldGenRegion region))
            throw new IllegalStateException("Carving mask requires a noise world generation region");
        var random=region.getLevel().getChunkSource().randomState();
        var biomes=noise.getBiomeSource().createResolver(random.createClimateSampler(SamplerContext.EMPTY_UNCACHED));
        try {
            var lookup=MethodHandles.privateLookupIn(NoiseBasedChunkGenerator.class,MethodHandles.lookup());
            var calculate=lookup.findVirtual(NoiseBasedChunkGenerator.class,"generateCarvingMask",
                    MethodType.methodType(CarvingMask.class,ChunkAccess.class,Blender.class,RandomState.class,
                            WorldGenRegion.class,NoiseBiomeResolver.class,LevelHeightAccessor.class,VerticalAnchor.Context.class));
            CarvingMask result=(CarvingMask)calculate.invoke(noise,chunk,Blender.of(region),random,region,biomes,
                    chunk.getHeightAccessorForGeneration(),random.verticalAnchors());
            remember(chunk,result);
            return result;
        } catch (RuntimeException | Error failure) {
            throw failure;
        } catch (Throwable failure) {
            throw new IllegalStateException("Cannot reconstruct carving mask for "+chunk.getPos(),failure);
        }
    }

    public record Carved(boolean liquid) implements PlacementModifier {
        static final MapCodec<Carved> FORMAT=Codec.BOOL.fieldOf("liquid").xmap(Carved::new,Carved::liquid);
        public MapCodec<Carved> codec() { return FORMAT; }
        public InclusiveRange<Integer> modifyXzDomain(InclusiveRange<Integer> range) {
            return new InclusiveRange<>(0,15);
        }
        public void modify(PlacementContext context,RandomSource random,BlockPos origin,Consumer<BlockPos> out) {
            var chunk=context.level().getChunk(origin);
            var stored=masks.get(chunk);
            CarvingMask actual=stored==null ? recover(context,chunk) : stored.orElse(null);
            if (actual==null) return;
            if (!(actual instanceof PhasedMask mask)) throw new IllegalStateException("Incorrect carving mask type");
            int startX=chunk.getPos().getMinBlockX(),startZ=chunk.getPos().getMinBlockZ();
            // The old iterator's bit order was Y, Z, X (X fastest).
            for (int y=mask.minY();y<=mask.maxY();y++)
                for (int z=0;z<16;z++) for (int x=0;x<16;x++)
                    if (mask.selected(x,y,z,liquid)) out.accept(new BlockPos(startX+x,y,startZ+z));
        }
    }
}
