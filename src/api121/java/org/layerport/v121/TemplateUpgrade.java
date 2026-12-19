package org.layerport.v121;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.nio.charset.StandardCharsets;
import net.minecraft.nbt.*;
import static org.layerport.v121.WorldAccess.*;
import net.minecraft.world.item.DyeColor;

/** Pre-flattening templates have block variants stored in block entities.
 * The chunk-level data fix for these variants does not run on a structure
 * palette. Split shared states by the affected block's own source tag. */
public final class TemplateUpgrade {
    private static final String OLD_GRAVITY="forge:entity_gravity";
    private static final String GRAVITY="minecraft:generic.gravity";
    private static final byte[] NEEDLE=OLD_GRAVITY.getBytes(StandardCharsets.US_ASCII);

    // Narrow the expensive NBT parsing to actual candidate templates. Every
    // match still requires a typed entity attribute below, never a text edit.
    private static boolean candidate(byte[] input,byte[] buffer) throws IOException {
        try (InputStream stream=new GZIPInputStream(new ByteArrayInputStream(input))) {
            int total=0, matched=0, n;
            while ((n=stream.read(buffer))>0) {
                if ((total+=n)>(64<<20)) throw new IOException("Template exceeds decompression budget");
                for (int i=0;i<n;i++) {
                    if (buffer[i]==NEEDLE[matched]) {
                        if (++matched==NEEDLE.length) return true;
                    } else matched=buffer[i]==NEEDLE[0]?1:0;
                }
            }
            return false;
        }
    }

    private static int entityAttributes(CompoundTag entity) throws IOException {
        ListTag list=compounds(entity,"Attributes");
        CompoundTag changed=null;
        boolean current=false;
        for (int i=0;i<list.size();i++) {
            CompoundTag entry=compound(list,i);
            String name=text(entry,"Name");
            if (name.equals(GRAVITY)) current=true;
            if (!name.equals(OLD_GRAVITY)) continue;
            if (changed!=null || !(entry.get("Base") instanceof NumericTag))
                throw new IOException("Ambiguous Forge gravity in "+text(entity,"id"));
            double base=real(entry,"Base");
            if (!Double.isFinite(base) || base< -1.0 || base>1.0)
                throw new IOException("Gravity outside intermediate schema range: "+base);
            changed=entry;
        }
        int count=0;
        if (changed!=null) {
            if (current) throw new IOException("Conflicting game and Forge gravity attributes");
            changed.putString("Name",GRAVITY);
            count++;
        }
        for (Tag child:compounds(entity,"Passengers")) count+=entityAttributes((CompoundTag)child);
        return count;
    }

    private static int storedEntities(CompoundTag tile) throws IOException {
        int count=0;
        switch (text(tile,"id")) {
            case "minecraft:beehive" -> {
                for (Tag bee:compounds(tile,"Bees"))
                    count+=entityAttributes(compound(((CompoundTag)bee),"EntityData"));
            }
            case "minecraft:mob_spawner" -> {
                // Before 1.18, SpawnData was the entity itself and potentials
                // stored Entity. Newer layouts wrap both in spawn data records.
                CompoundTag data=compound(tile,"SpawnData");
                count+=entityAttributes(data.get("entity") instanceof CompoundTag?compound(data,"entity"):data);
                for (Tag tag:compounds(tile,"SpawnPotentials")) {
                    CompoundTag potential=(CompoundTag)tag;
                    count+=entityAttributes(potential.get("Entity") instanceof CompoundTag
                            ?compound(potential,"Entity"):compound(compound(potential,"data"),"entity"));
                }
            }
        }
        return count;
    }

    /** Preserve old entity data and the DataVersion. Vanilla subsequently runs
     * the entire original structure through the appropriate DFU schema. */
    public static int attributes(Map<String,byte[]> files) throws IOException {
        int count=0;
        byte[] buffer=new byte[16384];
        for (var entry:files.entrySet()) {
            String path=entry.getKey();
            if (!path.contains("/structure/") || !path.endsWith(".nbt")) continue;
            try {
                if (!candidate(entry.getValue(),buffer)) continue;
                CompoundTag source=NbtIo.readCompressed(new ByteArrayInputStream(entry.getValue()),NbtAccounter.create(128L<<20));
                int changed=0;
                for (Tag tag:compounds(source,"entities"))
                    changed+=entityAttributes(compound(((CompoundTag)tag),"nbt"));
                for (Tag tag:compounds(source,"blocks")) {
                    CompoundTag block=(CompoundTag)tag;
                    if (block.get("nbt") instanceof CompoundTag) changed+=storedEntities(compound(block,"nbt"));
                }
                if (changed>0) {
                    ByteArrayOutputStream bytes=new ByteArrayOutputStream();
                    NbtIo.writeCompressed(source,bytes);
                    entry.setValue(bytes.toByteArray());
                    count+=changed;
                }
            } catch (IOException|RuntimeException ex) {
                throw new IOException("Cannot migrate entity attributes in "+path,ex);
            }
        }
        return count;
    }
    private static final String[] HEADS={"skeleton_skull","wither_skeleton_skull","zombie_head",
            "player_head","creeper_head","dragon_head"};

    private static CompoundTag variant(CompoundTag old, CompoundTag tag, CompoundTag block, CompoundTag fixed) {
        String name=text(old,"Name");
        CompoundTag props=compound(old,"Properties").copy();
        switch (name) {
            case "minecraft:skull" -> {
                int type=byteValue(tag,"SkullType");
                String head=HEADS[type];
                String face=text(props,"facing");
                props=new CompoundTag();
                if (face.equals("up")) props.putString("rotation",Integer.toString(byteValue(tag,"Rot")&15));
                else {
                    head=head.replace("_skull","_wall_skull").replace("_head","_wall_head");
                    props.putString("facing",face);
                }
                name="minecraft:"+head;
                compound(block,"nbt").remove("Rot");
                compound(block,"nbt").remove("SkullType");
            }
            case "minecraft:bed" -> name="minecraft:"+DyeColor.byId(number(tag,"color")).getName()+"_bed";
            case "minecraft:standing_banner" -> name="minecraft:"+DyeColor.byId(15-number(tag,"Base")).getName()+"_banner";
            case "minecraft:flower_pot" -> {
                name=switch(text(tag,"Item")+":"+number(tag,"Data")) {
                    case "minecraft:air:0" -> "minecraft:flower_pot";
                    case "minecraft:deadbush:0" -> "minecraft:potted_dead_bush";
                    case "minecraft:red_flower:8" -> "minecraft:potted_oxeye_daisy";
                    default -> throw new IllegalStateException("Unmapped flower pot "+tag);
                };
                props=new CompoundTag();
                block.remove("nbt");
            }
            default -> { return fixed; }
        }
        CompoundTag result=new CompoundTag();
        result.putString("Name",name);
        if (!props.isEmpty()) result.put("Properties",props);
        return result;
    }

    private static byte[] update(byte[] input) throws IOException {
        // The largest authenticated template uses 5.2 MiB on the wire, but
        // its per-position NBT objects count for much more on the heap.
        CompoundTag source=NbtIo.readCompressed(new ByteArrayInputStream(input),NbtAccounter.create(128L<<20));
        int version=number(source,"DataVersion");
        // MCEdit wrote its own schema version 1 on this pre-flattening
        // template. The game's DFU has no STRUCTURE type at data version 1.
        // Use the owning release's schema only for this known editor format.
        if (version==1 && "MCEdit-Unified v1.5.6.0".equals(text(source,"author"))
                && compounds(source,"blocks").size()==150528) {
            version=1343;
            System.out.println("[LayerPort] MCEdit template: using owning 1.12.2 palette schema");
        }
        if (version<=0 || version>1343 || source.contains("palettes"))
            throw new IOException("Unexpected legacy structure format "+version);
        // STRUCTURE only fixes palette, entities and block entity tags.
        // Preserve the original geometry once, and pass only tile positions
        // through the expensive recursive type rewrite.
        ListTag blocks=compounds(source,"blocks");
        source.remove("blocks");
        CompoundTag intermediate=source.copy();
        ListTag tiles=new ListTag();
        for (Tag entry:blocks) if (((CompoundTag)entry).contains("nbt")) tiles.add(entry.copy());
        intermediate.put("blocks",tiles);
        // The 1.13 flower pot block-entity type was removed. Its content must
        // be captured before RemoveNoteBlockFlowerPotFix validates the schema.
        for (Tag entry:compounds(intermediate,"blocks")) {
            CompoundTag block=(CompoundTag)entry;
            if ("minecraft:flower_pot".equals(text(compound(block,"nbt"),"id"))) block.remove("nbt");
        }
        CompoundTag converted=WorldAccess.fix(intermediate,version);
        ListTag fixedTiles=compounds(converted,"blocks");
        ListTag old=compounds(source,"palette");
        ListTag current=compounds(converted,"palette");
        if (fixedTiles.size()!=tiles.size() || current.size()!=old.size() || compounds(converted,"entities").size()
                !=compounds(source,"entities").size()) throw new IOException("Template content count changed");
        if (blocks.isEmpty() && compounds(source,"entities").isEmpty())
            System.out.println("[LayerPort] Empty template in original release, retained without a placement");
        ListTag palette=new ListTag();
        Map<CompoundTag,Integer> slots=new HashMap<>();
        int index=0;
        for (int i=0;i<blocks.size();i++) {
            CompoundTag b=compound(blocks,i);
            CompoundTag original=compound(b,"nbt");
            if (b.contains("nbt")) {
                CompoundTag tile=compound(fixedTiles,index++);
                if (!tile.get("pos").equals(b.get("pos"))) throw new IOException("Template positions changed");
                if (tile.contains("nbt")) b.put("nbt",tile.get("nbt"));
                else b.remove("nbt");
            }
            CompoundTag state=variant(compound(old,number(b,"state")),original,
                    b,compound(current,number(b,"state")));
            int slot=slots.computeIfAbsent(state, s->{palette.add(s);return palette.size()-1;});
            b.putInt("state",slot);
            CompoundTag tile=compound(b,"nbt");
            if ("minecraft:chests/village_blacksmith".equals(text(tile,"LootTable")))
                tile.putString("LootTable","minecraft:chests/village/village_weaponsmith");
            if (text(state,"Name").equals("minecraft:trapped_chest") && b.contains("nbt"))
                tile.putString("id","minecraft:trapped_chest");
        }
        converted.put("palette",palette);
        converted.put("blocks",blocks);
        converted=WorldAccess.finish(converted);
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        NbtIo.writeCompressed(converted,bytes);
        return bytes.toByteArray();
    }

    public static void upgrade(Map<String,byte[]> files) throws IOException {
        int count=0;
        for (var entry:files.entrySet()) {
            String name=entry.getKey();
            if (!name.endsWith(".nbt") || !name.contains("/structure/")) continue;
            try {
                entry.setValue(update(entry.getValue()));
                count++;
            } catch (IOException|RuntimeException ex) {
                throw new IOException("Cannot migrate template "+name,ex);
            }
        }
        System.out.println("[LayerPort] Migrated and decoded "+count+" pre-flattening templates");
    }
}
