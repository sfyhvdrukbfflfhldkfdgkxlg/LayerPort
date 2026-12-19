package org.layerport.v121;

import java.util.*;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.*;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.structure.*;
import net.minecraft.world.level.levelgen.structure.pools.*;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;

/** 1.12 scattered templates as chunk-safe, reloadable vanilla jigsaw pieces. */
final class LegacyStructure extends Structure {
    static final MapCodec<LegacyStructure> CODEC=Structure.simpleCodec(LegacyStructure::new);
    static final StructureType<LegacyStructure> TYPE=()->CODEC;
    private static volatile StructureSelector selector;

    static void bind() throws Exception {
        selector=new StructureSelector();
    }

    private LegacyStructure(StructureSettings settings) { super(settings); }
    @Override public StructureType<?> type() { return TYPE; }

    @Override protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        if (context.chunkGenerator() instanceof FlatLevelSource) return Optional.empty();
        // Preserve the actual shift precedence in Forge 1.12's world-seed mixer.
        Random roll=new Random(context.seed());
        long a=roll.nextLong()>>3, b=roll.nextLong()>>3;
        long seed=((context.chunkPos().getMinBlockX()>>4)*a+(context.chunkPos().getMinBlockZ()>>4)*b)^context.seed();
        roll.setSeed(seed);
        int x=context.chunkPos().getMinBlockX()+roll.nextInt(16);
        int z=context.chunkPos().getMinBlockZ()+roll.nextInt(16);
        boolean theEnd=biomes().unwrapKey().map(BiomeTags.IS_END::equals).orElseThrow();
        Session session=new Session(context,seed);
        selector.select(session,roll,x,z,theEnd);
        if (session.pieces.isEmpty()) return Optional.empty();
        return Optional.of(new GenerationStub(session.anchor, builder->session.pieces.forEach(builder::addPiece)));
    }

    static final class Session {
        final GenerationContext context;
        final List<PoolElementStructurePiece> pieces=new ArrayList<>();
        private final long seed;
        private BlockPos anchor;
        private int ground=Integer.MIN_VALUE;

        Session(GenerationContext context,long seed) {
            this.context=context;
            this.seed=seed;
        }
        private int height(int x,int z) {
            return context.chunkGenerator().getFirstOccupiedHeight(x,z,Heightmap.Types.WORLD_SURFACE_WG,
                    context.heightAccessor(),context.randomState());
        }

        // Match the old dictionary's coarse groups against current vanilla and
        // common tags. The legacy biome provider sampled the surface, even
        // for its underground features.
        private boolean matches(Holder<Biome> biome,Set<?> groups) {
            if (groups==null) return true;
            String name=WorldAccess.name(biome);
            for (var key:biome.tags().toList()) {
                String path=key.location().getPath();
                String group=switch(path) {
                    case "is_end" -> "END";
                    case "is_forest","is_taiga","is_tree/coniferous","is_tree/deciduous" -> "FOREST";
                    case "is_jungle" -> "JUNGLE";
                    case "is_badlands" -> "MESA";
                    case "is_mountain","is_hill","is_mountain/peak","is_mountain/slope" -> "MOUNTAIN";
                    case "is_ocean","is_deep_ocean" -> "OCEAN";
                    case "is_plains" -> "PLAINS";
                    case "is_desert","is_beach","is_sandy" -> "SANDY";
                    case "is_savanna" -> "SAVANNA";
                    case "is_snowy","is_icy" -> "SNOWY";
                    case "is_spooky" -> "SPOOKY";
                    case "is_swamp" -> "SWAMP";
                    case "is_wasteland" -> "WASTELAND";
                    default -> null;
                };
                if (group!=null && groups.contains(group)) return true;
            }
            return (groups.contains("PLAINS") && name.endsWith("plains"))
                    || (groups.contains("SPOOKY") && name.equals("dark_forest"))
                    || (groups.contains("SWAMP") && name.endsWith("swamp"))
                    || (groups.contains("SAVANNA") && name.contains("savanna"))
                    || (groups.contains("SNOWY") && name.startsWith("snowy_"))
                    || (groups.contains("SANDY") && name.equals("desert"));
        }

        public void attempt(String mode,String name,Random roll,int x,int z,Set<?> groups,boolean chosen) {
            if (!chosen) return;
            if (ground==Integer.MIN_VALUE) ground=height(x,z);
            if (ground<=0) return;
            var holder=WorldAccess.biome(context,x,ground,z);
            if (!context.validBiome().test(holder) || !matches(holder,groups)) return;
            // Do not share random state across generation workers. The old
            // generator used Math.random() and new Random() for these two
            // decisions, which can disagree across /locate and generation.
            Random local=new Random(seed^name.hashCode());
            int y=switch(mode) {
                case "generateStructure" -> ground+1;
                case "generateDownsetStructure" -> ground;
                case "generateBuryStructure" -> ground-2;
                case "generateUndergroundStructure" -> 25+(int)(local.nextDouble()*(ground-44));
                default -> throw new IllegalStateException(mode);
            };
            var manager=context.structureTemplateManager();
            var element=StructurePoolElement.single("additionalstructures:"+name)
                    .apply(StructureTemplatePool.Projection.RIGID);
            var size=element.getSize(manager,Rotation.NONE);
            if (size.equals(Vec3i.ZERO) && (name.equals("dead_tree1") || name.equals("underground_spider_nest1")))
                return; // Both original templates have zero volume and no entities.
            if (size.getX()<=0 || size.getY()<=0 || size.getZ()<=0)
                throw new IllegalStateException("Missing structure template "+name);
            if (y<WorldAccess.min(context) || y+size.getY()>WorldAccess.end(context)) return;
            int limit=name.endsWith("_") ? 8 : name.startsWith("underground_") || name.startsWith("flying_") ? 200 : 3;
            if (Math.abs(ground-y)>=limit || Math.abs(height(x+size.getX(),z)-y)>=limit
                    || Math.abs(height(x+size.getX(),z+size.getZ())-y)>=limit || Math.abs(height(x,z+size.getZ())-y)>=limit) return;
            roll.nextInt(3); // consumed by the original before PlacementSettings.getRotation
            Rotation rotation=local.nextBoolean()?Rotation.CLOCKWISE_180:Rotation.NONE;
            BlockPos pos=new BlockPos(x,y,z);
            BoundingBox box=element.getBoundingBox(manager,pos,rotation);
            pieces.add(new PoolElementStructurePiece(manager,element,pos,0,rotation,box,LiquidSettings.IGNORE_WATERLOGGING));
            if (anchor==null) anchor=new BlockPos(x,ground,z);
        }
    }
}
