package org.layerport.v26;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.carver.*;
import net.minecraft.world.level.levelgen.feature.*;
import net.minecraft.world.level.levelgen.feature.configurations.FeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.*;

/** Format 101.1 dispatches on registered Feature instances rather than the
 * MapCodec registry used by later 26.x versions. Keep nested holders live. */
public final class LegacyFeatures {
    private LegacyFeatures() {}

    public static void features() {
        Registry.register(BuiltInRegistries.FEATURE,Identifier.parse("layerport:patch"),new Patch());
    }
    public static void modifiers() {
        Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE,Identifier.parse("layerport:carved"),Carved.TYPE);
    }
    public static void carvers() {
        Registry.register(BuiltInRegistries.CARVER,Identifier.parse("layerport:liquid_pass"),new LiquidPass());
    }

    public record Scatter(int tries,int horizontal,int vertical,Holder<PlacedFeature> feature)
            implements FeatureConfiguration {
        static final Codec<Scatter> FORMAT=RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(0,1048576).optionalFieldOf("tries",128).forGetter(Scatter::tries),
                Codec.intRange(0,1024).optionalFieldOf("xz_spread",7).forGetter(Scatter::horizontal),
                Codec.intRange(0,4096).optionalFieldOf("y_spread",3).forGetter(Scatter::vertical),
                PlacedFeature.CODEC.fieldOf("feature").forGetter(Scatter::feature)
        ).apply(instance,Scatter::new));
        @Override public Stream<Holder<ConfiguredFeature<?,?>>> getSubFeatures() {
            return feature.value().getFeatures();
        }
    }

    public static final class Patch extends Feature<Scatter> {
        Patch() { super(Scatter.FORMAT); }
        private static int triangular(RandomSource random,int bound) {
            return random.nextInt(bound)-random.nextInt(bound);
        }
        @Override public boolean place(FeaturePlaceContext<Scatter> context) {
            var c=context.config();
            var random=context.random();
            boolean placed=false;
            for (int i=0;i<c.tries();i++) {
                BlockPos pos=context.origin().offset(triangular(random,c.horizontal()+1),
                        triangular(random,c.vertical()+1),triangular(random,c.horizontal()+1));
                // No short circuit. A successful placement still consumes the
                // rest of the trials and their feature-specific random draws.
                placed|=c.feature().value().place(context.level(),context.chunkGenerator(),random,pos);
            }
            return placed;
        }
    }

    // A native protochunk only owns an air mask. Key the second stage by the
    // real mask, never by X/Z alone (dimensions and worlds can overlap).
    private static final Map<CarvingMask,CarvingMask> liquids=Collections.synchronizedMap(new WeakHashMap<>());
    static CarvingMask phase(CarvingMask air,boolean liquid,int height,int bottom) {
        return liquid ? liquids.computeIfAbsent(air,key->new CarvingMask(height,bottom)) : air;
    }

    public static final class LiquidSource extends CarverConfiguration {
        final ConfiguredWorldCarver<?> source;
        LiquidSource(ConfiguredWorldCarver<?> source) { this(source,source.config()); }
        private LiquidSource(ConfiguredWorldCarver<?> source,CarverConfiguration c) {
            super(c.probability,c.y,c.yScale,c.lavaLevel,c.debugSettings,c.replaceable);
            this.source=source;
        }
    }

    public static final class LiquidPass extends WorldCarver<LiquidSource> {
        LiquidPass() {
            super(Codec.lazyInitialized(()->ConfiguredWorldCarver.DIRECT_CODEC)
                    .xmap(LiquidSource::new,config->config.source));
        }
        @Override public boolean isStartChunk(LiquidSource c,RandomSource random) {
            return c.source.isStartChunk(random);
        }
        @Override public boolean carve(CarvingContext context,LiquidSource c,ChunkAccess chunk,
                Function<BlockPos,Holder<Biome>> biomes,RandomSource random,Aquifer aquifer,
                ChunkPos origin,CarvingMask mask) {
            return c.source.carve(context,chunk,biomes,random,aquifer,origin,
                    phase(mask,true,chunk.getHeight(),chunk.getMinY()));
        }
    }

    public static final class Carved extends PlacementModifier {
        static final MapCodec<Carved> FORMAT=Codec.BOOL.fieldOf("liquid").xmap(Carved::new,p->p.liquid);
        static final PlacementModifierType<Carved> TYPE=()->FORMAT;
        final boolean liquid;
        Carved(boolean liquid) { this.liquid=liquid; }
        @Override public PlacementModifierType<?> type() { return TYPE; }
        @Override public Stream<BlockPos> getPositions(PlacementContext c,RandomSource random,BlockPos origin) {
            ChunkPos p=ChunkPos.containing(origin);
            return phase(c.getCarvingMask(p),liquid,c.getLevel().getHeight(),c.getMinY()).stream(p);
        }
    }
}
