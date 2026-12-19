package io.layerport;

import java.io.*;
import java.util.*;
import com.google.gson.*;
import static io.layerport.Data26.*;

/** Recurse through inline placed features and block providers before converting their parents. */
final class Features26 {
    boolean codecs;
    int retainedColumns;
    final Map<String,byte[]> generated=new TreeMap<>();

    String liquid(JsonElement source) throws IOException {
        if (!source.isJsonPrimitive() || source.getAsString().startsWith("#"))
            throw new IOException("液体雕刻器必须引用可识别的独立注册项");
        codecs=true;
        String name="liquid/"+IO.hash(encode(source)).substring(0,32);
        generated.put("data/layerport/worldgen/carver/"+name+".json",
                encode(obj("type","layerport:liquid_pass","source",source)));
        return "layerport:"+name;
    }

    // CountOnEveryLayer already selects independent X and Z in [0,15].
    // This older chain scans one ceiling but then moves away from it by
    // another [0,15]. A cluster radius >= 2 can consequently read chunk +2.
    // Keep the sampled ceiling column as in the modern placement graph.
    private void ceilingColumn(JsonObject o) {
        if (!o.has("placement") || !o.get("placement").isJsonArray() ||
                !o.get("feature").isJsonObject()) return;
        JsonArray p=o.getAsJsonArray("placement");
        if (p.size()!=4) return;
        for (JsonElement v:p) if (!v.isJsonObject()) return;
        JsonObject scan=p.get(1).getAsJsonObject(),square=p.get(2).getAsJsonObject();
        if (!id(p.get(0).getAsJsonObject(),"type").equals("count_on_every_layer") ||
                !id(scan,"type").equals("environment_scan") || !id(scan,"direction_of_search").equals("up") ||
                !id(square,"type").equals("in_square") || square.size()!=1 ||
                !id(p.get(3).getAsJsonObject(),"type").equals("biome")) return;
        JsonObject c=o.getAsJsonObject("feature");
        if (!id(c,"type").equals("speleothem_cluster") || !c.has("radius") ||
                !c.get("radius").isJsonObject()) return;
        JsonObject r=c.getAsJsonObject("radius");
        if (!id(r,"type").equals("biased_to_bottom") || !r.has("max_inclusive") ||
                r.get("max_inclusive").getAsInt()<2) return;
        p.remove(2);
        retainedColumns++;
    }

    static void noise(JsonObject o) throws IOException {
        if (!o.has("firstOctave") && !o.has("amplitudes")) return;
        if (!o.has("firstOctave") || !o.has("amplitudes") || o.has("normalize") || o.has("octave_count"))
            throw new IOException("新旧噪声采样字段冲突 "+o);
        JsonArray amplitudes=o.getAsJsonArray("amplitudes");
        if (amplitudes.size()<1 || amplitudes.size()>32)
            throw new IOException("噪声八度数超出目标范围 "+amplitudes.size());
        Data121.move(o,"amplitudes","amplitude_modifiers");
        Data121.move(o,"firstOctave","base_octave");
        o.addProperty("octave_count",amplitudes.size());
        o.addProperty("normalize","legacy");
    }

    private static void flatten(JsonObject o) throws IOException {
        if (!o.has("config")) return;
        JsonObject config=o.remove("config").getAsJsonObject();
        for (Map.Entry<String,JsonElement> r:config.entrySet()) {
            if (o.has(r.getKey()) && !o.get(r.getKey()).equals(r.getValue()))
                throw new IOException("地物配置字段冲突 "+r.getKey()+" "+o.get("type"));
            o.add(r.getKey(),r.getValue());
        }
    }

    private static JsonObject tag(String key) {
        return obj("type","minecraft:matching_block_tag","tag","minecraft:"+key);
    }

    // The target removed these four registry entries and folded them into
    // placed features. Recreate only explicit references using old defaults.
    private void patches(JsonObject o) {
        String key=id(o,"feature");
        String block;
        switch (key) {
            case "patch_grass":block="short_grass";break;
            case "patch_pumpkin":block="pumpkin";break;
            case "patch_red_mushroom":block="red_mushroom";break;
            case "patch_brown_mushroom":block="brown_mushroom";break;
            default:return;
        }
        JsonObject filter=obj("type","minecraft:matching_blocks","blocks","minecraft:air");
        if (block.equals("pumpkin")) filter=obj("type","minecraft:all_of","predicates",list(filter,
                obj("type","minecraft:matching_blocks","blocks","minecraft:grass_block","offset",list(0,-1,0))));
        JsonObject feature=obj("type","minecraft:simple_block","to_place",obj("id","minecraft:"+block));
        JsonObject placed=obj("feature",feature,"placement",list(obj("type","minecraft:block_predicate_filter","predicate",filter)));
        JsonObject patch=obj("type","layerport:patch","tries",block.equals("short_grass")?32:96,
                "xz_spread",7,"y_spread",3,"feature",placed);
        generated.put("data/layerport/worldgen/feature/legacy/"+key+".json",encode(patch));
        o.addProperty("feature","layerport:legacy/"+key);
        codecs=true;
    }

    private static void tree(JsonObject o) throws IOException {
        JsonElement soil=o.remove("dirt_provider");
        if (soil==null || o.has("below_trunk_provider"))
            throw new IOException("树下土壤提供器缺失或冲突");
        boolean force=o.has("force_dirt") && o.remove("force_dirt").getAsBoolean();
        if (!force) {
            JsonObject canReplace=obj("type","minecraft:not","predicate",tag("cannot_replace_below_tree_trunk"));
            soil=obj("type","minecraft:rule_based","rules",list(obj("if_true",canReplace,"then",soil)));
        }
        o.add("below_trunk_provider",soil);
    }

    private static JsonElement sculk(JsonObject o) throws IOException {
        if (o.has("extra_rare_growths") && !o.remove("extra_rare_growths").equals(json(0)))
            throw new IOException("尚未迁移非零的幽匿尖啸体生成数量");
        if (!o.has("catalyst_chance")) return o;
        JsonElement chance=o.remove("catalyst_chance");
        JsonObject catalyst=obj("type","minecraft:simple_block","to_place",obj("id","minecraft:sculk_catalyst"));
        return obj("type","minecraft:sequence","features",list(obj("feature",o,"placement",list()),
                obj("feature",catalyst,"placement",list(obj("type","minecraft:random_chance","chance",chance),
                    obj("type","minecraft:block_predicate_filter","predicate",
                        obj("type","minecraft:has_sturdy_face","direction","up","offset",list(0,-1,0)))))));
    }

    JsonElement convert(JsonElement e) throws IOException {
        if (e.isJsonArray()) {
            JsonArray a=e.getAsJsonArray();
            for (int i=0;i<a.size();i++) a.set(i,convert(a.get(i)));
        } else if (e.isJsonObject()) {
            JsonObject o=e.getAsJsonObject();
            String type=id(o,"type");
            // Vanilla's no_op codec has never executed nested "config" payloads.
            if (type.equals("no_op")) return obj("type","minecraft:no_op");
            flatten(o);
            for (Map.Entry<String,JsonElement> r:o.entrySet()) r.setValue(convert(r.getValue()));
            noise(o);
            if (o.has("feature")) {
                patches(o);
                ceilingColumn(o);
            }
            if (id(o,"cannot_replace").equals("#minecraft:carpets"))
                o.addProperty("cannot_replace","#minecraft:wool_carpets");
            if (o.has("blocks") && type.equals("matching_blocks")) {
                JsonElement blocks=o.get("blocks");
                if (blocks.isJsonArray()) {
                    JsonArray a=blocks.getAsJsonArray();
                    for (int i=0;i<a.size();i++) a.set(i,json(block(a.get(i).getAsString())));
                } else o.addProperty("blocks",block(blocks.getAsString()));
            }
            switch (type) {
                case "simple_state_provider":
                    if (!o.has("state") || !o.get("state").isJsonObject()) throw new IOException("简单方块提供器缺失 state");
                    return o.get("state");
                case "weighted_state_provider": case "randomized_int_state_provider": case "rule_based_state_provider":
                    o.addProperty("type","minecraft:"+type.replace("_state_provider",""));break;
                case "rotated_block_provider":
                    o.addProperty("type","minecraft:rotated");break;
                case "noise_provider": case "dual_noise_provider": case "noise_threshold_provider":
                    o.addProperty("type","minecraft:"+type.replace("_provider",""));break;
                case "random_offset":
                    o.addProperty("type","minecraft:offset");
                    if (o.has("xz_spread")) {
                        JsonElement spread=o.remove("xz_spread");
                        o.add("x",spread);o.add("z",spread);
                    }
                    Data121.move(o,"y_spread","y");break;
                case "carving_mask":
                    if (!Arrays.asList("air","liquid").contains(id(o,"step"))) throw new IOException("未知雕刻阶段 "+o);
                    codecs=true;
                    return obj("type","layerport:carved","liquid",id(o,"step").equals("liquid"));
                case "random_patch": case "flower":
                    codecs=true;o.addProperty("type","layerport:patch");break;
                case "nether_forest_vegetation":
                    codecs=true;o.addProperty("type","layerport:nether_vegetation");break;
                case "basalt_columns": case "glowstone_blob": case "twisting_vines": case "weeping_vines":
                    // The origin test and random scatter are part of the old
                    // feature, even when an inline placement list is empty.
                    codecs=true;o.addProperty("type","layerport:"+type);break;
                case "tree":tree(o);break;
                case "root_system":
                    if (!o.has("level_test_distance")) o.addProperty("level_test_distance",0);
                    if (!o.has("max_level_deviation")) o.addProperty("max_level_deviation",0);
                    break;
                case "disk":
                    JsonObject provider=o.getAsJsonObject("state_provider");
                    if (provider.has("rules") && !provider.has("type")) {
                        if (provider.getAsJsonArray("rules").size()==0 && provider.has("fallback"))
                            o.add("state_provider",provider.get("fallback"));
                        else provider.addProperty("type","minecraft:rule_based");
                    }
                    break;
                case "sculk_patch":return sculk(o);
                case "forest_rock":
                    o.addProperty("type","minecraft:block_blob");
                    o.add("can_place_on",tag("forest_rock_can_place_on"));break;
                case "huge_brown_mushroom": case "huge_red_mushroom":
                    if (!o.has("can_place_on")) o.add("can_place_on",tag(type+"_can_place_on"));
                    break;
                case "multiface_growth":
                    if (!o.has("block")) o.addProperty("block","minecraft:glow_lichen");
                    break;
                case "dripstone_cluster": case "large_dripstone":
                    boolean cluster=type.equals("dripstone_cluster");
                    o.addProperty("type",cluster?"minecraft:speleothem_cluster":"minecraft:large_speleothem");
                    o.addProperty("base_block","minecraft:dripstone_block");
                    o.addProperty("replaceable_blocks","#minecraft:dripstone_replaceable_blocks");
                    if (cluster) {
                        o.addProperty("pointed_block","minecraft:pointed_dripstone");
                        Data121.move(o,"dripstone_block_layer_thickness","speleothem_block_layer_thickness");
                        Data121.move(o,"max_distance_from_edge_affecting_chance_of_dripstone_column",
                                "max_distance_from_edge_affecting_chance_of_speleothem");
                        Data121.move(o,"chance_of_dripstone_column_at_max_distance_from_center",
                                "chance_of_speleothem_at_max_distance_from_center");
                    }
                    break;
            }
        }
        return e;
    }
}
