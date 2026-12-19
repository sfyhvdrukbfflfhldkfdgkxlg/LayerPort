package io.layerport;

import com.google.gson.*;
import java.io.IOException;
import java.util.*;

/** Schema conversions in the opposite direction to Data26. Only complete,
 * reversible representations are accepted. Input is a fresh in-memory tree. */
final class DownData {
    private DownData() {}

    static boolean convert(String key,JsonObject json) throws IOException {
        return convert(key,json,false);
    }

    static boolean convert(String key,JsonObject json,boolean early26) throws IOException {
        if (key.contains("/worldgen/placed_feature/")) {
            grass(json,early26);
            return true;
        }
        if (key.contains("/loot_table/")) return loot(json,early26);
        if (key.contains("/worldgen/processor_list/")) return processor(json);
        if (!key.contains("/worldgen/structure/") || !json.has("spawn_overrides")) return false;
        int n=0;
        for (Map.Entry<String,JsonElement> group:json.getAsJsonObject("spawn_overrides").entrySet()) {
            for (JsonElement el:group.getValue().getAsJsonObject().getAsJsonArray("spawns")) {
                JsonObject spawn=el.getAsJsonObject();
                JsonElement count=spawn.remove("count");
                if (count==null || spawn.has("minCount") || spawn.has("maxCount"))
                    throw new IOException("Unexpected spawn count in "+key);
                int min,max;
                if (count.isJsonPrimitive()) min=max=count.getAsInt();
                else {
                    JsonObject provider=count.getAsJsonObject();
                    require(provider,"minecraft:uniform","min_inclusive","max_inclusive");
                    min=provider.get("min_inclusive").getAsInt();
                    max=provider.get("max_inclusive").getAsInt();
                }
                if (min<1 || min>max) throw new IOException("Invalid group size "+count);
                spawn.addProperty("minCount",min);
                spawn.addProperty("maxCount",max);
                n++;
            }
        }
        return n>0;
    }

    private static boolean processor(JsonElement value) throws IOException {
        boolean changed=false;
        if (value.isJsonObject()) {
            JsonObject obj=value.getAsJsonObject();
            if (obj.has("id")) {
                if (obj.size()!=(obj.has("properties")?2:1)) throw new IOException("Unexpected block state "+obj);
                obj.add("Name",obj.remove("id"));
                if (obj.has("properties")) obj.add("Properties",obj.remove("properties"));
                return true;
            }
            for (Map.Entry<String,JsonElement> field:obj.entrySet()) changed|=processor(field.getValue());
        } else if (value.isJsonArray()) for (JsonElement item:value.getAsJsonArray()) changed|=processor(item);
        return changed;
    }

    private static boolean loot(JsonElement value,boolean early26) throws IOException {
        boolean changed=false;
        if (value.isJsonObject()) {
            JsonObject obj=value.getAsJsonObject();
            if (!early26 && obj.has("name") && "minecraft:iron_chain".equals(obj.get("name").getAsString())) {
                obj.addProperty("name","minecraft:chain");
                changed=true;
            }
            if (obj.has("modifier")) {
                if (obj.has("functions")) throw new IOException("Conflicting loot dialects");
                JsonElement mod=obj.remove("modifier");
                JsonArray functions=new JsonArray();
                if (mod.isJsonArray()) functions.addAll(mod.getAsJsonArray());
                else functions.add(mod);
                for (JsonElement entry:functions) {
                    JsonObject fn=entry.getAsJsonObject();
                    String id=fn.remove("type").getAsString();
                    switch (id) {
                        case "minecraft:enchant_randomly": case "minecraft:enchant_with_levels":
                        case "minecraft:set_count": case "minecraft:set_damage": break;
                        default: throw new IOException("Unknown loot modifier "+id);
                    }
                    fn.addProperty("function",id);
                }
                obj.add("functions",functions);
                changed=true;
            }
            for (Map.Entry<String,JsonElement> field:obj.entrySet()) changed|=loot(field.getValue(),early26);
        } else if (value.isJsonArray()) for (JsonElement item:value.getAsJsonArray()) changed|=loot(item,early26);
        return changed;
    }

    private static void require(JsonObject obj,String type,String... fields) throws IOException {
        boolean valid=obj.size()==1+fields.length && obj.has("type") && type.equals(obj.get("type").getAsString());
        for (String field:fields) valid&=obj.has(field);
        if (!valid) throw new IOException("Expected "+type+", got "+obj);
    }

    private static int spread(JsonObject provider) throws IOException {
        require(provider,"minecraft:trapezoid","min","max","plateau");
        int max=provider.get("max").getAsInt();
        if (max<0 || max>32 || provider.get("plateau").getAsInt()!=0 || provider.get("min").getAsInt()!=-max)
            throw new IOException("Unrepresentable offset "+provider);
        return max;
    }

    // 26.4 count -> count -> offset -> filter. A symmetric zero-plateau
    // trapezoid draws nextInt(n+1)-nextInt(n+1), exactly the three pairs of
    // draws in 1.21.1 RandomPatchFeature. Preserve the air *tag*, the outer
    // count and the order of the inner filter. Do not scatter across a chunk.
    private static void grass(JsonObject value,boolean early26) throws IOException {
        JsonArray placement=value.getAsJsonArray("placement");
        String id=value.get("feature").getAsString();
        boolean tall=id.equals("minecraft:tall_grass");
        if ((!tall && !id.equals("minecraft:grass")) || placement.size()!=4 || value.size()!=2)
            throw new IOException("Unknown patch "+value);
        JsonObject outer=placement.get(0).getAsJsonObject(),inner=placement.get(1).getAsJsonObject();
        JsonObject offset=placement.get(2).getAsJsonObject(),filter=placement.get(3).getAsJsonObject();
        require(outer,"minecraft:count","count");
        require(inner,"minecraft:count","count");
        require(offset,"minecraft:offset","x","y","z");
        require(filter,"minecraft:block_predicate_filter","predicate");
        require(filter.getAsJsonObject("predicate"),"minecraft:matching_block_tag","tag");
        int x=spread(offset.getAsJsonObject("x")),y=spread(offset.getAsJsonObject("y")),z=spread(offset.getAsJsonObject("z"));
        int tries=inner.get("count").getAsInt();
        if (x!=z || tries<1 || tries>256 || !filter.getAsJsonObject("predicate").get("tag").getAsString().equals("minecraft:air"))
            throw new IOException("Invalid random patch "+value);
        if (early26) {
            // Both grass features still exist. The older modifier draws X and
            // Z independently from one provider. Do not insert in_square from
            // the older mod release as it changes the source distribution.
            if (!offset.get("x").equals(offset.get("z"))) throw new IOException("Asymmetric XZ offset");
            placement.set(2,Data26.obj("type","minecraft:random_offset",
                    "xz_spread",offset.get("x"),"y_spread",offset.get("y")));
            return;
        }
        JsonObject patch=JsonParser.parseString("{\"type\":\"minecraft:random_patch\",\"config\":{\"feature\":"+
                "{\"feature\":{\"type\":\"minecraft:simple_block\",\"config\":{\"to_place\":"+
                "{\"type\":\"minecraft:simple_state_provider\"}}},\"placement\":[]}}}").getAsJsonObject();
        JsonObject config=patch.getAsJsonObject("config"),placed=config.getAsJsonObject("feature");
        config.addProperty("tries",tries);
        config.addProperty("xz_spread",x);
        config.addProperty("y_spread",y);
        placed.getAsJsonArray("placement").add(filter);
        JsonObject state=new JsonObject();
        state.addProperty("Name",tall?id:"minecraft:short_grass");
        if (tall) {
            JsonObject props=new JsonObject();
            props.addProperty("half","lower");
            state.add("Properties",props);
        }
        placed.getAsJsonObject("feature").getAsJsonObject("config").getAsJsonObject("to_place").add("state",state);
        JsonArray steps=new JsonArray();
        steps.add(outer);
        value.add("feature",patch);
        value.add("placement",steps);
    }
}
