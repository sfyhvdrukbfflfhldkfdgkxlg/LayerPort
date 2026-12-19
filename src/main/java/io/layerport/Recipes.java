package io.layerport;

import com.google.gson.*;
import java.util.*;

/** Convert the item/tag/stack parts of a vanilla recipe, preserving the rest of the serializer input. */
final class Recipes {
    private static final String[] WOOL = ("white orange magenta light_blue yellow lime pink gray light_gray cyan " +
            "purple blue brown green red black").split(" ");
    private static final Map<String,String> ORES = new HashMap<>();
    static {
        for (String item : Arrays.asList("iron", "gold", "copper", "netherite")) {
            ORES.put("ingot" + title(item), "ingots/" + item);
            ORES.put("nugget" + title(item), "nuggets/" + item);
        }
        for (String item : Arrays.asList("diamond","emerald","amethyst","lapis","quartz"))
            ORES.put("gem" + title(item), "gems/" + item);
        ORES.put("dustRedstone", "dusts/redstone");
        ORES.put("dustGlowstone", "dusts/glowstone");
        ORES.put("stickWood", "rods/wooden");
        ORES.put("plankWood", "minecraft:planks");
        ORES.put("logWood", "minecraft:logs");
    }
    private static String title(String s) { return s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1); }

    static String fallback(String path) {
        if (path.matches("ingots/(iron|gold|copper|netherite)")) return "minecraft:" + path.substring(7) + "_ingot";
        if (path.matches("nuggets/(iron|gold)")) return "minecraft:" + path.substring(8) + "_nugget";
        if (path.matches("gems/(diamond|emerald|quartz)")) return "minecraft:" + path.substring(5);
        switch (path) {
        case "gems/amethyst": return "minecraft:amethyst_shard";
        case "gems/lapis": return "minecraft:lapis_lazuli";
        case "dusts/redstone": return "minecraft:redstone";
        case "dusts/glowstone": return "minecraft:glowstone_dust";
        case "rods/wooden": return "minecraft:stick";
        case "leather": return "minecraft:leather";
        case "string": return "minecraft:string";
        default: return null;
        }
    }

    private final String target;
    private final boolean singular, modern, old;
    final Set<String> tags = new TreeSet<>();

    Recipes(String target) {
        this.target = target;
        singular = Versions.compare(target, "1.21") >= 0;
        modern = target.equals("26.4");
        old = target.startsWith("1.12") || target.equals("1.7.10");
    }

    static JsonObject key(String name, String value) {
        JsonObject obj = new JsonObject();
        obj.addProperty(name, value);
        return obj;
    }

    static String flatten(String item, int data) {
        if (!item.contains(":")) item = "minecraft:" + item;
        if (item.equals("minecraft:reeds")) item = "minecraft:sugar_cane";
        if (item.equals("minecraft:speckled_melon")) item = "minecraft:glistering_melon_slice";
        if (item.equals("minecraft:fish") && data == 0) item = "minecraft:cod";
        if (item.equals("minecraft:wool")) {
            if (data == 32767) return "#minecraft:wool";
            if (data >= 0 && data < WOOL.length) return "minecraft:" + WOOL[data] + "_wool";
        }
        if (item.equals("minecraft:dye")) {
            if (data == 0) return "minecraft:ink_sac";
            if (data == 3) return "minecraft:cocoa_beans";
            if (data == 4) return "minecraft:lapis_lazuli";
            if (data == 15) return "minecraft:bone_meal";
            if (data > 0 && data < 15) return "minecraft:" + WOOL[15-data] + "_dye";
        }
        if (item.equals("minecraft:planks")) {
            if (data == 32767) return "#minecraft:planks";
            if (data >= 0 && data < 6) return "minecraft:" +
                "oak spruce birch jungle acacia dark_oak".split(" ")[data] + "_planks";
        }
        if (data != 0 && data != 32767) throw new IllegalArgumentException("未知物品元数据 " + item + "@" + data);
        return item;
    }

    private JsonElement ingredient(JsonElement e) {
        if (e.isJsonArray()) {
            JsonArray choices = new JsonArray();
            for (JsonElement option : e.getAsJsonArray()) choices.add(ingredient(option));
            return choices;
        }
        String id;
        if (e.isJsonPrimitive()) id = e.getAsString();
        else {
            JsonObject obj = e.getAsJsonObject();
            if (obj.has("type") && obj.get("type").getAsString().equals("forge:ore_dict")) {
                String ore = obj.get("ore").getAsString();
                String path = ORES.get(ore);
                if (path == null) throw new IllegalArgumentException("未知 OreDictionary 键 " + ore);
                id = "#" + (path.contains(":") ? path : "forge:" + path);
            } else if (obj.has("type") || obj.has("nbt") || obj.has("components")) {
                throw new IllegalArgumentException("需要自定义 Ingredient 解码器 " + obj);
            } else if (obj.has("tag")) id = "#" + obj.get("tag").getAsString();
            else if (obj.has("item")) {
                id = obj.get("item").getAsString();
                int data = obj.has("data") ? obj.get("data").getAsInt() : 0;
                if (old) {
                    JsonObject copy = key("item", id);
                    if (obj.has("data")) copy.addProperty("data", data);
                    return copy;
                }
                id = flatten(id, data);
            } else throw new IllegalArgumentException("未识别原料 " + e);
        }
        if (id.startsWith("#forge:") || id.startsWith("#c:")) {
            String path = id.substring(id.indexOf(':') + 1);
            String base = fallback(path);
            if (base == null) throw new IllegalArgumentException("无法解析公共物品标签 " + id);
            if (old) id = base;
            else tags.add(id.substring(1));
        }
        if (old && id.startsWith("#")) {
            if (id.equals("#minecraft:wool")) {
                JsonObject wool = key("item", "minecraft:wool"); wool.addProperty("data", 32767); return wool;
            }
            throw new IllegalArgumentException("旧版缺少标签 " + id);
        }
        if (modern) return new JsonPrimitive(id);
        return id.startsWith("#") ? key("tag", id.substring(1)) : key("item", id);
    }

    JsonObject adapt(JsonObject original) {
        JsonObject obj = original.deepCopy();
        String type = obj.get("type").getAsString();
        if (type.startsWith("minecraft:")) type = type.substring(10);
        if (target.equals("1.12.2")) obj.addProperty("type", type);
        if (!type.matches("crafting_shaped|crafting_shapeless|smelting|blasting|smoking|campfire_cooking|stonecutting|smithing_transform|smithing_trim"))
            throw new IllegalArgumentException("未移植的配方序列化器 " + type);
        if (obj.has("conditions") || obj.has("neoforge:conditions") || obj.has("fabric:load_conditions"))
            throw new IllegalArgumentException("配方声明了尚未实现的加载条件");
        if (obj.has("key")) {
            JsonObject result = new JsonObject();
            for (Map.Entry<String,JsonElement> row : obj.getAsJsonObject("key").entrySet())
                result.add(row.getKey(), ingredient(row.getValue()));
            obj.add("key", result);
        }
        // In 1.21.1 [] represented an empty optional smithing slot. The
        // current codec represents it by an absent field. Never apply this to base.
        if (modern && type.equals("smithing_transform"))
            for (String k : Arrays.asList("template","addition"))
                if (obj.has(k) && obj.get(k).isJsonArray() && obj.getAsJsonArray(k).size()==0) obj.remove(k);
        for (String k : Arrays.asList("ingredients","ingredient","template","base","addition"))
            if (obj.has(k)) obj.add(k, ingredient(obj.get(k)));
        if (!obj.has("result")) {
            if (!type.equals("smithing_trim")) throw new IllegalArgumentException("配方未提供产物");
            return obj;
        }
        JsonElement r = obj.get("result");
        JsonObject stack = r.isJsonObject() ? r.getAsJsonObject() : key("item", r.getAsString());
        String id = stack.remove(stack.has("item") ? "item" : "id").getAsString();
        if (stack.has("nbt")) throw new IllegalArgumentException("未移植物品 NBT " + id);
        if (stack.has("data") && !old) id = flatten(id, stack.remove("data").getAsInt());
        if (obj.has("count")) stack.add("count", obj.remove("count"));
        if (!singular && !type.startsWith("crafting_") && !type.startsWith("smithing_")) {
            obj.addProperty("result", id);
            if (type.equals("stonecutting")) obj.addProperty("count", stack.has("count") ? stack.get("count").getAsInt() : 1);
            else if (stack.has("count") && stack.get("count").getAsInt() != 1)
                throw new IllegalArgumentException("熔炼输出数量无法移植到 " + target);
        } else {
            stack.addProperty(singular ? "id" : "item", id);
            obj.add("result", stack);
        }
        return obj;
    }
}
