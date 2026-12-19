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
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

/** 26.4 backend for the same selectors and template normalization as 1.21.1. */
public final class WorldAccess {
    private static final int PALETTE_SCHEMA=3955; // Last schema used by our variant pass.

    public static void install(boolean scattered,boolean jigsaw) throws Exception {
        if (scattered) {
            LegacyStructure.bind();
            Registry.register(BuiltInRegistries.STRUCTURE_TYPE,Identifier.parse("layerport:legacy_templates"),LegacyStructure.TYPE);
        }
        if (jigsaw)
            Registry.register(BuiltInRegistries.STRUCTURE_TYPE,Identifier.parse("layerport:historical_jigsaw"),LegacyJigsaw.TYPE);
    }

    static Holder<Biome> biome(GenerationContext context,int x,int y,int z) {
        return context.noiseBiomeResolver().getNoiseBiome(x>>2,y>>2,z>>2);
    }
    static String name(Holder<Biome> biome) { return biome.unwrapKey().orElseThrow().identifier().getPath(); }
    static int min(GenerationContext context) { return context.heightAccessor().getMinY(); }
    static int end(GenerationContext context) { return context.heightAccessor().getMaxY()+1; }
    static boolean containsFluid(net.minecraft.world.level.levelgen.NoiseColumn column,int y) {
        // 26.4 defers material selection. NoiseColumn.SOLID is a null sentinel,
        // distinct from air and all aquifer states. Use the actual target predicates.
        return !column.isSolid(y) && !column.isEmpty(y) && !column.getBlock(y).getFluidState().isEmpty();
    }

    static Optional<GenerationStub> pieces(GenerationContext context,Holder<StructureTemplatePool> pool,
            int depth,BlockPos start,Optional<Heightmap.Types> projection) {
        return JigsawPlacement.addPieces(context,pool,Optional.empty(),depth,start,false,projection,
                new JigsawStructure.MaxDistance(80),PoolAliasLookup.EMPTY,DimensionPadding.ZERO,LiquidSettings.IGNORE_WATERLOGGING);
    }

    static ListTag compounds(CompoundTag t,String key) { return t.getListOrEmpty(key); }
    static CompoundTag compound(ListTag t,int i) { return t.getCompoundOrEmpty(i); }
    static CompoundTag compound(CompoundTag t,String key) { return t.getCompoundOrEmpty(key); }
    static String text(CompoundTag t,String key) { return t.getStringOr(key,""); }
    static int number(CompoundTag t,String key) { return t.getIntOr(key,0); }
    static byte byteValue(CompoundTag t,String key) { return t.getByteOr(key,(byte)0); }
    static double real(CompoundTag t,String key) { return t.getDoubleOr(key,0d); }

    static CompoundTag fix(CompoundTag t,int version) {
        return DataFixTypes.STRUCTURE.update(DataFixers.getDataFixer(),t,version,PALETTE_SCHEMA);
    }

    static CompoundTag finish(CompoundTag t) throws IOException {
        // Only the tile payloads participate in DFU. Keep the 150528-position
        // geometry of the largest original outside the second recursive rewrite.
        ListTag blocks=compounds(t,"blocks");
        ListTag tiles=new ListTag();
        for (Tag entry:blocks) if (((CompoundTag)entry).contains("nbt")) tiles.add(entry.copy());
        int entities=compounds(t,"entities").size(), states=compounds(t,"palette").size();
        t.putInt("DataVersion",PALETTE_SCHEMA);
        t.put("blocks",tiles);
        CompoundTag current=DataFixTypes.STRUCTURE.updateToCurrentVersion(DataFixers.getDataFixer(),t,PALETTE_SCHEMA);
        ListTag fixed=compounds(current,"blocks"),palette=compounds(current,"palette");
        if (fixed.size()!=tiles.size() || palette.size()!=states || compounds(current,"entities").size()!=entities)
            throw new IOException("Content count changed while migrating to 26.4");
        int index=0;
        for (Tag entry:blocks) {
            CompoundTag block=(CompoundTag)entry;
            if (!block.contains("nbt")) continue;
            CompoundTag tile=compound(fixed,index++);
            if (!tile.get("pos").equals(block.get("pos")))
                throw new IOException("Invalid tile migration at "+block.get("pos"));
            if (tile.get("nbt") instanceof CompoundTag next) block.put("nbt",next);
            else {
                // 26.4 no longer stores a bed block entity. Only accept that
                // removal once the variant has been transferred to the palette.
                String old=text(compound(block,"nbt"),"id");
                String state=text(compound(palette,number(block,"state")),"id");
                if (!old.equals("minecraft:bed") || !state.matches("minecraft:[a-z_]+_bed"))
                    throw new IOException("Lost "+old+" for "+state+" at "+block.get("pos"));
                block.remove("nbt");
            }
        }
        current.put("blocks",blocks);
        for (Tag entry:palette) {
            String id=text((CompoundTag)entry,"id");
            if (id.isEmpty() || !BuiltInRegistries.BLOCK.containsKey(Identifier.parse(id)))
                throw new IOException("Unknown block "+entry);
        }
        current.putInt("DataVersion",SharedConstants.getCurrentVersion().dataVersion().version());
        StructureTemplate.load(BuiltInRegistries.BLOCK,current);
        return current;
    }
}
