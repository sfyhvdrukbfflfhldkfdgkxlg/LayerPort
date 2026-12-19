package io.layerport;

import com.google.gson.*;
import java.util.*;
import java.util.jar.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Packs selected at legacy format <=48. Native 26.x overlays never pass through here. */
final class Data26 {
    static boolean supports(Mod mod,JarFile file) {
        if ("jigsaw16".equals(mod.platformAdapter) && "1.16.5".equals(mod.source)) return true;
        if ("1.21.1".equals(mod.source)) {
            if (mod.hasCode() || file.getJarEntry("pack.mcmeta")==null) return false;
        } else if (!Arrays.asList("1.18.2","1.19.2","1.20.1").contains(mod.source)) return false;
        return file.stream().anyMatch(e -> e.getName().matches("data/[^/]+/worldgen/.+\\.json"));
    }

    static String path(String path) {
        return path.replace("/worldgen/configured_carver/","/worldgen/carver/")
                .replace("/worldgen/configured_feature/","/worldgen/feature/");
    }

    static JsonElement json(Object value) {
        if (value instanceof JsonElement) return (JsonElement)value;
        if (value instanceof Number) return new JsonPrimitive((Number)value);
        if (value instanceof Boolean) return new JsonPrimitive((Boolean)value);
        return new JsonPrimitive((String)value);
    }

    static JsonObject obj(Object... fields) {
        JsonObject o=new JsonObject();
        for (int i=0;i<fields.length;i+=2) o.add((String)fields[i],json(fields[i+1]));
        return o;
    }

    static JsonArray list(Object... entries) {
        JsonArray out=new JsonArray();
        for (Object e:entries) out.add(json(e));
        return out;
    }

    static String id(JsonObject o,String key) {
        JsonElement value=o.get(key);
        if (value==null || !value.isJsonPrimitive()) return "";
        String name=value.getAsString();
        return name.startsWith("minecraft:") ? name.substring(10) : name;
    }

    static String block(String name) {
        switch (name) {
            case "grass": case "minecraft:grass": return "minecraft:short_grass";
            case "grass_path": case "minecraft:grass_path": return "minecraft:dirt_path";
            case "chain": case "minecraft:chain": return "minecraft:iron_chain";
            default: return name;
        }
    }

    static JsonObject state(JsonObject state) throws IOException {
        if (!state.has("Name")) throw new IOException("缺少旧方块 ID "+state);
        String name=block(state.remove("Name").getAsString());
        if (state.has("id")) throw new IOException("两个方块 ID "+state);
        state.addProperty("id",name);
        Data121.move(state,"Properties","properties");
        return state;
    }

    static JsonElement uniform(int min,int max) throws IOException {
        if (min>max) throw new IOException("整数范围相反 "+min+".."+max);
        return min==max ? json(min) : obj("type","minecraft:uniform","min_inclusive",min,"max_inclusive",max);
    }

    static void world(JsonElement value) throws IOException {
        if (value.isJsonArray()) {
            for (JsonElement e:value.getAsJsonArray()) world(e);
        } else if (value.isJsonObject()) {
            JsonObject o=value.getAsJsonObject();
            if (o.has("Name") && o.get("Name").isJsonPrimitive()) state(o);
            if (o.has("minCount") || o.has("maxCount")) {
                if (!o.has("type") || !o.has("minCount") || !o.has("maxCount") || o.has("count"))
                    throw new IOException("旧生成数量不完整或重复 "+o);
                o.add("count",uniform(o.remove("minCount").getAsInt(),o.remove("maxCount").getAsInt()));
            }
            if (id(o,"predicate_type").matches("(random_)?block_match") && o.has("block"))
                o.addProperty("block",block(o.get("block").getAsString()));
            for (Map.Entry<String,JsonElement> row:o.entrySet()) world(row.getValue());
        }
    }

    private static void combine(JsonObject o,String old,String target,boolean conditions) throws IOException {
        if (!o.has(old)) return;
        if (o.has(target)) throw new IOException("战利品字段冲突 "+old+"/"+target);
        JsonArray a=o.remove(old).getAsJsonArray();
        if (a.size()==0) return;
        o.add(target,a.size()==1 ? a.get(0) : conditions ? obj("type","minecraft:all_of","terms",a) : a);
    }

    static void provider(JsonElement value) {
        if (value==null || !value.isJsonObject()) return;
        JsonObject n=value.getAsJsonObject();
        if (!n.has("type") && n.has("min") && n.has("max")) n.addProperty("type","minecraft:uniform");
        if (id(n,"type").equals("uniform")) {
            provider(n.get("min"));
            provider(n.get("max"));
        }
    }

    static void entity(JsonElement value) throws IOException {
        if (value==null || !value.isJsonObject()) return;
        JsonObject o=value.getAsJsonObject();
        for (String key:Arrays.asList("type","location","stepping_on","slots","equipment","flags","distance",
                "nbt","effects","components","vehicle","passenger","targeted_entity","team","periodic_tick")) {
            if (key.equals("vehicle") || key.equals("passenger") || key.equals("targeted_entity")) entity(o.get(key));
            Data121.move(o,key,"minecraft:"+(key.equals("type")?"entity_type":key));
        }
    }

    private static JsonElement predicate(JsonElement raw,String who) throws IOException {
        if (raw.isJsonArray()) {
            JsonArray a=raw.getAsJsonArray();
            modifiers(a);
            return a.size()==1?a.get(0):obj("type","minecraft:all_of","terms",a);
        }
        entity(raw);
        return obj("type","minecraft:entity_properties","entity",who,"predicate",raw);
    }

    static void advancement(JsonObject o) throws IOException {
        if (!o.has("criteria")) return;
        for (Map.Entry<String,JsonElement> row:o.getAsJsonObject("criteria").entrySet()) {
            JsonObject entry=row.getValue().getAsJsonObject();
            if (!entry.has("conditions")) continue;
            JsonObject conditions=entry.getAsJsonObject("conditions");
            switch (id(entry,"trigger")) {
                case "recipe_unlocked": Data121.move(conditions,"recipe","recipes"); break;
                case "player_generates_container_loot": Data121.move(conditions,"loot_table","loot_tables"); break;
            }
            for (String key:Arrays.asList("player","entity","victim","zombie","villager","child","parent","partner"))
                if (conditions.has(key)) conditions.add(key,predicate(conditions.get(key),"this"));
        }
    }

    static void modifiers(JsonElement node) throws IOException {
        if (node.isJsonArray()) {
            for (JsonElement e:node.getAsJsonArray()) modifiers(e);
        } else if (node.isJsonObject()) {
            JsonObject o=node.getAsJsonObject();
            if ("set_loot_table".equals(id(o,"function"))) {
                // The old 'type' selected a block entity. The 26.4 function
                // sets the container_loot component directly on the item.
                if (o.has("type") && !id(o,"type").matches("chest|trapped_chest|barrel|shulker_box|dispenser|dropper|hopper"))
                    throw new IOException("Unsupported loot container "+o.get("type"));
                o.remove("type");
                Data121.move(o,"name","loot_table_id");
            }
            if (o.has("function")) Data121.move(o,"function","type");
            if (o.has("condition") && o.get("condition").isJsonPrimitive()) Data121.move(o,"condition","type");
            if (!id(o,"type").equals("sequence")) combine(o,"functions","modifier",false);
            combine(o,"conditions","condition",true);
            String type=id(o,"type");
            if (type.equals("entity_properties")) entity(o.get("predicate"));
            if (o.has("attribute") && o.has("operation") && o.has("amount")) {
                String attribute=o.get("attribute").getAsString();
                o.addProperty("attribute",attribute.replaceFirst("^(minecraft:)?(generic|player|zombie)\\.","minecraft:"));
                provider(o.get("amount"));
            }
            if (type.equals("tag") && o.has("name")) o.addProperty("items","#"+o.remove("name").getAsString());
            if (type.equals("item") && o.has("name")) o.addProperty("name",block(o.get("name").getAsString()));
            // The new number provider codec no longer infers a uniform
            // distribution from a pair of bounds in a number position.
            for (String key:Arrays.asList("rolls","bonus_rolls","count","levels","damage","duration")) {
                provider(o.get(key));
            }
            for (Map.Entry<String,JsonElement> row:o.entrySet())
                if (!row.getKey().equals("components")) modifiers(row.getValue());
        }
    }

    static byte[] encode(JsonElement e) {
        return e.toString().getBytes(StandardCharsets.UTF_8);
    }

    static boolean legacyDiscs(JsonElement value) {
        boolean used=false;
        if (value.isJsonArray()) {
            for (JsonElement e:value.getAsJsonArray()) used|=legacyDiscs(e);
        } else if (value.isJsonObject()) {
            JsonObject o=value.getAsJsonObject();
            if (id(o,"type").equals("tag") && "#minecraft:music_discs".equals(id(o,"items"))) {
                o.addProperty("items","#layerport:music_discs_16");
                used=true;
            }
            for (Map.Entry<String,JsonElement> row:o.entrySet())
                if (!row.getKey().equals("components")) used|=legacyDiscs(row.getValue());
        }
        return used;
    }

    static void loot(Map<String,byte[]> files,String source) throws IOException {
        boolean discs=false;
        for (Map.Entry<String,byte[]> row:files.entrySet()) {
            if (!row.getKey().matches("data/[^/]+/(loot_table|item_modifier|predicate)/.+\\.json")) continue;
            try {
                JsonElement e=JsonParser.parseString(IO.utf8(row.getValue()));
                modifiers(e);
                if ("1.16.5".equals(source)) discs|=legacyDiscs(e);
                if (e.isJsonArray() && row.getKey().contains("/item_modifier/"))
                    e=obj("type","minecraft:sequence","functions",e);
                if (e.isJsonArray() && row.getKey().contains("/predicate/"))
                    e=obj("type","minecraft:all_of","terms",e);
                row.setValue(encode(e));
            } catch (RuntimeException | IOException failure) {
                throw new IOException("迁移战利品 "+row.getKey()+" 失败 "+failure,failure);
            }
        }
        if (discs) {
            String path="data/layerport/tags/item/music_discs_16.json";
            byte[] generated=encode(obj("replace",false,"values",
                    list("#minecraft:creeper_drop_music_discs","minecraft:music_disc_pigstep")));
            if (files.putIfAbsent(path,generated)!=null) throw new IOException("唱片标签冲突 "+path);
        }
    }

    // Mojang split two boat entities by wood family, and two potion entities
    // by impact behaviour. Preserve tag membership including optional entries.
    static void splitEntities(Game game,JsonObject tag) throws IOException {
        JsonArray out=new JsonArray();
        for (JsonElement entry:tag.getAsJsonArray("values")) {
            String id=entry.isJsonObject()?entry.getAsJsonObject().get("id").getAsString():entry.getAsString();
            LinkedHashSet<String> ids=new LinkedHashSet<>();
            switch (id.startsWith("minecraft:")?id.substring(10):id) {
                case "boat":ids.add("#minecraft:boat");break;
                case "chest_boat":
                    try (JarFile file=new JarFile(game.gameJar.toFile())) {
                        JsonObject types=IO.object(file,"data/minecraft/tags/entity_type/boat.json");
                        for (JsonElement type:types.getAsJsonArray("values")) {
                            String name=type.getAsString();
                            if (!name.matches("minecraft:[a-z_]+_(boat|raft)"))
                                throw new IOException("Unknown boat entity "+name);
                            ids.add(name.replaceFirst("_(boat|raft)$","_chest_$1"));
                        }
                    }
                    break;
                case "potion":ids.add("minecraft:splash_potion");ids.add("minecraft:lingering_potion");break;
                default:out.add(entry);continue;
            }
            if (ids.isEmpty()) throw new IOException("Empty target entity family "+id);
            for (String item:ids) {
                if (entry.isJsonObject()) {
                    JsonObject copy=entry.getAsJsonObject().deepCopy();
                    copy.addProperty("id",item);out.add(copy);
                } else out.add(item);
            }
        }
        tag.add("values",out);
    }

    static byte[] convert(Game game,Features26 features,String target,byte[] raw) throws IOException {
        if (!target.endsWith(".json")) return raw;
        if (target.matches("data/[^/]+/tags/entity_type/.+\\.json")) {
            JsonObject tag=JsonParser.parseString(IO.utf8(raw)).getAsJsonObject();
            splitEntities(game,tag);
            return encode(tag);
        }
        if (target.matches("data/[^/]+/advancement/.+\\.json")) {
            JsonObject o=JsonParser.parseString(IO.utf8(raw)).getAsJsonObject();
            advancement(o);
            return encode(o);
        }
        if (!target.matches("data/[^/]+/(worldgen|dimension_type|dimension|wolf_variant)/.+\\.json")) return raw;
        JsonElement e=JsonParser.parseString(IO.utf8(raw));
        world(e);
        if (target.contains("/worldgen/biome/")) Biome26.biome(e.getAsJsonObject(),features);
        if (target.contains("/worldgen/carver/")) Biome26.carver(e.getAsJsonObject());
        if (target.matches("data/[^/]+/worldgen/(feature|placed_feature|noise)/.+")) e=features.convert(e);
        if (target.contains("/dimension_type/")) e=Biome26.dimension(game,target,e.getAsJsonObject());
        if (target.contains("/wolf_variant/")) e=Biome26.wolf(game,target,e.getAsJsonObject());
        return encode(e);
    }
}
