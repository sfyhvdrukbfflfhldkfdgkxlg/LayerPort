package io.layerport;

import java.util.*;
import java.util.jar.*;
import java.io.*;
import com.google.gson.*;
import static io.layerport.Data26.*;

/** Split the old biome effects object into environment attributes and biome-local colors. */
final class Biome26 {
    private static String color(JsonElement e) throws IOException {
        if (e.getAsJsonPrimitive().isString() && e.getAsString().matches("#[0-9a-fA-F]{6}"))
            return e.getAsString();
        int rgb=e.getAsInt();
        if (rgb<0 || rgb>0xffffff) throw new IOException("无效 24 位生物群系颜色 "+rgb);
        return String.format(Locale.ROOT,"#%06x",rgb);
    }

    static void biome(JsonObject o,Features26 features) throws IOException {
        atmosphere(o);
        JsonObject attrs=o.getAsJsonObject("attributes");
        if (o.has("creature_spawn_probability"))
            attrs.add("minecraft:gameplay/creature_world_gen_spawn_probability",o.remove("creature_spawn_probability"));
        if (!o.has("spawners") || !o.has("spawn_costs")) throw new IOException("旧生物群系缺少刷怪信息");
        JsonObject spawns=o.remove("spawners").getAsJsonObject();
        spawns.entrySet().removeIf(entry -> entry.getValue().getAsJsonArray().size()==0);
        attrs.add("minecraft:gameplay/natural_mob_spawns",obj("modifier","overlay",
                "argument",obj("spawns_by_category",spawns,"spawn_costs",o.remove("spawn_costs"))));
        carvers(o,features);
    }

    static void atmosphere(JsonObject o) throws IOException {
        if (o.has("attributes")) throw new IOException("旧生物群系混用了环境属性");
        JsonObject attrs=new JsonObject();
        o.add("attributes",attrs);
        JsonObject effects=o.getAsJsonObject("effects");
        for (String key:Arrays.asList("sky_color","fog_color","water_fog_color"))
            if (effects.has(key)) attrs.addProperty("minecraft:visual/"+key,color(effects.remove(key)));
        for (String key:Arrays.asList("water_color","grass_color","foliage_color"))
            if (effects.has(key)) effects.addProperty(key,color(effects.get(key)));
        if (effects.has("particle")) {
            JsonObject particle=effects.remove("particle").getAsJsonObject();
            Data121.move(particle,"options","particle");
            attrs.add("minecraft:visual/ambient_particles",obj("modifier","append","argument",list(particle)));
        }
        JsonObject ambient=new JsonObject();
        if (effects.has("mood_sound")) ambient.add("mood",effects.remove("mood_sound"));
        if (effects.has("ambient_sound")) ambient.add("loop",effects.remove("ambient_sound"));
        if (effects.has("additions_sound")) ambient.add("additions",effects.remove("additions_sound"));
        if (ambient.size()>0) attrs.add("minecraft:audio/ambient_sounds",ambient);
        if (effects.has("music")) attrs.add("minecraft:audio/background_music",obj("default",effects.remove("music")));
    }

    static void carvers(JsonObject o,Features26 features) throws IOException {
        if (o.get("carvers").isJsonObject()) {
            JsonObject carvers=o.remove("carvers").getAsJsonObject();
            JsonElement air=carvers.has("air") ? carvers.get("air") : new JsonArray();
            if (carvers.has("liquid") && carvers.getAsJsonArray("liquid").size()>0) {
                if (features==null) throw new IOException("需要独立的液体雕刻阶段");
                if (!air.isJsonArray()) throw new IOException("无法合并标签与独立雕刻器");
                for (JsonElement source:carvers.getAsJsonArray("liquid"))
                    air.getAsJsonArray().add(features.liquid(source));
            }
            o.add("carvers",air);
        }
    }

    static void carver(JsonObject o) throws IOException {
        String kind=id(o,"type");
        if (!Arrays.asList("canyon","nether_cave","cave").contains(kind))
            throw new IOException("尚未迁移的雕刻器 "+kind);
        JsonObject config=o.remove("config").getAsJsonObject();
        if (kind.equals("canyon")) {
            JsonObject shape=config.getAsJsonObject("shape");
            if (shape.has("y_scale")) throw new IOException("峡谷高度字段冲突");
            shape.add("y_scale",config.remove("yScale"));
        } else {
            boolean nether=kind.equals("nether_cave");
            // Legacy count used three nested nextInt calls, each with
            // an exclusive bound. Thickness combined two uniform draws.
            o.addProperty("type","minecraft:cave");
            o.add("count",obj("type","minecraft:very_biased_to_bottom","min_inclusive",0,"max_inclusive",nether?9:14));
            o.add("thickness",obj("type","minecraft:trapezoid","min",0,"max",nether?6:3,"plateau",nether?2:1));
            o.add("room_vertical_radius_multiplier",config.remove("yScale"));
            if (nether) o.addProperty("start_vertical_radius_multiplier",5.0);
            else o.addProperty("weird_thickness_bias",true);
        }
        // 26.3 changed carving to precede material application. Fluids are
        // now selected by the dimension, and debug blocks are no longer part of the codec.
        for (String removed:Arrays.asList("replaceable","lava_level","aquifers_enabled","debug_settings"))
            config.remove(removed);
        for (Map.Entry<String,JsonElement> r:config.entrySet()) {
            if (o.has(r.getKey())) throw new IOException("雕刻器字段冲突 "+r.getKey());
            o.add(r.getKey(),r.getValue());
        }
    }

    static JsonObject wolf(Game game,String path,JsonObject input) throws IOException {
        try (JarFile vanilla=new JarFile(game.gameJar.toFile())) {
            if (vanilla.getEntry(path)==null || !input.has("biomes"))
                throw new IOException("无法推断新生狼的配套资源 "+path);
            JsonObject target=IO.object(vanilla,path);
            for (String state:Arrays.asList("angry","tame","wild")) {
                if (!target.getAsJsonObject("assets").get(state).equals(input.get(state+"_texture")))
                    throw new IOException("未映射的自定义狼纹理 "+path);
            }
            target.add("spawn_conditions",list(obj("condition",obj("type","minecraft:biome",
                    "biomes",input.get("biomes")),"priority",1)));
            return target;
        }
    }

    static JsonObject dimension(Game game,String path,JsonObject input) throws IOException {
        if (!path.equals("data/minecraft/dimension_type/the_end.json") || !id(input,"effects").equals("the_end")
                || input.get("bed_works").getAsBoolean() || input.get("ultrawarm").getAsBoolean()
                || input.get("natural").getAsBoolean() || input.get("piglin_safe").getAsBoolean()
                || !input.get("has_raids").getAsBoolean() || !input.has("fixed_time"))
            throw new IOException("尚未映射的旧维度效果 "+path);
        // Keep the new skybox, end fight, clocks and spawn rules from the
        // user's own target game. Import the original vertical/light envelope.
        try (JarFile vanilla=new JarFile(game.gameJar.toFile())) {
            JsonObject out=IO.object(vanilla,path);
            for (String field:Arrays.asList("ambient_light","coordinate_scale","has_skylight","has_ceiling",
                    "height","logical_height","min_y","infiniburn","monster_spawn_light_level","monster_spawn_block_light_limit"))
                out.add(field,input.get(field));
            out.getAsJsonObject("attributes").add("minecraft:gameplay/respawn_anchor_works",input.get("respawn_anchor_works"));
            Main.log("End height %d, original light rules, fixed-time sky and clocks from target (source time %d)",
                    input.get("height").getAsInt(),input.get("fixed_time").getAsInt());
            return out;
        }
    }
}
