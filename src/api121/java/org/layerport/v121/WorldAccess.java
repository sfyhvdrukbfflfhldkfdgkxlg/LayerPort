package org.layerport.v121;

import java.io.IOException;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationContext;
import net.minecraft.world.level.levelgen.structure.Structure.GenerationStub;
import net.minecraft.world.level.levelgen.structure.pools.*;
import net.minecraft.world.level.levelgen.structure.pools.alias.PoolAliasLookup;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.resources.ResourceLocation;

/** 1.21.1 fields and codecs used by the shared structure algorithms. */
final class WorldAccess {
    static Holder<Biome> biome(GenerationContext context,int x,int y,int z) {
        return context.biomeSource().getNoiseBiome(x>>2,y>>2,z>>2,context.randomState().sampler());
    }
    static String name(Holder<Biome> biome) { return biome.unwrapKey().orElseThrow().location().getPath(); }
    static int min(GenerationContext context) { return context.heightAccessor().getMinBuildHeight(); }
    static int end(GenerationContext context) { return context.heightAccessor().getMaxBuildHeight(); }
    static boolean containsFluid(net.minecraft.world.level.NoiseColumn column,int y) {
        return !column.getBlock(y).getFluidState().isEmpty();
    }

    static Optional<GenerationStub> pieces(GenerationContext context,Holder<StructureTemplatePool> pool,
            int depth,BlockPos start,Optional<Heightmap.Types> projection) {
        return JigsawPlacement.addPieces(context,pool,Optional.empty(),depth,start,false,projection,
                80,PoolAliasLookup.EMPTY,DimensionPadding.ZERO,LiquidSettings.IGNORE_WATERLOGGING);
    }

    static ListTag compounds(CompoundTag t,String key) { return t.getList(key,Tag.TAG_COMPOUND); }
    static CompoundTag compound(ListTag t,int i) { return t.getCompound(i); }
    static CompoundTag compound(CompoundTag t,String key) { return t.getCompound(key); }
    static String text(CompoundTag t,String key) { return t.getString(key); }
    static int number(CompoundTag t,String key) { return t.getInt(key); }
    static byte byteValue(CompoundTag t,String key) { return t.getByte(key); }
    static double real(CompoundTag t,String key) { return t.getDouble(key); }

    static CompoundTag fix(CompoundTag t,int version) {
        return DataFixTypes.STRUCTURE.updateToCurrentVersion(DataFixers.getDataFixer(),t,version);
    }

    static CompoundTag finish(CompoundTag t) throws IOException {
        for (Tag entry:compounds(t,"palette")) {
            String id=text((CompoundTag)entry,"Name");
            if (id.isEmpty() || !BuiltInRegistries.BLOCK.containsKey(ResourceLocation.parse(id)))
                throw new IOException("Unknown block "+entry);
        }
        t.putInt("DataVersion",SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        StructureTemplate test=new StructureTemplate();
        test.load(BuiltInRegistries.BLOCK.asLookup(),t);
        return t;
    }
}
