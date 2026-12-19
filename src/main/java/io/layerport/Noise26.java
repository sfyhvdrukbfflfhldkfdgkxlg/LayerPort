package io.layerport;

import com.google.gson.*;
import java.util.*;
import java.io.*;
import static io.layerport.Data26.*;

/** Reconstruct the sampling graph the older NoiseChunk used to provide implicitly.
 * Input functions and router fields remain mod supplied, including custom ore masks. */
final class Noise26 {
    final int width,height;
    Noise26(JsonObject grid) throws IOException {
        width=4*grid.get("size_horizontal").getAsInt();
        height=4*grid.get("size_vertical").getAsInt();
        if (width<1 || height<1 || width>16 || height>16)
            throw new IOException("采样网格超出可迁移范围 "+grid);
    }

    private static JsonObject binary(String type,Object a,Object b) {
        return obj("type","minecraft:"+type,"left",a,"right",b);
    }
    private static JsonObject unary(String type,Object x) {
        return obj("type","minecraft:"+type,"input",x);
    }
    private static JsonObject range(Object in,double min,double max,Object yes,Object no) {
        return obj("type","minecraft:range_choice","input",in,"min_inclusive",min,
                "max_exclusive",max,"when_in_range",yes,"when_out_of_range",no);
    }

    private static JsonObject upscale(Object input,int xz,int y,String mode) {
        JsonObject h=obj("mode",mode,"cell_size",xz);
        return obj("type","minecraft:upscale","input",input,"x",h,"z",h,
                "y",obj("mode",mode,"cell_size",y));
    }

    private static JsonObject sampler(JsonObject o) throws IOException {
        String mode=id(o,"rarity_value_mapper");
        double[] ratios;
        JsonArray boundaries;
        if ("type_1".equals(mode)) {
            boundaries=list(-.5,0,.5);
            ratios=new double[]{.75,1,1.5,2};
        } else if ("type_2".equals(mode)) {
            boundaries=list(-.75,-.5,.5,.75);
            ratios=new double[]{.5,.75,1,2,3};
        } else throw new IOException("未知稀有度分布 "+mode);
        JsonArray functions=new JsonArray();
        for (double r:ratios)
            functions.add(binary("mul",obj("type","minecraft:noise","noise",o.get("noise"),
                    "xz_scale",1.0/r,"y_scale",1.0/r),r));
        return unary("abs",obj("type","minecraft:interval_select","input",o.get("input"),
                "thresholds",boundaries,"functions",functions));
    }

    JsonElement graph(JsonElement e) throws IOException {
        if (e.isJsonArray()) {
            JsonArray a=e.getAsJsonArray();
            for (int i=0;i<a.size();i++) a.set(i,graph(a.get(i)));
        } else if (e.isJsonObject()) {
            JsonObject o=e.getAsJsonObject();
            for (Map.Entry<String,JsonElement> row:o.entrySet()) row.setValue(graph(row.getValue()));
            switch (id(o,"type")) {
                case "add": case "mul": case "max": case "min":
                    Data121.move(o,"argument1","left");Data121.move(o,"argument2","right");break;
                case "half_negative": case "quarter_negative": case "squeeze": case "blend_density":
                case "abs": case "square": case "cube": case "spline":
                    Data121.move(o,"argument","input");break;
                case "y_clamped_gradient":
                    o.addProperty("type","minecraft:gradient");o.addProperty("axis","y");
                    Data121.move(o,"from_y","from_coordinate");Data121.move(o,"to_y","to_coordinate");break;
                case "shifted_noise":
                    o.addProperty("type","minecraft:noise");break;
                case "end_islands":
                    return json("minecraft:end/islands");
                case "weird_scaled_sampler":
                    return sampler(o);
                case "cache_2d": case "cache_once": case "cache_all_in_cell":
                    return unary("cache",o.get("argument"));
                case "flat_cache":
                    // The quart grid in the old FlatCache constructor was sampled at y=0.
                    return unary("cache",upscale(obj("type","minecraft:slice","axis","y","coordinate",0,
                            "input",o.get("argument")),4,1,"nearest_neighbor"));
                case "interpolated":
                    return upscale(o.get("argument"),width,height,"interpolate_linear");
            }
        }
        return e;
    }

    private static JsonObject vein(JsonElement toggle,JsonElement ridged,JsonElement gap,boolean copper) {
        int bottom=copper ? 0 : -60,top=copper ? 50 : -8;
        JsonElement edge=binary("min",binary("sub",top,"minecraft:y"),binary("sub","minecraft:y",bottom));
        JsonElement fading=binary("add",binary("mul",obj("type","minecraft:clamp","input",edge,"min",0,"max",20),.01),-.2);
        JsonObject intensity=binary("add",binary("sub",copper ? toggle : unary("negate",toggle),.4),fading);
        JsonObject ore=range("minecraft:y",bottom,top+1,range(intensity,0,1000000,
                range(ridged,-1000000,0,.7,-1),-1),-1);
        JsonObject richness=binary("sub",obj("type","minecraft:clamp","input",unary("abs",toggle),"min",.4,"max",.6),.3);
        return obj("type","minecraft:ore_vein","density",ore,"richness",richness,
                "filler_gap",binary("sub",-.3,gap),"filler_block",copper?"minecraft:granite":"minecraft:tuff",
                "ore_block",copper?"minecraft:copper_ore":"minecraft:deepslate_iron_ore",
                "raw_ore_block",copper?"minecraft:raw_copper_block":"minecraft:raw_iron_block","raw_ore_chance",.02);
    }

    private static void spawn(JsonObject settings,JsonObject router,Map<String,byte[]> generated) throws IOException {
        JsonArray targets=settings.getAsJsonArray("spawn_target");
        if (targets==null) return;
        JsonArray adapted=new JsonArray();
        for (JsonElement value:targets) {
            JsonObject point=new JsonObject();
            for (Map.Entry<String,JsonElement> row:value.getAsJsonObject().entrySet()) {
                String key=row.getKey(),field;
                switch (key) {
                    case "temperature": case "erosion": field=key;break;
                    case "humidity":field="vegetation";break;
                    case "continentalness":field="continents";break;
                    case "weirdness":field="ridges";break;
                    // SpawnFinder sampled depth and the extra offset coordinate
                    // at zero. Nonzero target bounds still contribute distance.
                    case "depth": case "offset":
                        if (row.getValue().isJsonPrimitive() && row.getValue().getAsDouble()==0) continue;
                        field=null;break;
                    default:throw new IOException("未知出生点维度 "+key);
                }
                JsonElement input=field==null ? json(0) : router.get(field);
                if (input==null) throw new IOException("缺少出生点采样函数 "+field);
                String id;
                if (input.isJsonPrimitive() && input.getAsJsonPrimitive().isString() && !point.has(input.getAsString())) {
                    id=input.getAsString();
                } else {
                    byte[] function=encode(unary("cache",input));
                    String path="spawn/"+key+"/"+IO.hash(function).substring(0,32);
                    generated.put("data/layerport/worldgen/density_function/"+path+".json",function);
                    id="layerport:"+path;
                }
                point.add(id,row.getValue());
            }
            adapted.add(point);
        }
        settings.add("spawn_target",adapted);
    }

    // Older surface conditions compared ResourceKeys, including optional biome
    // IDs. New holders bind immediately. Preserve those soft matches through
    // optional tag entries rather than deleting the condition or adding biomes.
    private static void conditions(JsonElement e,Map<String,byte[]> files,Map<String,byte[]> generated) throws IOException {
        if (e.isJsonArray()) {
            for (JsonElement row:e.getAsJsonArray()) conditions(row,files,generated);
        } else if (e.isJsonObject()) {
            JsonObject o=e.getAsJsonObject();
            if (id(o,"type").equals("biome") && o.has("biome_is") && o.get("biome_is").isJsonArray()) {
                JsonArray values=new JsonArray();
                boolean soft=false;
                for (JsonElement row:o.getAsJsonArray("biome_is")) {
                    String key=row.getAsString();
                    String[] parts=key.split(":",2);
                    if (parts.length==2 && !parts[0].equals("minecraft") &&
                            !files.containsKey("data/"+parts[0]+"/worldgen/biome/"+parts[1]+".json")) {
                        soft=true;
                        values.add(obj("id",key,"required",false));
                        Main.log("Retaining conditional surface biome %s as an optional tag match",key);
                    } else values.add(row);
                }
                if (soft) {
                    byte[] body=encode(obj("values",values));
                    String path="surface/"+IO.hash(body).substring(0,32);
                    generated.put("data/layerport/tags/worldgen/biome/"+path+".json",body);
                    o.addProperty("biome_is","#layerport:"+path);
                }
            } else for (Map.Entry<String,JsonElement> row:o.entrySet()) conditions(row.getValue(),files,generated);
        }
    }

    void settings(JsonObject o,Map<String,byte[]> generated) throws IOException {
        JsonObject grid=o.getAsJsonObject("noise");
        int min=grid.get("min_y").getAsInt(),max=min+grid.get("height").getAsInt();
        grid.remove("size_horizontal");grid.remove("size_vertical");
        JsonObject router=graph(o.get("noise_router")).getAsJsonObject();
        spawn(o,router,generated);
        // Vanilla 1.21.1 NoiseChunk.computePreliminarySurfaceLevel used >25/64.
        // find_top_surface tests >0. Subtraction moves the threshold, not the height.
        JsonElement initial=router.remove("initial_density_without_jaggedness");
        if (initial==null || router.has("chunk_surface_level")) throw new IOException("缺少旧版初始地表密度或混用两种格式");
        JsonObject surface=obj("type","minecraft:find_top_surface","lower_bound",min,"upper_bound",max,
                "density",binary("sub",initial,.390625),"cell_height",height);
        router.add("chunk_surface_level",upscale(surface,16,1,"interpolate_linear"));
        // Applied by old NoiseChunk even if another local beardifier appears
        // inside a custom final_density subtree. Keep both contributions.
        router.add("final_density",binary("add",router.get("final_density"),obj("type","minecraft:beardifier")));
        JsonObject aquifers=new JsonObject();
        for (String key:Arrays.asList("barrier","fluid_level_floodedness","fluid_level_spread","lava"))
            aquifers.add(key,router.remove(key));
        if (o.remove("aquifers_enabled").getAsBoolean()) {
            aquifers.add("surface_level",surface);
            aquifers.add("exclusion",binary("min",binary("sub",-.225,router.get("erosion")),
                    binary("max",binary("sub",router.get("depth"),.9),0)));
            o.add("aquifers",aquifers);
        }
        JsonArray stages=list(o.remove("surface_rule"));
        JsonElement toggle=router.remove("vein_toggle"),ridged=router.remove("vein_ridged"),gap=router.remove("vein_gap");
        if (o.remove("ore_veins_enabled").getAsBoolean()) {
            if (toggle==null || ridged==null || gap==null) throw new IOException("缺失矿脉参数");
            stages.add(vein(toggle,ridged,gap,true));
            stages.add(vein(toggle,ridged,gap,false));
        }
        stages.add(obj("type","minecraft:block","result_state",o.remove("default_block")));
        o.add("material_rule",obj("type","minecraft:sequence","sequence",stages));
    }

    private void link(JsonElement e,Map<String,JsonElement> functions,Map<String,Noise26> grids) throws IOException {
        if (e.isJsonArray()) {
            for (JsonElement item:e.getAsJsonArray()) link(item,functions,grids);
        } else if (e.isJsonObject()) {
            for (Map.Entry<String,JsonElement> r:e.getAsJsonObject().entrySet())
                if (!r.getKey().equals("type") && !r.getKey().equals("noise")) link(r.getValue(),functions,grids);
        } else if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            String id=e.getAsString();
            if (!id.contains(":")) id="minecraft:"+id;
            JsonElement f=functions.get(id);
            if (f==null) return;
            Noise26 other=grids.putIfAbsent(id,this);
            if (other==null) link(f,functions,grids);
            else if ((other.width!=width || other.height!=height) && f.toString().contains("interpolated"))
                throw new IOException("同一密度函数使用不同网格 "+id);
        }
    }

    static void migrate(Map<String,byte[]> files,Map<String,byte[]> generated) throws IOException {
        Map<String,JsonElement> functions=new LinkedHashMap<>();
        Map<String,String> paths=new HashMap<>();
        Map<String,Noise26> grids=new HashMap<>();
        Noise26 primary=null;
        for (String key:files.keySet()) if (key.matches("data/[^/]+/worldgen/density_function/.+\\.json")) {
            String id=key.split("/")[1]+":"+key.substring(key.indexOf("/density_function/")+"/density_function/".length(),key.length()-5);
            functions.put(id,JsonParser.parseString(IO.utf8(files.get(key))));
            paths.put(id,key);
        }
        for (Map.Entry<String,byte[]> row:files.entrySet()) {
            if (!row.getKey().matches("data/[^/]+/worldgen/noise_settings/.+\\.json")) continue;
            JsonObject settings=JsonParser.parseString(IO.utf8(row.getValue())).getAsJsonObject();
            Noise26 grid=new Noise26(settings.getAsJsonObject("noise"));
            if (primary==null) primary=grid;
            grid.link(settings.get("noise_router"),functions,grids);
            conditions(settings.get("surface_rule"),files,generated);
            grid.settings(settings,generated);
            row.setValue(encode(settings));
        }
        if (functions.isEmpty()) return;
        if (primary==null) throw new IOException("跨版本密度函数缺少来源采样网格");
        for (Map.Entry<String,JsonElement> f:functions.entrySet()) {
            String key=f.getKey();
            files.put(paths.get(key),encode(grids.getOrDefault(key,primary).graph(f.getValue())));
        }
        Main.log("converted %d legacy density functions (%d reachable from supplied routers)",functions.size(),grids.size());
    }
}
