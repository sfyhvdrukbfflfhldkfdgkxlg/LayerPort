package io.layerport;

import com.google.gson.*;
import java.io.IOException;
import java.util.Map;

/** Data-only part of the Forge 47 electrical add-on upgrade. Conditional
 * recipes stay conditional. NeoForge evaluates their predicates on reload. */
final class CraftsResources {
    private static String tag(String name) {
        if (name.startsWith("#")) return "#"+tag(name.substring(1));
        if (!name.startsWith("forge:")) return name;
        switch (name.substring(6)) {
            case "glass": return "c:glass_blocks";
            case "cobblestone": return "c:cobblestones";
            case "obsidian": return "c:obsidians";
            case "stone": return "c:stones";
            case "sandstone": return "c:sandstone/blocks";
            default: return "c:"+name.substring(6);
        }
    }

    private static void tags(JsonElement element) throws IOException {
        if (element.isJsonArray()) {
            for (JsonElement nested:element.getAsJsonArray()) tags(nested);
        } else if (element.isJsonObject()) {
            for (Map.Entry<String,JsonElement> e:element.getAsJsonObject().entrySet()) {
                String name=e.getKey();
                JsonElement value=e.getValue();
                if (value.isJsonPrimitive() && (name.equals("tag") || name.equals("fluidTag")))
                    e.setValue(new JsonPrimitive(tag(value.getAsString())));
                else if (name.equals("type") && value.isJsonPrimitive() && value.getAsString().startsWith("forge:")) {
                    if (!value.getAsString().matches("forge:(mod_loaded|not|tag_empty)"))
                        throw new IOException("Unknown Forge condition "+value);
                    e.setValue(new JsonPrimitive("neoforge:"+value.getAsString().substring(6)));
                } else tags(value);
            }
        }
    }
    private static void rename(JsonObject row,String before,String after) throws IOException {
        if (!row.has(before)) return;
        if (row.has(after)) throw new IOException("Ambiguous Forge property "+before+"/"+after);
        row.add(after,row.remove(before));
    }
    private static void components(JsonObject row) throws IOException {
        if (!row.has("nbt")) return;
        JsonObject nbt=row.remove("nbt").getAsJsonObject();
        if (nbt.size()==0) return;
        if (row.has("components") || nbt.size()!=1 || !nbt.has("StoredEnchantments"))
            throw new IOException("Unsupported legacy stack "+row);
        JsonObject levels=new JsonObject(),stored=new JsonObject(),components=new JsonObject();
        for (JsonElement e:nbt.getAsJsonArray("StoredEnchantments")) {
            JsonObject enchantment=e.getAsJsonObject();
            String id=enchantment.get("id").getAsString();
            int level=enchantment.get("lvl").getAsInt();
            if (enchantment.size()!=2 || levels.has(id) || level<1 || level>255)
                throw new IOException("Unrepresentable stored enchantment "+e);
            levels.addProperty(id,level);
        }
        stored.add("levels",levels);
        components.add("minecraft:stored_enchantments",stored);
        row.add("components",components);
    }
    private static void output(JsonObject result) throws IOException {
        components(result);
        rename(result,"item","id");
        rename(result,"fluid","id");
        if (!result.has("id")) throw new IOException("Unknown recipe result "+result);
    }
    private static void input(JsonElement entry) throws IOException {
        if (entry.isJsonArray()) {
            for (JsonElement value:entry.getAsJsonArray()) input(value);
            return;
        }
        JsonObject ingredient=entry.getAsJsonObject();
        components(ingredient);
        if (ingredient.has("fluidTag")) {
            rename(ingredient,"fluidTag","tag");
            ingredient.addProperty("type","neoforge:tag");
        } else if (ingredient.has("fluid")) {
            ingredient.addProperty("type","neoforge:single");
        }
    }
    private static void machineItem(JsonObject row,String key) throws IOException {
        JsonObject original=row.getAsJsonObject(key);
        if (original.size()!=1 || !original.has("ingredient")) throw new IOException("Unknown Mekanism input "+original);
        JsonObject item=original.getAsJsonObject("ingredient");
        if (item.has("count")) throw new IOException("Unknown Mekanism quantity "+item);
        item.addProperty("count",1);
        row.add(key,item);
    }

    static void apply(String[] parts,JsonObject row) throws IOException {
        if ("tags".equals(parts[2])) {
            JsonArray values=row.getAsJsonArray("values");
            for (int i=0;i<values.size();i++) {
                JsonElement value=values.get(i);
                if (parts[3].startsWith("items/") && value.isJsonPrimitive() &&
                        "minecraft:grass".equals(value.getAsString()))
                    values.set(i,new JsonPrimitive("minecraft:short_grass"));
                else if (value.isJsonPrimitive() && value.getAsString().startsWith("#forge:"))
                    values.set(i,new JsonPrimitive(tag(value.getAsString())));
            }
            return;
        }
        if (!"recipes".equals(parts[2])) return;
        tags(row);
        rename(row,"conditions","neoforge:conditions");
        String type=row.get("type").getAsString();
        if (type.matches("createaddition:(rolling|charging|liquid_burning)")) {
            if (row.has("layerport_recipe_id")) throw new IOException("Duplicate recipe id");
            row.addProperty("layerport_recipe_id",parts[1]+":"+parts[3].substring(0,parts[3].length()-5));
            if (row.has("result")) components(row.getAsJsonObject("result"));
        } else if (type.equals("minecraft:smoking")) {
            JsonObject result=new JsonObject();
            result.add("id",row.remove("result"));
            row.add("result",result);
        } else if (type.matches("minecraft:crafting_shape(d|less)|create:mechanical_crafting")) {
            output(row.getAsJsonObject("result"));
        } else if (type.matches("create:(compacting|mixing|pressing|filling|crushing|item_application)")) {
            rename(row,"processingTime","processing_time");
            rename(row,"heatRequirement","heat_requirement");
            for (JsonElement entry:row.getAsJsonArray("ingredients")) input(entry);
            for (JsonElement entry:row.getAsJsonArray("results")) output(entry.getAsJsonObject());
        } else if (type.matches("mekanism:(enriching|metallurgic_infusing)")) {
            rename(row,"itemInput","item_input");
            rename(row,"chemicalInput","chemical_input");
            if (row.has("chemical_input")) row.addProperty("per_tick_usage",false);
            machineItem(row,row.has("item_input")?"item_input":"input");
            output(row.getAsJsonObject("output"));
        } else if (!type.matches("immersiveengineering:mineral_mix|jeed:effect_provider") || !row.has("neoforge:conditions")) {
            throw new IOException("Unmigrated Forge recipe "+type);
        }
    }
}
