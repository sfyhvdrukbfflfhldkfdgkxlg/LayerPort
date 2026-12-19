package io.layerport;

import com.google.gson.*;
import java.lang.reflect.*;
import java.util.*;

/** A narrow translation of old GameRegistry recipe calls, not a second Minecraft runtime. */
public final class Legacy {
    static final Map<String,String> FIELDS = new HashMap<>();
    static {
        String[] mapping = {
            "150325_L wool", "151141_av saddle", "151007_F string", "151042_j iron_ingot",
            "151043_k gold_ingot", "151045_i diamond", "151116_aA leather", "151121_aF paper",
            "151138_bX iron_horse_armor", "151136_bY golden_horse_armor", "151125_bZ diamond_horse_armor",
            "151057_cb name_tag"
        };
        for (String line : mapping) {
            String[] parts = line.split(" ");
            FIELDS.put("field_" + parts[0], parts[1]);
        }
    }

    public static final class Stage {
        public final String mod, phase;
        Stage(String id, String phase) { this.mod = id; this.phase = phase; }
        @Override public String toString() { return mod + ":" + phase; }
    }

    public static final class Key {
        final String item;
        Key(String item) { this.item = item; }
    }

    public static Key resolve(String field) {
        String name = FIELDS.get(field);
        if (name == null) throw new IllegalArgumentException("未知 SRG 常量 " + field);
        return new Key("minecraft:" + name);
    }

    public static final class Stack {
        final String id;
        final int count, damage;
        public Stack(Key key) { this(key, 1, 0); }
        public Stack(Key key, int count) { this(key, count, 0); }
        public Stack(Key key, int count, int damage) {
            if (count < 1) throw new IllegalArgumentException("Invalid count " + count);
            this.id = key.item;
            this.count = count;
            this.damage = damage;
        }
        JsonObject json(boolean output) {
            JsonObject obj = Recipes.key("item", id);
            if (damage != 0) obj.addProperty("data", damage);
            if (output && count > 1) obj.addProperty("count", count);
            return obj;
        }
    }

    public static final class Recipe {
        public final String id;
        final Stack result;
        Recipe(String id, Stack result) { this.id = id; this.result = result; }
        public Stack getRecipeOutput() { return result; }
    }

    static final class Context {
        final Mod mod;
        final PackSet packs;
        int counter;
        Context(Mod mod, PackSet packs) { this.mod = mod; this.packs = packs; }
    }
    static final ThreadLocal<Context> context = new ThreadLocal<>();

    private static JsonObject key(Object obj) {
        if (obj instanceof Key) return new Stack((Key)obj).json(false);
        if (obj instanceof Stack) return ((Stack)obj).json(false);
        throw new IllegalArgumentException("不支持的配方原料 " + obj);
    }

    private static Recipe commit(JsonObject input, Stack result) {
        Context c = context.get();
        if (c == null) throw new IllegalStateException("Cannot register outside FML initialization");
        String id = c.mod.id + ":legacy/" + result.id.split(":",2)[1] + "_" + c.counter++;
        input.add("result", result.json(true));
        c.packs.register(c.mod.id, id, input);
        Main.log("GameRegistry %s -> %s x%d", id, result.id, result.count);
        return new Recipe(id, result);
    }

    public static Recipe addShapedRecipe(Stack result, Object... parts) {
        JsonArray pattern = new JsonArray();
        JsonObject obj = Recipes.key("type", "minecraft:crafting_shaped");
        int i = 0;
        if (parts.length > 0 && parts[0] instanceof String[]) {
            for (String s : (String[])parts[i++]) pattern.add(s);
        } else while (i < parts.length && parts[i] instanceof String) pattern.add((String)parts[i++]);
        if (pattern.size() < 1 || pattern.size() > 3 || (parts.length - i) % 2 != 0)
            throw new IllegalArgumentException("Invalid shaped recipe for " + result.id);
        int width = pattern.get(0).getAsString().length();
        JsonObject keys = new JsonObject();
        while (i < parts.length) {
            if (!(parts[i] instanceof Character)) throw new IllegalArgumentException("Expected recipe key");
            String k = parts[i++].toString();
            keys.add(k, key(parts[i++]));
        }
        for (JsonElement row : pattern) {
            String s = row.getAsString();
            if (s.length() != width || width > 3) throw new IllegalArgumentException("Invalid pattern width");
            for (char c : s.toCharArray()) if (c != ' ' && !keys.has(Character.toString(c)))
                throw new IllegalArgumentException("Missing key " + c);
        }
        obj.add("key", keys);
        obj.add("pattern", pattern);
        return commit(obj, result);
    }

    public static void addRecipe(Stack result, Object... parts) { addShapedRecipe(result, parts); }

    public static void addShapelessRecipe(Stack result, Object... parts) {
        JsonObject obj = Recipes.key("type", "minecraft:crafting_shapeless");
        JsonArray array = new JsonArray();
        for (Object part : parts) array.add(key(part));
        obj.add("ingredients", array);
        commit(obj, result);
    }

    public static void addSmelting(Key item, Stack result, float xp) { addSmelting(new Stack(item), result, xp); }
    public static void addSmelting(Stack item, Stack result, float xp) {
        JsonObject obj = Recipes.key("type", "minecraft:smelting");
        obj.add("ingredient", item.json(false));
        obj.addProperty("experience", xp);
        obj.addProperty("cookingtime", 200);
        commit(obj, result);
    }

    static void install(String version, GameLoader loader, Map<String,JsonObject> recipes) throws Exception {
        if (recipes.isEmpty()) return;
        if (version.equals("1.12.2")) install112(loader, recipes);
        else if (version.equals("1.7.10")) install17(loader, recipes);
        else throw new IllegalArgumentException("Unsupported legacy target " + version);
    }

    private static void install112(GameLoader loader, Map<String,JsonObject> recipes) throws Exception {
        Class<?> manager = loader.loadClass("aku"), recipe = loader.loadClass("akt");
        Class<?> obj = loader.loadClass("com.google.gson.JsonObject");
        Object parser = loader.loadClass("com.google.gson.JsonParser").getConstructor().newInstance();
        Method parse = parser.getClass().getMethod("parse", String.class);
        Method deserialize = manager.getDeclaredMethod("a", obj);
        deserialize.setAccessible(true);
        Method register = manager.getMethod("a", String.class, recipe);
        Method lookup = manager.getMethod("a", loader.loadClass("nf"));
        for (Map.Entry<String,JsonObject> entry : recipes.entrySet()) {
            Object value = deserialize.invoke(null, parse.invoke(parser, entry.getValue().toString()));
            register.invoke(null, entry.getKey(), value);
            Object key = loader.loadClass("nf").getConstructor(String.class).newInstance(entry.getKey());
            if (lookup.invoke(null, key) != value) throw new IllegalStateException("Recipe lookup failed " + entry.getKey());
            Main.log("native CraftingManager verified %s", entry.getKey());
        }
    }

    private static void install17(GameLoader loader, Map<String,JsonObject> recipes) throws Exception {
        Class<?> manager = loader.loadClass("afe"), stack = loader.loadClass("add"), item = loader.loadClass("adb");
        Object crafting = manager.getMethod("a").invoke(null);
        Object registry = item.getField("e").get(null);
        Method lookup = registry.getClass().getMethod("a", String.class);
        Constructor<?> stackCtor = stack.getConstructor(item, int.class, int.class);
        List<?> all = (List<?>)manager.getMethod("b").invoke(crafting);
        for (Map.Entry<String,JsonObject> entry : recipes.entrySet()) {
            JsonObject json = entry.getValue();
            String type = json.get("type").getAsString();
            List<Object> parts = new ArrayList<>();
            boolean shaped = type.endsWith("crafting_shaped");
            if (shaped) {
                for (JsonElement e : json.getAsJsonArray("pattern")) parts.add(e.getAsString());
                for (Map.Entry<String,JsonElement> ingredient : json.getAsJsonObject("key").entrySet()) {
                    parts.add(ingredient.getKey().charAt(0));
                    parts.add(stack17(stackCtor, lookup, registry, ingredient.getValue().getAsJsonObject()));
                }
            } else if (type.endsWith("crafting_shapeless")) {
                for (JsonElement e : json.getAsJsonArray("ingredients"))
                    parts.add(stack17(stackCtor, lookup, registry, e.getAsJsonObject()));
            } else throw new IllegalArgumentException("1.7.10 目标未实现 " + type);
            Object result = stack17(stackCtor, lookup, registry, json.getAsJsonObject("result"));
            Method add = manager.getDeclaredMethod(shaped ? "a" : "b", stack, Object[].class);
            add.setAccessible(true);
            int before = all.size();
            Object registered = add.invoke(crafting, result, parts.toArray());
            if (all.size() != before+1 || (shaped && !all.contains(registered)))
                throw new IllegalStateException("CraftingManager did not register " + entry.getKey());
            Main.log("native CraftingManager verified %s", entry.getKey());
        }
    }

    private static Object stack17(Constructor<?> ctor, Method lookup, Object reg, JsonObject stack) throws Exception {
        String name = stack.get("item").getAsString();
        Object item = lookup.invoke(reg, name);
        if (item == null) throw new IllegalStateException("Unknown native item " + name);
        return ctor.newInstance(item, stack.has("count") ? stack.get("count").getAsInt() : 1,
                stack.has("data") ? stack.get("data").getAsInt() : 0);
    }
}
