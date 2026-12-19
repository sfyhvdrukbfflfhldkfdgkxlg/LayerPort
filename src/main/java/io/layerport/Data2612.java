package io.layerport;

import com.google.gson.*;
import java.util.*;
import java.io.*;
import java.lang.reflect.Method;
import java.util.regex.*;
import static io.layerport.Data26.*;

/** Format 101.1 retains namespaced configured features, Name/Properties and
 * the ordinary spawner tables. Its environment attributes arrived earlier. */
final class Data2612 {
    private static final Pattern EQUIPMENT=Pattern.compile(
            "^(\\s*data modify entity \\S+ \\S+ (?:merge|set|append|prepend) from entity \\S+ )"+
            "(HandItems|ArmorItems)\\[([0-3])\\]((?:\\.[\\w.:]+)*\\s*)$");
    private static final Pattern SUMMON=Pattern.compile(
            "^(\\s*(?:execute as @s run )?summon ([a-z0-9_./:-]+)(?: [~^0-9.+-]+){3} )(\\{.*\\})(\\s*)$");

    static String function(String source,Method summon) throws Exception {
        String[] lines=source.split("\n",-1);
        for (int i=0;i<lines.length;i++) {
            String line=lines[i];
            if (line.trim().startsWith("#") || (!line.contains("HandItems") && !line.contains("ArmorItems"))) continue;
            Matcher slot=EQUIPMENT.matcher(line),spawn=SUMMON.matcher(line);
            if (slot.matches()) {
                String[] names=slot.group(2).equals("HandItems") ?
                        new String[]{"mainhand","offhand"} : new String[]{"feet","legs","chest","head"};
                int index=Integer.parseInt(slot.group(3));
                if (index>=names.length) throw new IOException("Invalid equipment index on line "+(i+1));
                lines[i]=slot.group(1)+"equipment."+names[index]+slot.group(4);
            } else if (spawn.matches()) {
                String nbt=(String)summon.invoke(null,spawn.group(2),spawn.group(3),Data121.version("1.21.1"));
                lines[i]=spawn.group(1)+nbt+spawn.group(4);
            } else throw new IOException("Unknown equipment syntax on line "+(i+1));
        }
        return String.join("\n",lines);
    }

    // The 4.4.4 archive ships a real root in its own namespace. Two invisible
    // triggers reference a nonexistent vanilla root. Keep their original IDs
    // (also used in /advancement revoke), conditions and rewards intact.
    static void advancementRoots(Mod mod,Map<String,byte[]> files) throws IOException {
        if (!"1db28e89e0cb76aebe9e40955d1866e8ac1779575d15c2a1e250ac804a762d05".equals(mod.sha256)) return;
        if (!files.containsKey("data/nova_structures/advancement/root.json") ||
                files.containsKey("data/minecraft/advancement/root.json")) throw new IOException("Unexpected root set");
        for (String name:Arrays.asList("give_quest_trader_trade","wander_add_map")) {
            String key="data/minecraft/advancement/"+name+".json";
            JsonObject record=JsonParser.parseString(IO.utf8(files.get(key))).getAsJsonObject();
            if (!"minecraft:root".equals(record.get("parent").getAsString()) || record.has("display"))
                throw new IOException("Unexpected hidden advancement "+name);
            record.addProperty("parent","nova_structures:root");
            files.put(key,encode(record));
        }
        String notice="Dungeons and Taverns 4.4.4: two hidden advancements linked to nova_structures:root. "+
                "Source omits nova_structures:choose_wander, wandering trader reward unavailable unless provided separately.";
        mod.notes.add(notice);
        Main.log("NOTICE %s",notice);
    }

    private static void blockNames(JsonElement e) throws IOException {
        if (e.isJsonArray()) {
            for (JsonElement element:e.getAsJsonArray()) blockNames(element);
        } else if (e.isJsonObject()) {
            JsonObject o=e.getAsJsonObject();
            if (o.has("Name") && o.get("Name").isJsonPrimitive()) {
                if (o.has("id")) throw new IOException("两个方块 ID "+o);
                o.addProperty("Name",Data26.block(o.get("Name").getAsString()));
            }
            if (Data26.id(o,"predicate_type").matches("(random_)?block_match") && o.has("block"))
                o.addProperty("block",Data26.block(o.get("block").getAsString()));
            for (Map.Entry<String,JsonElement> row:o.entrySet()) blockNames(row.getValue());
        }
    }

    private static JsonObject tag(String name) {
        return obj("type","minecraft:matching_block_tag","tag","minecraft:"+name);
    }

    private static void patchReference(JsonObject value,Features26 features) throws IOException {
        String id=id(value,"feature");
        String block;
        switch (id) {
            case "patch_grass":block="short_grass";break;
            case "patch_pumpkin":block="pumpkin";break;
            case "patch_red_mushroom":block="red_mushroom";break;
            case "patch_brown_mushroom":block="brown_mushroom";break;
            default:return;
        }
        JsonObject test=obj("type","minecraft:matching_blocks","blocks","minecraft:air");
        if (block.equals("pumpkin")) test=obj("type","minecraft:all_of","predicates",list(test,
                obj("type","minecraft:matching_blocks","blocks","minecraft:grass_block","offset",list(0,-1,0))));
        JsonObject provider=obj("type","minecraft:simple_state_provider","state",obj("Name","minecraft:"+block));
        JsonObject simple=obj("type","minecraft:simple_block","config",obj("to_place",provider));
        JsonObject placed=obj("feature",simple,"placement",list(obj("type","minecraft:block_predicate_filter","predicate",test)));
        JsonObject config=obj("tries",block.equals("short_grass")?32:96,"xz_spread",7,"y_spread",3,"feature",placed);
        features.generated.put("data/layerport/worldgen/configured_feature/legacy/"+id+".json",
                encode(obj("type","layerport:patch","config",config)));
        value.addProperty("feature","layerport:legacy/"+id);
        features.codecs=true;
    }

    static void feature(JsonElement element,Features26 features) throws IOException {
        if (element.isJsonArray()) {
            for (JsonElement entry:element.getAsJsonArray()) feature(entry,features);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject o=element.getAsJsonObject();
        String type=id(o,"type");
        if (type.equals("no_op")) return;
        for (Map.Entry<String,JsonElement> row:o.entrySet()) feature(row.getValue(),features);
        if (o.has("feature")) patchReference(o,features);
        JsonObject cfg=o.has("config") && o.get("config").isJsonObject()?o.getAsJsonObject("config"):null;
        if (type.equals("carving_mask")) {
            String step=id(cfg==null?o:cfg,"step");
            if (!step.equals("air") && !step.equals("liquid")) throw new IOException("Unknown carving stage "+o);
            o.remove("config");o.remove("step");
            o.addProperty("type","layerport:carved");
            o.addProperty("liquid",step.equals("liquid"));
            features.codecs=true;
        }
        if (cfg==null) return;
        switch (type) {
            case "random_patch": case "flower":
                o.addProperty("type","layerport:patch");features.codecs=true;break;
            case "tree":
                JsonElement soil=cfg.remove("dirt_provider");
                if (soil==null || cfg.has("below_trunk_provider")) throw new IOException("Missing or duplicate tree soil");
                boolean force=cfg.has("force_dirt") && cfg.remove("force_dirt").getAsBoolean();
                if (!force) {
                    JsonObject canReplace=obj("type","minecraft:not","predicate",tag("cannot_replace_below_tree_trunk"));
                    soil=obj("type","minecraft:rule_based_state_provider","rules",list(obj("if_true",canReplace,"then",soil)));
                }
                cfg.add("below_trunk_provider",soil);
                break;
            case "disk":
                JsonObject provider=cfg.getAsJsonObject("state_provider");
                if (!provider.has("type") && provider.has("rules")) {
                    if (provider.getAsJsonArray("rules").size()==0 && provider.has("fallback"))
                        cfg.add("state_provider",provider.get("fallback"));
                    else provider.addProperty("type","minecraft:rule_based_state_provider");
                }
                break;
            case "forest_rock":
                o.addProperty("type","minecraft:block_blob");
                cfg.add("can_place_on",tag("forest_rock_can_place_on"));break;
            case "huge_brown_mushroom": case "huge_red_mushroom":
                if (!cfg.has("can_place_on")) cfg.add("can_place_on",tag(type+"_can_place_on"));
                break;
        }
    }

    static void settings(JsonObject o) throws IOException {
        JsonObject noise=o.getAsJsonObject("noise"), router=o.getAsJsonObject("noise_router");
        int bottom=noise.get("min_y").getAsInt(),height=noise.get("height").getAsInt();
        int cell=noise.get("size_vertical").getAsInt()*4;
        JsonElement initial=router.remove("initial_density_without_jaggedness");
        if (cell<=0 || initial==null || router.has("preliminary_surface_level"))
            throw new IOException("Invalid legacy surface density");
        // Find the old 25/64 crossing on the old vertical sampling grid.
        router.add("preliminary_surface_level",obj("type","minecraft:find_top_surface","lower_bound",bottom,
                "upper_bound",bottom+height,"cell_height",cell,
                "density",obj("type","minecraft:add","argument1",-0.390625,"argument2",initial)));
    }

    // Time checks are shared between enchantment requirements, advancements
    // and loot. A missing clock used to mean the common day time of the world.
    private static void requirement(JsonObject o) {
        if ("time_check".equals(id(o,"condition")) && !o.has("clock"))
            o.addProperty("clock","minecraft:overworld");
        if (o.has("attribute") && o.has("operation") && o.has("amount")) {
            String attribute=o.get("attribute").getAsString();
            o.addProperty("attribute",attribute.replaceFirst("^(minecraft:)?(generic|player|zombie)\\.","minecraft:"));
        }
    }

    static void effects(JsonElement element,boolean enchantment) {
        if (element.isJsonArray()) {
            for (JsonElement item:element.getAsJsonArray()) effects(item,enchantment);
        } else if (element.isJsonObject()) {
            JsonObject o=element.getAsJsonObject();
            requirement(o);
            if (enchantment && "damage_item".equals(id(o,"type")) && o.has("amount"))
                o.addProperty("type","minecraft:change_item_damage");
            for (Map.Entry<String,JsonElement> row:o.entrySet()) {
                // Arbitrary data components and text are not effect descriptors.
                if (!Arrays.asList("components","custom_data","description","display","nbt").contains(row.getKey()))
                    effects(row.getValue(),enchantment);
            }
        }
    }

    private static boolean item(JsonElement e,boolean legacy) throws IOException {
        boolean used=false;
        if (e.isJsonArray()) {
            for (JsonElement v:e.getAsJsonArray()) used|=item(v,legacy);
        } else if (e.isJsonObject()) {
            JsonObject o=e.getAsJsonObject();
            requirement(o);
            if ("item".equals(id(o,"type")) && o.has("name"))
                o.addProperty("name",block(o.get("name").getAsString()));
            if (legacy && "tag".equals(id(o,"type")) && "music_discs".equals(id(o,"name"))) {
                o.addProperty("name","layerport:music_discs_16");used=true;
            }
            for (Map.Entry<String,JsonElement> row:o.entrySet())
                if (!row.getKey().equals("components")) used|=item(row.getValue(),legacy);
        }
        return used;
    }

    static void loot(Map<String,byte[]> files,String source) throws IOException {
        boolean discs=false;
        for (Map.Entry<String,byte[]> row:files.entrySet()) {
            if (!row.getKey().matches("data/[^/]+/(loot_table|item_modifier|predicate)/.+\\.json")) continue;
            JsonElement value=JsonParser.parseString(IO.utf8(row.getValue()));
            discs|=item(value,"1.16.5".equals(source));
            row.setValue(encode(value));
        }
        if (discs && files.putIfAbsent("data/layerport/tags/item/music_discs_16.json",
                encode(obj("replace",false,"values",list("#minecraft:creeper_drop_music_discs",
                        "minecraft:music_disc_pigstep"))))!=null) throw new IOException("Duplicate disc tag");
    }

    static byte[] convert(Game game,Features26 features,String path,byte[] raw) throws IOException {
        if (path.matches("data/[^/]+/(enchantment|advancement)/.+\\.json")) {
            JsonObject record=JsonParser.parseString(IO.utf8(raw)).getAsJsonObject();
            boolean enchantment=path.split("/",4)[2].equals("enchantment");
            String key=enchantment?"effects":"criteria";
            if (record.has(key)) effects(record.get(key),enchantment);
            return encode(record);
        }
        if (!path.matches("data/[^/]+/(worldgen|dimension_type|dimension|wolf_variant|tags/entity_type)/.+\\.json"))
            return raw;
        JsonElement element=JsonParser.parseString(IO.utf8(raw));
        if (path.contains("/tags/entity_type/")) Data26.splitEntities(game,element.getAsJsonObject());
        else blockNames(element);
        if (path.contains("/worldgen/biome/")) {
            Biome26.atmosphere(element.getAsJsonObject());
            JsonObject attrs=element.getAsJsonObject().getAsJsonObject("attributes");
            String particles="minecraft:visual/ambient_particles";
            if (attrs.has(particles)) attrs.add(particles,attrs.getAsJsonObject(particles).get("argument"));
            Biome26.carvers(element.getAsJsonObject(),null);
        }
        if (path.matches("data/[^/]+/worldgen/(configured_feature|placed_feature)/.+\\.json")) feature(element,features);
        if (path.contains("/worldgen/noise_settings/")) settings(element.getAsJsonObject());
        if (path.contains("/dimension_type/")) element=Biome26.dimension(game,path,element.getAsJsonObject());
        if (path.contains("/wolf_variant/")) element=Biome26.wolf(game,path,element.getAsJsonObject());
        return Data26.encode(element);
    }
}
