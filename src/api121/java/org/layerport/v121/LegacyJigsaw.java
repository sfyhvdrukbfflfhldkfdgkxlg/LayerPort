package org.layerport.v121;

import java.util.*;
import com.mojang.serialization.*;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.*;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.*;

/** Execute the original generation predicates using the new world's biome tags
 * and height maps. Assembly, piece serialization, collision checks and block
 * placement all belong to the target game's jigsaw implementation. */
final class LegacyJigsaw extends Structure {
    static final MapCodec<LegacyJigsaw> CODEC=RecordCodecBuilder.mapCodec(instance->instance.group(
            Structure.settingsCodec(instance),
            StructureTemplatePool.CODEC.fieldOf("start_pool").forGetter(o->o.pool),
            Codec.intRange(1,100).fieldOf("depth").forGetter(o->o.depth),
            Codec.BOOL.fieldOf("surface").forGetter(o->o.surface),
            Codec.intRange(-64,320).fieldOf("base_y").forGetter(o->o.y),
            Codec.intRange(-256,256).fieldOf("offset_y").forGetter(o->o.offset),
            Codec.intRange(0,1000000).fieldOf("exclusion").forGetter(o->o.exclusion),
            Codec.intRange(-1,1).fieldOf("fluid").forGetter(o->o.fluid),
            Codec.intRange(0,320).fieldOf("max_height").forGetter(o->o.height),
            Codec.STRING.fieldOf("groups").forGetter(o->String.join(",",o.groups)),
            Codec.STRING.fieldOf("predicate").forGetter(o->o.table)
    ).apply(instance,LegacyJigsaw::new));
    static final StructureType<LegacyJigsaw> TYPE=()->CODEC;
    private final Holder<StructureTemplatePool> pool;
    private final int depth,y,offset,exclusion,fluid,height;
    private final boolean surface;
    private final String[] groups;
    private final String table;

    private LegacyJigsaw(StructureSettings settings,Holder<StructureTemplatePool> pool,int depth,boolean surface,
                         int y,int offset,int exclusion,int fluid,int height,String input,String table) {
        super(settings);
        this.pool=pool;
        this.depth=depth;
        this.surface=surface;
        this.y=y;
        this.offset=offset;
        this.exclusion=exclusion;
        this.fluid=fluid;
        this.height=height;
        this.groups=input.split(",");
        if (groups.length>6 || table.length()!=(1<<groups.length) || !table.matches("[01]+"))
            throw new IllegalArgumentException("Invalid biome predicate");
        this.table=table;
    }

    private boolean matches(Holder<Biome> biome) {
        Set<String> tags=new HashSet<>();
        biome.tags().forEach(key->tags.add(key.location().getPath()));
        String path=WorldAccess.name(biome);
        int flags=0;
        for (int i=0;i<groups.length;i++) {
            boolean hit=switch(groups[i]) {
                case "OVERWORLD" -> biome.is(BiomeTags.IS_OVERWORLD);
                case "END" -> biome.is(BiomeTags.IS_END);
                case "MOUNTAIN" -> tags.contains("is_mountain");
                case "COLD" -> tags.contains("is_cold") || biome.value().getBaseTemperature()<0.3f;
                case "HILLS" -> tags.contains("is_hill") || path.endsWith("_hills");
                case "PLAINS" -> tags.contains("is_plains") || path.endsWith("plains");
                case "HOT" -> tags.contains("is_hot") || biome.value().getBaseTemperature()>1f;
                case "FOREST" -> tags.contains("is_forest") || tags.contains("is_taiga");
                case "CONIFEROUS" -> tags.contains("is_coniferous_tree") || tags.contains("is_tree/coniferous")
                        || tags.contains("is_taiga");
                case "BEACH" -> tags.contains("is_beach");
                case "DRY" -> tags.contains("is_dry") || !biome.value().hasPrecipitation();
                case "SWAMP" -> tags.contains("is_swamp") || path.endsWith("swamp");
                case "SANDY" -> tags.contains("is_sandy") || tags.contains("is_desert")
                        || tags.contains("is_beach") || path.endsWith("desert");
                case "OCEAN" -> tags.contains("is_ocean");
                case "MESA" -> tags.contains("is_badlands");
                case "JUNGLE" -> tags.contains("is_jungle");
                default -> throw new IllegalStateException("Unknown biome category "+groups[i]);
            };
            if (hit) flags|=1<<i;
        }
        return table.charAt(flags)=='1';
    }

    @Override public StructureType<?> type() { return TYPE; }

    @Override protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        int x=context.chunkPos().getMinBlockX()+7,z=context.chunkPos().getMinBlockZ()+7;
        if (Math.abs(x)<=exclusion || Math.abs(z)<=exclusion) return Optional.empty();
        var terrain=context.chunkGenerator();
        int top=terrain.getFirstOccupiedHeight(x,z,Heightmap.Types.WORLD_SURFACE_WG,context.heightAccessor(),context.randomState());
        if (height>0 && top>=height) return Optional.empty();
        Holder<Biome> biome=WorldAccess.biome(context,x,top,z);
        if (!matches(biome)) return Optional.empty();
        if (fluid!=0) {
            var column=terrain.getBaseColumn(x,z,context.heightAccessor(),context.randomState());
            if (WorldAccess.containsFluid(column,top)!=(fluid>0)) return Optional.empty();
        }
        Optional<Heightmap.Types> projection=surface?Optional.of(Heightmap.Types.WORLD_SURFACE_WG):Optional.empty();
        var start=WorldAccess.pieces(context,pool,depth,new BlockPos(x,y,z),projection);
        if (offset==0) return start;
        return start.map(stub->new GenerationStub(stub.position().above(offset),builder->{
            var pieces=stub.getPiecesBuilder();
            pieces.offsetPiecesVertically(offset);
            pieces.build().pieces().forEach(builder::addPiece);
        }));
    }
}
